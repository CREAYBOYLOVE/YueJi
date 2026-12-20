package com.xifei.cycle.data.local

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * 每日记录的数据库访问接口。只做「增删改查」，不含任何业务规则
 * （校验在 [com.xifei.cycle.domain.impl.DefaultDailyLogValidator]，由仓库层编排）。
 *
 * ## 排序约定
 * 所有列表查询都以 `log_date_epoch_day ASC` 输出（该列就是主键）。
 * 排序放在 SQL 里而不是内存里，是为了让界面拿到 Flow 即可直接渲染，
 * 也避免同一个界面在不同数据量下出现不一致的顺序。
 *
 * 主键唯一，因此**不需要** id 兜底排序来稳定相同日期的顺序 —— 一次查询里
 * 同一天只可能出现一行（这条不变量由表结构保证，不是靠约定）。
 *
 * ## 一天一行的保证
 * 日常写操作都以日期为键：upsert 只影响**同一天那一行**，delete 只删**同一天那一行**。
 * 唯一的例外是 [deleteAll]，它仅供备份导入的 REPLACE 策略在**显式事务内**调用；
 * 除此之外没有任何「按区间删」「批量写」的方法，让「绝不误伤其它日期」尽量成为
 * 接口层面的事实而不是调用方自律。
 * 同理，本 DAO 也**不碰** `cycle_records` 表（经期历史由 [CycleRecordDao] 独占）。
 */
@Dao
interface DailyLogDao {

    /** 观察全部每日记录，按日期升序；表内容变化时 Room 自动重新发出。 */
    @Query("SELECT * FROM daily_logs ORDER BY log_date_epoch_day ASC")
    fun observeAll(): Flow<List<DailyLogEntity>>

    /**
     * 观察 `[fromEpochDay, toEpochDay]` **闭区间**内的记录，按日期升序。
     * 用 `BETWEEN`（含两端）而不是 `>`/`<`，与领域层「闭区间」口径严格一致。
     * `fromEpochDay > toEpochDay` 时 SQL 天然返回空集（不需要在 Kotlin 侧特判）。
     */
    @Query(
        "SELECT * FROM daily_logs WHERE log_date_epoch_day BETWEEN :fromEpochDay AND :toEpochDay " +
            "ORDER BY log_date_epoch_day ASC",
    )
    fun observeBetween(fromEpochDay: Long, toEpochDay: Long): Flow<List<DailyLogEntity>>

    /** 按日期读取单条；不存在返回 `null`。 */
    @Query("SELECT * FROM daily_logs WHERE log_date_epoch_day = :epochDay LIMIT 1")
    suspend fun getByDate(epochDay: Long): DailyLogEntity?

    /**
     * 按主键（日期）插入或整行覆盖，**只影响同一天那一行**，不会新增第二行，
     * 也不会改动其它日期的行。
     *
     * ## 返回值不要当「成功标志」用
     * Room 的 `@Upsert` 在**插入**路径返回新行 rowId，在**更新**路径返回 `-1`。
     * 因为本表主键是调用方给的具体日期（不是自增），「第二次保存同一天」走的必然是
     * 更新路径，返回值恒为 `-1`。所以 -1 **不代表失败**，仓库层只用它做无意义的占位，
     * 真正的成功判据是「没有抛异常」。
     *
     * 保留 `Long` 返回类型是为了与 [CycleRecordDao.insert] 风格一致、并给将来
     * 「需要区分插入/覆盖」的场景留出口；当前没有调用方读取这个值。
     */
    @Upsert
    suspend fun upsert(entity: DailyLogEntity): Long

    /** 按日期删除，返回受影响行数（0 表示该日期本来没有记录，视为无操作成功）。 */
    @Query("DELETE FROM daily_logs WHERE log_date_epoch_day = :epochDay")
    suspend fun deleteByDate(epochDay: Long): Int

    /** 行数（= 记录过的天数）。用于打开数据库后做一次真实查询自检，以及界面判空。 */
    @Query("SELECT COUNT(*) FROM daily_logs")
    suspend fun count(): Int

    /** 一次性读取全部记录，按日期升序。供加密备份导出使用。 */
    @Query("SELECT * FROM daily_logs ORDER BY log_date_epoch_day ASC")
    suspend fun getAll(): List<DailyLogEntity>

    /**
     * 清空本表。**唯一调用方是备份导入的 REPLACE 策略**，且必须在
     * [androidx.room.withTransaction] 的同一个事务中与另外两张表一起调用。
     */
    @Query("DELETE FROM daily_logs")
    suspend fun deleteAll()
}
