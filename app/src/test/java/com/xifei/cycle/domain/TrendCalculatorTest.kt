package com.xifei.cycle.domain

import com.xifei.cycle.domain.impl.TrendCalculator
import com.xifei.cycle.domain.model.DailyLog
import com.xifei.cycle.domain.model.FlowLevel
import com.xifei.cycle.domain.model.MoodLevel
import com.xifei.cycle.domain.model.PainLevel
import com.xifei.cycle.domain.model.TrendSummary
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [TrendCalculator] 的聚合口径测试。纯 JVM，不读系统时钟、不碰数据库。
 *
 * 锁定的口径（与 [TrendSummary] 的 KDoc 逐条对应）：
 * - 闭区间 `[from, to]`；`to < from` → 全零且 `daysInRange = 0`（不交换端点）；
 * - 同日去重，**保留列表最后一条**；
 * - `null` 不进任何分母（平均睡眠的分母是样本天数，不是区间天数）；
 * - 三个计数 Map 零填充，键集合恒等于枚举 `entries`；
 * - 平均睡眠 half-up 取整，无样本为 `null`。
 *
 * 为什么专门测 half-up：`kotlin.math.round` 是「四舍六入五成双」（rint），
 * 在 436.5 这种值上会给出 436 而不是 437；这里用 [436, 437] 这种**能区分两种舍入**的
 * 样本，而不是随便取两个数，否则测不出实现用错了取整方式。
 */
class TrendCalculatorTest {

    private val from = d(2026, 3, 1)
    private val to = d(2026, 3, 7)

    // ---------------------------------------------------------------- 空输入 / 空区间

    @Test
    fun empty_input_yields_all_zero_but_keeps_days_in_range() {
        val summary = TrendCalculator.calculate(emptyList(), from, to)

        assertEquals(7, summary.daysInRange)
        assertEquals(0, summary.loggedDays)
        assertEquals(0, summary.sleepSampleDays)
        assertNull("没有睡眠样本时必须为 null，界面显示「暂无数据」", summary.averageSleepMinutes)
        assertEquals(FlowLevel.entries.toSet(), summary.flowCounts.keys)
        assertEquals(PainLevel.entries.toSet(), summary.painCounts.keys)
        assertEquals(MoodLevel.entries.toSet(), summary.moodCounts.keys)
        assertTrue("所有计数应为 0", summary.flowCounts.values.all { it == 0 })
        assertTrue("所有计数应为 0", summary.painCounts.values.all { it == 0 })
        assertTrue("所有计数应为 0", summary.moodCounts.values.all { it == 0 })
    }

    /** `to < from` 视为空区间：不交换端点、不抛异常、其余全零。 */
    @Test
    fun reversed_range_yields_zero_days_and_no_data() {
        val logs = listOf(
            DailyLog(date = d(2026, 3, 3), flow = FlowLevel.MEDIUM, sleepMinutes = 420),
        )

        val summary = TrendCalculator.calculate(logs, from = to, to = from)

        assertEquals(0, summary.daysInRange)
        assertEquals("区间无意义，任何记录都不该被计入", 0, summary.loggedDays)
        assertEquals(0, summary.sleepSampleDays)
        assertNull(summary.averageSleepMinutes)
        assertTrue(summary.flowCounts.values.all { it == 0 })
    }

    @Test
    fun single_day_range_counts_one_day() {
        val summary = TrendCalculator.calculate(emptyList(), from, from)

        assertEquals(1, summary.daysInRange)
    }

    /** 区间天数含首尾；跨月、跨年、闰年都要对（不是 month * 30 的估算）。 */
    @Test
    fun days_in_range_is_calendar_days_inclusive() {
        assertEquals(
            4,
            TrendCalculator.calculate(emptyList(), d(2026, 1, 30), d(2026, 2, 2)).daysInRange,
        )
        assertEquals(
            2,
            TrendCalculator.calculate(emptyList(), d(2026, 12, 31), d(2027, 1, 1)).daysInRange,
        )
        // 2028 是闰年：2/28、2/29、3/1 共 3 天。
        assertEquals(
            3,
            TrendCalculator.calculate(emptyList(), d(2028, 2, 28), d(2028, 3, 1)).daysInRange,
        )
    }

    // ---------------------------------------------------------------- 单条 / 边界

    @Test
    fun single_record_is_aggregated_correctly() {
        val log = DailyLog(
            date = d(2026, 3, 3),
            flow = FlowLevel.HEAVY,
            pain = PainLevel.SEVERE,
            mood = MoodLevel.LOW,
            sleepMinutes = 420,
        )

        val summary = TrendCalculator.calculate(listOf(log), from, to)

        assertEquals(1, summary.loggedDays)
        assertEquals(1, summary.flowCounts.getValue(FlowLevel.HEAVY))
        assertEquals(1, summary.painCounts.getValue(PainLevel.SEVERE))
        assertEquals(1, summary.moodCounts.getValue(MoodLevel.LOW))
        assertEquals(420, summary.averageSleepMinutes)
        assertEquals(1, summary.sleepSampleDays)
    }

    /** 区间边界是闭区间：正好落在 from / to 上的记录必须计入。 */
    @Test
    fun records_on_both_endpoints_are_included() {
        val logs = listOf(
            DailyLog(date = from, flow = FlowLevel.LIGHT),
            DailyLog(date = to, flow = FlowLevel.HEAVY),
        )

        val summary = TrendCalculator.calculate(logs, from, to)

        assertEquals(2, summary.loggedDays)
        assertEquals(1, summary.flowCounts.getValue(FlowLevel.LIGHT))
        assertEquals(1, summary.flowCounts.getValue(FlowLevel.HEAVY))
    }

    @Test
    fun records_outside_the_range_are_excluded() {
        val logs = listOf(
            DailyLog(date = d(2026, 2, 28), flow = FlowLevel.HEAVY, sleepMinutes = 300),
            DailyLog(date = d(2026, 3, 3), flow = FlowLevel.LIGHT, sleepMinutes = 420),
            DailyLog(date = d(2026, 3, 8), flow = FlowLevel.HEAVY, sleepMinutes = 600),
        )

        val summary = TrendCalculator.calculate(logs, from, to)

        assertEquals(1, summary.loggedDays)
        assertEquals(0, summary.flowCounts.getValue(FlowLevel.HEAVY))
        assertEquals(1, summary.flowCounts.getValue(FlowLevel.LIGHT))
        assertEquals(1, summary.sleepSampleDays)
        assertEquals(420, summary.averageSleepMinutes)
    }

    // ---------------------------------------------------------------- 同日去重

    /**
     * 同一日期出现两条时**保留列表里的最后一条**：计数只加 1，且取的是后者的值。
     * （调用方可能把「数据库全量 + 本地草稿」拼起来传进来，后出现的那条才是最新的。）
     */
    @Test
    fun duplicate_dates_keep_the_last_entry_only() {
        val logs = listOf(
            DailyLog(date = d(2026, 3, 3), flow = FlowLevel.SPOTTING, sleepMinutes = 300),
            DailyLog(date = d(2026, 3, 3), flow = FlowLevel.HEAVY, sleepMinutes = 480),
        )

        val summary = TrendCalculator.calculate(logs, from, to)

        assertEquals("同一天只算一天", 1, summary.loggedDays)
        assertEquals(0, summary.flowCounts.getValue(FlowLevel.SPOTTING))
        assertEquals(1, summary.flowCounts.getValue(FlowLevel.HEAVY))
        assertEquals("平均值必须基于后一条的样本", 480, summary.averageSleepMinutes)
        assertEquals(1, summary.sleepSampleDays)
    }

    /** 去重不依赖列表有序：后出现的那条即使日期更早，也仍然是「最后一条」。 */
    @Test
    fun deduplication_does_not_depend_on_list_order() {
        val logs = listOf(
            DailyLog(date = d(2026, 3, 5), mood = MoodLevel.HAPPY),
            DailyLog(date = d(2026, 3, 2), mood = MoodLevel.ANXIOUS),
            DailyLog(date = d(2026, 3, 5), mood = MoodLevel.IRRITABLE),
        )

        val summary = TrendCalculator.calculate(logs, from, to)

        assertEquals(2, summary.loggedDays)
        assertEquals(1, summary.moodCounts.getValue(MoodLevel.IRRITABLE))
        assertEquals(0, summary.moodCounts.getValue(MoodLevel.HAPPY))
        assertEquals(1, summary.moodCounts.getValue(MoodLevel.ANXIOUS))
    }

    @Test
    fun different_dates_are_not_deduplicated() {
        val logs = listOf(
            DailyLog(date = d(2026, 3, 2), flow = FlowLevel.LIGHT),
            DailyLog(date = d(2026, 3, 3), flow = FlowLevel.LIGHT),
            DailyLog(date = d(2026, 3, 4), flow = FlowLevel.LIGHT),
        )

        val summary = TrendCalculator.calculate(logs, from, to)

        assertEquals(3, summary.loggedDays)
        assertEquals(3, summary.flowCounts.getValue(FlowLevel.LIGHT))
    }

    // ---------------------------------------------------------------- 计数 Map 契约

    /** 三个 Map 都必须**零填充**：键集合恒等于枚举 entries，界面可安全 getValue / 按下标取。 */
    @Test
    fun count_maps_are_zero_filled_with_exactly_the_enum_entries() {
        val summary = TrendCalculator.calculate(
            listOf(DailyLog(date = d(2026, 3, 2), flow = FlowLevel.LIGHT)),
            from,
            to,
        )

        assertEquals(FlowLevel.entries, summary.flowCounts.keys.toList())
        assertEquals(PainLevel.entries, summary.painCounts.keys.toList())
        assertEquals(MoodLevel.entries, summary.moodCounts.keys.toList())
        assertEquals(FlowLevel.entries.size, summary.flowCounts.size)
        assertEquals(PainLevel.entries.size, summary.painCounts.size)
        assertEquals(MoodLevel.entries.size, summary.moodCounts.size)
        // 未出现的等级为 0，而不是缺键。
        assertEquals(0, summary.flowCounts.getValue(FlowLevel.HEAVY))
        assertEquals(0, summary.painCounts.getValue(PainLevel.SEVERE))
        assertEquals(0, summary.moodCounts.getValue(MoodLevel.LOW))
    }

    /** 每个等级各记一天，计数应为 1；总和 == 有该字段的天数。 */
    @Test
    fun every_level_can_be_counted() {
        val logs = listOf(
            DailyLog(date = d(2026, 3, 1), flow = FlowLevel.SPOTTING, pain = PainLevel.NONE),
            DailyLog(date = d(2026, 3, 2), flow = FlowLevel.LIGHT, pain = PainLevel.MILD),
            DailyLog(date = d(2026, 3, 3), flow = FlowLevel.MEDIUM, pain = PainLevel.MODERATE),
            DailyLog(date = d(2026, 3, 4), flow = FlowLevel.HEAVY, pain = PainLevel.SEVERE),
        )

        val summary = TrendCalculator.calculate(logs, from, to)

        assertEquals(setOf(1), summary.flowCounts.values.toSet())
        assertEquals(setOf(1), summary.painCounts.values.toSet())
        assertEquals(4, summary.flowCounts.values.sum())
        assertEquals(4, summary.painCounts.values.sum())
    }

    /** `pain = NONE`（明确「不痛」）计入计数，`pain = null`（未记录）不计入。 */
    @Test
    fun explicit_none_is_counted_but_null_is_not() {
        val logs = listOf(
            DailyLog(date = d(2026, 3, 2), pain = PainLevel.NONE),
            DailyLog(date = d(2026, 3, 3), pain = null),
        )

        val summary = TrendCalculator.calculate(logs, from, to)

        assertEquals(1, summary.painCounts.getValue(PainLevel.NONE))
        assertEquals(1, summary.painCounts.values.sum())
        assertEquals("两天都有记录", 2, summary.loggedDays)
    }

    // ---------------------------------------------------------------- 分母口径

    /** 3 天里只有 1 天填了睡眠：分母是 1，不是 3（null 不进分母）。 */
    @Test
    fun null_sleep_samples_are_excluded_from_the_denominator() {
        val logs = listOf(
            DailyLog(date = d(2026, 3, 2), flow = FlowLevel.LIGHT, sleepMinutes = 420),
            DailyLog(date = d(2026, 3, 3), flow = FlowLevel.MEDIUM),
            DailyLog(date = d(2026, 3, 4), mood = MoodLevel.CALM),
        )

        val summary = TrendCalculator.calculate(logs, from, to)

        assertEquals(3, summary.loggedDays)
        assertEquals(1, summary.sleepSampleDays)
        assertEquals(420, summary.averageSleepMinutes)
    }

    @Test
    fun no_sleep_samples_at_all_yields_null_average() {
        val logs = listOf(
            DailyLog(date = d(2026, 3, 2), flow = FlowLevel.LIGHT),
            DailyLog(date = d(2026, 3, 3), flow = FlowLevel.MEDIUM),
        )

        val summary = TrendCalculator.calculate(logs, from, to)

        assertEquals(0, summary.sleepSampleDays)
        assertNull(summary.averageSleepMinutes)
    }

    /** `loggedDays` 数的是「有记录的天」，而不是「非空字段数」：一天填满 5 项仍只算 1 天。 */
    @Test
    fun logged_days_counts_days_not_fields() {
        val logs = listOf(
            DailyLog(
                date = d(2026, 3, 2),
                flow = FlowLevel.MEDIUM,
                pain = PainLevel.MILD,
                mood = MoodLevel.CALM,
                sleepMinutes = 420,
                note = "全填了",
            ),
        )

        val summary = TrendCalculator.calculate(logs, from, to)

        assertEquals(1, summary.loggedDays)
    }

    /** 睡眠 0 分钟是合法样本，必须参与平均（`sleepMinutes = 0` 不是 null）。 */
    @Test
    fun zero_sleep_minutes_is_a_valid_sample() {
        val logs = listOf(
            DailyLog(date = d(2026, 3, 2), sleepMinutes = 0),
            DailyLog(date = d(2026, 3, 3), sleepMinutes = 480),
        )

        val summary = TrendCalculator.calculate(logs, from, to)

        assertEquals(2, summary.sleepSampleDays)
        assertEquals(240, summary.averageSleepMinutes)
    }

    // ---------------------------------------------------------------- 平均睡眠取整（half-up）

    @Test
    fun average_sleep_is_exact_when_sum_divides_evenly() {
        // 7h 与 7h30 → 435 分，整除。
        val summary = TrendCalculator.calculate(
            logsWithSleep(420, 450),
            from,
            to,
        )

        assertEquals(435, summary.averageSleepMinutes)
        assertEquals(2, summary.sleepSampleDays)
    }

    @Test
    fun average_sleep_rounds_half_up_437_point_5_to_438() {
        // 7h10 = 430，7h25 = 445 → 437.5 → half-up 438。
        val summary = TrendCalculator.calculate(logsWithSleep(430, 445), from, to)

        assertEquals(438, summary.averageSleepMinutes)
    }

    /**
     * 区分 half-up 与银行家舍入（rint）的关键样本：
     * 436.5 的 half-up 结果是 **437**，而「四舍六入五成双」会给出 436。
     * 若实现改用 `kotlin.math.round`，这条会红。
     */
    @Test
    fun average_sleep_436_point_5_rounds_to_437_not_436() {
        val summary = TrendCalculator.calculate(logsWithSleep(436, 437), from, to)

        assertEquals(437, summary.averageSleepMinutes)
    }

    @Test
    fun average_sleep_of_identical_samples_stays_the_same() {
        val summary = TrendCalculator.calculate(logsWithSleep(450, 450), from, to)

        assertEquals(450, summary.averageSleepMinutes)
    }

    /** 向下取整不能发生：434.5 → 435（整数除法截断会给出 434）。 */
    @Test
    fun average_sleep_does_not_truncate_toward_zero() {
        val summary = TrendCalculator.calculate(logsWithSleep(434, 435), from, to)

        assertEquals(435, summary.averageSleepMinutes)
    }

    @Test
    fun average_sleep_handles_three_samples() {
        // (400 + 401 + 402) / 3 = 401 整除。
        val summary = TrendCalculator.calculate(logsWithSleep(400, 401, 402), from, to)

        assertEquals(401, summary.averageSleepMinutes)
        assertEquals(3, summary.sleepSampleDays)
    }

    @Test
    fun average_sleep_with_boundary_valid_values() {
        // 0 与 1440 → 720。
        val summary = TrendCalculator.calculate(logsWithSleep(0, 1440), from, to)

        assertEquals(720, summary.averageSleepMinutes)
    }

    // ---------------------------------------------------------------- 不变性

    /** 纯函数：同一输入两次调用结果相同，且不修改传入列表。 */
    @Test
    fun calculation_is_pure_and_repeatable() {
        val logs = listOf(
            DailyLog(date = d(2026, 3, 2), flow = FlowLevel.LIGHT, sleepMinutes = 421),
            DailyLog(date = d(2026, 3, 3), flow = FlowLevel.HEAVY, sleepMinutes = 500),
        )
        val snapshot = logs.toList()

        val first = TrendCalculator.calculate(logs, from, to)
        val second = TrendCalculator.calculate(logs, from, to)

        assertEquals(first, second)
        assertEquals(snapshot, logs)
    }

    /** 输入列表顺序不影响计数结果（只影响同日去重谁胜出）。 */
    @Test
    fun input_order_does_not_change_counts_for_distinct_dates() {
        val a = DailyLog(date = d(2026, 3, 2), flow = FlowLevel.LIGHT)
        val b = DailyLog(date = d(2026, 3, 3), flow = FlowLevel.HEAVY)

        val forward: TrendSummary = TrendCalculator.calculate(listOf(a, b), from, to)
        val backward = TrendCalculator.calculate(listOf(b, a), from, to)

        assertEquals(forward, backward)
    }

    // ---------------------------------------------------------------- 工具

    /** 构造若干连续日期、各自带一个睡眠样本的记录。 */
    private fun logsWithSleep(vararg minutes: Int): List<DailyLog> =
        minutes.mapIndexed { index, value ->
            DailyLog(date = LocalDate.fromEpochDays(from.toEpochDays() + index), sleepMinutes = value)
        }

    private fun d(year: Int, month: Int, day: Int): LocalDate = LocalDate(year, month, day)
}
