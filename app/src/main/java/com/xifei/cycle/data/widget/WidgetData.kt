package com.xifei.cycle.data.widget

import com.xifei.cycle.domain.model.ConfidenceLevel
import com.xifei.cycle.domain.model.CyclePhase
import com.xifei.cycle.domain.model.CyclePrediction
import com.xifei.cycle.domain.model.DailyLog
import com.xifei.cycle.domain.model.FlowLevel
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil

/**
 * 小部件的一次真实快照。所有可空字段都表示「没有依据」而不是「0」。
 *
 * 这是 data 层的纯数据模型：不依赖 Android、不依赖 Context，可在 JVM 单元测试中直接构造。
 * [availability] 决定界面能否使用其余字段：
 * - [WidgetAvailability.READY]：其余字段来自这次真实取数与真实预测；
 * - [WidgetAvailability.LOCKED] / [WidgetAvailability.ERROR]：其余可空字段一律为 null、
 *   [todayLogged] 为 false。界面**必须**显示「去应用查看」，
 *   绝不能把 null 渲染成 0、编造日期或编造阶段。
 *
 * [generatedAtEpochMillis] 是墙钟时刻（epoch 毫秒），供界面显示「更新于 HH:mm」——
 * 它只表示「这次快照是什么时候取的」，与预测日期无关；LOCKED/ERROR 时依然有效。
 */
data class WidgetSnapshot(
    val generatedAtEpochMillis: Long,
    /** 阶段名字符串资源 key，如 "phase_menstrual"；null=无法判断。 */
    val phaseLabelKey: String?,
    /** 周期第几天；null=数据不足。 */
    val cycleDay: Int?,
    /** 距下次经期天数（负数=已过）；null=无法预测。 */
    val daysUntilNextPeriod: Int?,
    /** 今天是否已有每日记录（真实查询）；LOCKED/ERROR 时为 false，不代表「没记录」。 */
    val todayLogged: Boolean,
    /** 今日流量标签 key；null=没填（或今天没有记录）。 */
    val todayFlowLabelKey: String?,
    /** 置信度 key；null=数据不足。 */
    val confidenceKey: String?,
    val availability: WidgetAvailability,
)

/**
 * 快照可用性。
 *
 * - [READY]：加密库已打开，字段来自真实查询与真实预测。
 * - [LOCKED]：加密库打不开 / 密钥不可用（对应 `StorageState.Unavailable`）。
 * - [ERROR]：其它异常（DAO 读失败、计算器抛错、状态矛盾等）。
 *
 * LOCKED 与 ERROR 对界面是同一套表现（「去应用查看」）；分开是为了诊断与将来细分提示，
 * 界面侧不得据此编造任何内容。
 */
enum class WidgetAvailability { READY, LOCKED, ERROR }

/**
 * 由一次真实预测 + 今日记录 → 小部件快照的**纯函数**（不读时钟、不碰 Context、不发 IO）。
 *
 * 字段映射规则（QA 单测的断言点）：
 * - [WidgetSnapshot.phaseLabelKey]：照实取 [CyclePrediction.phaseOnReferenceDate]；
 *   数据不足但今天落在经期区间内时计算器仍会给 MENSTRUAL，照用不误；无阶段则 null。
 * - [WidgetSnapshot.cycleDay]：照实取 [CyclePrediction.cycleDayOnReferenceDate]，
 *   不为「数据不足」擅自清零，也不自行补算。
 * - [WidgetSnapshot.daysUntilNextPeriod]：仅当置信度不是
 *   [ConfidenceLevel.INSUFFICIENT_DATA] 且 [CyclePrediction.nextPeriodStart] 非空时，
 *   用 `today.daysUntil(nextPeriodStart)` 计算；其余一律 null。
 *   显式判 INSUFFICIENT_DATA 是防御：即使有人传入「数据不足却带日期」的矛盾预测，
 *   也绝不把不可信日期暴露给界面；计算器本身已保证这种预测不会出现（契约 5）。
 * - [WidgetSnapshot.todayLogged]：[todayLog] 非 null 即 true（真实查询的结果）。
 * - [WidgetSnapshot.todayFlowLabelKey]：今日记录里 flow 非 null 才映射；没填就是 null，
 *   且 null 不等于「无出血」（见 [DailyLog] 的约定）。
 * - [WidgetSnapshot.confidenceKey]：INSUFFICIENT_DATA → null（表示数据不足），其余逐级映射。
 * - [WidgetSnapshot.availability]：本函数只在取数成功路径被调用，恒为 [WidgetAvailability.READY]。
 *
 * @param generatedAt 由调用方取一次墙钟时间传入（epoch 毫秒），保证同一次快照各字段共用同一时刻。
 */
fun buildSnapshot(
    prediction: CyclePrediction,
    todayLog: DailyLog?,
    today: LocalDate,
    generatedAt: Long,
): WidgetSnapshot {
    val daysUntilNextPeriod =
        if (prediction.confidence == ConfidenceLevel.INSUFFICIENT_DATA) {
            null
        } else {
            prediction.nextPeriodStart?.let { today.daysUntil(it) }
        }
    return WidgetSnapshot(
        generatedAtEpochMillis = generatedAt,
        phaseLabelKey = prediction.phaseOnReferenceDate?.let(::widgetPhaseKey),
        cycleDay = prediction.cycleDayOnReferenceDate,
        daysUntilNextPeriod = daysUntilNextPeriod,
        todayLogged = todayLog != null,
        todayFlowLabelKey = todayLog?.flow?.let(::widgetFlowKey),
        confidenceKey = widgetConfidenceKey(prediction.confidence),
        availability = WidgetAvailability.READY,
    )
}

/**
 * 阶段 → strings 资源名。命名与 `ui/labels/EnumLabels.kt` 的 `CyclePhase.labelRes()` 一致，
 * 即 strings.xml 中真实存在的 `phase_*`。UI 可用
 * `context.resources.getIdentifier(key, "string", context.packageName)` 解析，
 * 或复用 [WidgetDataProvider.resolveLabel]，避免另造一套 key。
 */
private fun widgetPhaseKey(phase: CyclePhase): String = when (phase) {
    CyclePhase.MENSTRUAL -> "phase_menstrual"
    CyclePhase.FOLLICULAR -> "phase_follicular"
    CyclePhase.OVULATION -> "phase_ovulation"
    CyclePhase.LUTEAL -> "phase_luteal"
}

/** 置信度 → strings 资源名；数据不足返回 null（快照契约：null=数据不足）。 */
private fun widgetConfidenceKey(confidence: ConfidenceLevel): String? = when (confidence) {
    ConfidenceLevel.HIGH -> "confidence_high"
    ConfidenceLevel.MEDIUM -> "confidence_medium"
    ConfidenceLevel.LOW -> "confidence_low"
    ConfidenceLevel.INSUFFICIENT_DATA -> null
}

/** 流量 → strings 资源名。复用 `ui/labels/DailyLogLabels.kt` 的 `dailylog_flow_*` 命名。 */
private fun widgetFlowKey(flow: FlowLevel): String = when (flow) {
    FlowLevel.SPOTTING -> "dailylog_flow_spotting"
    FlowLevel.LIGHT -> "dailylog_flow_light"
    FlowLevel.MEDIUM -> "dailylog_flow_medium"
    FlowLevel.HEAVY -> "dailylog_flow_heavy"
}
