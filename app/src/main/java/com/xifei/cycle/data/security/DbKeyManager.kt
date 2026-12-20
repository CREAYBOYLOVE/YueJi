package com.xifei.cycle.data.security

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.SecureRandom
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 数据库口令的保管者。口令**从不**以明文落盘，也不会写日志。
 *
 * ## 为什么这样设计
 * SQLCipher 需要一个 byte[] 口令。如果把它明文写进 SharedPreferences / 文件，
 * 拿到设备备份或 root 权限的人就能直接解密整个数据库。因此：
 *
 * 1. 口令本身是 32 字节 `SecureRandom` 随机值（不派生自用户输入，避免口令强度问题）；
 * 2. 随机口令用 Android Keystore 中**不可导出**的 AES-256-GCM 主密钥包裹，
 *    密文以 Base64(iv || ciphertext) 存入私有 SharedPreferences；
 * 3. 主密钥的原始字节永远不出 Keystore（硬件支持时在 TEE/StrongBox 内完成运算），
 *    所以即使 prefs 文件被拷走，没有本机 Keystore 也解不开口令。
 *
 * ## 失败语义
 * [loadOrCreatePassphrase] 不抛异常，统一返回 [Result]，并区分两类可操作的原因：
 * - [KeystoreUnavailableException]：Keystore 本身不可用（被吊销、硬件/Provider 异常）→ 用户做什么都没用，需要换机或联系支持；
 * - [PassphraseUnwrapException]：**有**包裹数据但解不开（主密钥丢失、密文损坏、被篡改）→ 数据无法恢复，但应用不能清库。
 *
 * 其余异常原样透出，由调用方归入「数据库打不开」。
 */
class DbKeyManager(context: Context) {

    private val appContext: Context = context.applicationContext

    /**
     * 是否**已经**保存过包裹口令。
     *
     * 调用方（[com.xifei.cycle.data.local.DatabaseBootstrapper]）用它区分两种外观相同的场景：
     * - 「首次安装」：没有库文件、也没有包裹口令 → 可以生成新口令；
     * - 「库文件还在、口令丢了」：**不能**生成新口令，否则新口令开不了旧库，
     *   还会覆盖掉 prefs 里唯一可能残留的线索。
     *
     * 读不到偏好存储时直接抛出，由调用方按通用失败处理（不要返回 false，
     * 否则会退化成「生成新口令」这条危险路径）。
     */
    fun hasStoredPassphrase(): Boolean {
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return !prefs.getString(PREF_KEY_WRAPPED_PASSPHRASE, null).isNullOrEmpty()
    }

    /**
     * 取得可用于打开数据库的口令。
     *
     * - 首次调用：生成 32 字节随机口令，包裹后持久化，返回明文口令；
     * - 后续调用：读取包裹数据并解开，返回明文口令。
     *
     * 返回的 byte[] **不要**在成功路径上清零：它会被转交给 SQLCipher 的工厂，
     * 连接池每开一个新连接都要再读它一次。只有在「没有交给工厂」的失败路径上，
     * 调用方才应该 `fill(0)`。
     */
    fun loadOrCreatePassphrase(): Result<ByteArray> {
        val prefs: SharedPreferences
        val wrapped: String?
        try {
            prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            wrapped = prefs.getString(PREF_KEY_WRAPPED_PASSPHRASE, null)
        } catch (e: Exception) {
            // 连偏好存储都拿不到时不宜冒认成「密钥解不开」，交由调用方按通用失败处理。
            return Result.failure(e)
        }

        return try {
            val passphrase = if (wrapped.isNullOrEmpty()) {
                createAndStorePassphrase(prefs)
            } else {
                unwrapStoredPassphrase(wrapped)
            }
            Result.success(passphrase)
        } catch (e: KeystoreUnavailableException) {
            Result.failure(e)
        } catch (e: PassphraseUnwrapException) {
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // ---------------------------------------------------------------- 首次创建

    /**
     * 生成随机口令并包裹保存。
     *
     * 若包裹数据写盘失败会抛异常（调用方据此放弃打开数据库），
     * 绝不返回一个「没存下来」的口令 —— 否则本次用它建了库，下次启动换了新口令，
     * 数据库就再也打不开了。
     */
    private fun createAndStorePassphrase(prefs: SharedPreferences): ByteArray {
        val masterKey = loadOrCreateMasterKey()
        val passphrase = ByteArray(PASSPHRASE_BYTES).also { SecureRandom().nextBytes(it) }
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            try {
                // AndroidKeyStore 的 GCM 密钥在 ENCRYPT 模式下由系统生成随机 IV，
                // 这正是我们需要的语义（同一口令每次包裹的密文都不同）。
                cipher.init(Cipher.ENCRYPT_MODE, masterKey)
            } catch (e: GeneralSecurityException) {
                throw KeystoreUnavailableException("无法用 Keystore 主密钥初始化加密器", e)
            }

            val iv = cipher.iv ?: throw KeystoreUnavailableException("加密器未生成 IV")
            val ciphertext = cipher.doFinal(passphrase)
            val combined = iv + ciphertext
            try {
                val encoded = Base64.encodeToString(combined, Base64.NO_WRAP)

                // 用 commit() 而不是 apply()：必须确认写盘成功后才能拿这个口令去建库。
                val stored = prefs.edit().putString(PREF_KEY_WRAPPED_PASSPHRASE, encoded).commit()
                if (!stored) {
                    throw IllegalStateException("包裹后的数据库口令写入失败")
                }
                return passphrase
            } finally {
                combined.fill(0)
                ciphertext.fill(0)
            }
        } catch (e: Throwable) {
            // 走到任何失败分支都不能让明文口令留在内存里更久。
            passphrase.fill(0)
            throw e
        }
    }

    // ---------------------------------------------------------------- 已存在包裹数据

    /**
     * 解开已保存的包裹数据。
     *
     * 主密钥不存在（Keystore 中被清掉 / 应用数据被部分清理）也归入
     * [PassphraseUnwrapException]：数据还在，但确实解不开，属于「密钥丢失」而非 Keystore 故障。
     */
    private fun unwrapStoredPassphrase(wrappedBase64: String): ByteArray {
        val combined = try {
            Base64.decode(wrappedBase64, Base64.NO_WRAP)
        } catch (e: IllegalArgumentException) {
            throw PassphraseUnwrapException("包裹口令不是合法 Base64，数据可能已损坏", e)
        }

        try {
            if (combined.size <= GCM_IV_BYTES) {
                throw PassphraseUnwrapException("包裹口令长度不合法（缺少 IV 或密文）")
            }
            val iv = combined.copyOfRange(0, GCM_IV_BYTES)
            val ciphertext = combined.copyOfRange(GCM_IV_BYTES, combined.size)
            try {
                val masterKey = readMasterKey()
                    ?: throw PassphraseUnwrapException("Keystore 中不存在主密钥，无法解开已保存的数据库口令")

                val cipher = Cipher.getInstance(TRANSFORMATION)
                try {
                    cipher.init(Cipher.DECRYPT_MODE, masterKey, GCMParameterSpec(GCM_TAG_BITS, iv))
                    return cipher.doFinal(ciphertext)
                } catch (e: AEADBadTagException) {
                    // GCM 校验失败：密文被改动，或主密钥已不是当初那一个。
                    throw PassphraseUnwrapException("主密钥与包裹数据不匹配（GCM 校验失败）", e)
                } catch (e: IllegalArgumentException) {
                    throw PassphraseUnwrapException("IV 或密文参数不合法", e)
                } catch (e: GeneralSecurityException) {
                    throw PassphraseUnwrapException("解密数据库口令失败", e)
                }
            } finally {
                iv.fill(0)
                ciphertext.fill(0)
            }
        } finally {
            combined.fill(0)
        }
    }

    // ---------------------------------------------------------------- Keystore

    /** 读取主密钥；不存在返回 null（表示「密钥丢失」，而不是 Keystore 故障）。 */
    private fun readMasterKey(): SecretKey? {
        val keyStore = openKeyStore()
        return try {
            keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        } catch (e: UnrecoverableKeyException) {
            throw KeystoreUnavailableException("Keystore 主密钥不可恢复", e)
        } catch (e: GeneralSecurityException) {
            throw KeystoreUnavailableException("读取 Keystore 主密钥失败", e)
        }
    }

    /** 读取主密钥，不存在则生成。 */
    private fun loadOrCreateMasterKey(): SecretKey {
        readMasterKey()?.let { return it }

        val generator = try {
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        } catch (e: GeneralSecurityException) {
            throw KeystoreUnavailableException("无法获取 AndroidKeyStore 的 AES KeyGenerator", e)
        } catch (e: IllegalStateException) {
            throw KeystoreUnavailableException("AndroidKeyStore 不可用", e)
        }

        val spec = try {
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_SIZE_BITS)
                // 本应用不需要用户认证（无锁屏也能记数据），因此不要求生物识别/锁屏口令。
                .setUserAuthenticationRequired(false)
                // 强制随机 IV，避免同一密钥下 IV 复用导致 GCM 安全性崩塌。
                .setRandomizedEncryptionRequired(true)
                .build()
        } catch (e: Exception) {
            throw KeystoreUnavailableException("构建主密钥参数失败", e)
        }

        try {
            generator.init(spec)
        } catch (e: Exception) {
            throw KeystoreUnavailableException("初始化主密钥生成器失败", e)
        }

        return try {
            generator.generateKey()
        } catch (e: Exception) {
            throw KeystoreUnavailableException("生成 Keystore 主密钥失败", e)
        }
    }

    private fun openKeyStore(): KeyStore = try {
        KeyStore.getInstance(ANDROID_KEYSTORE).apply {
            // 用显式类型消歧：KeyStore.load 有 InputStream 与 LoadStoreParameter 两个重载。
            load(null as KeyStore.LoadStoreParameter?)
        }
    } catch (e: Exception) {
        throw KeystoreUnavailableException("Android Keystore 无法打开", e)
    }

    // ---------------------------------------------------------------- 异常类型

    /** Keystore 不可用：被系统吊销、硬件异常、Provider 缺失等。用户侧不可修复。 */
    class KeystoreUnavailableException(
        message: String,
        cause: Throwable? = null,
    ) : Exception(message, cause)

    /** 有包裹数据但解不开：主密钥丢失、密文损坏或被篡改。数据不可恢复，但绝不能清库。 */
    class PassphraseUnwrapException(
        message: String,
        cause: Throwable? = null,
    ) : Exception(message, cause)

    private companion object {
        /** 主密钥别名。带版本后缀，便于将来轮换密钥时与旧别名并存迁移。 */
        const val KEY_ALIAS = "xifei_cycle_db_key_v1"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_SIZE_BITS = 256

        /** GCM 认证标签长度（位）。 */
        const val GCM_TAG_BITS = 128

        /** GCM 标准 IV 长度（字节），AndroidKeyStore 在随机 IV 模式下即用它。 */
        const val GCM_IV_BYTES = 12

        /** SQLCipher 口令长度：32 字节随机数。 */
        const val PASSPHRASE_BYTES = 32

        const val PREFS_NAME = "cycle_secure_prefs"
        const val PREF_KEY_WRAPPED_PASSPHRASE = "wrapped_db_passphrase"
    }
}
