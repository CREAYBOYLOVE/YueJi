package com.xifei.cycle.domain.impl

import com.xifei.cycle.domain.model.DailyLog
import com.xifei.cycle.domain.model.FlowLevel
import com.xifei.cycle.domain.model.MoodLevel
import com.xifei.cycle.domain.model.PainLevel
import com.xifei.cycle.domain.model.TrendSummary
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil

/**
 * 趋势聚合。**纯函数**：不读时钟、不碰数据库、不缓存、不含任何示例或兜底数值。
 * 输入相同则输出恒定，可直接在 JVM 单元测试里断言。
 *
 * ## 口径（与 [TrendSummary] 的 KDoc 互为镜像，改动必须同步两处）
 * - 只统计 `[from, to]` **闭区间**；`to < from` 时返回全零结果（`daysInRange = 0`）。
 * - 同一日期出现多条时**按日期去重，保留列表里的最后一条**。理由：调用方可能把
 *   「数据库全量 Flow + 本地未落库的草稿」拼在一起传进来，后出现的那条才是最新的。
 *   去重不依赖列表有序，`associateBy` 语义即「以最后一次出现为准」。
 * - `null`（未记录）**不进任何分母**：`loggedDays` 数的是「有记录的天」，
 *   平均睡眠的分母是「有睡眠样本的天」，不是区间天数。
 * - 三个计数 Map 全量零填充（键集合 = 对应枚举 `entries`），未出现的等级为 0。
 * - 平均睡眠只算非空样本，**四舍五入（half-up）**取整；无样本时 `averageSleepMinutes = null`
 *   ——界面此时必须显示「暂无数据」，显示 0 就是错误信息。
 */
object TrendCalculator {

    fun calculate(logs: List<DailyLog>, from: LocalDate, to: LocalDate): TrendSummary {
        // 区间自然天数（含首尾）。to < from 视为空区间，不交换端点（静默纠正会掩盖调用方 bug）。
        val daysInRange = if (to < from) 0 else from.daysUntil(to) + 1

        // 按日期去重，最后一条胜出；同时过滤掉区间外的记录。
        val inRange = logs
            .associateBy { it.date }
            .values
            .filter { it.date >= from && it.date <= to }

        // 全量零填充：键集合恒等于枚举 entries，界面可安全 getValue / 按下标取。
        val flowCounts = FlowLevel.entries.associateWith { level -> inRange.count { it.flow == level } }
        val painCounts = PainLevel.entries.associateWith { level -> inRange.count { it.pain == level } }
        val moodCounts = MoodLevel.entries.associateWith { level -> inRange.count { it.mood == level } }

        val sleepSamples = inRange.mapNotNull { it.sleepMinutes }

        return TrendSummary(
            daysInRange = daysInRange,
            loggedDays = inRange.size,
            flowCounts = flowCounts,
            painCounts = painCounts,
            moodCounts = moodCounts,
            averageSleepMinutes = if (sleepSamples.isEmpty()) null else halfUpAverage(sleepSamples),
            sleepSampleDays = sleepSamples.size,
        )
    }

    /**
     * 半进位（half-up）平均，纯整数运算。
     *
     * 为什么不用 `kotlin.math.round(Double)`：它的实现是 `rint`，即**四舍六入五成双**
     * （0.5 → 0、1.5 → 2），与「四舍五入」不一致，会在大样本上系统性偏低。
     * 为什么不用 `sum / n`：整数除法截断，460 + 30 分两天的均值会变成 245 而不是 245.5→246。
     *
     * 等价于 `floor(mean + 0.5)`：`(2*sum + n) / (2*n)` 在 `sum >= 0` 时精确成立。
     * 例：sum=1, n=2 → (2+2)/4 = 1（0.5 → 1）；sum=3, n=2 → (6+2)/4 = 2（1.5 → 2）。
     */
    private fun halfUpAverage(samples: List<Int>): Int {
        val count = samples.size.toLong()
        // 用 Long 累加：单条上限 1440，但样本数不受控，Int 在十万级样本时会溢出。
        val sum = samples.sumOf { it.toLong() }
        return ((2 * sum + count) / (2 * count)).toInt()
    }
}
