package com.xifei.cycle.domain.impl

import com.xifei.cycle.domain.ReminderRules
import com.xifei.cycle.domain.model.ConfidenceLevel
import com.xifei.cycle.domain.model.CyclePrediction
import com.xifei.cycle.domain.model.ReminderConfig
import kotlinx.datetime.LocalDate

/**
 * 一条已经算出来的提醒计划。
 *
 * 它描述的是**哪一天提醒**，不是「哪个毫秒」。毫秒由 `AlarmReminderScheduler` 用
 * 配置里的 `hour` / `minute` 与**当时**的系统时区换算 —— 时区换算需要 Android 环境，
 * 放在这里会让本类无法在 JVM 上单测（见 [ReminderPlanner] 的分工说明）。
 */
data class ReminderPlan(
    /** 提醒落在哪一天（= 预测开始日 - advanceDays）。 */
    val notifyDate: LocalDate,
    /** 预测的经期开始日，用于通知正文（「预计 M月d日 开始」）。 */
    val periodStartDate: LocalDate,
)

/** [ReminderPlanner.plan] 的结果。四种「不计划」的成因各自独立，界面文案也必须分开。 */
sealed interface ReminderPlanOutcome {

    /** 有计划：提醒日期确定，且没有过期。 */
    data class Planned(val plan: ReminderPlan) : ReminderPlanOutcome

    /** 用户把提醒关掉了（配置存在但 `enabled = false`）。 */
    data object Disabled : ReminderPlanOutcome

    /**
     * 预测不足，拿不到「预计经期开始日」→ **绝不编日期**。
     *
     * 触发条件：`confidence == INSUFFICIENT_DATA`、`nextPeriodStart == null`，
     * 或配置里的 `advanceDays` 越界（库里的脏数据）。
     */
    data object PredictionUnavailable : ReminderPlanOutcome

    /**
     * 算出来的提醒日期已经过去（例如预测就在今天，而配置是提前 3 天）→
     * **不再补发历史提醒**。补发一条「3 天前该提醒你」的通知没有任何用处，
     * 只会在用户刚打开应用时凭空弹一条过期消息。
     */
    data object AlreadyPassed : ReminderPlanOutcome
}

/**
 * 提醒日期推算：**纯函数、不依赖 Android、不读系统时钟**。
 *
 * 输入 `(config, prediction, today)` 相同 ⇒ 输出必然相同，因此可以完全用 JVM 单测守护，
 * 不需要 Robolectric，也不需要伪造 `System.currentTimeMillis()`。
 * 「今天」由调用方注入（调度器传 `NowProvider.today()`），本类内部**没有任何**时间读取。
 *
 * ## 规则（唯一事实源，改这里等于改产品行为）
 * 1. `enabled == false` → [ReminderPlanOutcome.Disabled]。
 * 2. `advanceDays` 不在 [ReminderRules.minAdvanceDays]..[ReminderRules.maxAdvanceDays]
 *    区间内，或 `confidence == INSUFFICIENT_DATA`，或 `nextPeriodStart == null`
 *    → [ReminderPlanOutcome.PredictionUnavailable]。**不出日期**：
 *    越界的配置只可能来自损坏的数据，宁可「这轮不提醒」，也不要按一个没被校验过的天数
 *    算出一个错误日期（错一天的提醒比没有提醒更糟）。
 * 3. `notifyDate = nextPeriodStart - advanceDays` 天。
 * 4. `notifyDate < today` → [ReminderPlanOutcome.AlreadyPassed]（**不补发**）。
 * 5. `notifyDate == today` → [ReminderPlanOutcome.Planned]（今天提醒）。
 *    至于「今天的那个时刻是否已经过去」不在这里判断 —— 那需要毫秒级时钟与时区，
 *    由调度器在注册闹钟前用 `triggerAt <= now` 判定（见 `AlarmReminderScheduler`）。
 * 6. `notifyDate > today` → [ReminderPlanOutcome.Planned]。
 *
 * ## 不得为了「有提醒可发」而放宽 confidence 判定
 * 即使只差一个完整周期就能预测，也不允许在这里用默认 28 天之类常量「补」一个日期。
 * 那会把「数据不足」的诚实结论换成一条看似确定的假提醒，而这个应用的全部价值就是
 * 「不编造结论」（见 `CyclePrediction` 的硬约束）。
 */
object ReminderPlanner {

    fun plan(
        config: ReminderConfig,
        prediction: CyclePrediction,
        today: LocalDate,
    ): ReminderPlanOutcome {
        if (!config.enabled) return ReminderPlanOutcome.Disabled

        if (config.advanceDays !in ReminderRules.minAdvanceDays..ReminderRules.maxAdvanceDays) {
            return ReminderPlanOutcome.PredictionUnavailable
        }
        // confidence 与 nextPeriodStart 都判：契约上两者同时成立，但预测结果可能由别处构造
        // （测试、将来的新算法），少判一条就会在「confidence 正常但没日期」时抛 NPE。
        if (prediction.confidence == ConfidenceLevel.INSUFFICIENT_DATA) {
            return ReminderPlanOutcome.PredictionUnavailable
        }
        val periodStart = prediction.nextPeriodStart ?: return ReminderPlanOutcome.PredictionUnavailable

        // 整天数平移只走 epoch day 运算：与 plus(DatePeriod) 等价，但不涉及时区/DST
        // （与 `DefaultCycleCalculator.plusDays` 保持同一种写法，避免两处日期算法语义漂移）。
        val notifyDate = LocalDate.fromEpochDays(periodStart.toEpochDays() - config.advanceDays)

        return when {
            notifyDate < today -> ReminderPlanOutcome.AlreadyPassed
            else -> ReminderPlanOutcome.Planned(
                ReminderPlan(notifyDate = notifyDate, periodStartDate = periodStart),
            )
        }
    }
}
