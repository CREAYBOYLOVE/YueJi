package com.xifei.cycle.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/*
 * 所有 schema 迁移集中放在这个文件，而不是散在 [CycleDatabase] 的伴生对象里：
 * 迁移只会越加越多，混在数据库类里会把它淹没，而迁移恰恰是「读错了就丢数据」的代码，
 * 必须一眼能找到。
 *
 * ## 铁律
 * 1. 迁移里只允许做「加表 / 加列 / 加索引」这类可加性变更。删表、删列、
 *    重建表都要先想清楚「用户已有数据怎么搬」，并且必须补迁移测试。
 * 2. 绝不允许 DROP TABLE，尤其是在同一个库里的另一张表上。
 * 3. 绝不允许 fallbackToDestructiveMigration 兜底（见 CycleDatabase 的 KDoc）。
 */

/**
 * SQLite 的表创建语句，`daily_logs` 的全部列定义。
 *
 * 与 [DailyLogEntity] 必须**逐列一致**：列名、类型亲和性（INTEGER/TEXT）、是否 NOT NULL、
 * 主键位置。Room 打开库时会用 `PRAGMA table_info` 读回实际结构并与实体比对，
 * 只要有一处不一致就抛 `IllegalStateException`（"Migration didn't properly handle..."）
 * —— 也就是说这份 SQL 写错的后果是**应用打不开数据库**，而不是悄悄跑起来。
 *
 * ## 两个容易写错、且会被 Room 判为不一致的细节
 * 1. **主键列必须显式写 `NOT NULL`**。SQLite 里 `INTEGER PRIMARY KEY` 是 rowid 别名，
 *    不写 `NOT NULL` 时 `PRAGMA table_info` 会报告 `notnull = 0`，与实体的
 *    `notNull = true` 不符 → 校验失败。写成表级约束 `PRIMARY KEY(...)` 配合列级
 *    `NOT NULL` 最稳妥。
 * 2. **不能带 `DEFAULT` 子句**。实体没有声明 `@ColumnInfo(defaultValue = ...)`，
 *    Room 期望该列没有默认值；多写一个 `DEFAULT 0` 会让 `dflt_value` 非空而不匹配。
 *    「没写过的更新时间戳」由插入时传入的 `0L` 表达，不靠 SQL 默认值。
 */
private const val CREATE_DAILY_LOGS =
    "CREATE TABLE IF NOT EXISTS `daily_logs` (" +
        "`log_date_epoch_day` INTEGER NOT NULL, " +
        "`flow` TEXT, " +
        "`pain` TEXT, " +
        "`mood` TEXT, " +
        "`sleep_minutes` INTEGER, " +
        "`note` TEXT, " +
        "`updated_at_epoch_millis` INTEGER NOT NULL, " +
        "PRIMARY KEY(`log_date_epoch_day`))"

/**
 * v1 → v2：新增每日记录表。
 *
 * **`cycle_records` 一行都不能动**：v1 里已经存着用户的经期历史，那是长期积累、
 * 无法重建的数据。本次迁移是纯新增（一条 `CREATE TABLE`），不涉及任何
 * `DROP` / `ALTER` / `INSERT ... SELECT`，因此 v1 的数据在迁移前后**原样保留**。
 * 任何在迁移里「顺便重建 cycle_records」的改动都必须被拒绝。
 *
 * 用 `IF NOT EXISTS` 是为了让这条迁移可重入：极端情况下（迁移进行到一半进程被杀，
 * 而 SQLite 的 DDL 在个别旧版本上不参与事务回滚）不会因为表已存在而让应用永久打不开。
 *
 * 注意：这里覆写的是 `migrate(SupportSQLiteDatabase)`，因为本应用通过
 * `SupportOpenHelperFactory`（SQLCipher）走 SupportSQLite 路径；
 * Room 的 `migrate(SQLiteConnection)` 默认实现会在连接是
 * `SupportSQLiteConnection` 时委托到本方法，无需另外覆写。
 */
val MIGRATION_1_2: Migration = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(CREATE_DAILY_LOGS)
    }
}

/**
 * `reminder_config` 的建表语句，逐列抄自 [ReminderConfigEntity]。
 *
 * 与 [ReminderConfigEntity] 必须**逐列一致**：列名、类型亲和性（INTEGER/TEXT）、
 * 是否 NOT NULL、主键位置、以及**不能带 DEFAULT 子句**（实体没声明 defaultValue）。
 * 写错的后果与 `daily_logs` 一样：Room 打开库时抛
 * `IllegalStateException("Migration didn't properly handle: ...")`，应用打不开数据库。
 *
 * `type` 是 TEXT 主键：**必须显式写 `NOT NULL`**，否则 `PRAGMA table_info` 报告
 * `notnull = 0`，与实体的 `notNull = true` 不符 → 校验失败（理由见 [CREATE_DAILY_LOGS]）。
 * 这里用表级 `PRIMARY KEY(type)` 配合列级 `NOT NULL`，与 Room 自己生成的
 * createSql 形式一致（见 `app/schemas/.../3.json`）。
 */
private const val CREATE_REMINDER_CONFIG =
    "CREATE TABLE IF NOT EXISTS `reminder_config` (" +
        "`type` TEXT NOT NULL, " +
        "`enabled` INTEGER NOT NULL, " +
        "`advance_days` INTEGER NOT NULL, " +
        "`hour` INTEGER NOT NULL, " +
        "`minute` INTEGER NOT NULL, " +
        "`updated_at_epoch_millis` INTEGER NOT NULL, " +
        "PRIMARY KEY(`type`))"

/**
 * v2 → v3：新增提醒配置表。
 *
 * **纯新增**：一条 `CREATE TABLE`，不涉及任何 `DROP` / `ALTER` / `INSERT ... SELECT`，
 * 因此 `cycle_records`（v1 起）与 `daily_logs`（v2 起）在迁移前后**原样保留**。
 * 任何在迁移里「顺便重建表」「顺便清理旧数据」的改动都必须被拒绝 ——
 * 这些是用户长期积累、无法重建的数据。
 *
 * 用 `IF NOT EXISTS` 让这条迁移可重入（迁移中途进程被杀、SQLite DDL 未参与事务回滚时，
 * 不会因为表已存在而让应用永久打不开），理由与 [MIGRATION_1_2] 完全相同。
 *
 * 提醒配置本身是**可重建的低价值数据**（用户重填一次即可），但它没有走
 * 「迁移失败就清库」的路子：清库会连带删掉经期历史，代价完全不对等。
 */
val MIGRATION_2_3: Migration = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(CREATE_REMINDER_CONFIG)
    }
}
