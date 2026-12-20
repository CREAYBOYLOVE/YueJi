package com.xifei.cycle.ui.labels

import androidx.annotation.StringRes
import com.xifei.cycle.R
import com.xifei.cycle.domain.model.CareTipsFallbackReason
import com.xifei.cycle.domain.model.DailyLogValidationError
import com.xifei.cycle.domain.model.FlowLevel
import com.xifei.cycle.domain.model.MoodLevel
import com.xifei.cycle.domain.model.PainLevel

/**
 * 阶段 2 新增枚举 → 中文文案资源的映射。
 *
 * 与 [EnumLabels] 同样的约定：领域层只给枚举，UI 层在这一个文件里集中翻译，
 * `when` 表达式强制穷举，以后领域层新增枚举值会直接编译失败而不会静默漏文案。
 *
 * 注意 `labelRes` 是本包内的一族重载（Receiver 不同），Kotlin 一次
 * `import com.xifei.cycle.ui.labels.labelRes` 会导入全部重载，调用处按接收者类型解析。
 */

/** 经期流量。 */
@StringRes
fun FlowLevel.labelRes(): Int = when (this) {
    FlowLevel.SPOTTING -> R.string.dailylog_flow_spotting
    FlowLevel.LIGHT -> R.string.dailylog_flow_light
    FlowLevel.MEDIUM -> R.string.dailylog_flow_medium
    FlowLevel.HEAVY -> R.string.dailylog_flow_heavy
}

/** 疼痛程度。`NONE` 是「明确的没有疼痛」，与「未记录」是两件事，文案上必须区分。 */
@StringRes
fun PainLevel.labelRes(): Int = when (this) {
    PainLevel.NONE -> R.string.dailylog_pain_none
    PainLevel.MILD -> R.string.dailylog_pain_mild
    PainLevel.MODERATE -> R.string.dailylog_pain_moderate
    PainLevel.SEVERE -> R.string.dailylog_pain_severe
}

/** 情绪。 */
@StringRes
fun MoodLevel.labelRes(): Int = when (this) {
    MoodLevel.CALM -> R.string.dailylog_mood_calm
    MoodLevel.HAPPY -> R.string.dailylog_mood_happy
    MoodLevel.IRRITABLE -> R.string.dailylog_mood_irritable
    MoodLevel.ANXIOUS -> R.string.dailylog_mood_anxious
    MoodLevel.LOW -> R.string.dailylog_mood_low
}

/**
 * 每日记录的校验错误 → 文案。
 *
 * 四类错误**各自独立成句**，界面必须逐条展示，不允许合并成一句「保存失败」——
 * 用户需要知道具体要改哪一项。文案里不放参数：错误列表在 ViewModel 里是
 * `List<Int>`（资源 id），字数上限由备注输入框下方的 `n/500` 计数器承担。
 */
@StringRes
fun DailyLogValidationError.labelRes(): Int = when (this) {
    DailyLogValidationError.FUTURE_DATE -> R.string.dailylog_error_future_date
    DailyLogValidationError.NOTE_TOO_LONG -> R.string.dailylog_error_note_too_long
    DailyLogValidationError.SLEEP_OUT_OF_RANGE -> R.string.dailylog_error_sleep_out_of_range
    DailyLogValidationError.EMPTY_ENTRY -> R.string.dailylog_error_empty_entry
}

/** 注意事项回退原因 → 文案。回退时版本号显示「未知」，原因必须如实说明。 */
@StringRes
fun CareTipsFallbackReason.labelRes(): Int = when (this) {
    CareTipsFallbackReason.ASSET_MISSING -> R.string.caretips_fallback_asset_missing
    CareTipsFallbackReason.MALFORMED_JSON -> R.string.caretips_fallback_malformed_json
    CareTipsFallbackReason.EMPTY_CONTENT -> R.string.caretips_fallback_empty_content
}
