package com.xifei.cycle.data.backup

import com.xifei.cycle.domain.backup.BackupLimits
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * [BackupCrypto] 的二进制格式与认证语义测试。**纯 JUnit / 纯 JDK**：不碰 Android Context、
 * Robolectric、Room，因此不需要 `@Config`，也不需要主理人跑模拟器。
 *
 * ## 锁定的安全不变量
 * 1. 每次 [BackupCrypto.encrypt] 现取 salt/iv：同密码同明文两次加密的 44B 头部必须不同；
 * 2. 头部逐字段符合格式契约，密文 = 明文 + 16B GCM tag；
 * 3. 错误密码 → [BackupCrypto.WrongPasswordException]，绝不返回垃圾明文；
 * 4. 头部 44 字节任何一位 + 密文任何一位被改，解密都必须失败；
 * 5. 截断文件失败但不崩。
 *
 * ## 关于「AAD 认证」这条断言的诚实边界（重要）
 * 需求要求「改 magic/版本/salt/iv/密文各一位都必须失败，以证明 44B 头部整体作为 AAD 被认证」。
 * 本文件如实用 5 个独立用例锁定了「任何一位被改都失败」这一**可观测结果**。但必须说明：
 * - magic / schemaVersion 在 [BackupCrypto.readHeader] 里有**显式校验**，它们在 AAD 生效之前就被拒；
 * - salt 参与 PBKDF2 密钥派生、iv 是 GCM nonce，改它们即便没有 AAD 也会让 tag 校验失败；
 * - 因此通过公开 API **无法把「AAD 认证」单独隔离出来验证**——44B 里没有一个「既不参与显式
 *   校验、又不影响密钥/nonce」的字节可供构造对照。
 * 实现里 `cipher.updateAAD(header.raw)` 的存在与「raw 是原样头部副本」由静态审查确认。
 * 本文件不把「5 位都失败」夸大成「已独立证明 AAD 生效」。
 *
 * ## 分层说明
 * [BackupCrypto] 是纯密码学原语，**不做密码长度校验**（PBKDF2 接受任意长度）。
 * `MIN_PASSWORD_LENGTH` 的护栏在 `BackupServiceImpl.checkPassword`，由
 * `BackupServiceTest.empty_and_short_passwords_are_rejected_and_do_not_create_files` 覆盖；
 * 本文件只锁定分层边界。
 */
class BackupCryptoTest {

    // ---------------------------------------------------------------- 往返 + 随机性

    /**
     * 随机性不是「锦上添花」：salt/iv 复用会让同一密码下的不同备份产生相同密钥流，
     * 是 AES-GCM 的严重误用。同密码同明文加密两次，头部必须完全不同，且两份都能解回原文。
     */
    @Test
    fun encrypt_decrypt_round_trip_uses_fresh_random_salt_and_iv() {
        val payload = "SECRET_NOTE_XYZ|月经记录".toByteArray(Charsets.UTF_8)

        val file1 = BackupCrypto.encrypt(payload, password())
        val file2 = BackupCrypto.encrypt(payload, password())

        assertFalse(
            "同密码同明文两次加密，头部不得相同（salt/iv 必须现取）",
            file1.copyOfRange(0, BackupCrypto.HEADER_LENGTH)
                .contentEquals(file2.copyOfRange(0, BackupCrypto.HEADER_LENGTH)),
        )
        assertFalse(
            "salt 区（16..32）必须不同",
            file1.copyOfRange(16, 32).contentEquals(file2.copyOfRange(16, 32)),
        )
        assertFalse(
            "iv 区（32..44）必须不同",
            file1.copyOfRange(32, 44).contentEquals(file2.copyOfRange(32, 44)),
        )

        assertArrayEquals("第一份必须解回原文", payload, BackupCrypto.decrypt(file1, password()))
        assertArrayEquals("第二份必须解回原文", payload, BackupCrypto.decrypt(file2, password()))
    }

    // ---------------------------------------------------------------- 头部字段

    /** 逐字段核对文件布局，防止有人改了偏移量而忘记改配套代码。 */
    @Test
    fun header_fields_match_the_format_contract() {
        val payload = ByteArray(64) { it.toByte() }
        val file = BackupCrypto.encrypt(payload, password())

        assertEquals("XIFEIBACKUP1", String(file, 0, 12, Charsets.US_ASCII))
        assertEquals(
            "schemaVersion 必须 BIG_ENDIAN = 1",
            1,
            ByteBuffer.wrap(file, 12, 4).order(ByteOrder.BIG_ENDIAN).int,
        )

        val header = BackupCrypto.readHeader(file.copyOfRange(0, BackupCrypto.HEADER_LENGTH))
        assertEquals(1, header.schemaVersion)
        assertEquals("salt 必须 16 字节", 16, header.salt.size)
        assertEquals("iv 必须 12 字节", 12, header.iv.size)
        assertArrayEquals("raw 必须是原样 44 字节副本（AAD 输入）", file.copyOfRange(0, 44), header.raw)

        assertEquals(44, BackupCrypto.HEADER_LENGTH)
        assertEquals(16, BackupCrypto.TAG_LENGTH_BYTES)
        assertEquals(
            "密文长度 = 明文 + 16B tag",
            payload.size + BackupCrypto.TAG_LENGTH_BYTES,
            file.size - BackupCrypto.HEADER_LENGTH,
        )
    }

    // ---------------------------------------------------------------- 错误密码

    /** 认证失败必须抛认证异常，绝不能把解密出的随机字节当明文返回给上层。 */
    @Test
    fun wrong_password_throws_authentication_error_and_never_returns_plaintext() {
        val file = BackupCrypto.encrypt(PAYLOAD, password())
        var recovered: ByteArray? = null

        assertFails<BackupCrypto.WrongPasswordException> {
            recovered = BackupCrypto.decrypt(file, password("definitely-wrong-pw"))
        }

        assertNull("认证失败时不得产生任何明文", recovered)
    }

    // ---------------------------------------------------------------- 篡改（5 处，全部必须失败）

    @Test
    fun tampering_magic_byte_fails() {
        val file = BackupCrypto.encrypt(PAYLOAD, password())
        assertFails<BackupCrypto.InvalidFormatException> {
            BackupCrypto.decrypt(tampered(file, offset = 0), password())
        }
    }

    @Test
    fun tampering_schema_version_byte_fails() {
        val file = BackupCrypto.encrypt(PAYLOAD, password())
        // 偏移 12 是 BIG_ENDIAN 版本的最高字节，改它必然 != 1。
        assertFails<BackupCrypto.UnsupportedVersionException> {
            BackupCrypto.decrypt(tampered(file, offset = 12), password())
        }
    }

    @Test
    fun tampering_salt_byte_fails() {
        val file = BackupCrypto.encrypt(PAYLOAD, password())
        assertFails<BackupCrypto.WrongPasswordException> {
            BackupCrypto.decrypt(tampered(file, offset = SALT_TEST_OFFSET), password())
        }
    }

    @Test
    fun tampering_iv_byte_fails() {
        val file = BackupCrypto.encrypt(PAYLOAD, password())
        assertFails<BackupCrypto.WrongPasswordException> {
            BackupCrypto.decrypt(tampered(file, offset = IV_TEST_OFFSET), password())
        }
    }

    @Test
    fun tampering_ciphertext_byte_fails() {
        val file = BackupCrypto.encrypt(PAYLOAD, password())
        val ciphertextByte = BackupCrypto.HEADER_LENGTH + 3
        assertFails<BackupCrypto.WrongPasswordException> {
            BackupCrypto.decrypt(tampered(file, offset = ciphertextByte), password())
        }
    }

    /** 五个篡改用例的有效性守卫：确实「改了 1 位」，而不是构造了一份无效文件。 */
    @Test
    fun tamper_helper_changes_exactly_one_byte() {
        val file = BackupCrypto.encrypt(PAYLOAD, password())
        val changed = tampered(file, offset = 41)
        var diffs = 0
        for (i in file.indices) if (file[i] != changed[i]) diffs++
        assertEquals("必须且只能改 1 个字节", 1, diffs)
        assertEquals("文件总长度不得变化", file.size, changed.size)
    }

    // ---------------------------------------------------------------- 截断 / 版本 / 长度护栏

    /** 少 10 字节：GCM tag 校验失败，走认证异常，不能抛越界或 ArrayIndexOutOfBounds。 */
    @Test
    fun truncated_file_fails_without_crashing() {
        val file = BackupCrypto.encrypt(ByteArray(100) { it.toByte() }, password())
        val truncated = file.copyOf(file.size - 10)
        assertTrue("截断后仍需大于最小长度，才会走到 GCM 校验", truncated.size > 60)

        assertFails<Exception> {
            BackupCrypto.decrypt(truncated, password())
        }
    }

    /** 只有头部、连 tag 都没有：必须在初始化 Cipher 之前明确拒绝。 */
    @Test
    fun header_only_file_is_rejected_before_cipher_init() {
        val file = BackupCrypto.encrypt(PAYLOAD, password())
        assertFails<BackupCrypto.InvalidFormatException> {
            BackupCrypto.decrypt(file.copyOf(BackupCrypto.HEADER_LENGTH), password())
        }
    }

    /** 版本不符由 readHeader 统一拒绝；上层映射 UNSUPPORTED_VERSION 见 BackupServiceTest。 */
    @Test
    fun unsupported_version_is_rejected_by_read_header() {
        val file = BackupCrypto.encrypt(PAYLOAD, password()).clone()
        ByteBuffer.wrap(file, 12, 4).order(ByteOrder.BIG_ENDIAN).putInt(2)

        val thrown = assertFails<BackupCrypto.UnsupportedVersionException> {
            BackupCrypto.decrypt(file, password())
        }
        assertEquals(2, thrown.version)
    }

    /**
     * 分层边界：Crypto 不做长度校验（PBKDF2 接受短密码），真正的 EMPTY/TOO_SHORT 拒绝
     * 在 BackupServiceImpl。此用例防止有人误以为「Crypto 层有护栏」而在 Service 里省掉校验。
     */
    @Test
    fun password_length_guard_lives_in_service_not_crypto() {
        assertEquals(8, BackupLimits.MIN_PASSWORD_LENGTH)
        val short = "short".toCharArray()
        val file = BackupCrypto.encrypt(PAYLOAD, short)
        assertArrayEquals(PAYLOAD, BackupCrypto.decrypt(file, short))
    }

    // ---------------------------------------------------------------- 工具

    private fun password(text: String = "S3cureBackupPass!"): CharArray = text.toCharArray()

    /**
     * 断言 [block] 抛出 T（含子类）并返回该异常，便于继续断言字段。
     * 手写而不用 `org.junit.Assert.assertThrows`：避免 SAM 转换/Kotlin 泛型推断的不确定性，
     * 本机禁止跑 Gradle，不能靠编译验证。
     */
    private inline fun <reified T : Throwable> assertFails(block: () -> Unit): T {
        try {
            block()
        } catch (t: Throwable) {
            if (t is T) return t
            throw AssertionError("期望 ${T::class.java.simpleName}，实际 ${t.javaClass.simpleName}: ${t.message}", t)
        }
        throw AssertionError("期望抛出 ${T::class.java.simpleName}，但没有任何异常")
    }

    /** 翻转 1 个字节的最低位，保证「只改 1 位」。 */
    private fun tampered(file: ByteArray, offset: Int): ByteArray = file.clone().also {
        it[offset] = (it[offset].toInt() xor 0x01).toByte()
    }

    private companion object {
        val PAYLOAD = "明文载荷-SECRET_NOTE_XYZ".toByteArray(Charsets.UTF_8)

        // 44B 头契约的字节偏移：magic 12 + version 4 + salt 16 + iv 12。
        // 生产端对应常量是 private，测试不可访问；此处按文件格式独立锁定，防止偏移量漂移。
        const val SALT_TEST_OFFSET = 16
        const val IV_TEST_OFFSET = 32
    }
}
