package com.xifei.cycle.domain.backup

import java.io.File

/**
 * 阶段 4「本地加密备份 / 导入 / 脱敏分享」的**界面契约**。
 *
 * 本文件只放签名与值类型，不含任何 Android / Room / 文件系统实现，界面侧可以直接依赖。
 * 包名是 `com.xifei.cycle.domain.backup`，导入示例：
 * ```
 * import com.xifei.cycle.domain.backup.*
 * ```
 *
 * ## 为什么结果用 sealed interface 而不是抛异常
 * 密码错、文件损坏、用户取消都是**预期内的分支**，界面要为每一种显示不同文案。
 * 把它们做成返回值，编译器会强制调用点穷尽处理，也不会出现「异常穿过协程变成崩溃」。
 */
enum class ImportStrategy {
    /** 合并：按稳定业务键去重，只插入缺失项，现有数据一行不动。 */
    MERGE,

    /**
     * 替换：先清空三张表再写入备份内容。
     * **必须由界面在调用前做二次确认**，服务层不会替用户决定（见 `BackupService.import` KDoc）。
     */
    REPLACE,
}

/** 所有可展示给用户的失败原因。文案由界面负责映射，服务层不含 UI 字符串。 */
enum class BackupError {
    EMPTY_PASSWORD,
    PASSWORD_TOO_SHORT,
    FILE_TOO_LARGE,
    INVALID_FORMAT,
    UNSUPPORTED_VERSION,
    /** 也可能是文件被篡改；界面文案写「密码错误或文件已损坏」。 */
    WRONG_PASSWORD,
    CORRUPTED_FILE,
    IO_ERROR,
    CANCELLED,
}

/**
 * 备份元信息。
 *
 * [schemaVersion] / [exportedAtEpochMillis] / 三个计数全部位于**密文载荷**里，
 * 明文头部只有格式标识与加密材料。元数据只有在用户提供密码、成功解密后才在内存中显现，
 * 不会泄露到文件头或日志。`BackupService.inspect(file)` 不传密码时 [BackupInspection.meta]
 * 为 null；传密码时可拿到完整元信息。
 */
data class BackupMeta(
    val schemaVersion: Int,
    val exportedAtEpochMillis: Long,
    val cycleCount: Int,
    val dailyLogCount: Int,
    val reminderConfigCount: Int,
)

/**
 * 只读检查结果（永不写库）。
 *
 * - `meta != null, error == null`：传了密码且解密/解析成功，五项元数据可用。
 * - `meta == null, error == null`：未传密码时的头部检查通过（版本支持、大小合规）。
 * - `meta == null, error != null`：不能用，界面按 [error] 提示。
 */
data class BackupInspection(val meta: BackupMeta?, val error: BackupError?)

/** 导入统计。[skippedDuplicates] 的精确口径见 `BackupService.import` 的 KDoc。 */
data class ImportStats(
    val cycleInserted: Int,
    val dailyInserted: Int,
    val reminderInserted: Int,
    val skippedDuplicates: Int,
    val replaced: Boolean,
)

/**
 * 分享摘要的脱敏开关。默认全部 `false`：只输出区间、有记录天数与流量分布。
 * 打开任一开关才会把对应字段并入文本；任何情况下都不会出现密码、路径或加密材料。
 */
data class ShareOptions(
    val includeNotes: Boolean = false,
    val includePain: Boolean = false,
    val includeMood: Boolean = false,
    val includeSleep: Boolean = false,
)

sealed interface BackupResult {
    data class Success(val file: File) : BackupResult
    data class Failure(val error: BackupError) : BackupResult
}

sealed interface ImportResult {
    data class Success(val stats: ImportStats) : ImportResult
    data object Cancelled : ImportResult
    data class Failure(val error: BackupError) : ImportResult
}

/** 全部方法都在 IO 线程执行并返回结果；不抛业务异常，取消以 [ImportResult.Cancelled] 表达。 */
interface BackupService {

    /**
     * 导出到 [outFile]。调用方负责把文件放在 `context.cacheDir/backups/` 下；
     * 本服务只保证父目录存在并原子替换目标文件。
     *
     * @param password 用户输入的密码副本。实现内部会复制到 `PBEKeySpec` 并清零副本，
     *                 **不会**改写调用方传入的数组（界面可能还绑在输入框上）。
     */
    suspend fun export(password: CharArray, outFile: File): BackupResult

    /**
     * 只读检查（**不写库**）。
     *
     * - [password] 为 null：只看明文头（存在性 → 大小 → magic → 版本），不派生密钥、不读载荷。
     *   合法文件返回 `meta = null, error = null`。
     * - [password] 非 null：额外做 KDF + GCM 解密 + JSON 解析，把导出的五项元数据填入
     *   [BackupInspection.meta]；错误密码 → [BackupError.WRONG_PASSWORD]，
     *   篡改/损坏 → [BackupError.CORRUPTED_FILE]，版本不符 → [BackupError.UNSUPPORTED_VERSION]。
     *
     * 元数据始终加密存储，只有用户提供密码后才在内存中显现，绝不写入明文文件头或日志。
     * 界面流程建议：无密码检查头部 → 输入密码 → 带密码检查展示元数据 → 选择合并/替换 → 导入。
     */
    suspend fun inspect(file: File, password: CharArray? = null): BackupInspection

    /**
     * 导入。[REPLACE][ImportStrategy.REPLACE] 的二次确认责任在界面，本方法不做任何策略降级。
     */
    suspend fun import(file: File, password: CharArray, strategy: ImportStrategy): ImportResult
}

/** 与安全相关的硬限制，界面可读取以生成提示文案。 */
object BackupLimits {
    /** 超过即拒绝，且在读取整文件之前判定，避免一次性把大文件读进内存。 */
    const val MAX_FILE_SIZE: Int = 20 * 1024 * 1024

    /** 短于此长度直接返回 [BackupError.PASSWORD_TOO_SHORT]，不做 KDF。 */
    const val MIN_PASSWORD_LENGTH: Int = 8
}
