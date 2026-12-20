package com.xifei.cycle.domain.model

/**
 * 提醒配置校验失败的原因。领域层只给枚举，UI 层负责翻译成可读文案
 * （与 [ValidationError]、[DailyLogValidationError] 同一套约定：领域不带文案、不带资源 id）。
 *
 * 一条配置可能同时命中多个原因（例如天数越界 + 时刻越界），校验器按固定顺序全部返回，
 * 调用方不得假设列表长度为 0 或 1。
 */
enum class ReminderValidationError {
    /** 提前天数越界（[com.xifei.cycle.domain.ReminderRules.minAdvanceDays]..maxAdvanceDays）。 */
    ADVANCE_DAYS_OUT_OF_RANGE,

    /** 时刻越界（小时不在 0..23，或分钟不在 0..59）。 */
    TIME_OUT_OF_RANGE,
}

/**
 * 提醒配置的保存结果。与 [DailyLogSaveResult] 平行：
 * 主键是 `type`，`@Upsert` 不会「目标行不存在」，所以 [Rejected.errors]
 * 一旦为空就是契约违反，而不是某种业务状态。
 *
 * 校验与写入在同一把锁内完成，返回 [Rejected] 时**不产生任何写入**（零写入）。
 */
sealed interface ReminderSaveResult {
    /** 已写入。[config] 是**落库后的实际内容**：其中 `updatedAtEpochMillis` 是仓库赋的真实时间戳。 */
    data class Saved(val config: ReminderConfig) : ReminderSaveResult

    /** 未写入。[errors] 非空，顺序固定为 ADVANCE_DAYS_OUT_OF_RANGE → TIME_OUT_OF_RANGE，且不重复。 */
    data class Rejected(val errors: List<ReminderValidationError>) : ReminderSaveResult
}
