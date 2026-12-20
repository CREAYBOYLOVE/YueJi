package com.xifei.cycle.data.backup

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 备份文件的二进制格式与加解密。**纯 JDK**：只用 `javax.crypto` / `java.security`，
 * 不依赖 Android Context、Resources、Room，因此可在 JVM 单测里直接跑。
 *
 * ## 文件布局（HEADER_LENGTH = 44 字节，全部明文）
 * | 偏移 | 长度 | 字段 | 说明 |
 * |---|---|---|---|
 * | 0  | 12 | magic | ASCII `XIFEIBACKUP1` |
 * | 12 | 4  | schemaVersion | BIG_ENDIAN Int，当前 [SCHEMA_VERSION] = 1 |
 * | 16 | 16 | salt | 每次导出由 [SecureRandom] 现取 |
 * | 32 | 12 | iv (nonce) | 每次导出由 [SecureRandom] 现取，不与 salt 复用 |
 * | 44 | N  | ciphertext + tag | AES/GCM/NoPadding，128-bit tag |
 *
 * 头部**不含任何健康数据或密码**，只含格式标识与加密材料（salt/iv 本身不是秘密）。
 *
 * ## AAD
 * 整个 44 字节头部作为 GCM 的 AAD 一起认证。magic、版本、salt、iv 任何一位被改，
 * GCM tag 校验都会失败（表现为 [WrongPasswordException]），不会出现「头部改了但载荷照读」。
 *
 * ## KDF
 * `PBKDF2WithHmacSHA256(passwordChars, salt, 120_000, 256-bit)`。
 * salt/iv 禁止硬编码、禁止跨文件复用；每次 [encrypt] 都现取。
 *
 * ## 异常分类
 * - 头部长度 / magic 不符 → [InvalidFormatException]
 * - 版本不符 → [UnsupportedVersionException]
 * - GCM tag 校验失败 → [WrongPasswordException]（也可能确为篡改，界面文案合并为
 *   「密码错误或文件已损坏」）
 */
object BackupCrypto {

    const val SCHEMA_VERSION: Int = 1

    private const val MAGIC = "XIFEIBACKUP1"
    private const val MAGIC_LENGTH = 12
    private const val VERSION_OFFSET = 12
    private const val VERSION_LENGTH = 4
    private const val SALT_OFFSET = 16
    private const val SALT_LENGTH = 16
    private const val IV_OFFSET = 32
    private const val IV_LENGTH = 12

    const val HEADER_LENGTH: Int = MAGIC_LENGTH + VERSION_LENGTH + SALT_LENGTH + IV_LENGTH
    const val TAG_LENGTH_BITS: Int = 128
    const val TAG_LENGTH_BYTES: Int = TAG_LENGTH_BITS / 8
    const val KDF_ITERATIONS: Int = 120_000
    const val KEY_LENGTH_BITS: Int = 256

    private val magicBytes: ByteArray = MAGIC.toByteArray(Charsets.US_ASCII)
    private val secureRandom = SecureRandom()

    /** 只读头部解析结果。[raw] 是原始 44 字节副本，必须原样作为 AAD 认证。 */
    data class Header(
        val schemaVersion: Int,
        val salt: ByteArray,
        val iv: ByteArray,
        val raw: ByteArray,
    )

    class InvalidFormatException(message: String) : Exception(message)
    class UnsupportedVersionException(val version: Int) : Exception("unsupported backup version: $version")
    class WrongPasswordException : Exception("wrong password or tampered file")

    /** 校验头部；不做任何解密。供 inspect 与 decrypt 共用，保证两处判断完全一致。 */
    fun readHeader(header: ByteArray): Header {
        if (header.size != HEADER_LENGTH) throw InvalidFormatException("bad header length")
        for (i in magicBytes.indices) {
            if (header[i] != magicBytes[i]) throw InvalidFormatException("bad magic")
        }
        val version = ByteBuffer.wrap(header, VERSION_OFFSET, VERSION_LENGTH)
            .order(ByteOrder.BIG_ENDIAN)
            .int
        if (version != SCHEMA_VERSION) throw UnsupportedVersionException(version)
        return Header(
            schemaVersion = version,
            salt = header.copyOfRange(SALT_OFFSET, SALT_OFFSET + SALT_LENGTH),
            iv = header.copyOfRange(IV_OFFSET, IV_OFFSET + IV_LENGTH),
            raw = header.copyOf(),
        )
    }

    /** 派生密钥并加密载荷；返回的 ByteArray 就是完整备份文件。 */
    fun encrypt(payload: ByteArray, password: CharArray): ByteArray {
        val salt = ByteArray(SALT_LENGTH).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(IV_LENGTH).also { secureRandom.nextBytes(it) }
        val header = buildHeader(salt, iv)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(password, salt), GCMParameterSpec(TAG_LENGTH_BITS, iv))
        cipher.updateAAD(header)
        val cipherText = cipher.doFinal(payload)

        val file = ByteArray(header.size + cipherText.size)
        System.arraycopy(header, 0, file, 0, header.size)
        System.arraycopy(cipherText, 0, file, header.size, cipherText.size)
        return file
    }

    /** 校验头部 + 认证 + 解密；[file] 必须是 [encrypt] 的完整输出。 */
    fun decrypt(file: ByteArray, password: CharArray): ByteArray {
        if (file.size <= HEADER_LENGTH + TAG_LENGTH_BYTES) {
            throw InvalidFormatException("no ciphertext")
        }
        val header = readHeader(file.copyOfRange(0, HEADER_LENGTH))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        return try {
            cipher.init(
                Cipher.DECRYPT_MODE,
                deriveKey(password, header.salt),
                GCMParameterSpec(TAG_LENGTH_BITS, header.iv),
            )
            cipher.updateAAD(header.raw)
            cipher.doFinal(file, HEADER_LENGTH, file.size - HEADER_LENGTH)
        } catch (e: AEADBadTagException) {
            // AEADBadTagException 是 BadPaddingException 的子类，必须先捕获。
            throw WrongPasswordException()
        } catch (e: BadPaddingException) {
            throw InvalidFormatException("bad ciphertext padding")
        }
    }

    private fun buildHeader(salt: ByteArray, iv: ByteArray): ByteArray {
        val header = ByteArray(HEADER_LENGTH)
        System.arraycopy(magicBytes, 0, header, 0, magicBytes.size)
        ByteBuffer.wrap(header, VERSION_OFFSET, VERSION_LENGTH)
            .order(ByteOrder.BIG_ENDIAN)
            .putInt(SCHEMA_VERSION)
        System.arraycopy(salt, 0, header, SALT_OFFSET, SALT_LENGTH)
        System.arraycopy(iv, 0, header, IV_OFFSET, IV_LENGTH)
        return header
    }

    private fun deriveKey(password: CharArray, salt: ByteArray): SecretKeySpec {
        // PBEKeySpec 内部会复制密码数组：clearPassword() 清的是副本，不动调用方的 CharArray。
        val spec = PBEKeySpec(password, salt, KDF_ITERATIONS, KEY_LENGTH_BITS)
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }
}
