package com.xifei.cycle.data

import com.xifei.cycle.data.local.DailyLogDao
import com.xifei.cycle.data.local.toDomain
import com.xifei.cycle.data.local.toEntity
import com.xifei.cycle.domain.DailyLogRepository
import com.xifei.cycle.domain.NowProvider
import com.xifei.cycle.domain.impl.DefaultDailyLogValidator
import com.xifei.cycle.domain.model.DailyLog
import com.xifei.cycle.domain.model.DailyLogSaveResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

/**
 * [DailyLogRepository] 的 Room 实现。负责把「校验 + 写入」编排成一个不可分割的动作。
 *
 * ## 并发模型：一把 Mutex 覆盖全部写入口
 * 与 [CycleRepositoryImpl] 同一套前提：本应用是单进程、单 [androidx.room.RoomDatabase]
 * 实例、单仓库实例（见 `AppContainer` 与 `DatabaseBootstrapper`），
 * 所以进程内一把 [Mutex] 就能把所有写入口串行化。
 *
 * 每日记录**没有**跨行约束（一天一行由主键保证），理论上不需要这把锁；
 * 仍然加锁的理由是：
 * - 让「读→校验→写」在 `save` 内表现为原子动作，将来若加入「保存前要读旧值做合并」
 *   之类的规则，不会因为忘了加锁而变成竞态；
 * - 让 [save] 与 [delete] 之间有确定的先后顺序（同一秒内的「保存后删除」不会因为
 *   调度顺序而产生两种结果）。
 *
 * 锁只覆盖**本仓库**，不与 [CycleRepositoryImpl] 的锁互斥 —— 两者写的是不同的表、
 * 之间没有联合约束，互相阻塞只会让保存变慢，不会换来任何正确性。
 * 要跨表原子性的话应该用 Room 的 `@Transaction`，而不是加第二把进程内锁。
 *
 * ## 时间戳：为什么用 System.currentTimeMillis() 而不是 NowProvider
 * [NowProvider] 只回答「今天是哪一天」，没有毫秒精度 —— 它是为了让日期计算可测试而存在的。
 * `updatedAtEpochMillis` 需要的是真实的墙钟时刻，语义不同，所以不复用它。
 * 全 `data` 层只有这一处读取墙钟时间，且**在 IO 线程上取一次**后复用（不是每个字段各取一次，
 * 否则同一次保存里不同字段会拿到不同时刻，测试里表现为偶发的「时间戳不一致」）。
 *
 * 代价：`updatedAtEpochMillis` 不可注入，测试只能断言「> 0 且单调不减」，
 * 不能断言精确值。如果将来需要精确断言，应在这里加一个 `() -> Long` 参数
 * （默认 `System::currentTimeMillis`），而不是把它挪到调用方。
 */
class DailyLogRepositoryImpl(
    private val dao: DailyLogDao,
    private val validator: DefaultDailyLogValidator = DefaultDailyLogValidator(),
    private val nowProvider: NowProvider = SystemNowProvider(),
    /** 每日记录真正落库/删除后的联动回调（刷新桌面小部件的今日状态）。默认空实现，不改变既有调用方。 */
    private val onDailyLogsChanged: () -> Unit = {},
) : DailyLogRepository {

    private val writeLock = Mutex()

    /**
     * 观察全部记录。排序（`log_date_epoch_day ASC`）由 SQL 保证，
     * 这里只做实体 → 领域模型的映射，不重新排序（避免两处排序规则漂移）。
     */
    override fun observeAll(): Flow<List<DailyLog>> =
        dao.observeAll().map { entities -> entities.map { it.toDomain() } }

    /**
     * 观察闭区间内的记录。端点转换（[LocalDate] → epoch day）在这里做，
     * 让 DAO 只认整数、不依赖 kotlinx-datetime。
     * `from > to` 时 DAO 的 `BETWEEN` 天然返回空集，此处不特判（不静默交换端点）。
     */
    override fun observeBetween(from: LocalDate, to: LocalDate): Flow<List<DailyLog>> =
        dao.observeBetween(
            fromEpochDay = from.toEpochDays().toLong(),
            toEpochDay = to.toEpochDays().toLong(),
        ).map { entities -> entities.map { it.toDomain() } }

    override suspend fun get(date: LocalDate): DailyLog? = withContext(Dispatchers.IO) {
        dao.getByDate(date.toEpochDays().toLong())?.toDomain()
    }

    /**
     * 保存（按日期整行 upsert）。
     *
     * 语义是**整行覆盖**：以传入的 [log] 为准，`null` 字段即「清空该项」，
     * 不与库里旧值做字段级合并。
     *
     * 只写 `daily_logs` 里**那一天那一行**：DAO 的 upsert 以日期为主键，
     * 不可能新增第二行，也不可能改动其它日期。**绝不触碰 `cycle_records`**。
     *
     * 校验失败返回 [DailyLogSaveResult.Rejected] 且**零写入**（校验在写入之前，
     * 且在锁内完成，因此不存在「校验通过后被人改了库」的窗口）。
     */
    override suspend fun save(log: DailyLog): DailyLogSaveResult =
        writeLock.withLock<DailyLogSaveResult> {
            withContext<DailyLogSaveResult>(Dispatchers.IO) {
                // 时间戳由仓库统一赋值，覆盖调用方传的值：调用方（UI）没有可靠时钟，
                // 让它自己造一个只会引入「两个时钟不一致」的问题。
                // 只取一次，整条记录共用。
                val stamped = log.copy(updatedAtEpochMillis = System.currentTimeMillis())

                val errors = validator.validate(stamped, nowProvider.today())
                if (errors.isNotEmpty()) {
                    return@withContext DailyLogSaveResult.Rejected(errors)
                }

                // 返回值不参与判断：@Upsert 在「更新已有行」的路径上返回 -1（不是失败），
                // 而本表主键是调用方给的日期，第二次保存同一天必然走更新路径。
                // 真正的失败判据是「抛异常」。详见 DailyLogDao.upsert 的 KDoc。
                dao.upsert(stamped.toEntity())

                // 真正落库后才联动刷新；回调失败绝不能把「保存成功」变成失败。
                runCatching { onDailyLogsChanged() }.let { }

                // 回传落库后的实际内容（含真实时间戳），供界面显示「最后更新于…」。
                DailyLogSaveResult.Saved(stamped)
            }
        }

    /**
     * 删除某一天的记录。`true` = 确实删掉了一行；`false` = 该日期本来没有记录。
     * 两者都是成功，调用方不应把 `false` 当错误弹窗。
     */
    override suspend fun delete(date: LocalDate): Boolean = writeLock.withLock<Boolean> {
        withContext<Boolean>(Dispatchers.IO) {
            val deleted = dao.deleteByDate(date.toEpochDays().toLong()) > 0
            // 「本来就没有记录」不算变化，不触发刷新。
            if (deleted) runCatching { onDailyLogsChanged() }.let { }
            deleted
        }
    }

    override suspend fun count(): Int = withContext(Dispatchers.IO) { dao.count() }
}
