package com.xifei.cycle.data.reminder

import kotlinx.coroutines.flow.StateFlow
import kotlinx.datetime.LocalDate

/**
 * 提醒计划的**真实状态**，供界面展示（「会提醒 / 不会提醒，为什么」）。
 *
 * 为什么不复用 `domain.impl.ReminderPlanOutcome`：那是纯函数的结果（只有 4 种，
 * 且不含系统层面的失败），而这里的 7 种里有一半是**系统状态**（权限、闹钟是否注册成功），
 * 领域层不该知道 `AlarmManager` / 通知权限的存在。两者的映射在
 * `AlarmReminderScheduler` 里完成，`Planned` 之外的分支一一对应。
 *
 * 界面文案要求：**每一种都要有独立文案**，不允许把 `PermissionMissing` / `Failed`
 * 和 `PredictionUnavailable` 混成一句「暂无提醒」—— 用户只有知道原因才能去修
 * （去开权限 / 去补记录 / 什么都不用做）。
 */
sealed interface ReminderPlanState {

    /** 用户从未设置提醒（表里没有这一类型的配置）。 */
    data object Unconfigured : ReminderPlanState

    /** 用户把提醒关掉了（配置存在且 `enabled = false`）。与 [Unconfigured] 是两个不同的界面状态。 */
    data object Disabled : ReminderPlanState

    /** 预测不足，暂不提醒（`confidence == INSUFFICIENT_DATA` 或拿不到预计开始日）。**绝不编日期**。 */
    data object PredictionUnavailable : ReminderPlanState

    /**
     * 本期的提醒时间已经过去（预测太近，减去提前天数后落在今天之前；或落在今天但时刻已过）。
     * **不补发历史提醒**。
     *
     * 注意它包含两种现实情况，界面文案应能同时覆盖：
     * 1. 通知**刚刚发过**（闹钟送达 → 接收器投递 → 再重建计划时算到这里）；
     * 2. 用户是事后才打开应用/才打开提醒，这一期确实错过了。
     * 建议文案用中性表述（如「本期提醒时间已过」），不要写成「提醒失败」或「已提醒」。
     */
    data object AlreadyPassed : ReminderPlanState

    /**
     * 有提醒可发，但系统层面发不出来：通知被用户关闭、或 Android 13+ 未授予
     * `POST_NOTIFICATIONS`。
     *
     * 它**优先于** [Scheduled] 展示：明明发不出去却显示「已设置提醒」是最坏的骗人方式。
     */
    data object PermissionMissing : ReminderPlanState

    /**
     * 闹钟已经成功注册。
     *
     * [notifyAtEpochMillis] 是**实际注册给系统**的触发时刻（UTC 毫秒），
     * [notifyDate] / [periodStartDate] 是日期语义，供界面显示「将在 M月d日 提醒」。
     * 注意闹钟是**非精确**的：实际送达可能比 [notifyAtEpochMillis] 晚最多
     * `ReminderRules.alarmWindowMillis`，界面文案不要写成「9:00 整」这种精确承诺。
     */
    data class Scheduled(
        val notifyAtEpochMillis: Long,
        val notifyDate: LocalDate,
        val periodStartDate: LocalDate,
    ) : ReminderPlanState

    /** 计划失败。[reason] 决定界面文案；**绝不允许把失败当成功**（不静默伪造 [Scheduled]）。 */
    data class Failed(val reason: ReminderFailureReason) : ReminderPlanState
}

/** 计划失败的具体原因。领域不带文案，UI 负责翻译（与校验错误同一套约定）。 */
enum class ReminderFailureReason {

    /** 系统拒绝注册闹钟（例如应用被限制后台、`AlarmManager` 返回失败 / 抛 SecurityException）。 */
    ALARM_REJECTED,

    /** 读配置 / 读记录 / 算日期 / 注册闹钟的过程中抛了未预期的异常。 */
    SCHEDULE_EXCEPTION,

    /**
     * 通知投递失败（`notify` 抛 SecurityException 等）。
     *
     * 诚实说明：**当前没有分支产出它** —— 投递发生在 `ReminderReceiver` 里，
     * 那一刻没有「能写状态」的载体（`ReminderScheduler` 接口没有上报入口）。
     * 保留这个值是为了让「投递失败」与「注册失败」在契约上分开：
     * 将来若要把它暴露到界面，正确做法是给调度器加一个上报入口
     * （或把投递收进调度器内部），**不要**把它混进 [SCHEDULE_EXCEPTION]
     * —— 两者的用户可行动作完全不同（一个去开权限/检查通知渠道，一个是内部故障）。
     */
    NOTIFICATION_POST_FAILED,
}

/**
 * 提醒调度器。**接口在这里，实现只用非精确闹钟**（见 `AlarmReminderScheduler`）。
 *
 * 生命周期：由 `AppContainer` 持有唯一实例，跨 Activity 重建存活。
 * 所有方法都可以从任意线程调用；实现内部自己切 IO 并用锁串行化，
 * 因此「保存配置」与「记录经期」同时触发重建也不会产生两条闹钟。
 *
 * ## 为什么不让界面直接碰 AlarmManager
 * 闹钟注册依赖三个东西：配置（Room）、预测（`CycleCalculator` + 全部经期记录）、
 * 系统权限。任何一处判断写错都会表现为「该响没响」或「重复响」，而这类 bug
 * 只有把逻辑收在一个可单测的地方才查得出来。界面只读 [planState] 并展示。
 */
interface ReminderScheduler {

    /** 当前计划状态。首次 [reschedule] 之前是 [ReminderPlanState.Unconfigured]（见实现说明）。 */
    fun planState(): StateFlow<ReminderPlanState>

    /**
     * 取消旧计划 + 按最新配置与最新预测重建。
     *
     * 返回并写入 [planState] 的**最新状态**（调用方不需要再读一次 Flow）。
     * 实现**不得**把异常吞成「已计划」：无法注册时必须返回 `Failed(...)`。
     * 幂等：重复调用只会得到同一个结果，不会注册两条闹钟。
     */
    suspend fun reschedule(): ReminderPlanState

    /**
     * 只撤销系统闹钟，不动配置，也**不改** [planState]。
     *
     * 语义刻意收窄：`cancel()` 回答的是「把注册过的闹钟撤掉」，
     * 而「撤掉之后该显示什么状态」取决于配置（`Unconfigured` / `Disabled` / ...），
     * 那只有 `reschedule()` 能算出来。需要状态准确时请调用 `reschedule()`。
     */
    suspend fun cancel()
}
