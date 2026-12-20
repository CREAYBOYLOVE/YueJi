package com.xifei.cycle.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.xifei.cycle.data.local.CycleDatabase
import com.xifei.cycle.data.local.CycleRecordDao
import com.xifei.cycle.data.local.CycleRecordEntity
import com.xifei.cycle.data.local.toDomain
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [CycleRecordDao] 的 SQL / 排序 / Flow 行为测试：Robolectric + Room **内存库**。
 *
 * ## 为什么这里没有 SQLCipher（重要，改动前必读）
 * 生产环境用 `net.zetetic:sqlcipher-android` 打开加密数据库，SQLCipher 依赖 native
 * `libsqlcipher.so` 并通过 `System.loadLibrary` 装载。JVM 单元测试（Robolectric）跑在
 * 桌面 JVM 上，没有 Android ABI、也没有打进 test 的 .so，`SupportOpenHelperFactory`
 * 一构造就抛 `UnsatisfiedLinkError`。因此本测试**只验证 DAO 的 SQL 与 Flow 契约，
 * 与加密解耦**：Room 的内存实现走 framework SQLite（Robolectric 提供 shadow）。
 *
 * 结论：加密链路（Keystore 取口令 → 打开 SQLCipher → 键校验）**无法被 JVM 单测覆盖**，
 * 只能靠真机/仪器测试验证。本文件不假装覆盖了它。
 *
 * 所有日期都是固定常量，不读系统时钟。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CycleRecordDaoTest {

    private lateinit var database: CycleDatabase
    private lateinit var dao: CycleRecordDao

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, CycleDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = database.dao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    // ---------------------------------------------------------------- insert

    @Test
    fun insert_returns_positive_generated_id() = runTest {
        val id = dao.insert(entityOf(d(2026, 3, 1), d(2026, 3, 5)))

        assertTrue("自增主键必须 > 0，实际为 $id", id > 0L)
        assertEquals(1, dao.count())
    }

    @Test
    fun insert_assigns_increasing_ids() = runTest {
        val first = dao.insert(entityOf(d(2026, 3, 1), d(2026, 3, 5)))
        val second = dao.insert(entityOf(d(2026, 4, 1), d(2026, 4, 5)))

        assertTrue(second > first)
    }

    // ---------------------------------------------------------------- 排序契约

    /** 契约：observeAll / getAll 一律按 start_epoch_day ASC, id ASC，与插入顺序无关。 */
    @Test
    fun getAll_orders_by_start_epoch_day_ascending() = runTest {
        // 故意乱序插入
        dao.insert(entityOf(d(2026, 5, 10), d(2026, 5, 14)))
        dao.insert(entityOf(d(2026, 1, 5), d(2026, 1, 9)))
        dao.insert(entityOf(d(2026, 3, 20), d(2026, 3, 24)))

        val rows = dao.getAll()

        assertEquals(
            listOf(epochDay(d(2026, 1, 5)), epochDay(d(2026, 3, 20)), epochDay(d(2026, 5, 10))),
            rows.map { it.startEpochDay },
        )
    }

    @Test
    fun observeAll_orders_by_start_epoch_day_ascending() = runTest {
        dao.insert(entityOf(d(2026, 5, 10), d(2026, 5, 14)))
        dao.insert(entityOf(d(2026, 1, 5), d(2026, 1, 9)))
        dao.insert(entityOf(d(2026, 3, 20), d(2026, 3, 24)))

        val rows = dao.observeAll().first()

        assertEquals(
            listOf(d(2026, 1, 5), d(2026, 3, 20), d(2026, 5, 10)),
            rows.map { it.toDomain().startDate },
        )
    }

    /** 同一天的多条记录用 id 兜底，保证顺序稳定（不依赖行物理顺序）。 */
    @Test
    fun observeAll_uses_id_as_tiebreaker_for_equal_start_dates() = runTest {
        val firstId = dao.insert(entityOf(d(2026, 3, 1), d(2026, 3, 5)))
        val secondId = dao.insert(entityOf(d(2026, 3, 1), d(2026, 3, 6)))

        val ids = dao.observeAll().first().map { it.id }

        assertEquals(listOf(firstId, secondId), ids)
    }

    @Test
    fun observeAll_emits_empty_list_for_empty_table() = runTest {
        assertEquals(emptyList<CycleRecordEntity>(), dao.observeAll().first())
    }

    // ---------------------------------------------------------------- getById

    @Test
    fun getById_returns_the_inserted_row() = runTest {
        val id = dao.insert(entityOf(d(2026, 3, 1), d(2026, 3, 5)))

        val row = dao.getById(id)

        assertNotNull(row)
        assertEquals(id, row!!.id)
        assertEquals(epochDay(d(2026, 3, 1)), row.startEpochDay)
        assertEquals(epochDay(d(2026, 3, 5)), row.endEpochDay)
    }

    @Test
    fun getById_returns_null_for_missing_id() = runTest {
        dao.insert(entityOf(d(2026, 3, 1), d(2026, 3, 5)))

        assertNull(dao.getById(9999L))
    }

    // ---------------------------------------------------------------- update

    @Test
    fun update_changes_row_without_changing_row_count() = runTest {
        val id = dao.insert(entityOf(d(2026, 3, 1), d(2026, 3, 5)))

        val affected = dao.update(entityOf(d(2026, 3, 8), d(2026, 3, 12)).copy(id = id))

        assertEquals(1, affected)
        assertEquals(1, dao.count())
        val row = dao.getById(id)!!
        assertEquals(epochDay(d(2026, 3, 8)), row.startEpochDay)
        assertEquals(epochDay(d(2026, 3, 12)), row.endEpochDay)
        // 主键未变，仍能按原 id 取到。
        assertEquals(id, row.id)
    }

    @Test
    fun update_returns_zero_for_missing_id() = runTest {
        val affected = dao.update(entityOf(d(2026, 3, 8), d(2026, 3, 12)).copy(id = 4242L))

        assertEquals(0, affected)
        assertEquals(0, dao.count())
    }

    // ---------------------------------------------------------------- delete

    @Test
    fun deleteById_removes_the_row_and_decrements_count() = runTest {
        val keptId = dao.insert(entityOf(d(2026, 1, 5), d(2026, 1, 9)))
        val deletedId = dao.insert(entityOf(d(2026, 3, 1), d(2026, 3, 5)))
        assertEquals(2, dao.count())

        val affected = dao.deleteById(deletedId)

        assertEquals(1, affected)
        assertEquals(1, dao.count())
        assertNull(dao.getById(deletedId))
        assertNotNull(dao.getById(keptId))
    }

    @Test
    fun deleteById_on_missing_id_affects_zero_rows() = runTest {
        dao.insert(entityOf(d(2026, 3, 1), d(2026, 3, 5)))

        assertEquals(0, dao.deleteById(4242L))
        assertEquals(1, dao.count())
    }

    // ---------------------------------------------------------------- 映射往返

    /** 实体 → 领域模型的 epoch day 往返必须无损（多取几个跨年日期）。 */
    @Test
    fun epoch_day_round_trip_is_lossless() = runTest {
        val samples = listOf(
            d(1970, 1, 1) to d(1970, 1, 1),
            d(2024, 2, 29) to d(2024, 3, 1),
            d(2026, 12, 31) to d(2027, 1, 1),
        )
        samples.forEach { (start, end) -> dao.insert(entityOf(start, end)) }

        val domains = dao.getAll().map { it.toDomain() }

        assertEquals(samples.map { it.first }, domains.map { it.startDate })
        assertEquals(samples.map { it.second }, domains.map { it.endDate })
    }

    // ---------------------------------------------------------------- 工具

    private fun entityOf(start: LocalDate, end: LocalDate): CycleRecordEntity =
        CycleRecordEntity(startEpochDay = epochDay(start), endEpochDay = epochDay(end))

    private fun epochDay(date: LocalDate): Long = date.toEpochDays().toLong()

    private fun d(year: Int, month: Int, day: Int): LocalDate = LocalDate(year, month, day)
}
