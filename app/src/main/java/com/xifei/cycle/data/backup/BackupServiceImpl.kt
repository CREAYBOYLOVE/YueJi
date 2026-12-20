package com.xifei.cycle.data.backup

import androidx.room.withTransaction
import com.xifei.cycle.data.local.CycleDatabase
import com.xifei.cycle.data.local.CycleRecordDao
import com.xifei.cycle.data.local.DailyLogDao
import com.xifei.cycle.data.local.ReminderConfigDao
import com.xifei.cycle.domain.NowProvider
import com.xifei.cycle.domain.backup.BackupError
import com.xifei.cycle.domain.backup.BackupInspection
import com.xifei.cycle.domain.backup.BackupLimits
import com.xifei.cycle.domain.backup.BackupMeta
import com.xifei.cycle.domain.backup.BackupResult
import com.xifei.cycle.domain.backup.BackupService
import com.xifei.cycle.domain.backup.ImportResult
import com.xifei.cycle.domain.backup.ImportStats
import com.xifei.cycle.domain.backup.ImportStrategy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.GeneralSecurityException

/**
 * [BackupService] 的本地实现。所有文件 IO 与 Room 访问都在 `Dispatchers.IO`。
 *
 * ## 导入的安全边界（最重要的不变量）
 * 顺序固定为：存在性/大小 → 读头部 → 版本 → KDF → GCM 解密 → JSON 解析 → 逐行校验 → **事务**。
 *
 * 解密、解析、校验**全部在事务外**完成。只有它们全部通过才进入 `database.withTransaction`；
 * 事务内只做「读现有键 + 写三张表」。因此：
 * - 密码错、文件损坏、字段非法等任何失败都发生在写操作之前，原库一行不动；
 * - 只有事务内抛异常（含取消）才会回滚，绝不会留下部分写入。
 *
 * ## 去重键（跨设备稳定，绝不用自增 id）
 * - 经期：`(start_epoch_day, end_epoch_day)`
 * - 每日：`date`
 * - 提醒：`type`
 *
 * MERGE 重复导入同一份文件两次，第二次三条统计全部为 0。
 *
 * ## REPLACE 的确认责任
 * 在**界面**。这里是纯服务层，拿到 REPLACE 就直接清空三张表，不会自行降级为 MERGE。
 */
class BackupServiceImpl(
    private val database: CycleDatabase,
    private val cycleRecordDao: CycleRecordDao,
    private val dailyLogDao: DailyLogDao,
    private val reminderConfigDao: ReminderConfigDao,
    private val nowProvider: NowProvider,
    /** 与仓库层一致：毫秒墙钟不走 NowProvider（它只有「今天」的日期精度）。可注入便于测试。 */
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
    /** 导入成功后重建提醒计划；由 AppContainer 提供，避免本类认识容器。 */
    private val onImported: () -> Unit = {},
) : BackupService {

    /** 服务内部的早退信号；绝不让业务异常穿透到调用方。 */
    private class BackupFailure(val error: BackupError) : Exception()
    private fun fail(error: BackupError): Nothing = throw BackupFailure(error)

    override suspend fun export(password: CharArray, outFile: File): BackupResult =
        withContext(Dispatchers.IO) {
            try {
                currentCoroutineContext().ensureActive()
                checkPassword(password)

                val exportedAt = nowMillis()
                // 只读事务保证三张表是同一时刻的快照，备份内部不会出现跨表不一致。
                val payload = database.withTransaction {
                    currentCoroutineContext().ensureActive()
                    BackupPayload(
                        schemaVersion = BackupCrypto.SCHEMA_VERSION,
                        exportedAtEpochMillis = exportedAt,
                        cycleRecords = cycleRecordDao.getAll(),
                        dailyLogs = dailyLogDao.getAll(),
                        reminderConfigs = reminderConfigDao.getAll(),
                    )
                }

                currentCoroutineContext().ensureActive()
                val json = BackupJsonCodec.encode(payload)
                val encrypted = BackupCrypto.encrypt(json, password)
                currentCoroutineContext().ensureActive()
                writeAtomically(outFile, encrypted)
                BackupResult.Success(outFile)
            } catch (e: CancellationException) {
                BackupResult.Failure(BackupError.CANCELLED)
            } catch (e: BackupFailure) {
                BackupResult.Failure(e.error)
            } catch (e: IOException) {
                BackupResult.Failure(BackupError.IO_ERROR)
            } catch (e: Exception) {
                BackupResult.Failure(BackupError.IO_ERROR)
            }
        }

    override suspend fun inspect(file: File, password: CharArray?): BackupInspection =
        withContext(Dispatchers.IO) {
            try {
                currentCoroutineContext().ensureActive()
                if (password == null) {
                    // 无密码：只读 44 字节头，不派生密钥、不读载荷。元数据保持不可见。
                    checkHeader(file)
                    BackupInspection(meta = null, error = null)
                } else {
                    checkPassword(password)
                    // Int.MAX_VALUE：元数据应反映备份内的真实行数，不因本机「今天」而跳过未来行。
                    // 全程只读，绝不触碰数据库。
                    val payload = loadDecoded(file, password, Int.MAX_VALUE).payload
                    BackupInspection(
                        meta = BackupMeta(
                            schemaVersion = payload.schemaVersion,
                            exportedAtEpochMillis = payload.exportedAtEpochMillis,
                            cycleCount = payload.cycleRecords.size,
                            dailyLogCount = payload.dailyLogs.size,
                            reminderConfigCount = payload.reminderConfigs.size,
                        ),
                        error = null,
                    )
                }
            } catch (e: CancellationException) {
                BackupInspection(meta = null, error = BackupError.CANCELLED)
            } catch (e: BackupFailure) {
                BackupInspection(meta = null, error = e.error)
            } catch (e: IOException) {
                BackupInspection(meta = null, error = BackupError.IO_ERROR)
            } catch (e: Exception) {
                BackupInspection(meta = null, error = BackupError.INVALID_FORMAT)
            }
        }

    override suspend fun import(
        file: File,
        password: CharArray,
        strategy: ImportStrategy,
    ): ImportResult = withContext(Dispatchers.IO) {
        try {
            currentCoroutineContext().ensureActive()
            checkPassword(password)

            val decoded = loadDecoded(file, password, nowProvider.today().toEpochDays())
            val payload = decoded.payload

            // ===== 到此为止没有任何写操作；原库仍然完好 =====
            currentCoroutineContext().ensureActive()
            val stats = database.withTransaction {
                currentCoroutineContext().ensureActive()
                if (strategy == ImportStrategy.REPLACE) {
                    importReplacing(payload, decoded.skippedInvalid)
                } else {
                    importMerging(payload, decoded.skippedInvalid)
                }
            }
            // 事务已提交。经期数据变化会影响预测与提醒计划；失败不影响导入结果。
            runCatching { onImported() }
            ImportResult.Success(stats)
        } catch (e: CancellationException) {
            ImportResult.Cancelled
        } catch (e: BackupFailure) {
            ImportResult.Failure(e.error)
        } catch (e: IOException) {
            ImportResult.Failure(BackupError.IO_ERROR)
        } catch (e: Exception) {
            // 包括 Room/SQLite 异常：事务已自动回滚，不会留下半写入。
            ImportResult.Failure(BackupError.IO_ERROR)
        }
    }

    /**
     * 只读头部检查：存在性 → 大小 → magic → 版本。只读 44 字节，不读密文。
     * 供「无密码 inspect」与「带密码 inspect / import」共用，保证三处判断完全一致。
     */
    private fun checkHeader(file: File) {
        if (!file.exists() || !file.isFile) fail(BackupError.IO_ERROR)
        val length = file.length()
        if (length > BackupLimits.MAX_FILE_SIZE) fail(BackupError.FILE_TOO_LARGE)
        if (length < minFileLength()) fail(BackupError.INVALID_FORMAT)

        val headerBytes = readPrefix(file, BackupCrypto.HEADER_LENGTH)
        try {
            BackupCrypto.readHeader(headerBytes)
        } catch (e: BackupCrypto.InvalidFormatException) {
            fail(BackupError.INVALID_FORMAT)
        } catch (e: BackupCrypto.UnsupportedVersionException) {
            fail(BackupError.UNSUPPORTED_VERSION)
        }
    }

    /**
     * 完整的只读解码路径：头部 → 整文件读取 → KDF → GCM 解密 → JSON 解析 → 行级校验。
     * **不写库、不开事务**，因此 import 与带密码 inspect 可以安全共用。
     *
     * @param todayEpochDay 导入传真实「今天」以拒绝未来日期；元数据展示传 Int.MAX_VALUE，
     *                      让计数反映备份内的真实行数。
     */
    private suspend fun loadDecoded(
        file: File,
        password: CharArray,
        todayEpochDay: Int,
    ): DecodedBackup {
        checkHeader(file)
        currentCoroutineContext().ensureActive()
        val encrypted = file.readBytes()
        currentCoroutineContext().ensureActive()

        val json = try {
            BackupCrypto.decrypt(encrypted, password)
        } catch (e: BackupCrypto.WrongPasswordException) {
            fail(BackupError.WRONG_PASSWORD)
        } catch (e: BackupCrypto.InvalidFormatException) {
            fail(BackupError.CORRUPTED_FILE)
        } catch (e: BackupCrypto.UnsupportedVersionException) {
            fail(BackupError.UNSUPPORTED_VERSION)
        } catch (e: GeneralSecurityException) {
            fail(BackupError.CORRUPTED_FILE)
        } catch (e: Exception) {
            fail(BackupError.CORRUPTED_FILE)
        }

        return try {
            BackupJsonCodec.decode(json, todayEpochDay)
        } catch (e: CorruptedJsonException) {
            fail(BackupError.CORRUPTED_FILE)
        } catch (e: InvalidBackupFormatException) {
            fail(BackupError.INVALID_FORMAT)
        }
    }

    /**
     * REPLACE：同一事务内先清空三张表，再整批写入。取消或任何异常 → 整段回滚。
     * 调用点必须持有 [androidx.room.withTransaction] 的事务上下文。
     */
    private suspend fun importReplacing(payload: BackupPayload, skippedInvalid: Int): ImportStats {
        cycleRecordDao.deleteAll()
        dailyLogDao.deleteAll()
        reminderConfigDao.deleteAll()
        currentCoroutineContext().ensureActive()

        payload.cycleRecords.forEach { row ->
            currentCoroutineContext().ensureActive()
            cycleRecordDao.insert(row.copy(id = 0L))
        }
        payload.dailyLogs.forEach { row ->
            currentCoroutineContext().ensureActive()
            dailyLogDao.upsert(row)
        }
        payload.reminderConfigs.forEach { row ->
            currentCoroutineContext().ensureActive()
            reminderConfigDao.upsert(row)
        }
        currentCoroutineContext().ensureActive()
        return ImportStats(
            cycleInserted = payload.cycleRecords.size,
            dailyInserted = payload.dailyLogs.size,
            reminderInserted = payload.reminderConfigs.size,
            skippedDuplicates = skippedInvalid,
            replaced = true,
        )
    }

    /**
     * MERGE：事务内先读现有稳定键，只插入缺失项。自增 id 不参与去重，
     * 因此同一份备份在不同设备上导入得到的是同一组业务键。
     *
     * [skippedDuplicates] 的口径：重复项 + 字段校验未通过被跳过的行。
     * 契约字段名保持 `skippedDuplicates` 不变，界面可统一显示「跳过 N 条」。
     */
    private suspend fun importMerging(payload: BackupPayload, skippedInvalid: Int): ImportStats {
        val existingCycles = cycleRecordDao.getAll()
            .mapTo(HashSet()) { it.startEpochDay to it.endEpochDay }
        val existingLogs = dailyLogDao.getAll()
            .mapTo(HashSet()) { it.logDateEpochDay }
        val existingReminders = reminderConfigDao.getAll()
            .mapTo(HashSet()) { it.type }

        var cycleInserted = 0
        var dailyInserted = 0
        var reminderInserted = 0
        var skipped = skippedInvalid

        payload.cycleRecords.forEach { row ->
            currentCoroutineContext().ensureActive()
            val key = row.startEpochDay to row.endEpochDay
            if (existingCycles.add(key)) {
                cycleRecordDao.insert(row.copy(id = 0L))
                cycleInserted++
            } else {
                skipped++
            }
        }
        payload.dailyLogs.forEach { row ->
            currentCoroutineContext().ensureActive()
            if (existingLogs.add(row.logDateEpochDay)) {
                dailyLogDao.upsert(row)
                dailyInserted++
            } else {
                skipped++
            }
        }
        payload.reminderConfigs.forEach { row ->
            currentCoroutineContext().ensureActive()
            if (existingReminders.add(row.type)) {
                reminderConfigDao.upsert(row)
                reminderInserted++
            } else {
                skipped++
            }
        }
        currentCoroutineContext().ensureActive()
        return ImportStats(cycleInserted, dailyInserted, reminderInserted, skipped, replaced = false)
    }

    private fun checkPassword(password: CharArray) {
        if (password.isEmpty()) fail(BackupError.EMPTY_PASSWORD)
        if (password.size < BackupLimits.MIN_PASSWORD_LENGTH) fail(BackupError.PASSWORD_TOO_SHORT)
    }

    /** 至少要有头部 + GCM tag，否则连一次合法解密都不可能。 */
    private fun minFileLength(): Long =
        (BackupCrypto.HEADER_LENGTH + BackupCrypto.TAG_LENGTH_BYTES).toLong()

    /** 只读前缀，不整文件载入；读不足立即 IO_ERROR。 */
    @Throws(IOException::class)
    private fun readPrefix(file: File, length: Int): ByteArray = FileInputStream(file).use { input ->
        val buffer = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(buffer, offset, length - offset)
            if (read < 0) break
            offset += read
        }
        if (offset != length) throw IOException("unexpected end of file")
        buffer
    }

    /** 同目录临时文件 + 原子改名：中途失败不会留下半截的目标文件。 */
    @Throws(IOException::class)
    private fun writeAtomically(target: File, bytes: ByteArray) {
        val parent = target.parentFile ?: throw IOException("no parent directory")
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("cannot create parent directory")
        val temp = File(parent, ".${target.name}.tmp")
        try {
            FileOutputStream(temp).use { output ->
                output.write(bytes)
                output.flush()
            }
            if (target.exists() && !target.delete()) throw IOException("cannot replace target")
            if (!temp.renameTo(target)) throw IOException("cannot rename temp file")
        } finally {
            if (temp.exists()) runCatching { temp.delete() }
        }
    }
}
