package com.xifei.cycle.domain

/**
 * 所有可调业务参数集中在这里，禁止把 28、14、5 之类的数字散落到 UI 或算法分支里。
 *
 * 这些是「经验默认值」，不是医学标准；调整它们必须同步更新单元测试。
 */
data class CycleRules(
    /** 无任何记录时用于展示的经期长度默认值（不会用于编造预测日期）。 */
    val defaultPeriodLengthDays: Int = 5,

    /** 黄体期长度，用于由「下次经期开始日」反推排卵日。 */
    val lutealPhaseDays: Int = 14,

    /** 易孕窗口在排卵日之前的天数。 */
    val fertileWindowDaysBeforeOvulation: Int = 5,

    /** 易孕窗口在排卵日之后的天数。 */
    val fertileWindowDaysAfterOvulation: Int = 1,

    /** 参与统计的最短合理周期长度，短于该值的间隔视为记录错误并剔除。 */
    val minPlausibleCycleDays: Int = 15,

    /** 参与统计的最长合理周期长度，长于该值的间隔视为记录错误并剔除。 */
    val maxPlausibleCycleDays: Int = 60,

    /** 单次经期允许的最短天数。 */
    val minRecordedPeriodDays: Int = 1,

    /** 单次经期允许的最长天数。 */
    val maxRecordedPeriodDays: Int = 15,

    /** 给出预测所需的最少完整周期数；不足则不给任何具体日期。 */
    val minCompletedCyclesForPrediction: Int = 2,

    /** 达到该周期数可获得 MEDIUM 置信度。 */
    val mediumConfidenceMinCycles: Int = 3,

    /** 达到该周期数可获得 HIGH 置信度（还需波动足够小）。 */
    val highConfidenceMinCycles: Int = 6,

    /** 允许的周期波动幅度（最长间隔 - 最短间隔），超过即视为不规律。 */
    val regularSpreadToleranceDays: Int = 7,

    /** 预计经期日过去多少天后仍算「已过期」提示的宽限。0 表示次日即提示。 */
    val overdueGraceDays: Int = 0,

    /**
     * 允许预先登记经期的最远未来天数（从「今天」起算，含今天）。
     *
     * 产品决定：用户在经期开始时希望能一次性把未来几天的记录登记好，
     * 因此从原来的 0（禁止未来）放宽到 30 天 —— 足以覆盖一次经期（通常 ≤ 7 天）
     * 并留出提前登记的余量，同时不开放到无限未来，避免预测被随意污染。
     * 保存链路的放行/拦截由 [com.xifei.cycle.domain.impl.RecordValidator] 按本值判定。
     */
    val maxFutureDaysAllowed: Int = 30,
) {
    companion object {
        val Default: CycleRules = CycleRules()
    }
}
