package com.xifei.cycle.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.xifei.cycle.data.local.CycleDatabase
import com.xifei.cycle.data.local.DailyLogDao
import com.xifei.cycle.data.local.DailyLogEntity
import com.xifei.cycle.data.local.toDomain
import com.xifei.cycle.domain.model.FlowLevel
import com.xifei.cycle.domain.model.MoodLevel
import com.xifei.cycle.domain.model.PainLevel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [DailyLogDao] 的 SQL / 主键语义 / Flow 契约 / 脏枚举容错测试：Robolectric + Room **内存库**。
 *
 * ## 为什么这里没有 SQLCipher（与 `CycleRecordDaoTest` 同一理由）
 * 生产库由 `net.zetetic:sqlcipher-android` 打开，依赖 native `libsqlcipher.so` 与
 * `System.loadLibrary`。JVM 单元测试（Robolectric）跑在桌面 JVM 上，没有 Android ABI，
 * `SupportOpenHelperFactory` 一构造就抛 `UnsatisfiedLinkError`。因此本文件只验证
 * **DAO 的 SQL 与 Flow 契约**，与加密解耦：Room 内存实现走 Robolectric 提供的 framework
 * SQLite。加密链路（Keystore 取口令 → 打开 SQLCipher → 键校验）无法被 JVM 单测覆盖，
 * 本文件**不假装**覆盖了它。
 *
 * ## 主键即日期带来的一条额外契约
 * 本表没有自增 id，`log_date_epoch_day` 就是主键，所以「同一天 upsert 两次仍是 1 行」
 * 是表结构保证的事实，而不是应用层自律 —— 这里把它锁成回归用例。
 *
 * 所有日期都是固定常量，不读系统时钟。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DailyLogDaoTest {

    private lateinit var context: Context
    private lateinit var database: CycleDatabase
    private lateinit var dao: DailyLogDao

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, CycleDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = database.dailyLogDao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    // ---------------------------------------------------------------- 读写往返

    /** 插入后按日期读回，**每一列**都必须原样回来（含 4 个枚举、睡眠、备注、时间戳）。 */
    @Test
    fun getByDate_returns_every_column_written_by_upsert() = runTest {
        val entity = DailyLogEntity(
            logDateEpochDay = epochDay(2026, 3, 7),
            flow = FlowLevel.MEDIUM.name,
            pain = PainLevel.MILD.name,
            mood = MoodLevel.ANXIOUS.name,
            sleepMinutes = 435,
            note = "腰有点酸，睡了 7 小时 15 分。",
            updatedAtEpochMillis = 1_764_000_000_123L,
        )

        dao.upsert(entity)

        assertEquals(entity, dao.getByDate(epochDay(2026, 3, 7)))
    }

    /** 枚举名 → 枚举值的映射必须无损（存 name 不存 ordinal 的直接结果）。 */
    @Test
    fun getByDate_round_trips_enum_names_into_domain_values() = runTest {
        dao.upsert(
            DailyLogEntity(
                logDateEpochDay = epochDay(2026, 3, 7),
                flow = FlowLevel.SPOTTING.name,
                pain = PainLevel.NONE.name,
                mood = MoodLevel.LOW.name,
            ),
        )

        val domain = dao.getByDate(epochDay(2026, 3, 7))!!.toDomain()

        assertEquals(FlowLevel.SPOTTING, domain.flow)
        assertEquals(PainLevel.NONE, domain.pain)
        assertEquals(MoodLevel.LOW, domain.mood)
    }

    @Test
    fun getByDate_returns_null_for_missing_date() = runTest {
        dao.upsert(DailyLogEntity(logDateEpochDay = epochDay(2026, 3, 7), note = "x"))

        assertNull(dao.getByDate(epochDay(2026, 3, 8)))
    }

    /** 存储层**不** trim 备注：用户输入原样保留（trim 只在判断是否为空/超长时用）。 */
    @Test
    fun note_is_stored_verbatim_without_trimming() = runTest {
        dao.upsert(DailyLogEntity(logDateEpochDay = epochDay(2026, 3, 7), note = "  前后都有空格  "))

        assertEquals("  前后都有空格  ", dao.getByDate(epochDay(2026, 3, 7))!!.note)
    }

    /** 未记录的字段写 null，读回仍是 null —— 不能变成 "" 或 0。 */
    @Test
    fun unspecified_fields_stay_null_not_empty() = runTest {
        dao.upsert(DailyLogEntity(logDateEpochDay = epochDay(2026, 3, 7)))

        val row = dao.getByDate(epochDay(2026, 3, 7))!!

        assertNull(row.flow)
        assertNull(row.pain)
        assertNull(row.mood)
        assertNull(row.sleepMinutes)
        assertNull(row.note)
        assertEquals(0L, row.updatedAtEpochMillis)
    }

    // ---------------------------------------------------------------- 一天一行 + 覆盖语义

    /**
     * 核心不变量：同一天 upsert 两次**仍是 1 行**，且字段被新值整体覆盖
     * （不是字段级合并：新值里为 null 的字段会把旧值清掉）。
     */
    @Test
    fun upserting_the_same_date_twice_keeps_one_row_and_overwrites_fields() = runTest {
        val date = epochDay(2026, 3, 7)
        dao.upsert(
            DailyLogEntity(
                logDateEpochDay = date,
                flow = FlowLevel.HEAVY.name,
                pain = PainLevel.SEVERE.name,
                sleepMinutes = 300,
                note = "第一次",
            ),
        )

        dao.upsert(
            DailyLogEntity(
                logDateEpochDay = date,
                flow = FlowLevel.LIGHT.name,
                // 故意把 pain / sleep / note 都留空：整行覆盖语义要求它们被清成 null。
                mood = MoodLevel.HAPPY.name,
                updatedAtEpochMillis = 999L,
            ),
        )

        assertEquals(1, dao.count())
        val row = dao.getByDate(date)!!
        assertEquals(FlowLevel.LIGHT.name, row.flow)
        assertNull(row.pain)
        assertNull(row.sleepMinutes)
        assertNull(row.note)
        assertEquals(MoodLevel.HAPPY.name, row.mood)
        assertEquals(999L, row.updatedAtEpochMillis)
    }

    /** 覆盖之后 `observeAll` 只应发出一条记录（列表长度 1），而不是两条。 */
    @Test
    fun observeAll_emits_single_element_after_two_upserts_of_same_date() = runTest {
        val date = epochDay(2026, 3, 7)
        dao.upsert(DailyLogEntity(logDateEpochDay = date, note = "第一次"))
        dao.upsert(DailyLogEntity(logDateEpochDay = date, note = "第二次"))

        val rows = dao.observeAll().first()

        assertEquals(1, rows.size)
        assertEquals("第二次", rows.single().note)
    }

    @Test
    fun different_dates_do_not_interfere_with_each_other() = runTest {
        dao.upsert(DailyLogEntity(logDateEpochDay = epochDay(2026, 3, 7), note = "3/7"))
        dao.upsert(DailyLogEntity(logDateEpochDay = epochDay(2026, 3, 8), note = "3/8"))

        // 覆盖 3/7，不应改动 3/8。
        dao.upsert(DailyLogEntity(logDateEpochDay = epochDay(2026, 3, 7), note = "3/7 改"))

        assertEquals(2, dao.count())
        assertEquals("3/7 改", dao.getByDate(epochDay(2026, 3, 7))!!.note)
        assertEquals("3/8", dao.getByDate(epochDay(2026, 3, 8))!!.note)
    }

    // ---------------------------------------------------------------- 排序

    @Test
    fun observeAll_orders_by_date_ascending_regardless_of_insertion_order() = runTest {
        // 故意乱序插入。
        dao.upsert(DailyLogEntity(logDateEpochDay = epochDay(2026, 5, 10)))
        dao.upsert(DailyLogEntity(logDateEpochDay = epochDay(2026, 1, 5)))
        dao.upsert(DailyLogEntity(logDateEpochDay = epochDay(2026, 3, 20)))

        val dates = dao.observeAll().first().map { it.logDateEpochDay }

        assertEquals(
            listOf(epochDay(2026, 1, 5), epochDay(2026, 3, 20), epochDay(2026, 5, 10)),
            dates,
        )
    }

    @Test
    fun observeAll_emits_empty_list_for_empty_table() = runTest {
        assertEquals(emptyList<DailyLogEntity>(), dao.observeAll().first())
    }

    // ---------------------------------------------------------------- 闭区间查询

    /** `BETWEEN` 是闭区间：两端点都必须命中。 */
    @Test
    fun observeBetween_includes_both_endpoints() = runTest {
        dao.upsert(DailyLogEntity(logDateEpochDay = epochDay(2026, 3, 1)))
        dao.upsert(DailyLogEntity(logDateEpochDay = epochDay(2026, 3, 5)))
        dao.upsert(DailyLogEntity(logDateEpochDay = epochDay(2026, 3, 9)))

        val dates = dao.observeBetween(epochDay(2026, 3, 1), epochDay(2026, 3, 5)).first()
            .map { it.logDateEpochDay }

        assertEquals(listOf(epochDay(2026, 3, 1), epochDay(2026, 3, 5)), dates)
    }

    @Test
    fun observeBetween_excludes_records_outside_the_range() = runTest {
        dao.upsert(DailyLogEntity(logDateEpochDay = epochDay(2026, 2, 28)))
        dao.upsert(DailyLogEntity(logDateEpochDay = epochDay(2026, 3, 3)))
        dao.upsert(DailyLogEntity(logDateEpochDay = epochDay(2026, 3, 6)))

        val dates = dao.observeBetween(epochDay(2026, 3, 1), epochDay(2026, 3, 5)).first()
            .map { it.logDateEpochDay }

        assertEquals(listOf(epochDay(2026, 3, 3)), dates)
    }

    /** `from > to` 不交换端点、不抛异常，返回空集（与仓库/计算器同一口径）。 */
    @Test
    fun observeBetween_returns_empty_when_from_is_after_to() = runTest {
        dao.upsert(DailyLogEntity(logDateEpochDay = epochDay(2026, 3, 3)))

        val rows = dao.observeBetween(epochDay(2026, 3, 5), epochDay(2026, 3, 1)).first()

        assertEquals(emptyList<DailyLogEntity>(), rows)
    }

    @Test
    fun observeBetween_returns_single_day_when_from_equals_to() = runTest {
        dao.upsert(DailyLogEntity(logDateEpochDay = epochDay(2026, 3, 3), note = "命中"))
        dao.upsert(DailyLogEntity(logDateEpochDay = epochDay(2026, 3, 4)))

        val rows = dao.observeBetween(epochDay(2026, 3, 3), epochDay(2026, 3, 3)).first()

        assertEquals(1, rows.size)
        assertEquals("命中", rows.single().note)
    }

    /** 区间查询同样按日期升序输出（界面直接渲染，不重排）。 */
    @Test
    fun observeBetween_orders_by_date_ascending() = runTest {
        dao.upsert(DailyLogEntity(logDateEpochDay = epochDay(2026, 3, 4)))
        dao.upsert(DailyLogEntity(logDateEpochDay = epochDay(2026, 3, 2)))
        dao.upsert(DailyLogEntity(logDateEpochDay = epochDay(2026, 3, 3)))

        val dates = dao.observeBetween(epochDay(2026, 3, 1), epochDay(2026, 3, 5)).first()
            .map { it.logDateEpochDay }

        assertEquals(
            listOf(epochDay(2026, 3, 2), epochDay(2026, 3, 3), epochDay(2026, 3, 4)),
            dates,
        )
    }

    // ---------------------------------------------------------------- 删除

    @Test
    fun deleteByDate_returns_one_then_zero_and_decrements_count() = runTest {
        val date = epochDay(2026, 3, 7)
        dao.upsert(DailyLogEntity(logDateEpochDay = date))
        dao.upsert(DailyLogEntity(logDateEpochDay = epochDay(2026, 3, 8)))
        assertEquals(2, dao.count())

        assertEquals(1, dao.deleteByDate(date))
        assertEquals(1, dao.count())
        assertNull(dao.getByDate(date))

        // 再删同一日期：本来就没有记录 → 0 行受影响（不是错误）。
        assertEquals(0, dao.deleteByDate(date))
        assertEquals(1, dao.count())
    }

    @Test
    fun deleteByDate_on_missing_date_affects_zero_rows() = runTest {
        dao.upsert(DailyLogEntity(logDateEpochDay = epochDay(2026, 3, 7)))

        assertEquals(0, dao.deleteByDate(epochDay(2026, 4, 1)))
        assertEquals(1, dao.count())
    }

    // ---------------------------------------------------------------- 脏枚举容错（关键防御）

    /**
     * 「旧版本写入、新版本读取」的关键防御：库里存着**未知枚举名**时，
     * 实体读回保留原字符串，但映射到领域层降级为 `null`，整个过程**不抛异常**。
     *
     * 为什么必须这样：枚举一旦被重命名/删除，用 `enumValueOf` 解析旧数据会抛
     * `IllegalArgumentException`，异常会沿 Flow 冒到界面，让**整页打不开** ——
     * 用户会以为数据丢了。最坏结果应是「那一项显示为未记录」。
     *
     * 这里直接 execSQL 写脏值，绕过类型安全的 @Upsert，模拟旧版本留下的行。
     */
    @Test
    fun unknown_enum_name_is_read_back_as_null_without_throwing() = runTest {
        val date = epochDay(2026, 3, 7)
        insertRawRow(dateEpochDay = date, flow = "NOT_A_LEVEL", pain = "LEGACY_ONLY", mood = "MOODY")

        val row = dao.getByDate(date)
        assertNotNull(row)
        // 存储层保留原文（可读、可人工追溯）。
        assertEquals("NOT_A_LEVEL", row!!.flow)
        assertEquals("LEGACY_ONLY", row.pain)
        assertEquals("MOODY", row.mood)

        // 领域层：解析失败 → null（未记录），不抛异常。
        val domain = row.toDomain()
        assertNull(domain.flow)
        assertNull(domain.pain)
        assertNull(domain.mood)
    }

    /** 空白 / 空字符串枚举名同样降级为 null，而不是抛异常。 */
    @Test
    fun blank_enum_name_is_read_back_as_null_without_throwing() = runTest {
        val date = epochDay(2026, 3, 7)
        insertRawRow(dateEpochDay = date, flow = "   ", pain = "", mood = "")

        val domain = dao.getByDate(date)!!.toDomain()

        assertNull(domain.flow)
        assertNull(domain.pain)
        assertNull(domain.mood)
    }

    /** 脏行不影响列表查询：`observeAll` 照常返回，界面不会因为一行脏数据整体失败。 */
    @Test
    fun observeAll_survives_rows_with_unknown_enum_names() = runTest {
        dao.upsert(DailyLogEntity(logDateEpochDay = epochDay(2026, 3, 6), flow = FlowLevel.LIGHT.name))
        insertRawRow(dateEpochDay = epochDay(2026, 3, 7), flow = "NOT_A_LEVEL")

        val domains = dao.observeAll().first().map { it.toDomain() }

        assertEquals(2, domains.size)
        assertEquals(FlowLevel.LIGHT, domains.first().flow)
        assertNull(domains.last().flow)
    }

    // ---------------------------------------------------------------- 工具

    /**
     * 直接写一行原始数据（模拟旧版本/外部写入），四个枚举列可指定任意字符串。
     * 其余列给合法常量，避免 NOT NULL 约束干扰本用例想验证的东西。
     */
    private fun insertRawRow(
        dateEpochDay: Long,
        flow: String? = null,
        pain: String? = null,
        mood: String? = null,
    ) {
        database.openHelper.writableDatabase.execSQL(
            "INSERT INTO daily_logs " +
                "(log_date_epoch_day, flow, pain, mood, sleep_minutes, note, updated_at_epoch_millis) " +
                "VALUES (?, ?, ?, ?, NULL, NULL, 0)",
            arrayOf<Any?>(dateEpochDay, flow, pain, mood),
        )
    }

    private fun epochDay(year: Int, month: Int, day: Int): Long =
        kotlinx.datetime.LocalDate(year, month, day).toEpochDays().toLong()
}
