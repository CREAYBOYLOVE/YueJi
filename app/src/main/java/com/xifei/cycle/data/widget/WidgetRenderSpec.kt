package com.xifei.cycle.data.widget

/**
 * 小部件渲染层的**纯函数**：输入一次 [WidgetSnapshot]，输出每个 TextView 该设置的
 * 字符串资源名、格式化参数与可见性。不依赖 Context / RemoteViews / 资源 ID，
 * QA 可在 JVM 上直接断言（输入快照 → 输出文本 key + 可见性参数）。
 *
 * 所有 [WidgetText.stringKey] 都是 strings.xml 中已存在的资源名，见 [WidgetStringKeys]：
 * 阶段 / 置信度等级 / 流量值沿用既有三语 key；widget_* 专用文案由语言成员同步到 en/zh-rTW。
 * 解析交给 Receiver 用 `resources.getIdentifier` 完成。
 *
 * ## 两款小部件共用同一份 spec
 * - 4 格（widget_small）：phase / cycleDay / countdown / todayStatus
 * - 8 格（widget_medium）：上述全部 + flow / confidence / updated / disclaimer
 *
 * ## 不编造数据（硬约束）
 * LOCKED / ERROR / 数据不足（confidenceKey == null）时**只显示一条**「数据不足，去应用查看」，
 * 其余字段全部 GONE，绝不显示 0、假日期或假阶段。数据层对观察事实（如经期内的 cycleDay）
 * 仍照实保留在快照里，但小部件面积小、无法承载解释，渲染层统一保守处理。
 */

/**
 * 格式化参数。
 * - [Number]：「第 N 天 / 还有 N 天」的整数字；
 * - [LabelKey]：需要二次解析成文案的资源 key（如流量值 dailylog_flow_light）；
 * - [Literal]：已是最终文本、不得再按资源 key 解析（如 "09:41"）。
 */
sealed interface WidgetArg {
    data class Number(val value: Int) : WidgetArg
    data class LabelKey(val key: String) : WidgetArg
    data class Literal(val value: String) : WidgetArg
}

/** 单个 TextView 要设置的文本与可见性。纯数据。 */
data class WidgetText(
    /** strings.xml 资源名；null 表示不设置文本。 */
    val stringKey: String? = null,
    val args: List<WidgetArg> = emptyList(),
    val visible: Boolean = true,
)

/** 一次渲染所需的全部文本/可见性参数。 */
data class WidgetRenderSpec(
    val availability: WidgetAvailability,
    val phase: WidgetText,
    val cycleDay: WidgetText,
    val countdown: WidgetText,
    val todayStatus: WidgetText,
    val flow: WidgetText,
    val confidence: WidgetText,
    val updated: WidgetText,
    val disclaimer: WidgetText,
    /** LOCKED/ERROR 时承载唯一一条「数据不足，去应用查看」。READY 恒隐藏。 */
    val hint: WidgetText,
)

/** 全部引用到的 strings.xml 资源名，集中列出便于 QA 断言与三语同步。 */
object WidgetStringKeys {
    // —— 以下沿用既有三语资源，不重复造 key ——
    const val PHASE_MENSTRUAL = "phase_menstrual"
    const val PHASE_FOLLICULAR = "phase_follicular"
    const val PHASE_OVULATION = "phase_ovulation"
    const val PHASE_LUTEAL = "phase_luteal"
    const val CONFIDENCE_HIGH = "confidence_high"                 // "置信度：高"
    const val CONFIDENCE_MEDIUM = "confidence_medium"             // "置信度：中"
    const val CONFIDENCE_LOW = "confidence_low"                   // "置信度：低"
    const val CONFIDENCE_INSUFFICIENT = "confidence_insufficient" // "数据不足"
    const val FLOW_SPOTTING = "dailylog_flow_spotting"            // "点滴"
    const val FLOW_LIGHT = "dailylog_flow_light"                  // "少量"
    const val FLOW_MEDIUM = "dailylog_flow_medium"                // "中等"
    const val FLOW_HEAVY = "dailylog_flow_heavy"                  // "大量"

    // —— 以下为 values/strings.xml 新增的 widget_* 专用文案 ——
    const val WIDGET_INSUFFICIENT = "widget_data_insufficient"    // "数据不足，去应用查看"
    const val WIDGET_CYCLE_DAY = "widget_cycle_day"              // "周期第 %1$d 天"
    const val WIDGET_DAYS_UNTIL = "widget_days_until"            // "还有 %1$d 天"
    const val WIDGET_DAYS_PASSED = "widget_days_passed"          // "预计已过 %1$d 天"
    const val WIDGET_PERIOD_TODAY = "widget_period_today"        // "预计就是今天"
    const val WIDGET_TODAY_LOGGED = "widget_today_logged"        // "今日已记录"
    const val WIDGET_TODAY_NOT_LOGGED = "widget_today_not_logged" // "今日未记录"
    const val WIDGET_FLOW = "widget_flow_prefix"                  // "流量：%1$s"
    const val WIDGET_UPDATED = "widget_updated_at"               // "更新于 %1$s"
    const val WIDGET_DISCLAIMER = "widget_estimate_disclaimer"   // "估算，不用于避孕或诊断"
    /** 保留常量：hint 当前复用 WIDGET_INSUFFICIENT 一条即可，此键供将来拆分引导文案。 */
    const val WIDGET_GO_TO_APP = "widget_go_to_app"              // "去应用查看"
}

private fun hidden(): WidgetText = WidgetText(visible = false)

/** LOCKED / ERROR / 数据不足时的唯一可见字段：一条「数据不足，去应用查看」，其余全 GONE。 */
private fun insufficientSpec(availability: WidgetAvailability): WidgetRenderSpec = WidgetRenderSpec(
    availability = availability,
    phase = hidden(),
    cycleDay = hidden(),
    countdown = hidden(),
    todayStatus = hidden(),
    flow = hidden(),
    confidence = hidden(),
    updated = hidden(),
    disclaimer = hidden(),
    hint = WidgetText(stringKey = WidgetStringKeys.WIDGET_INSUFFICIENT),
)

/**
 * 由快照生成渲染规格。
 *
 * @param updatedHour 由 [WidgetSnapshot.generatedAtEpochMillis] 换得的本地小时（0-23），
 *  由 Receiver 计算后传入，使本函数可在 JVM 上用固定值单测。
 * @param updatedMinute 同上，本地分钟（0-59）。
 */
fun buildRenderSpec(
    snapshot: WidgetSnapshot,
    updatedHour: Int,
    updatedMinute: Int,
): WidgetRenderSpec {
    // 加密库打不开 / 取数异常 / 数据不足：只显示一条引导，其余全部隐藏。
    if (snapshot.availability != WidgetAvailability.READY || snapshot.confidenceKey == null) {
        return insufficientSpec(snapshot.availability)
    }

    // 走到这里 confidence != INSUFFICIENT_DATA，所有可展示字段都是真实取数结果。
    val phase = WidgetText(
        stringKey = snapshot.phaseLabelKey,
        visible = snapshot.phaseLabelKey != null,
    )
    val cycleDay = WidgetText(
        stringKey = WidgetStringKeys.WIDGET_CYCLE_DAY.takeIf { snapshot.cycleDay != null },
        args = snapshot.cycleDay?.let { listOf(WidgetArg.Number(it)) } ?: emptyList(),
        visible = snapshot.cycleDay != null,
    )
    val countdown = when {
        snapshot.daysUntilNextPeriod == null ->
            // 防御分支：confidence 非 INSUFFICIENT 却没日期，属异常状态，不猜日期。
            WidgetText(stringKey = WidgetStringKeys.WIDGET_INSUFFICIENT)
        snapshot.daysUntilNextPeriod == 0 ->
            WidgetText(stringKey = WidgetStringKeys.WIDGET_PERIOD_TODAY)
        snapshot.daysUntilNextPeriod!! > 0 ->
            WidgetText(
                stringKey = WidgetStringKeys.WIDGET_DAYS_UNTIL,
                args = listOf(WidgetArg.Number(snapshot.daysUntilNextPeriod!!)),
            )
        else ->
            WidgetText(
                stringKey = WidgetStringKeys.WIDGET_DAYS_PASSED,
                args = listOf(WidgetArg.Number(-snapshot.daysUntilNextPeriod!!)),
            )
    }
    val todayStatus = WidgetText(
        stringKey = if (snapshot.todayLogged) {
            WidgetStringKeys.WIDGET_TODAY_LOGGED
        } else {
            WidgetStringKeys.WIDGET_TODAY_NOT_LOGGED
        },
    )
    val flow = WidgetText(
        stringKey = WidgetStringKeys.WIDGET_FLOW.takeIf { snapshot.todayFlowLabelKey != null },
        args = snapshot.todayFlowLabelKey?.let { listOf(WidgetArg.LabelKey(it)) } ?: emptyList(),
        visible = snapshot.todayFlowLabelKey != null,
    )
    val confidence = WidgetText(
        stringKey = snapshot.confidenceKey ?: WidgetStringKeys.CONFIDENCE_INSUFFICIENT,
    )
    val updated = WidgetText(
        stringKey = WidgetStringKeys.WIDGET_UPDATED,
        args = listOf(WidgetArg.Literal(clockLabel(updatedHour, updatedMinute))),
    )
    val disclaimer = WidgetText(stringKey = WidgetStringKeys.WIDGET_DISCLAIMER)

    return WidgetRenderSpec(
        availability = WidgetAvailability.READY,
        phase = phase,
        cycleDay = cycleDay,
        countdown = countdown,
        todayStatus = todayStatus,
        flow = flow,
        confidence = confidence,
        updated = updated,
        disclaimer = disclaimer,
        hint = hidden(),
    )
}

/** "HH:mm" 纯格式化（不依赖 Android/locale），供「更新于 %1$s」占位符使用。 */
private fun clockLabel(hour: Int, minute: Int): String =
    "${hour.coerceIn(0, 23).toString().padStart(2, '0')}:${minute.coerceIn(0, 59).toString().padStart(2, '0')}"
