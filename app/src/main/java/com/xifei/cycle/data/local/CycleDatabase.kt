package com.xifei.cycle.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration

/**
 * 本地加密数据库（SQLCipher + Room）。
 *
 * ## 迁移策略（重要，改动本文件前必读）
 * v1 → v2 的迁移**已经发生过**（v2 新增 `daily_logs` 表，见 [MIGRATION_1_2]），
 * v2 → v3 也已经发生过（v3 新增 `reminder_config` 表，见 [MIGRATION_2_3]），
 * 所以「初始版本、迁移集合可以为空」的宽限期已经结束。从今往后**任何**表结构变更都必须：
 *   1. 把 [version] +1；
 *   2. 在同一次提交里提供对应的 [Migration]（oldVersion → newVersion），
 *      加到 `Migrations.kt` 并加入 [MIGRATIONS]；
 *   3. 为迁移补一条迁移测试（插旧结构数据 → 打开新版本 → 断言数据仍在）。
 *
 * 规则与 v1 时完全一样，没有因为「已经有过两次成功迁移」而放松：
 * 迁移只能做可加性变更，且**新增迁移不得回头修改已有迁移的语义**——
 * 已经发出去的版本会按当时的迁移执行，事后改它只会让两台设备上的库结构分叉。
 *
 * 禁止使用 `fallbackToDestructiveMigration()` 之类的「清库绕过」：本库保存的是
 * 用户的经期历史与每日记录，清库等于不可恢复的数据丢失，而且用户无从知晓。
 * 也禁止 `allowMainThreadQueries()`：数据库是 IO 资源，必须在 Dispatchers.IO 上访问。
 *
 * 注：SQLCipher 的打开入口在 [DatabaseBootstrapper]，口令由
 * `com.xifei.cycle.data.security.DbKeyManager` 通过 Android Keystore 包裹后提供。
 * 三张表共用**同一个** [CycleDatabase] 实例（同一个加密库文件、同一个连接池），
 * 不允许为「每日记录」或「提醒配置」单独 `Room.databaseBuilder` 开第二个实例：
 * 那会绕过迁移、绕过口令复用，还会在 WAL 下产生两个连接池互相阻塞。
 */
@Database(
    entities = [CycleRecordEntity::class, DailyLogEntity::class, ReminderConfigEntity::class],
    version = 3,
    exportSchema = true,
)
abstract class CycleDatabase : RoomDatabase() {

    abstract fun dao(): CycleRecordDao

    /** 每日记录表（v2 新增）。与 [dao] 共享同一个库文件与连接池。 */
    abstract fun dailyLogDao(): DailyLogDao

    /** 提醒配置表（v3 新增）。与 [dao]、[dailyLogDao] 共享同一个库文件与连接池。 */
    abstract fun reminderConfigDao(): ReminderConfigDao

    companion object {
        /**
         * 所有可升级路径的迁移集合。当前是 v1 → v2、v2 → v3。
         * 由 [DatabaseBootstrapper] 在 Build 时 `.addMigrations(*MIGRATIONS)` 注册。
         *
         * 顺序在这里不重要（Room 按 oldVersion/newVersion 匹配），但**按版本号排列**
         * 可以让「哪一版加了什么」一眼看清，新增迁移请追加到末尾。
         */
        val MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3)
    }
}
