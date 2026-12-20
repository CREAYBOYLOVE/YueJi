package com.xifei.cycle.domain

/**
 * 每日记录的可调参数集中在这里，禁止把 500、1440 之类的数字散落到 UI 或校验分支里。
 *
 * ## 为什么是 `object` + `const val`（而不是像 [CycleRules] 那样的 data class）
 * 这里的四个值是**输入合法性的护栏**，不是会随产品策略调整的算法参数：
 * 备注 500 字、睡眠 0–1440 分钟、不允许未来日期，都是「超过必然是输入错误」的硬边界。
 * UI 需要直接读它来画字数计数器、判断睡眠是否越界（`DailyLogRules.maxNoteLength`），
 * 校验器也需要读同一份，因此做成无状态常量对象，读写双方共享同一个事实源。
 * [CycleRules] 则是「经验默认值」，需要按测试场景构造不同实例，所以用 data class。
 *
 * ## 命名约定（不要「规范化」成 MAX_NOTE_LENGTH）
 * 成员名是小驼峰，因为它们是对外契约的一部分（UI 已经在用 `DailyLogRules.maxNoteLength`），
 * 改名等于改公共 API。Kotlin 的常量命名规范在这里让位于「调用点稳定性」。
 *
 * ## 这些数字的含义
 * 超出范围只说明「这条输入不可信 / 不可能是真的」，不代表任何健康含义。
 * 调整任何一条都必须同步更新校验器与单元测试的边界用例。
 */
object DailyLogRules {

    /** 备注允许的最大字符数（按 `trim()` 后的 `String.length` 计，即 UTF-16 code unit 数）。 */
    const val maxNoteLength: Int = 500

    /** 睡眠分钟数下限。0 表示「一分钟没睡」这个极端值仍可记录，负数不可能是真实数据。 */
    const val minSleepMinutes: Int = 0

    /** 睡眠分钟数上限。24 小时 = 1440 分钟，超过必然是输入错误。 */
    const val maxSleepMinutes: Int = 1440

    /**
     * 允许记录的未来天数。0 表示不允许未来日期（今天合法、明天不合法）。
     *
     * 与 [CycleRules.maxFutureDaysAllowed] 含义一致但独立配置：每日状态是「已经发生的事」，
     * 不该被记录到未来；经期记录则可能因为用户预期而略放宽。
     */
    const val maxFutureDaysAllowed: Int = 0
}
