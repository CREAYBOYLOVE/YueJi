package com.xifei.cycle.domain.backup

import com.xifei.cycle.domain.model.DailyLog
import com.xifei.cycle.domain.model.FlowLevel
import com.xifei.cycle.domain.model.MoodLevel
import com.xifei.cycle.domain.model.PainLevel
import kotlinx.datetime.LocalDate

/**
 * 生成**脱敏**的分享摘要。纯函数：只依赖入参，不读时钟、不读文件、不发 Intent，
 * 因此可以在 JVM 单测里直接调用。
 *
 * ## 默认口径
 * 只有「统计区间 / 有记录天数 / 流量分布（等级 + 天数）」。
 * [ShareOptions] 四个开关默认全 false，每个开关只控制自己那一段是否追加。
 *
 * ## 为什么不能顺手把密码、文件路径、加密材料拼进来
 * 这些值根本不在入参里 —— 这是接口层面的保证，不依赖调用方自觉。
 * 生成结果只是字符串，分享 Intent 由界面层自行构造。
 *
 * ## 空值语义
 * `null` 是「未记录」，一律不进分母，也不输出为「无/正常」（见 `DailyLog` 的约定）。
 */
fun buildShareSummary(
    logs: List<DailyLog>,
    from: LocalDate,
    to: LocalDate,
    options: ShareOptions = ShareOptions(),
): String {
    val inRange = logs.filter { it.date >= from && it.date <= to }.distinctBy { it.date }

    return buildString {
        appendLine("月迹分享摘要")
        appendLine("统计区间：$from 至 $to")
        appendLine("有记录天数：${inRange.size}")
        appendLine("流量分布：${distribution(inRange.mapNotNull { it.flow }, FlowLevel.entries) { levelName(it) }}")

        if (options.includePain) {
            appendLine("疼痛分布：${distribution(inRange.mapNotNull { it.pain }, PainLevel.entries) { levelName(it) }}")
        }
        if (options.includeMood) {
            appendLine("情绪分布：${distribution(inRange.mapNotNull { it.mood }, MoodLevel.entries) { levelName(it) }}")
        }
        if (options.includeSleep) {
            val sleeps = inRange.mapNotNull { it.sleepMinutes }
            if (sleeps.isEmpty()) {
                appendLine("睡眠：无记录")
            } else {
                val average = sleeps.sum() / sleeps.size
                appendLine("睡眠：已记录 ${sleeps.size} 天，平均 ${average / 60} 小时 ${average % 60} 分")
            }
        }
        if (options.includeNotes) {
            appendLine("备注：")
            val notes = inRange.filter { !it.note.isNullOrBlank() }
            if (notes.isEmpty()) {
                appendLine("无")
            } else {
                notes.forEach { log ->
                    // 压成单行：备注里的换行会破坏「一行一条」的可读性，也可能夹带诱导文本。
                    val oneLine = log.note!!.trim().replace('\r', ' ').replace('\n', ' ')
                    appendLine("- ${log.date} $oneLine")
                }
            }
        }
    }.trimEnd()
}

/** 按枚举声明顺序输出「名称 + 天数」；没有任何记录时输出「无」。不输出 0 天的等级。 */
private fun <T : Enum<T>> distribution(
    values: List<T>,
    order: List<T>,
    label: (T) -> String,
): String {
    if (values.isEmpty()) return "无"
    val counts = values.groupingBy { it }.eachCount()
    return order.filter { it in counts }.joinToString("、") { "${label(it)} ${counts[it]} 天" }
}

/** 中文展示名只在摘要这一处维护；不复用 UI 的 string resource，才能保持纯函数可 JVM 测试。 */
private fun levelName(level: Enum<*>): String = when (level) {
    FlowLevel.SPOTTING -> "点滴出血"
    FlowLevel.LIGHT -> "少量"
    FlowLevel.MEDIUM -> "中等"
    FlowLevel.HEAVY -> "大量"
    PainLevel.NONE -> "不痛"
    PainLevel.MILD -> "轻微"
    PainLevel.MODERATE -> "中等"
    PainLevel.SEVERE -> "严重"
    MoodLevel.CALM -> "平静"
    MoodLevel.HAPPY -> "愉快"
    MoodLevel.IRRITABLE -> "易怒"
    MoodLevel.ANXIOUS -> "焦虑"
    MoodLevel.LOW -> "低落"
    else -> level.name
}
