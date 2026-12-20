package com.xifei.cycle.domain.model

/**
 * 预测结果。所有日期均为「估算」，字段可空表示「当前没有足够依据，不给日期」。
 *
 * 硬约束（由单元测试守护）：
 * - 当 [confidence] == [ConfidenceLevel.INSUFFICIENT_DATA] 时，
 *   [nextPeriodStart]、[nextPeriodEnd]、[ovulationDate]、[fertileWindowStart]、
 *   [fertileWindowEnd] 必须全部为 null，不允许用默认 28 天等常量编造日期。
 */
data class CyclePrediction(
    /** 预计下次经期开始日。 */
    val nextPeriodStart: kotlinx.datetime.LocalDate? = null,
    /** 预计下次经期结束日（含）。 */
    val nextPeriodEnd: kotlinx.datetime.LocalDate? = null,
    /** 估算排卵日。 */
    val ovulationDate: kotlinx.datetime.LocalDate? = null,
    /** 易孕窗口起始日（含）。 */
    val fertileWindowStart: kotlinx.datetime.LocalDate? = null,
    /** 易孕窗口结束日（含）。 */
    val fertileWindowEnd: kotlinx.datetime.LocalDate? = null,
    /** 参与计算的已完成周期平均长度；无可用周期时为 null。 */
    val averageCycleLengthDays: Int? = null,
    /** 已记录经期的平均持续天数；无记录时为 null。 */
    val averagePeriodLengthDays: Int? = null,
    /** 实际参与平均值计算的完整周期数（经起点间隔数，已过滤异常值）。 */
    val completedCycles: Int = 0,
    /** 预测置信度。 */
    val confidence: ConfidenceLevel = ConfidenceLevel.INSUFFICIENT_DATA,
    /** 参考日期（通常是今天）所处的阶段；无法判断时为 null。 */
    val phaseOnReferenceDate: CyclePhase? = null,
    /** 参考日期是当前周期的第几天（从 1 开始）；无法判断时为 null。 */
    val cycleDayOnReferenceDate: Int? = null,
    /** 需要在界面上向用户解释的要点，UI 层负责翻译成文案。 */
    val notes: List<PredictionNote> = emptyList(),
)
