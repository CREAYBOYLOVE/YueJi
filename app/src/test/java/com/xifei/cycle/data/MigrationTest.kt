package com.xifei.cycle.data

import android.content.Context
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.xifei.cycle.data.local.CycleDatabase
import com.xifei.cycle.data.local.DailyLogEntity
import com.xifei.cycle.data.local.MIGRATION_1_2
import com.xifei.cycle.data.local.MIGRATION_2_3
import com.xifei.cycle.data.local.ReminderConfigEntity
import com.xifei.cycle.domain.model.ReminderType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * v1 → v2 迁移测试：「v1 已有经期数据 → 升级到 v2 → 经期数据一行不少 + 新表可用 +
 * Room 自己的 schema 校验通过」。
 *
 * ## 为什么不用 `MigrationTestHelper`（room-testing）
 * 本机离线，`androidx.room:room-testing` 不在本地 Gradle 缓存里，加不进来。因此这里用
 * `FrameworkSQLiteOpenHelperFactory` 手工搭出同一个场景，步骤与 MigrationTestHelper 等价：
 * 1. 在**真实文件**上开库，`onCreate` 执行 **v1 的建表 SQL**（逐列抄自
 *    `app/schemas/com.xifei.cycle.data.local.CycleDatabase/1.json` 的 `createSql`，不凭记忆写）；
 * 2. 插入 2 条经期记录，`user_version = 1`；
 * 3. 手工执行 [MIGRATION_1_2].migrate(db)，断言旧表数据与新表结构；
 * 4. 关掉手工库，改用 `Room.databaseBuilder(..., 同一文件).addMigrations(MIGRATION_1_2)`
 *    打开 —— **这一步才是真判据**：迁移写错时 Room 会抛
 *    `IllegalStateException("Migration didn't properly handle: ...")`，表现为「应用打不开库」；
 * 5. 额外反证用例：故意写一个缺列的迁移，断言 Room **确实**会拒绝 —— 否则上面那条断言
 *    可能只是「什么都没校验」的空转。
 *
 * ## 为什么是文件库而不是内存库
 * 迁移是「同一份文件跨进程/跨版本升级」的过程，内存库关掉即消失，无法验证
 * 「重开一次库还能不能用」。Robolectric 提供完整的 framework SQLite 实现，
 * 文件路径由 `Context.getDatabasePath` 给出，不需要 SQLCipher
 * （加密在 `DatabaseBootstrapper`，与迁移逻辑正交，JVM 单测无法覆盖）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MigrationTest {

    private lateinit var context: Context
    private lateinit var dbFile: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        // 每个用例都从「干净的 v1 库」开始，避免用例之间互相污染。
        context.deleteDatabase(DB_NAME)
        dbFile = context.getDatabasePath(DB_NAME)
        dbFile.parentFile?.mkdirs()
    }

    @After
    fun tearDown() {
        context.deleteDatabase(DB_NAME)
    }

    // ---------------------------------------------------------------- 核心用例

    /**
     * 迁移的全部承诺都在这一个用例里：
     * 旧数据不丢、新表结构与实体一致、Room 认可这次迁移。
     */
    @Test
    fun migration_1_2_keeps_cycle_records_and_creates_daily_logs() {
        val v1Rows = listOf(
            epochDay(2026, 1, 5) to epochDay(2026, 1, 9),
            epochDay(2026, 2, 3) to epochDay(2026, 2, 7),
        )

        val helper = openV1Database()
        try {
            val db = helper.writableDatabase
            assertEquals("手工搭的库必须是 v1", 1, db.version)
            v1Rows.forEach { (start, end) ->
                db.execSQL(
                    "INSERT INTO cycle_records (start_epoch_day, end_epoch_day) VALUES (?, ?)",
                    arrayOf<Any>(start, end),
                )
            }

            // —— 步骤 3：手工执行迁移（与 Room 之后会做的事相同）——
            MIGRATION_1_2.migrate(db)

            // 3.1 旧表一行不少、字段值完全一致。
            val migrated = readCycleRecords(db)
            assertEquals("v1 的经期记录必须一行不少", v1Rows, migrated)

            // 3.2 新表存在。
            assertTrue("daily_logs 表必须存在", tableExists(db, "daily_logs"))

            // 3.3 列名 / notNull / 主键 / 无默认值，逐列与实体对齐（顺序即建表顺序）。
            assertEquals(
                listOf(
                    Column("log_date_epoch_day", notNull = true, defaultValue = null, pk = 1),
                    Column("flow", notNull = false, defaultValue = null, pk = 0),
                    Column("pain", notNull = false, defaultValue = null, pk = 0),
                    Column("mood", notNull = false, defaultValue = null, pk = 0),
                    Column("sleep_minutes", notNull = false, defaultValue = null, pk = 0),
                    Column("note", notNull = false, defaultValue = null, pk = 0),
                    Column("updated_at_epoch_millis", notNull = true, defaultValue = null, pk = 0),
                ),
                tableInfo(db, "daily_logs"),
            )
        } finally {
            helper.close()
        }

        // —— 步骤 5：Room 自己打开同一个文件并做 schema 校验 ——
        // 任何 schema 不一致都会在这里抛 IllegalStateException("Migration didn't properly handle")。
        val room = Room.databaseBuilder(context, CycleDatabase::class.java, DB_NAME)
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()
        try {
            runBlocking {
                // 旧表在 Room 侧仍然可读（2 条）。
                assertEquals(2, room.dao().count())

                // 新表在 Room 侧可用（真实 insert + 读回）。
                val dao = room.dailyLogDao()
                dao.upsert(DailyLogEntity(logDateEpochDay = epochDay(2026, 3, 7), note = "迁移后可写"))
                assertEquals(1, dao.count())
                assertEquals("迁移后可写", dao.getByDate(epochDay(2026, 3, 7))!!.note)
            }
        } finally {
            room.close()
        }
    }

    /** `IF NOT EXISTS` 让迁移可重入：重复执行不报错，数据与结构都不受影响。 */
    @Test
    fun migration_1_2_is_idempotent_when_daily_logs_already_exists() {
        val helper = openV1Database()
        try {
            val db = helper.writableDatabase
            db.execSQL(
                "INSERT INTO cycle_records (start_epoch_day, end_epoch_day) VALUES (?, ?)",
                arrayOf<Any>(epochDay(2026, 1, 5), epochDay(2026, 1, 9)),
            )
            // 先写一条「迁移后才会有」的数据，用来证明重复建表不会清表。
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `daily_logs` (" +
                    "`log_date_epoch_day` INTEGER NOT NULL, `flow` TEXT, `pain` TEXT, `mood` TEXT, " +
                    "`sleep_minutes` INTEGER, `note` TEXT, `updated_at_epoch_millis` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`log_date_epoch_day`))",
            )
            db.execSQL(
                "INSERT INTO daily_logs (log_date_epoch_day, note, updated_at_epoch_millis) " +
                    "VALUES (?, ?, 0)",
                arrayOf<Any>(epochDay(2026, 3, 7), "重复迁移前就在"),
            )

            // 第二次执行（真实场景：迁移中途被杀、SQLite DDL 未回滚）。
            MIGRATION_1_2.migrate(db)
            // 第三次执行也是无害的。
            MIGRATION_1_2.migrate(db)

            assertEquals(1, db.query("SELECT COUNT(*) FROM cycle_records").use { it.moveToFirst(); it.getInt(0) })
            assertEquals(
                "重复执行迁移不得清空既有 daily_logs 数据",
                "重复迁移前就在",
                db.query("SELECT note FROM daily_logs").use { it.moveToFirst(); it.getString(0) },
            )
            assertEquals(7, tableInfo(db, "daily_logs").size)
        } finally {
            helper.close()
        }
    }

    /**
     * 反证（测试的有效性守卫）：故意用一个**缺列**的迁移建表，Room 必须拒绝打开。
     * 如果这条也不过，说明上面「Room 校验通过」的断言其实没在检查任何东西。
     */
    @Test
    fun room_rejects_a_migration_that_creates_an_incomplete_daily_logs_table() {
        val helper = openV1Database()
        try {
            helper.writableDatabase.execSQL(
                "INSERT INTO cycle_records (start_epoch_day, end_epoch_day) VALUES (?, ?)",
                arrayOf<Any>(epochDay(2026, 1, 5), epochDay(2026, 1, 9)),
            )
        } finally {
            helper.close()
        }

        val brokenMigration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 少了 flow/pain/mood/sleep_minutes/note 五列 —— 必须被判为 schema 不一致。
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `daily_logs` (" +
                        "`log_date_epoch_day` INTEGER NOT NULL, " +
                        "`updated_at_epoch_millis` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`log_date_epoch_day`))",
                )
            }
        }

        var thrown: Throwable? = null
        val room = Room.databaseBuilder(context, CycleDatabase::class.java, DB_NAME)
            .addMigrations(brokenMigration, MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()
        try {
            room.openHelper.writableDatabase
        } catch (e: Throwable) {
            thrown = e
        } finally {
            room.close()
        }

        assertNotNull("Room 必须拒绝 schema 不一致的迁移", thrown)
        assertTrue(
            "期望 IllegalStateException(Migration didn't properly handle)，实际为 $thrown",
            thrown is IllegalStateException,
        )
        val message = thrown!!.message.orEmpty()
        assertTrue("错误信息应指出 daily_logs 的 schema 不一致，实际为：$message", message.contains("daily_logs"))
        assertFalse("错误信息不应是「找不到迁移」这类无关原因：$message", message.contains("was required but not found"))
    }

    /** 未注册迁移时会明确失败，而不是静默清库 —— 锁定「不使用破坏性迁移」这条底线。 */
    @Test
    fun room_fails_loudly_when_no_migration_is_registered() {
        val helper = openV1Database()
        try {
            helper.writableDatabase.execSQL(
                "INSERT INTO cycle_records (start_epoch_day, end_epoch_day) VALUES (?, ?)",
                arrayOf<Any>(epochDay(2026, 1, 5), epochDay(2026, 1, 9)),
            )
        } finally {
            helper.close()
        }

        var thrown: Throwable? = null
        val room = Room.databaseBuilder(context, CycleDatabase::class.java, DB_NAME)
            .allowMainThreadQueries()
            .build()
        try {
            room.openHelper.writableDatabase
        } catch (e: Throwable) {
            thrown = e
        } finally {
            room.close()
        }

        assertNotNull("缺少迁移路径时必须抛异常（而不是清库重来）", thrown)
        assertTrue(
            "期望 IllegalStateException，实际为 $thrown",
            thrown is IllegalStateException,
        )
        assertTrue(
            "信息应指出缺少 1→2 的迁移，实际为：${thrown!!.message}",
            thrown.message.orEmpty().contains("Migration"),
        )
    }

    /**
     * v2 → v3：`reminder_config` 是纯新增表，v1/v2 两代用户数据必须一行不少。
     *
     * 与 v1→v2 用例同样的四步：手工搭真实 v2 文件库 → 写两代数据 → 手工迁移 →
     * 交给 Room 用 `addMigrations(MIGRATION_2_3)` 打开做最终 schema 校验。
     */
    @Test
    fun migration_2_3_keeps_existing_data_and_creates_reminder_config() {
        val helper = openV2Database()
        try {
            helper.writableDatabase.execSQL(
                "INSERT INTO cycle_records (start_epoch_day, end_epoch_day) VALUES (?, ?)",
                arrayOf<Any>(epochDay(2026, 1, 5), epochDay(2026, 1, 9)),
            )
            helper.writableDatabase.execSQL(
                "INSERT INTO daily_logs " +
                    "(log_date_epoch_day, flow, pain, mood, sleep_minutes, note, updated_at_epoch_millis) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?)",
                arrayOf<Any>(epochDay(2026, 11, 18), "MEDIUM", "MILD", "CALM", 480, "感觉还好", 1234L),
            )
        } finally {
            helper.close()
        }

        val migrated = openV2Database()
        try {
            MIGRATION_2_3.migrate(migrated.writableDatabase)
            assertEquals(1, readCycleRecords(migrated.writableDatabase).size)
            assertEquals(1, readDailyLogs(migrated.writableDatabase).size)
            assertTrue(tableExists(migrated.writableDatabase, "reminder_config"))
            assertEquals(6, tableInfo(migrated.writableDatabase, "reminder_config").size)
            assertTrue("提醒配置表主键必须是 type", tableInfo(migrated.writableDatabase, "reminder_config").first { it.name == "type" }.pk == 1)
            assertTrue(
                "提醒配置表不得有 DEFAULT（Room 会因 dflt_value 判 schema 不一致）",
                tableInfo(migrated.writableDatabase, "reminder_config").all { it.defaultValue == null },
            )
        } finally {
            migrated.close()
        }

        // Room 自己的 schema validator：结构不一致会在这里抛 "Migration didn't properly handle"。
        val room = Room.databaseBuilder(context, CycleDatabase::class.java, DB_NAME)
            .addMigrations(MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()
        try {
            runBlocking {
                assertEquals(1, room.dao().count())
                assertEquals(1, room.dailyLogDao().count())
                assertEquals(0, room.reminderConfigDao().count())
                assertEquals("MEDIUM", room.dailyLogDao().getByDate(epochDay(2026, 11, 18))?.flow)
            }
        } finally {
            room.close()
        }
    }

    // ---------------------------------------------------------------- v1 库搭建

    /**
     * 在真实文件上按 **v1 schema** 建库。建表 SQL 逐字抄自
     * `app/schemas/com.xifei.cycle.data.local.CycleDatabase/1.json` 的 `createSql`。
     *
     * 这里只传**库名**（不传绝对路径），让 `SQLiteOpenHelper` 通过
     * `Context.getDatabasePath` 解析路径；随后 Room 用同一个库名打开，两者必然指向
     * 同一个文件（这正是生产里「升级时拿到用户既有库」的路径）。
     */
    private fun openV1Database(): SupportSQLiteOpenHelper {
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(DB_NAME)
            .callback(
                object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(V1_CREATE_CYCLE_RECORDS)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        throw AssertionError("v1 库不应该被升级到 $newVersion")
                    }
                },
            )
            .build()
        return FrameworkSQLiteOpenHelperFactory().create(configuration)
    }

    /**
     * 按 **v2 schema** 建库：两张表都来自 `schemas/.../2.json` 的 createSql。
     * 回调版本固定 2，Room 随后会用同一文件做 2→3 升级。
     */
    private fun openV2Database(): SupportSQLiteOpenHelper {
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(DB_NAME)
            .callback(
                object : SupportSQLiteOpenHelper.Callback(2) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(V1_CREATE_CYCLE_RECORDS)
                        db.execSQL(V2_CREATE_DAILY_LOGS)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        throw AssertionError("v2 库不应该被框架自动升级到 $newVersion")
                    }
                },
            )
            .build()
        return FrameworkSQLiteOpenHelperFactory().create(configuration)
    }

    // ---------------------------------------------------------------- 读库工具

    /** 读回 `cycle_records` 的全部 (start, end)，按 id 升序。 */
    private fun readCycleRecords(db: SupportSQLiteDatabase): List<Pair<Long, Long>> =
        db.query("SELECT start_epoch_day, end_epoch_day FROM cycle_records ORDER BY id ASC").use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(cursor.getLong(0) to cursor.getLong(1))
                }
            }
        }

    /** 读回 `daily_logs` 的全部 (date, flow)，按日期升序。 */
    private fun readDailyLogs(db: SupportSQLiteDatabase): List<Pair<Long, String?>> =
        db.query("SELECT log_date_epoch_day, flow FROM daily_logs ORDER BY log_date_epoch_day ASC").use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(cursor.getLong(0) to (if (cursor.isNull(1)) null else cursor.getString(1)))
                }
            }
        }

    private fun tableExists(db: SupportSQLiteDatabase, table: String): Boolean =
        db.query(
            "SELECT name FROM sqlite_master WHERE type = 'table' AND name = ?",
            arrayOf<Any>(table),
        ).use { it.moveToFirst() }

    /** `PRAGMA table_info` 的断言形态：只保留与 schema 契约相关的四列。 */
    private data class Column(
        val name: String,
        val notNull: Boolean,
        val defaultValue: String?,
        val pk: Int,
    )

    private fun tableInfo(db: SupportSQLiteDatabase, table: String): List<Column> =
        db.query("PRAGMA table_info(`$table`)").use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        Column(
                            name = cursor.getString(1),
                            notNull = cursor.getInt(3) == 1,
                            defaultValue = if (cursor.isNull(4)) null else cursor.getString(4),
                            pk = cursor.getInt(5),
                        ),
                    )
                }
            }
        }

    private fun epochDay(year: Int, month: Int, day: Int): Long =
        kotlinx.datetime.LocalDate(year, month, day).toEpochDays().toLong()

    private companion object {
        const val DB_NAME = "migration-test.db"

        /** 逐字来自 `schemas/.../1.json`：`cycle_records` 的 createSql。 */
        const val V1_CREATE_CYCLE_RECORDS =
            "CREATE TABLE IF NOT EXISTS `cycle_records` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`start_epoch_day` INTEGER NOT NULL, " +
                "`end_epoch_day` INTEGER NOT NULL)"

        /** 逐字来自 `schemas/.../2.json`：`daily_logs` 的 createSql。 */
        const val V2_CREATE_DAILY_LOGS =
            "CREATE TABLE IF NOT EXISTS `daily_logs` (" +
                "`log_date_epoch_day` INTEGER NOT NULL, " +
                "`flow` TEXT, " +
                "`pain` TEXT, " +
                "`mood` TEXT, " +
                "`sleep_minutes` INTEGER, " +
                "`note` TEXT, " +
                "`updated_at_epoch_millis` INTEGER NOT NULL, " +
                "PRIMARY KEY(`log_date_epoch_day`))"
    }
}
