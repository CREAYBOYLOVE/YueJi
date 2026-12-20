package com.xifei.cycle.data.local

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * 提醒配置的数据库访问接口。只做「增删改查」，不含任何业务规则
 * （校验在 `ReminderRepositoryImpl`，因为合法区间来自 `ReminderRules`）。
 *
 * ## 为什么所有方法都带 `type` 参数
 * 表里将来会有多种提醒类型（见 `ReminderType`）。让每个方法都必须显式指明类型，
 * 可以避免「不加 WHERE 的 UPDATE/DELETE 把别的类型的配置一起改掉」这类事故。
 * 日常方法都保持这个约束；[getAll] / [deleteAll] 是备份专用的例外（见下）。
 *
 * 同理，本 DAO 也**不碰** `cycle_records` / `daily_logs`。
 *
 * [getAll] / [deleteAll] 只服务于加密备份的导出与 REPLACE 导入；[deleteAll] 必须在
 * [androidx.room.withTransaction] 的同一个事务中与另外两张表一起调用。
 */
@Dao
interface ReminderConfigDao {

    /**
     * 观察某一类型的配置。返回 0 或 1 行的列表（主键唯一，最多一行），
     * 由仓库层取 `firstOrNull()` —— 这里返回 `List` 而不是可空的单对象，
     * 是为了让 DAO 的返回类型在 Room 各版本上都稳定（单对象可空 Flow 的支持面更窄）。
     */
    @Query("SELECT * FROM reminder_config WHERE type = :type LIMIT 1")
    fun observe(type: String): Flow<List<ReminderConfigEntity>>

    /** 读取某一类型的配置；未配置返回 `null`。 */
    @Query("SELECT * FROM reminder_config WHERE type = :type LIMIT 1")
    suspend fun get(type: String): ReminderConfigEntity?

    /**
     * 按主键（类型）插入或整行覆盖，**只影响这一类型那一行**。
     *
     * 刻意不返回 rowId：`@Upsert` 在更新路径返回 -1（不是失败），返回值的语义
     * 会让调用点误判（详见 `DailyLogDao.upsert` 的 KDoc）。真正的失败判据是「抛异常」。
     */
    @Upsert
    suspend fun upsert(entity: ReminderConfigEntity)

    /** 按类型删除，返回受影响行数（0 表示本来就没有配置，视为无操作成功）。 */
    @Query("DELETE FROM reminder_config WHERE type = :type")
    suspend fun delete(type: String): Int

    /** 行数。用于打开数据库后做一次真实查询自检（迁移是否真的生效）。 */
    @Query("SELECT COUNT(*) FROM reminder_config")
    suspend fun count(): Int

    /** 一次性读取全部配置。供加密备份导出使用。 */
    @Query("SELECT * FROM reminder_config ORDER BY type ASC")
    suspend fun getAll(): List<ReminderConfigEntity>

    /** 清空本表。**唯一调用方是备份导入的 REPLACE 策略**，必须在同一事务内调用。 */
    @Query("DELETE FROM reminder_config")
    suspend fun deleteAll()
}
