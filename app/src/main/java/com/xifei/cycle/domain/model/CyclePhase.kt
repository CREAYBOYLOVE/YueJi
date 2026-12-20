package com.xifei.cycle.domain.model

/**
 * 周期阶段。领域层只给出阶段枚举，具体颜色/文案/图标由 UI 层映射，
 * 避免把展示逻辑写进业务规则。
 */
enum class CyclePhase {
    /** 经期 */
    MENSTRUAL,

    /** 卵泡期 */
    FOLLICULAR,

    /** 排卵期 */
    OVULATION,

    /** 黄体期 */
    LUTEAL,
}
