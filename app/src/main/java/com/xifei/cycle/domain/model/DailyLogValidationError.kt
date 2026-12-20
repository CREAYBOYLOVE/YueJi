package com.xifei.cycle.domain.model

/**
 * 每日记录校验失败的原因。领域层只给枚举，UI 层负责翻译成可读文案
 * （与 [ValidationError] 同一套约定：领域不带文案、不带资源 id）。
 *
 * 一条记录可能同时命中多个原因（例如「未来日期 + 四项全空」），
 * 校验器按固定顺序全部返回，由界面逐条展示；调用方不得假设列表长度为 0 或 1。
 */
enum class DailyLogValidationError {
    /** 日期晚于「今天 + 允许的未来天数」。默认 [com.xifei.cycle.domain.DailyLogRules.maxFutureDaysAllowed] = 0，即今天合法、明天非法。 */
    FUTURE_DATE,

    /** 备注 trim 后长度超过上限（[com.xifei.cycle.domain.DailyLogRules.maxNoteLength]）。 */
    NOTE_TOO_LONG,

    /** 睡眠时长越界（[com.xifei.cycle.domain.DailyLogRules.minSleepMinutes]..[com.xifei.cycle.domain.DailyLogRules.maxSleepMinutes]）。 */
    SLEEP_OUT_OF_RANGE,

    /** 经量/疼痛/情绪/睡眠/备注全部为空（备注只有空白字符算空）。没有可记录的内容。 */
    EMPTY_ENTRY,
}

/**
 * 每日记录的保存结果。与 [SaveResult] 平行，但**没有**「无理由未写入」这种空列表分支：
 * 每日记录按日期 upsert，不存在「目标行不存在」的情形，所以 [Rejected.errors]
 * 一旦为空就是契约违反，而不是某种业务状态。
 *
 * 校验与写入在同一把锁内完成，返回 [Rejected] 时**不产生任何写入**（零写入）。
 */
sealed interface DailyLogSaveResult {
    /** 已写入。[log] 是**落库后的实际内容**：其中的 `updatedAtEpochMillis` 是仓库赋的真实时间戳。 */
    data class Saved(val log: DailyLog) : DailyLogSaveResult

    /** 未写入。[errors] 非空，顺序固定为 FUTURE_DATE → NOTE_TOO_LONG → SLEEP_OUT_OF_RANGE → EMPTY_ENTRY，且不重复。 */
    data class Rejected(val errors: List<DailyLogValidationError>) : DailyLogSaveResult
}
