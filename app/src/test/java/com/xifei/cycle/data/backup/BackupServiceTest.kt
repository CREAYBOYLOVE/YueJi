package com.xifei.cycle.data.backup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.xifei.cycle.data.local.CycleDatabase
import com.xifei.cycle.data.local.CycleRecordDao
import com.xifei.cycle.data.local.CycleRecordEntity
import com.xifei.cycle.data.local.DailyLogDao
import com.xifei.cycle.data.local.DailyLogEntity
import com.xifei.cycle.data.local.ReminderConfigDao
import com.xifei.cycle.data.local.ReminderConfigEntity
import com.xifei.cycle.domain.NowProvider
import com.xifei.cycle.domain.backup.BackupError
import com.xifei.cycle.domain.backup.BackupInspection
import com.xifei.cycle.domain.backup.BackupLimits
import com.xifei.cycle.domain.backup.BackupMeta
import com.xifei.cycle.domain.backup.BackupResult
import com.xifei.cycle.domain.backup.ImportResult
import com.xifei.cycle.domain.backup.ImportStats
import com.xifei.cycle.domain.backup.ImportStrategy
import com.xifei.cycle.domain.model.FlowLevel
import com.xifei.cycle.domain.model.MoodLevel
import com.xifei.cycle.domain.model.PainLevel
import com.xifei.cycle.domain.model.ReminderType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * [BackupServiceImpl] 的往返 / 只读检查 / 失败不写库 / 去重策略 / 取消回滚 / 原子写测试。
 *
 * ## 为什么用 Room 内存库、绕过 SQLCipher（与 DailyLogDaoTest 同一理由）
 * 生产库由 `net.zetetic:sqlcipher-android` 打开，依赖 native `libsqlcipher.so` 与
 * `System.loadLibrary`。JVM 单测（Robolectric）跑在桌面 JVM 上，没有 Android ABI，
 * `SupportOpenHelperFactory` 一构造就抛 `UnsatisfiedLinkError`。因此这里用
 * `Room.inMemoryDatabaseBuilder(...).allowMainThreadQueries().build()` 只验证
 * **备份服务的编排逻辑、事务边界与三张表的数据一致性**，与存储加密解耦。
 * Keystore 取口令 → 打开 SQLCipher → 键校验这条真实链路 JVM 测不了，本文件**不假装**覆盖。
 *
 * ## 本文件最重要的断言
 * 每一种失败（错密码 / 篡改 / 版本不符 / 超大 / 空文件 / 中途取消）之后，都把三张表
 * **逐行快照**与失败前比对，相等才通过。这是「备份失败绝不破坏现有数据库」的硬证据，
 * 而不是只看返回值枚举。
 *
 * ## 文件产物
 * 全部写在 `context.cacheDir/backup-service-test/`，@After 递归删除；不碰 assets/res。
 * 时间全部注入固定值，不读系统时钟。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupServiceTest {

    private lateinit var context: Context
    private lateinit var database: CycleDatabase
    private lateinit var cycleRecordDao: CycleRecordDao
    private lateinit var dailyLogDao: DailyLogDao
    private lateinit var reminderConfigDao: ReminderConfigDao
    private lateinit var testDir: File
    private lateinit var onImportedCalls: AtomicInteger
    private lateinit var service: BackupServiceImpl

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, CycleDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        cycleRecordDao = database.dao()
        dailyLogDao = database.dailyLogDao()
        reminderConfigDao = database.reminderConfigDao()
        testDir = File(context.cacheDir, "backup-service-test").apply {
            deleteRecursively()
            mkdirs()
        }
        onImportedCalls = AtomicInteger(0)
        service = newService()
    }

    @After
    fun tearDown() {
        database.close()
        testDir.deleteRecursively()
    }

    // ================================================================ 1. 往返

    /**
     * 完整往返：N 条经期 + M 条每日 + 1 条提醒 → 导出 → 清库 → REPLACE 导入 → 三张表逐项相等。
     *
     * 经期按 (start, end) 业务键比对而不是按 id：契约明确「去重键绝不用自增 id」，
     * 清库重灌后 id 会变，业务键不变才是正确口径。每日/提醒的主键本身就是业务键，整实体比对。
     */
    @Test
    fun export_then_clear_then_import_replace_restores_every_row() = runTest {
        seed()
        val before = snapshot()
        val out = newFile("roundtrip.xbf")

        val exported = service.export(password(), out)
        assertTrue("导出必须成功，实际 $exported", exported is BackupResult.Success)
        assertEquals(out, (exported as BackupResult.Success).file)
        assertTrue("导出文件必须存在且非空", out.exists() && out.length() > 0L)

        clearAll()
        assertEquals(0, cycleRecordDao.count())
        assertEquals(0, dailyLogDao.count())
        assertEquals(0, reminderConfigDao.count())

        val imported = service.import(out, password(), ImportStrategy.REPLACE)
        assertTrue("导入必须成功，实际 $imported", imported is ImportResult.Success)
        assertEquals(
            ImportStats(
                cycleInserted = cycleSamples.size,
                dailyInserted = logSamples.size,
                reminderInserted = reminderSamples.size,
                skippedDuplicates = 0,
                replaced = true,
            ),
            (imported as ImportResult.Success).stats,
        )
        assertEquals("三张表必须逐行恢复", before, snapshot())
        assertFalse("成功导出不得留下 .tmp 临时文件", File(testDir, ".roundtrip.xbf.tmp").exists())
    }

    // ================================================================ 2. 只读检查

    /** 无密码检查只认明文头，meta 必须为 null；带密码才显现元数据；全程不写库。 */
    @Test
    fun inspect_without_password_leaks_no_meta_and_never_writes() = runTest {
        seed()
        val before = snapshot()
        val out = exportOk("inspect.xbf")

        val anonymous = service.inspect(out)
        assertEquals("无密码时头部合法 → meta=null, error=null", BackupInspection(null, null), anonymous)
        assertEquals(before, snapshot())

        val revealed = service.inspect(out, password())
        assertTrue("带正确密码应拿到元数据，实际 $revealed", revealed.meta != null && revealed.error == null)
        assertEquals(
            BackupMeta(
                schemaVersion = 1,
                exportedAtEpochMillis = FIXED_NOW_MILLIS,
                cycleCount = cycleSamples.size,
                dailyLogCount = logSamples.size,
                reminderConfigCount = reminderSamples.size,
            ),
            revealed.meta,
        )
        assertEquals(before, snapshot())

        val wrong = service.inspect(out, password("definitely-wrong"))
        assertEquals(BackupError.WRONG_PASSWORD, wrong.error)
        assertNull(wrong.meta)
        assertEquals(before, snapshot())
        assertEquals("只读检查不得触发导入联动", 0, onImportedCalls.get())
    }

    // ================================================================ 3. 五种失败路径，原库一行不动

    @Test
    fun import_with_wrong_password_never_touches_existing_rows() = runTest {
        seed()
        val before = snapshot()
        val out = exportOk("wrongpw.xbf")

        assertEquals(BackupError.WRONG_PASSWORD, importError(out, password("wrong-password")))

        assertEquals(before, snapshot())
        assertEquals(0, onImportedCalls.get())
    }

    /** 改密文 1 位 → GCM tag 校验失败 → WRONG_PASSWORD（契约里与密码错合并文案）。 */
    @Test
    fun import_tampered_ciphertext_never_touches_existing_rows() = runTest {
        seed()
        val before = snapshot()
        val bytes = exportOk("tampered.xbf").readBytes()
        val offset = BackupCrypto.HEADER_LENGTH + 3
        bytes[offset] = (bytes[offset].toInt() xor 0x01).toByte()
        val bad = newFile("tampered-input.xbf").apply { writeBytes(bytes) }

        assertEquals(BackupError.WRONG_PASSWORD, importError(bad, password()))

        assertEquals(before, snapshot())
    }

    /** 手工改头部 4 字节版本号 → readHeader 拒绝 → UNSUPPORTED_VERSION。 */
    @Test
    fun import_unsupported_version_never_touches_existing_rows() = runTest {
        seed()
        val before = snapshot()
        val bytes = exportOk("version.xbf").readBytes()
        ByteBuffer.wrap(bytes, 12, 4).order(ByteOrder.BIG_ENDIAN).putInt(2)
        val bad = newFile("version-input.xbf").apply { writeBytes(bytes) }

        assertEquals(BackupError.UNSUPPORTED_VERSION, importError(bad, password()))

        assertEquals(before, snapshot())
    }

    /** 稀疏文件设长度到 >20MB，不真的写 20MB 数据；在读整文件之前就拒绝。 */
    @Test
    fun import_oversized_file_never_touches_existing_rows() = runTest {
        seed()
        val before = snapshot()
        val huge = newFile("huge.xbf")
        RandomAccessFile(huge, "rw").use { it.setLength(BackupLimits.MAX_FILE_SIZE.toLong() + 1) }
        assertEquals(BackupLimits.MAX_FILE_SIZE.toLong() + 1, huge.length())

        assertEquals(BackupError.FILE_TOO_LARGE, importError(huge, password()))

        assertEquals(before, snapshot())
    }

    @Test
    fun import_empty_file_never_touches_existing_rows() = runTest {
        seed()
        val before = snapshot()
        val empty = newFile("empty.xbf").apply { writeBytes(ByteArray(0)) }

        assertEquals(BackupError.INVALID_FORMAT, importError(empty, password()))

        assertEquals(before, snapshot())
    }

    // ================================================================ 4. MERGE 去重

    /** 同一份备份 MERGE 两次：第一次全插入，第二次统计全 0、skipped > 0、库里无重复行。 */
    @Test
    fun importing_same_backup_twice_with_merge_skips_all_duplicates() = runTest {
        seed()
        val out = exportOk("merge-twice.xbf")
        clearAll()

        val first = service.import(out, password(), ImportStrategy.MERGE)
        assertTrue(first is ImportResult.Success)
        assertEquals(
            ImportStats(cycleSamples.size, logSamples.size, reminderSamples.size, 0, false),
            (first as ImportResult.Success).stats,
        )
        val afterFirst = snapshot()

        val second = service.import(out, password(), ImportStrategy.MERGE)
        assertTrue(second is ImportResult.Success)
        val stats = (second as ImportResult.Success).stats
        assertEquals(0, stats.cycleInserted)
        assertEquals(0, stats.dailyInserted)
        assertEquals(0, stats.reminderInserted)
        assertTrue("skippedDuplicates 必须 > 0，实际 ${stats.skippedDuplicates}", stats.skippedDuplicates > 0)
        assertFalse(stats.replaced)
        assertEquals("第二次不得改动任何一行", afterFirst, snapshot())
        assertEquals("经期不得出现重复行", cycleSamples.size, cycleRecordDao.count())
        assertEquals("每日不得出现重复行", logSamples.size, dailyLogDao.count())
        assertEquals("提醒不得出现重复行", reminderSamples.size, reminderConfigDao.count())
    }

    /**
     * MERGE 必须保留本机独有数据：三张表各插一条备份里没有的行，合并后它们都还在，
     * 备份的条目也全部进来。
     *
     * 提醒表这里用 `LOCAL_ONLY_TYPE`（不是合法 [ReminderType]）模拟「较新版本写入的类型」：
     * 表主键是 TEXT，能容纳该值；当前只有 PERIOD_START 一种合法类型，无法用领域枚举造出
     * 「备份里没有的第二条提醒」，这是为了覆盖不变量而构造的前向兼容场景。
     */
    @Test
    fun merge_keeps_local_only_rows_and_adds_all_backup_rows() = runTest {
        seed()
        val expectedBackupRows = snapshot()
        val out = exportOk("merge-local.xbf")
        clearAll()

        val localCycle = CycleRecordEntity(
            startEpochDay = epochDay(2026, 8, 1),
            endEpochDay = epochDay(2026, 8, 3),
        )
        cycleRecordDao.insert(localCycle)
        val localLog = DailyLogEntity(logDateEpochDay = epochDay(2026, 11, 15), note = "本机独有")
        dailyLogDao.upsert(localLog)
        val localReminder = ReminderConfigEntity(
            type = "LOCAL_ONLY_TYPE",
            enabled = false,
            advanceDays = 0,
            hour = 8,
            minute = 0,
            updatedAtEpochMillis = 5L,
        )
        reminderConfigDao.upsert(localReminder)

        val imported = service.import(out, password(), ImportStrategy.MERGE)
        assertTrue(imported is ImportResult.Success)
        assertEquals(
            ImportStats(cycleSamples.size, logSamples.size, reminderSamples.size, 0, false),
            (imported as ImportResult.Success).stats,
        )

        assertTrue("本机独有经期必须保留", cycleRecordDao.getAll().any { it.startEpochDay == localCycle.startEpochDay })
        assertEquals("本机独有每日必须保留", localLog, dailyLogDao.getByDate(localLog.logDateEpochDay))
        assertEquals("本机独有提醒必须保留", localReminder, reminderConfigDao.get(localReminder.type))
        assertEquals(expectedBackupRows.cycles.size + 1, cycleRecordDao.count())
        assertEquals(expectedBackupRows.logs.size + 1, dailyLogDao.count())
        assertEquals(expectedBackupRows.reminders.size + 1, reminderConfigDao.count())
    }

    // ================================================================ 5. REPLACE 清库重灌

    /** REPLACE 必须先清空三张表再灌入备份：本机独有行消失，备份内容完整恢复。 */
    @Test
    fun replace_drops_local_only_rows_and_reloads_full_backup() = runTest {
        seed()
        val before = snapshot()
        val out = exportOk("replace.xbf")
        clearAll()

        val localCycle = CycleRecordEntity(
            startEpochDay = epochDay(2026, 8, 1),
            endEpochDay = epochDay(2026, 8, 3),
        )
        cycleRecordDao.insert(localCycle)
        val localLog = DailyLogEntity(logDateEpochDay = epochDay(2026, 11, 15), note = "本机独有")
        dailyLogDao.upsert(localLog)
        val localReminder = ReminderConfigEntity(
            type = "LOCAL_ONLY_TYPE",
            enabled = false,
            advanceDays = 0,
            hour = 8,
            minute = 0,
            updatedAtEpochMillis = 5L,
        )
        reminderConfigDao.upsert(localReminder)

        val imported = service.import(out, password(), ImportStrategy.REPLACE)
        assertTrue(imported is ImportResult.Success)
        val stats = (imported as ImportResult.Success).stats
        assertTrue("replaced 必须为 true（策略不能悄悄降级为 MERGE）", stats.replaced)
        assertEquals(cycleSamples.size, stats.cycleInserted)
        assertEquals(logSamples.size, stats.dailyInserted)
        assertEquals(reminderSamples.size, stats.reminderInserted)

        assertFalse("本机独有经期应被清除", cycleRecordDao.getAll().any { it.startEpochDay == localCycle.startEpochDay })
        assertNull("本机独有每日应被清除", dailyLogDao.getByDate(localLog.logDateEpochDay))
        assertNull("本机独有提醒应被清除", reminderConfigDao.get(localReminder.type))
        assertEquals("备份内容必须完整恢复", before, snapshot())
    }

    // ================================================================ 6. 取消回滚

    /**
     * 在事务内**确定性**取消（不靠 sleep/超时）：包装 DailyLogDao，在第 1 次 upsert 后 cancel 父 Job。
     * REPLACE 事务此时已经 deleteAll 三张表并写进了部分行；随后的 ensureActive() 抛取消异常，
     * Room 整段回滚。断言三张表与导入前逐行相同 —— 这是「无部分写入」的硬证据。
     *
     * 结果接受两种：服务捕获 CancellationException 返回 [ImportResult.Cancelled]，
     * 或 withContext 在退出时重抛 CancellationException 被本用例捕获；两者都算取消成功。
     */
    @Test
    fun cancellation_mid_transaction_rolls_back_all_three_tables() = runTest {
        seed()
        val before = snapshot()
        val out = exportOk("cancel.xbf")

        val job = Job()
        val cancelingDao = CancelAfterFirstDailyUpsert(dailyLogDao, job)
        val serviceUnderTest = newService(dailyLogDaoOverride = cancelingDao)

        var result: ImportResult? = null
        var thrown: Throwable? = null
        launch(Dispatchers.IO + job) {
            try {
                result = serviceUnderTest.import(out, password(), ImportStrategy.REPLACE)
            } catch (t: Throwable) {
                thrown = t
            }
        }.join()

        assertTrue("取消钩子必须真的触发，否则本用例是空转", cancelingDao.triggered.get())
        assertTrue(
            "应返回 Cancelled 或以 CancellationException 结束，实际 result=$result thrown=$thrown",
            result == ImportResult.Cancelled || thrown is CancellationException,
        )
        assertEquals("取消后必须整段回滚，三张表与导入前逐行相同", before, snapshot())
        assertEquals("取消不得触发导入联动", 0, onImportedCalls.get())
    }

    // ================================================================ 7. 联动回调

    /** 导入成功后 onImported 恰好一次；失败时不调用（预测/提醒重建不能被误触发）。 */
    @Test
    fun successful_import_invokes_on_imported_once_and_failures_do_not() = runTest {
        seed()
        val out = exportOk("callback.xbf")
        clearAll()
        val counter = AtomicInteger(0)
        val serviceUnderTest = newService(onImported = { counter.incrementAndGet() })

        assertTrue(serviceUnderTest.import(out, password(), ImportStrategy.REPLACE) is ImportResult.Success)
        assertEquals("成功只回调一次", 1, counter.get())

        val failed = serviceUnderTest.import(out, password("wrong-password"), ImportStrategy.REPLACE)
        assertEquals(BackupError.WRONG_PASSWORD, (failed as ImportResult.Failure).error)
        assertEquals("失败不得回调", 1, counter.get())
    }

    // ================================================================ 8. 原子写

    /** 目标路径是「非空目录」时无法被 renameTo 替换 → 失败且不残留 .tmp、不破坏目标。 */
    @Test
    fun failed_export_leaves_no_partial_target_or_temp_file() = runTest {
        seed()
        val target = File(testDir, "atomic.xbf")
        assertTrue(target.mkdirs())
        val blocker = File(target, "blocker").apply { writeText("cannot delete") }

        val result = service.export(password(), target)

        assertTrue("替换目标失败必须返回 Failure，实际 $result", result is BackupResult.Failure)
        assertEquals(BackupError.IO_ERROR, (result as BackupResult.Failure).error)
        assertFalse("失败后不得残留半截临时文件", File(testDir, ".atomic.xbf.tmp").exists())
        assertTrue("目标目录必须原样保留", target.isDirectory && blocker.readText() == "cannot delete")
    }

    // ================================================================ 9. 不泄露

    /** 导出文件的字节与文件名里都 grep 不到备注明文、密码或本机路径。 */
    @Test
    fun export_file_contains_no_plaintext_password_note_or_path() = runTest {
        seed()
        val out = exportOk("secret.xbf")

        val bytes = out.readBytes()
        val latin1 = String(bytes, Charsets.ISO_8859_1)
        assertFalse("SECRET_NOTE_XYZ 明文不得出现在导出文件", latin1.contains(SECRET_NOTE))
        assertFalse("密码不得出现在导出文件", latin1.contains(PASSWORD_TEXT))
        assertFalse("本机路径不得出现在导出文件", latin1.contains(testDir.absolutePath))
        assertFalse("文件名不得包含密码", out.name.contains(PASSWORD_TEXT))
        assertEquals("头部 magic 仍在，确认读的是合法备份", "XIFEIBACKUP1", String(bytes, 0, 12, Charsets.US_ASCII))
    }

    /** 空/短密码在 KDF 之前被拒绝，8 位边界通过；失败时不创建文件。 */
    @Test
    fun empty_and_short_passwords_are_rejected_and_do_not_create_files() = runTest {
        seed()
        val out = newFile("shortpw.xbf")
        val empty = charArrayOf()
        val seven = "1234567".toCharArray()

        assertEquals(BackupError.EMPTY_PASSWORD, (service.export(empty, out) as BackupResult.Failure).error)
        assertEquals(BackupError.PASSWORD_TOO_SHORT, (service.export(seven, out) as BackupResult.Failure).error)
        assertFalse("密码校验失败不应创建目标文件", out.exists())
        assertEquals(BackupError.EMPTY_PASSWORD, service.inspect(out, empty).error)
        assertEquals(BackupError.PASSWORD_TOO_SHORT, service.inspect(out, seven).error)
        assertEquals(BackupError.EMPTY_PASSWORD, importError(out, empty))
        assertEquals(BackupError.PASSWORD_TOO_SHORT, importError(out, seven))
        assertTrue("恰好 8 位应通过", service.export("12345678".toCharArray(), out) is BackupResult.Success)
    }

    // ================================================================ 工具

    /** 三张表快照。经期按业务键 (start, end) 而非自增 id（清库重灌后 id 会变，业务键不变）。 */
    private data class DbSnapshot(
        val cycles: List<Pair<Long, Long>>,
        val logs: List<DailyLogEntity>,
        val reminders: List<ReminderConfigEntity>,
    )

    private suspend fun snapshot(): DbSnapshot = DbSnapshot(
        cycles = cycleRecordDao.getAll().map { it.startEpochDay to it.endEpochDay },
        logs = dailyLogDao.getAll(),
        reminders = reminderConfigDao.getAll(),
    )

    private suspend fun seed() {
        cycleSamples.forEach { cycleRecordDao.insert(it) }
        logSamples.forEach { dailyLogDao.upsert(it) }
        reminderSamples.forEach { reminderConfigDao.upsert(it) }
    }

    private suspend fun clearAll() {
        cycleRecordDao.deleteAll()
        dailyLogDao.deleteAll()
        reminderConfigDao.deleteAll()
    }

    private fun password(text: String = PASSWORD_TEXT): CharArray = text.toCharArray()

    private fun newFile(name: String): File = File(testDir, name).also { it.deleteRecursively() }

    private suspend fun exportOk(name: String): File {
        val out = newFile(name)
        val result = service.export(password(), out)
        assertTrue("导出必须成功，实际 $result", result is BackupResult.Success)
        return out
    }

    private suspend fun importError(
        file: File,
        pwd: CharArray,
        strategy: ImportStrategy = ImportStrategy.REPLACE,
    ): BackupError {
        val result = service.import(file, pwd, strategy)
        assertTrue("期望失败，实际 $result", result is ImportResult.Failure)
        return (result as ImportResult.Failure).error
    }

    private fun newService(
        dailyLogDaoOverride: DailyLogDao = dailyLogDao,
        onImported: () -> Unit = { onImportedCalls.incrementAndGet() },
    ): BackupServiceImpl = BackupServiceImpl(
        database = database,
        cycleRecordDao = cycleRecordDao,
        dailyLogDao = dailyLogDaoOverride,
        reminderConfigDao = reminderConfigDao,
        nowProvider = FixedNowProvider(TODAY),
        nowMillis = { FIXED_NOW_MILLIS },
        onImported = onImported,
    )

    /** 同一天的记录不重复；这里只为取消钩子准备 ≥2 条每日记录，确保取消发生在事务中途。 */
    private class CancelAfterFirstDailyUpsert(
        private val delegate: DailyLogDao,
        private val job: Job,
    ) : DailyLogDao by delegate {
        val triggered = AtomicBoolean(false)

        override suspend fun upsert(entity: DailyLogEntity): Long {
            val rowId = delegate.upsert(entity)
            if (triggered.compareAndSet(false, true)) job.cancel()
            return rowId
        }
    }

    private class FixedNowProvider(private val date: LocalDate) : NowProvider {
        override fun today(): LocalDate = date
    }

    private companion object {
        fun epochDay(year: Int, month: Int, day: Int): Long =
            LocalDate(year, month, day).toEpochDays().toLong()

        const val PASSWORD_TEXT = "S3cureBackupPass!"
        const val SECRET_NOTE = "SECRET_NOTE_XYZ"
        const val FIXED_NOW_MILLIS = 1_764_000_000_000L
        val TODAY: LocalDate = LocalDate(2026, 11, 20)

        val cycleSamples: List<CycleRecordEntity> = listOf(
            CycleRecordEntity(
                startEpochDay = epochDay(2026, 9, 1),
                endEpochDay = epochDay(2026, 9, 5),
            ),
            CycleRecordEntity(
                startEpochDay = epochDay(2026, 10, 1),
                endEpochDay = epochDay(2026, 10, 4),
            ),
        )
        val logSamples: List<DailyLogEntity> = listOf(
            DailyLogEntity(
                logDateEpochDay = epochDay(2026, 9, 2),
                flow = FlowLevel.MEDIUM.name,
                pain = PainLevel.MILD.name,
                mood = MoodLevel.CALM.name,
                sleepMinutes = 435,
                note = SECRET_NOTE,
                updatedAtEpochMillis = 1_000L,
            ),
            DailyLogEntity(
                logDateEpochDay = epochDay(2026, 9, 4),
                flow = FlowLevel.HEAVY.name,
                pain = PainLevel.SEVERE.name,
                mood = MoodLevel.ANXIOUS.name,
                sleepMinutes = 300,
                updatedAtEpochMillis = 2_000L,
            ),
            DailyLogEntity(
                logDateEpochDay = epochDay(2026, 10, 2),
                flow = FlowLevel.LIGHT.name,
                mood = MoodLevel.HAPPY.name,
                updatedAtEpochMillis = 3_000L,
            ),
        )
        val reminderSamples: List<ReminderConfigEntity> = listOf(
            ReminderConfigEntity(
                type = ReminderType.PERIOD_START.name,
                enabled = true,
                advanceDays = 2,
                hour = 9,
                minute = 30,
                updatedAtEpochMillis = 4_000L,
            ),
        )
    }
}
