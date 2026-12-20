package com.xifei.cycle.ui.calendar

import com.xifei.cycle.domain.model.CyclePrediction
import com.xifei.cycle.domain.model.CycleRecord
import kotlinx.datetime.LocalDate

/**
 * 某一天在月历上的标记状态。
 *
 * 覆盖规则的唯一来源是领域层的 [CyclePrediction]：
 * 预测日期为 null（数据不足）时，这里自然不会有任何预测类标记，
 * 界面因此不可能「凭空」画出预计经期。本文件只是把区间判断写成一个纯函数，
 * 不做任何推测性补值。
 */
data class DayStatus(
    val isToday: Boolean = false,
    val isRecordedPeriod: Boolean = false,
    val isPredictedPeriod: Boolean = false,
    val isFertile: Boolean = false,
    val isOvulation: Boolean = false,
) {
    /** 是否带有任何经期相关标记（今天标记不计入）。 */
    val hasCycleMark: Boolean
        get() = isRecordedPeriod || isPredictedPeriod || isFertile || isOvulation
}

/** 纯函数：给定日期与预测结果，算出当天所有标记。区间均为闭区间。 */
fun dayStatusOf(
    date: LocalDate,
    today: LocalDate,
    records: List<CycleRecord>,
    prediction: CyclePrediction,
): DayStatus {
    // 与 RecordValidator 一致：比较前先把记录端点规范化为 (较早日, 较晚日)。
    // 应用自身写入的记录一定 endDate >= startDate（END_BEFORE_START 会被拒绝），
    // 但历史脏数据若出现反向区间，这里规范化后仍能正确标出这几天，
    // 而不是「静默地什么都不显示」——日历上漏标比标错更难被发现。
    val inRecordedPeriod = records.any { record ->
        val from = minOf(record.startDate, record.endDate)
        val to = maxOf(record.startDate, record.endDate)
        date >= from && date <= to
    }

    val predictedStart = prediction.nextPeriodStart
    val predictedEnd = prediction.nextPeriodEnd
    val inPredictedPeriod = predictedStart != null && predictedEnd != null &&
        date >= predictedStart && date <= predictedEnd

    val fertileStart = prediction.fertileWindowStart
    val fertileEnd = prediction.fertileWindowEnd
    val inFertileWindow = fertileStart != null && fertileEnd != null &&
        date >= fertileStart && date <= fertileEnd

    return DayStatus(
        isToday = date == today,
        isRecordedPeriod = inRecordedPeriod,
        isPredictedPeriod = inPredictedPeriod,
        isFertile = inFertileWindow,
        isOvulation = prediction.ovulationDate != null && prediction.ovulationDate == date,
    )
}
