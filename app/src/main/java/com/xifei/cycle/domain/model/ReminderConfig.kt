package com.xifei.cycle.domain.model

/**
 * 提醒类型。当前只有「经期开始前提醒」一种，用枚举而不是布尔/字符串是为了：
 * - 存储层的主键是 `type` 的 name，将来新增类型（例如「记录每日状态」）是**加一行**，
 *   而不是加一张表或给现有表再加一堆列；
 * - UI 与调度器都按类型分支，编译器能在新增类型时把遗漏的 `when` 指出来。
 *
 * 新增枚举项**必须**同时确认：
 * 1. 旧版本写进库里的 name 仍然可解析（不要把已有 name 改成别的拼写）；
 * 2. 通知渠道 / requestCode / notificationId 是否需要新的取值（目前都固定单值）。
 */
enum class ReminderType {
    /** 预计经期开始前的提醒。 */
    PERIOD_START,
}

/**
 * 经期提醒配置。**每种 [ReminderType] 最多一条**（表 `reminder_config` 以 `type` 为主键）。
 *
 * 语义：
 * - [enabled] = false 时不再有任何通知，但配置行**保留**（用户下次打开开关不需要重填时间和天数）；
 * - [advanceDays] 表示「提前几天提醒」，0 表示预测开始日当天提醒；
 * - [hour] / [minute] 是提醒当天的墙钟时刻（本地时区，非 UTC）；
 * - [updatedAtEpochMillis] 由仓库在写盘时统一赋值，调用方传什么都不作数
 *   （与 `DailyLog.updatedAtEpochMillis` 同一套约定：UI 没有可靠时钟，不要自己造）。
 *
 * 字段之所以是原始 Int 而不是 `LocalDateTime`：配置要落库，而时刻本身没有日期，
 * 用 `LocalDate`/`Instant` 表达「每天 9 点」会引入「哪一天的 9 点」这种不存在的歧义。
 */
data class ReminderConfig(
    val type: ReminderType = ReminderType.PERIOD_START,
    val enabled: Boolean,
    /** 提前天数，合法区间见 [com.xifei.cycle.domain.ReminderRules.minAdvanceDays]..maxAdvanceDays。 */
    val advanceDays: Int,
    /** 提醒时刻的小时（0..23，本地时区）。 */
    val hour: Int,
    /** 提醒时刻的分钟（0..59）。 */
    val minute: Int,
    /** 最后写入时刻（epoch 毫秒）。由仓库赋值，`0L` 表示「尚未写过」。 */
    val updatedAtEpochMillis: Long = 0L,
)
