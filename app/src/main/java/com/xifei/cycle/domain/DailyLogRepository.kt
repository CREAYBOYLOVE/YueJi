package com.xifei.cycle.domain

import com.xifei.cycle.domain.model.DailyLog
import com.xifei.cycle.domain.model.DailyLogSaveResult
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate

/**
 * 每日记录仓库。UI 只依赖本接口，不直接接触 Room / SQLCipher。
 *
 * ## 核心不变量（实现必须全部满足）
 * 1. **一天最多一行**：唯一键是日期，[save] 是「按日期整行 upsert」，
 *    绝不追加第二行，也绝不触碰**其它日期**的行。
 * 2. **[save] 先校验后写入**：返回 [DailyLogSaveResult.Rejected] 时**零写入**。
 * 3. **本仓库绝不修改经期历史**（`cycle_records` 表）。两张表在同一个加密库文件里，
 *    但没有业务需要跨表写，任何跨表写都是 bug。
 * 4. **不注入示例数据**：列表 Flow 发出的就是数据库真实内容，为空就是空。
 *
 * ## 与 [CycleRepository] 的关系
 * 两者共用同一个 [androidx.room.RoomDatabase] 实例（同一个加密库），因此
 * 「写每日记录」与「写经期记录」在同一个 SQLite 连接池上串行，不存在锁竞争
 * 之外的一致性风险；两条写路径各自用一把 [kotlinx.coroutines.sync.Mutex] 串行化，
 * 互不阻塞（它们之间没有跨行的联合约束，不像经期记录要防重叠）。
 */
interface DailyLogRepository {

    /** 观察全部每日记录，按 [DailyLog.date] 升序。排序由 SQL 保证（见 DAO），此处不重排。 */
    fun observeAll(): Flow<List<DailyLog>>

    /**
     * 观察 `[from, to]` **闭区间**内的记录，按日期升序。
     *
     * `from > to` 时返回空列表（不抛异常，也不自动交换端点——静默纠正参数会掩盖调用方的 bug）。
     */
    fun observeBetween(from: LocalDate, to: LocalDate): Flow<List<DailyLog>>

    /** 读取某一天的记录；不存在返回 `null`（**不是**返回一条全空的 [DailyLog]）。 */
    suspend fun get(date: LocalDate): DailyLog?

    /**
     * 保存（按日期 upsert）一条记录。语义是**整行覆盖**：以传入的 [log] 为准，
     * 传 `null` 的字段就是「清空该项」，不做字段级合并。
     *
     * [DailyLog.updatedAtEpochMillis] 由实现覆盖为写盘时刻，调用方传什么都无所谓
     * （建议传 `0L`，不要为此在 UI 层再造一个时钟）。
     *
     * 校验项见 [com.xifei.cycle.domain.model.DailyLogValidationError]；
     * [DailyLogSaveResult.Rejected] 一定带非空 `errors`。
     */
    suspend fun save(log: DailyLog): DailyLogSaveResult

    /** 删除某一天的记录。`true` = 确实删掉了一行；`false` = 该日期本来没有记录（不是失败）。 */
    suspend fun delete(date: LocalDate): Boolean

    /** 总行数（= 记录过的天数）。 */
    suspend fun count(): Int
}
