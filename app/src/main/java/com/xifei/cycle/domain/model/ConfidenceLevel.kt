package com.xifei.cycle.domain.model

/**
 * 预测置信度。它描述的是「这次预测有多可信」，不是医学结论。
 *
 * 判定规则由 [com.xifei.cycle.domain.impl.DefaultCycleCalculator] 依据
 * [com.xifei.cycle.domain.CycleRules] 计算，等级从高到低：
 * HIGH > MEDIUM > LOW > INSUFFICIENT_DATA。
 */
enum class ConfidenceLevel {
    /** 历史数据不足以给出任何具体日期。此时预测结果中的日期字段必须为 null。 */
    INSUFFICIENT_DATA,

    /** 有预测值，但样本少或周期波动大，仅可作模糊参考。 */
    LOW,

    /** 有一定历史支撑的估算。 */
    MEDIUM,

    /** 样本量足够且波动小。仍然是估算，不能用于避孕或医学判断。 */
    HIGH,
}
