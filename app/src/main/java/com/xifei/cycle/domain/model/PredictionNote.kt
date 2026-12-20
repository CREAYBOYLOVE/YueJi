package com.xifei.cycle.domain.model

/**
 * 预测结果需要向用户解释的要点。领域层只给枚举，文案由 UI 层映射，
 * 便于以后做多语言，也保证业务规则不被文案污染。
 */
enum class PredictionNote {
    /** 历史记录不足，未给出具体日期。 */
    NEED_MORE_RECORDS,

    /** 周期波动较大，预测可信度已下调。 */
    IRREGULAR_CYCLE,

    /** 预计的下次经期日期已经过去，可能尚未记录本次经期。 */
    PREDICTION_DATE_PASSED,

    /** 没有经期记录，持续天数使用了默认值。 */
    DEFAULT_PERIOD_LENGTH_USED,

    /** 结果只是基于历史平均值的估算，不是医学判断。 */
    ESTIMATE_ONLY,
}
