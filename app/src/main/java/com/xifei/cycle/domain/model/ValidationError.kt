package com.xifei.cycle.domain.model

/**
 * 记录校验失败的原因。领域层只给枚举，UI 层负责翻译成可读文案。
 */
enum class ValidationError {
    /** 结束日期早于开始日期。 */
    END_BEFORE_START,

    /** 经期持续天数低于下限。 */
    PERIOD_TOO_SHORT,

    /** 经期持续天数超过上限（更可能是记录错误）。 */
    PERIOD_TOO_LONG,

    /** 日期晚于允许的未来范围。 */
    FUTURE_DATE,

    /** 与已有记录的时间段重叠。 */
    OVERLAPS_EXISTING,
}

/** 保存结果。校验与写入在同一事务路径内完成，UI 只需处理这两种结果。 */
sealed interface SaveResult {
    data class Saved(val record: CycleRecord) : SaveResult

    data class Rejected(val errors: List<ValidationError>) : SaveResult
}
