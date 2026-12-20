package com.xifei.cycle.data

import com.xifei.cycle.data.local.ReminderConfigDao
import com.xifei.cycle.data.local.toDomain
import com.xifei.cycle.data.local.toEntity
import com.xifei.cycle.domain.ReminderRepository
import com.xifei.cycle.domain.ReminderRules
import com.xifei.cycle.domain.model.ReminderConfig
import com.xifei.cycle.domain.model.ReminderSaveResult
import com.xifei.cycle.domain.model.ReminderType
import com.xifei.cycle.domain.model.ReminderValidationError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * [ReminderRepository] 的 Room 实现。负责把「校验 + 写入」编排成一个不可分割的动作。
 *
 * ## 并发模型：一把 Mutex 覆盖全部写入口
 * 与 [CycleRepositoryImpl]、[DailyLogRepositoryImpl] 同一套前提：本应用是单进程、
 * 单 [androidx.room.RoomDatabase] 实例、单仓库实例（见 `AppContainer` 与
 * `DatabaseBootstrapper`），所以进程内一把 [Mutex] 就能把所有写入口串行化。
 *
 * 提醒配置本身没有跨行约束（一类型一行由主键保证），理论上不需要这把锁；
 * 仍然加锁的理由是让「校验 → 写 → 通知外部重建计划」这一串在 `save` 内表现为原子动作，
 * 不会出现「两个保存交错 → 两次重建计划基于不同的中间值」这种难以复现的状态。
 *
 * 锁只覆盖**本仓库**，不与另外两个仓库互斥 —— 三者写的是不同的表，之间没有联合约束。
 * 要跨表原子性应该用 Room 的 `@Transaction`，而不是加第二把进程内锁。
 *
 * ## 时间戳：为什么用 System.currentTimeMillis() 而不是 NowProvider
 * 与 [DailyLogRepositoryImpl] 完全相同的理由：[com.xifei.cycle.domain.NowProvider] 只回答
 * 「今天是哪一天」，没有毫秒精度，它存在是为了让日期计算可测试。
 * `updatedAtEpochMillis` 需要的是真实墙钟时刻，语义不同，不复用。
 * 一次写入只取一次时钟（不是每个字段各取一次），否则同一次保存里不同字段会拿到不同时刻。
 *
 * ## [onConfigChanged]：变更联动的唯一入口
 * 配置变化会改变「什么时候该提醒」，因此保存/删除成功后必须通知调度器重建计划。
 * 这里刻意**不**直接持有 `AlarmManager`：仓库只负责持久化，系统闹钟的注册/取消
 * 归 `com.xifei.cycle.data.reminder.ReminderScheduler`，否则「写库」与「排闹钟」
 * 会纠缠成一段无法单测的代码，且会让仓库在测试里意外触碰 Android 系统服务。
 *
 * 回调约定：**不得抛异常**，且必须快速返回（异步触发重建）。实现侧仍然用
 * `runCatching` 兜住，理由见 [notifyConfigChanged] —— 提醒重建失败绝不能反过来
 * 让「保存配置」失败，否则用户会看到「保存失败」但配置其实已经写进去了。
 */
class ReminderRepositoryImpl(
    private val dao: ReminderConfigDao,
    private val onConfigChanged: () -> Unit = {},
) : ReminderRepository {

    private val writeLock = Mutex()

    /** 观察某一类型的配置。排序不适用（最多一行），这里只做实体 → 领域映射（含未知类型降级）。 */
    override fun observe(type: ReminderType): Flow<ReminderConfig?> =
        dao.observe(type.name).map { entities -> entities.firstOrNull()?.toDomain() }

    override suspend fun get(type: ReminderType): ReminderConfig? = withContext(Dispatchers.IO) {
        dao.get(type.name)?.toDomain()
    }

    /**
     * 保存配置（按类型整行覆盖）。
     *
     * 校验顺序固定为 [ReminderValidationError.ADVANCE_DAYS_OUT_OF_RANGE] →
     * [ReminderValidationError.TIME_OUT_OF_RANGE]，两条都命中就都返回；
     * 校验失败**零写入**（校验在写入之前，且在锁内完成，不存在「校验通过后被人改了库」的窗口）。
     *
     * 时间戳由仓库统一赋值，覆盖调用方传的值：调用方（UI）没有可靠时钟。
     */
    override suspend fun save(config: ReminderConfig): ReminderSaveResult =
        writeLock.withLock<ReminderSaveResult> {
            withContext<ReminderSaveResult>(Dispatchers.IO) {
                val errors = validate(config)
                if (errors.isNotEmpty()) {
                    return@withContext ReminderSaveResult.Rejected(errors)
                }

                val stamped = config.copy(updatedAtEpochMillis = System.currentTimeMillis())
                // 返回值不参与判断（@Upsert 在更新路径返回 -1，不是失败）。真正的失败判据是抛异常。
                dao.upsert(stamped.toEntity())

                // 只有真的写进去了才通知重建：校验失败时计划不需要变。
                notifyConfigChanged()
                ReminderSaveResult.Saved(stamped)
            }
        }

    /**
     * 删除某一类型的配置。`true` = 确实删掉了一行；`false` = 本来就没有配置。
     * 两者都是成功，调用方不应把 `false` 当错误弹窗。
     *
     * 删除后同样通知重建：`Unconfigured` 与 `Disabled` 是两个不同的界面状态，
     * 而且旧的闹钟必须被撤销。
     */
    override suspend fun clear(type: ReminderType): Boolean = writeLock.withLock<Boolean> {
        withContext<Boolean>(Dispatchers.IO) {
            val deleted = dao.delete(type.name) > 0
            if (deleted) notifyConfigChanged()
            deleted
        }
    }

    private fun validate(config: ReminderConfig): List<ReminderValidationError> = buildList {
        if (config.advanceDays !in ReminderRules.minAdvanceDays..ReminderRules.maxAdvanceDays) {
            add(ReminderValidationError.ADVANCE_DAYS_OUT_OF_RANGE)
        }
        if (config.hour !in HOUR_RANGE || config.minute !in MINUTE_RANGE) {
            add(ReminderValidationError.TIME_OUT_OF_RANGE)
        }
    }

    /**
     * 通知外部「配置变了」。
     *
     * `runCatching` 是**有意**吞掉异常的：这一步只是「顺手重建闹钟」，
     * 而它失败的代价（这一次闹钟没更新）远小于「让用户以为保存失败」的代价 ——
     * 数据已经落库了，把异常抛出去只会让界面显示错误而数据库里却是新值。
     * 真正的调度失败会由调度器自己的 `planState`（`Failed(...)`）暴露出来。
     */
    private fun notifyConfigChanged() {
        runCatching { onConfigChanged() }
    }

    private companion object {
        val HOUR_RANGE = 0..23
        val MINUTE_RANGE = 0..59
    }
}
