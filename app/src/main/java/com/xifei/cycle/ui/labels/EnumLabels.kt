package com.xifei.cycle.ui.labels

import androidx.annotation.StringRes
import com.xifei.cycle.R
import com.xifei.cycle.data.StorageFailure
import com.xifei.cycle.domain.model.ConfidenceLevel
import com.xifei.cycle.domain.model.CyclePhase
import com.xifei.cycle.domain.model.PredictionNote
import com.xifei.cycle.domain.model.ValidationError

/**
 * 领域枚举 → 中文文案资源的唯一映射。
 *
 * 领域层只给枚举（见 PredictionNote / ValidationError 的注释），
 * UI 层在这一个文件里集中翻译，保证：
 * 1. 不会漏掉某个枚举分支（when 表达式强制穷举，新增枚举值会编译失败）；
 * 2. 文案不散落在各个 composable 里，以后做多语言只改这一处。
 */

@StringRes
fun CyclePhase.labelRes(): Int = when (this) {
    CyclePhase.MENSTRUAL -> R.string.phase_menstrual
    CyclePhase.FOLLICULAR -> R.string.phase_follicular
    CyclePhase.OVULATION -> R.string.phase_ovulation
    CyclePhase.LUTEAL -> R.string.phase_luteal
}

@StringRes
fun ConfidenceLevel.labelRes(): Int = when (this) {
    ConfidenceLevel.HIGH -> R.string.confidence_high
    ConfidenceLevel.MEDIUM -> R.string.confidence_medium
    ConfidenceLevel.LOW -> R.string.confidence_low
    ConfidenceLevel.INSUFFICIENT_DATA -> R.string.confidence_insufficient
}

@StringRes
fun PredictionNote.labelRes(): Int = when (this) {
    PredictionNote.NEED_MORE_RECORDS -> R.string.note_need_more_records
    PredictionNote.IRREGULAR_CYCLE -> R.string.note_irregular_cycle
    PredictionNote.PREDICTION_DATE_PASSED -> R.string.note_prediction_date_passed
    PredictionNote.DEFAULT_PERIOD_LENGTH_USED -> R.string.note_default_period_length_used
    PredictionNote.ESTIMATE_ONLY -> R.string.note_estimate_only
}

@StringRes
fun ValidationError.labelRes(): Int = when (this) {
    ValidationError.END_BEFORE_START -> R.string.record_error_end_before_start
    ValidationError.PERIOD_TOO_SHORT -> R.string.record_error_period_too_short
    ValidationError.PERIOD_TOO_LONG -> R.string.record_error_period_too_long
    ValidationError.FUTURE_DATE -> R.string.record_error_future_date
    ValidationError.OVERLAPS_EXISTING -> R.string.record_error_overlaps_existing
}

@StringRes
fun StorageFailure.labelRes(): Int = when (this) {
    StorageFailure.KEYSTORE_UNAVAILABLE -> R.string.storage_failure_keystore
    StorageFailure.KEY_UNWRAP_FAILED -> R.string.storage_failure_unwrap
    StorageFailure.DATABASE_OPEN_FAILED -> R.string.storage_failure_open
}

/**
 * 每种失败给一句**可执行**的建议。
 *
 * 刻意区分三者：只有 KEYSTORE_UNAVAILABLE 值得建议「重新打开应用」；
 * KEY_UNWRAP_FAILED 重开也没用（数据仍在但密钥解不开），
 * 所以绝不能说「重试」，也绝不提供清空按钮。
 */
@StringRes
fun StorageFailure.hintRes(): Int = when (this) {
    StorageFailure.KEYSTORE_UNAVAILABLE -> R.string.storage_hint_keystore
    StorageFailure.KEY_UNWRAP_FAILED -> R.string.storage_hint_unwrap
    StorageFailure.DATABASE_OPEN_FAILED -> R.string.storage_hint_open
}
