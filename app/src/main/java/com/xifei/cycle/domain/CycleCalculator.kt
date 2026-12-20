package com.xifei.cycle.domain

import com.xifei.cycle.domain.model.CyclePrediction
import com.xifei.cycle.domain.model.CycleRecord
import kotlinx.datetime.LocalDate

/**
 * 周期预测。纯函数式：同样的 (records, today, rules) 必须得到同样的结果，
 * 因此可以完全用单元测试守护。
 *
 * 实现契约（[com.xifei.cycle.domain.impl.DefaultCycleCalculator] 必须严格遵守）：
 *
 * 1. 只统计 startDate 不晚于 today 的记录，再按 startDate 升序排序；重复或乱序输入不得导致异常。
 * 2. 相邻记录起点间隔 = later.startDate - earlier.startDate（天数）。
 *    仅保留落在 [CycleRules.minPlausibleCycleDays]..[CycleRules.maxPlausibleCycleDays]
 *    区间内的间隔参与统计（异常间隔被剔除，不参与平均，也不报错）。
 * 3. averageCycleLengthDays = 保留间隔的四舍五入平均值；无保留间隔时为 null。
 * 4. averagePeriodLengthDays = 全部记录 durationDays 的四舍五入平均值；
 *    无记录时为 null，并附加 [com.xifei.cycle.domain.model.PredictionNote.DEFAULT_PERIOD_LENGTH_USED]。
 * 5. 若完整周期数 < [CycleRules.minCompletedCyclesForPrediction]：
 *    confidence = INSUFFICIENT_DATA，所有日期字段为 null，
 *    notes 含 NEED_MORE_RECORDS。禁止用默认 28 天等常量补出日期。
 * 6. 否则以「最近一条记录的 startDate」为基准：
 *    nextPeriodStart = 基准 + averageCycleLengthDays
 *    nextPeriodEnd   = nextPeriodStart + (periodLength - 1)
 *    ovulationDate   = nextPeriodStart - lutealPhaseDays
 *    fertileWindow   = [ovulation - daysBefore, ovulation + daysAfter]
 * 7. 若 nextPeriodStart + overdueGraceDays < today，附加 PREDICTION_DATE_PASSED
 *    并下调一级置信度（不低于 LOW），日期保留以便界面显示「预计已过 N 天」。
 * 8. 置信度阶梯：间隔数 >= highConfidenceMinCycles → HIGH，
 *    >= mediumConfidenceMinCycles → MEDIUM，否则 LOW；
 *    spread = (max - min) 间隔，spread > regularSpreadToleranceDays 时
 *    附加 IRREGULAR_CYCLE 并下调一级。
 * 9. phaseOnReferenceDate / cycleDayOnReferenceDate —— 必须区分「观察到的事实」与「推断」：
 *    - today 落在某条记录区间内（闭区间）→ MENSTRUAL，cycleDay = today - 该记录 startDate + 1。
 *      这是直接观察到的事实，**即使置信度为 INSUFFICIENT_DATA 也照常给出**。
 *    - 否则，若 confidence == INSUFFICIENT_DATA（完整周期数不足）→ 两者**都为 null**。
 *      理由：「黄体期」「周期第 30 天」都依赖"平均周期"这个推断量，用一个样本推出来的阶段
 *      会与界面上的「记录不足，暂不预测」直接矛盾，等于用确定语气包装不确定结论。
 *    - 否则 cycleDay = today - 最近一条记录 startDate + 1，并按平均周期划分阶段：
 *      cycleDay <= periodLength → MENSTRUAL；
 *      cycleDay < (averageCycleLength - lutealPhaseDays) → FOLLICULAR；
 *      cycleDay <= (averageCycleLength - lutealPhaseDays + fertileWindowDaysAfterOvulation) → OVULATION；
 *      其余 → LUTEAL。
 *    - today 早于最近一条记录（理论上不允许出现）→ 两者均为 null。
 * 10. 结果永远附加 ESTIMATE_ONLY，界面必须显示「估算，不用于避孕或诊断」类说明。
 */
interface CycleCalculator {
    fun calculate(records: List<CycleRecord>, today: LocalDate): CyclePrediction
}
