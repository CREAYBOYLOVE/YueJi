package com.xifei.cycle.domain.model

/**
 * 某个周期阶段下的一组「注意事项」。
 *
 * [title] 是给阶段徽标复用的**简短**标题（例如「经期」），不是段落文案，
 * 建议不超过 4 个汉字；缺失时为空字符串（见 `CareTipsLoader`），
 * 界面应回退到自己的本地化阶段名，不要显示空标题。
 *
 * [tips] 可能为空列表（asset 里缺 `tips` 字段、或全是空白项）。
 * 每条都是一句独立、可整段展示的一般健康信息，**不是**诊断或用药建议。
 */
data class CareTipSection(
    val title: String,
    val tips: List<String>,
)

/**
 * `assets/care_tips.json` 的解析结果。
 *
 * 版本三元组的分工（不要混用）：
 * - [contentVersion]：内容版本（`"2026.11.1"` 这类），**内容**改了就变，用于人工追溯；
 * - [schemaVersion]：**结构**版本，字段增删改才变。当前解析器只认字段名、不按版本分支，
 *   所以遇到更高的 [schemaVersion] 也照常解析已知字段（未知字段忽略）——
 *   这正是向前兼容的实现方式：旧版本 app 读到新的内容文件时降级而不是崩溃；
 * - [locale]：内容语言标记。当前只有 `zh-CN`，缺省即 `zh-CN`。
 *   注意这**不是**本地化机制：文件里只有一个语言的内容，界面不要用它做语言切换判断。
 *
 * [disclaimer] 必须原样展示给用户（内容侧给出的免责声明），缺失时为空字符串，
 * 此时界面应显示自己的兜底文案。
 *
 * 本类型是纯值类型（与 [CycleRecord]、[CyclePhase] 同一层），不含任何 Android / JSON 类型，
 * 因此可以在普通 JVM 单元测试里直接构造断言，不需要 Robolectric。
 */
data class CareTipsContent(
    val contentVersion: String,
    val schemaVersion: Int,
    val locale: String,
    val disclaimer: String,
    /** 只包含 asset 里**实际存在**的阶段；缺某个阶段时该键不存在（不是空 Section）。 */
    val phases: Map<CyclePhase, CareTipSection>,
)
