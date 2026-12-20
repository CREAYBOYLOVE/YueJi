package com.xifei.cycle.domain.model

/**
 * 一段日期区间内的每日记录聚合结果。**纯数据，不含任何示例/兜底数值**：
 * 没有记录就是 0 与 `null`，不允许为了让界面「好看」而填入默认值。
 *
 * ## 口径（唯一事实源在这里，别在 UI 里重算）
 * - 只统计 `[from, to]` **闭区间**内的记录；区间外的记录完全不参与。
 * - 同一日期出现多条时按日期去重，**保留列表中的最后一条**（`associateBy` 语义）。
 * - 三个计数 Map 都是**全量零填充**：键集合恒等于对应枚举的 `entries`，
 *   没有出现的等级计数为 0。这样界面可以安全地用 `getValue` / 下标访问，
 *   也能按 `entries` 顺序得到稳定的柱状图排序。`null`（未记录）不进任何一个计数。
 * - [loggedDays] 是**去重后的有记录天数**，不是样本总数；它才是「分母」。
 * - [averageSleepMinutes] 只对**非空**睡眠样本求平均，四舍五入（half-up）取整；
 *   没有任何睡眠样本时为 `null`——此时界面应显示「暂无数据」，**不能显示 0**。
 * - [sleepSampleDays] 是非空睡眠样本数，用来让界面判断「1 天样本的平均值」可信度。
 * - [daysInRange] 是区间自然天数（含首尾）；`to < from` 时为 0。
 */
data class TrendSummary(
    /** 区间自然天数（含首尾）；`to < from` 时为 0。 */
    val daysInRange: Int,

    /** 区间内去重后的有记录天数，0 表示这段区间什么都没记。 */
    val loggedDays: Int,

    /** 各经量等级出现次数，键集合恒为 `FlowLevel.entries`（零填充）。 */
    val flowCounts: Map<FlowLevel, Int>,

    /** 各疼痛等级出现次数，键集合恒为 `PainLevel.entries`（零填充）。 */
    val painCounts: Map<PainLevel, Int>,

    /** 各情绪等级出现次数，键集合恒为 `MoodLevel.entries`（零填充）。 */
    val moodCounts: Map<MoodLevel, Int>,

    /** 非空睡眠样本的平均值（分钟，四舍五入）；无样本为 `null`。 */
    val averageSleepMinutes: Int?,

    /** 参与平均值的非空睡眠样本数；0 表示 [averageSleepMinutes] 必为 `null`。 */
    val sleepSampleDays: Int,
)
