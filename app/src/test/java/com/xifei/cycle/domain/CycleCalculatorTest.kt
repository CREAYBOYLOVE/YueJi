package com.xifei.cycle.domain

import com.xifei.cycle.domain.impl.DefaultCycleCalculator
import com.xifei.cycle.domain.model.ConfidenceLevel
import com.xifei.cycle.domain.model.CyclePhase
import com.xifei.cycle.domain.model.CycleRecord
import com.xifei.cycle.domain.model.PredictionNote
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [CycleCalculator] 的 10 条实现契约的守护测试。纯 JVM，无 Android / Robolectric 依赖，
 * 不读系统时钟 —— 所有「今天」都是显式常量（2025/2026 年的固定日期）。
 *
 * ## 为什么显式构造 [CycleRules] 而不是用 `CycleRules.Default`
 * 如果测试依赖默认值，那么以后有人把 `lutealPhaseDays` 从 14 改成 12，
 * 生产代码与测试会「一起变」，测试依然绿 —— 这是假绿，契约实际已被破坏。
 * 因此本文件显式传入全部 14 个参数，并且**故意让其中 3 个偏离默认值**：
 * `lutealPhaseDays = 12`（默认 14）、`fertileWindowDaysBeforeOvulation = 4`（默认 5）、
 * `fertileWindowDaysAfterOvulation = 2`（默认 1）。这样一旦生产代码把 14/5/1 硬编码进
 * 算法分支，计算结果就会与断言不符，缺陷立刻暴露。
 *
 * 所有期望日期都是手算的常量，不使用被测代码自己的日期运算来生成期望值。
 */
class CycleCalculatorTest {

    private val rules = CycleRules(
        defaultPeriodLengthDays = 5,
        lutealPhaseDays = 12,
        fertileWindowDaysBeforeOvulation = 4,
        fertileWindowDaysAfterOvulation = 2,
        minPlausibleCycleDays = 15,
        maxPlausibleCycleDays = 60,
        minRecordedPeriodDays = 1,
        maxRecordedPeriodDays = 15,
        minCompletedCyclesForPrediction = 2,
        mediumConfidenceMinCycles = 3,
        highConfidenceMinCycles = 6,
        regularSpreadToleranceDays = 7,
        overdueGraceDays = 0,
        maxFutureDaysAllowed = 0,
    )

    private val calculator = DefaultCycleCalculator(rules)

    // ---------------------------------------------------------------- 契约 5：数据不足

    /** 契约 5 + 4 + 10：空表不给任何日期、不编造 28 天，并提示用了默认经期长度。 */
    @Test
    fun empty_records_give_insufficient_data_and_no_dates() {
        val prediction = calculator.calculate(emptyList(), d(2026, 3, 1))

        assertEquals(ConfidenceLevel.INSUFFICIENT_DATA, prediction.confidence)
        assertAllDatesNull(prediction)
        assertEquals(0, prediction.completedCycles)
        assertNull(prediction.averageCycleLengthDays)
        assertNull(prediction.averagePeriodLengthDays)
        assertNull(prediction.phaseOnReferenceDate)
        assertNull(prediction.cycleDayOnReferenceDate)

        assertTrue(prediction.notes.contains(PredictionNote.NEED_MORE_RECORDS))
        assertTrue(prediction.notes.contains(PredictionNote.ESTIMATE_ONLY))
        assertTrue(prediction.notes.contains(PredictionNote.DEFAULT_PERIOD_LENGTH_USED))
        assertFalse(prediction.notes.contains(PredictionNote.IRREGULAR_CYCLE))
        assertFalse(prediction.notes.contains(PredictionNote.PREDICTION_DATE_PASSED))
    }

    /** 契约 5：只有 1 条记录时没有间隔可用，仍然不给日期。 */
    @Test
    fun single_record_gives_insufficient_data_and_no_dates() {
        val records = listOf(record(d(2026, 2, 10), d(2026, 2, 14)))

        val prediction = calculator.calculate(records, d(2026, 3, 1))

        assertEquals(ConfidenceLevel.INSUFFICIENT_DATA, prediction.confidence)
        assertAllDatesNull(prediction)
        assertEquals(0, prediction.completedCycles)
        assertNull(prediction.averageCycleLengthDays)
        // 契约 4：有记录时平均经期长度就是真实统计值（5 天）。
        assertEquals(5, prediction.averagePeriodLengthDays)
        // 今天不在 2/10–2/14 区间内，且没有平均周期长度 → 无法判定阶段，不猜。
        assertNull(prediction.phaseOnReferenceDate)
        assertNull(prediction.cycleDayOnReferenceDate)

        assertTrue(prediction.notes.contains(PredictionNote.NEED_MORE_RECORDS))
        assertTrue(prediction.notes.contains(PredictionNote.ESTIMATE_ONLY))
        // 契约 4：DEFAULT_PERIOD_LENGTH_USED 只在「无任何记录」时出现。
        assertFalse(prediction.notes.contains(PredictionNote.DEFAULT_PERIOD_LENGTH_USED))
    }

    /**
     * 契约 3 与契约 5 的交界：2 条记录 → completedCycles = 1 < minCompletedCyclesForPrediction(2)，
     * 所以不给日期；但 averageCycleLengthDays 仍必须是 30（统计值不是「编造的日期」）。
     *
     * 阶段判定已由契约 9 重写后裁定为「数据不足且非区间命中 → 双 null」，
     * 具体断言在 [two_records_with_insufficient_data_give_null_phase]，本用例只守平均值与日期字段。
     */
    @Test
    fun two_records_keep_average_cycle_length_but_give_no_dates() {
        val records = listOf(
            record(d(2026, 1, 1), d(2026, 1, 5)),
            record(d(2026, 1, 31), d(2026, 2, 4)),
        )

        val prediction = calculator.calculate(records, d(2026, 3, 1))

        assertEquals(ConfidenceLevel.INSUFFICIENT_DATA, prediction.confidence)
        assertAllDatesNull(prediction)
        assertEquals(1, prediction.completedCycles)
        assertEquals(30, prediction.averageCycleLengthDays)
        assertEquals(5, prediction.averagePeriodLengthDays)
        assertTrue(prediction.notes.contains(PredictionNote.NEED_MORE_RECORDS))
        assertTrue(prediction.notes.contains(PredictionNote.ESTIMATE_ONLY))
    }

    /**
     * 契约 9 第 2 段（重写后的版本）：完整周期数不足、且 today **不在**任何已记录区间内
     * → phase 与 cycleDay 都为 null。
     *
     * 这条是 P1 缺陷的回归用例：改前实现返回 `LUTEAL / cycleDay=30`
     * （`resolvePhase` 只判 averageCycleLengthDays 是否为 null，本例为 30），
     * 与「记录不足，暂不预测」的界面文案直接矛盾——用确定语气包装单样本推断。
     */
    @Test
    fun two_records_with_insufficient_data_give_null_phase() {
        val records = listOf(
            record(d(2026, 1, 1), d(2026, 1, 5)),
            record(d(2026, 1, 31), d(2026, 2, 4)),
        )

        // today = 3/1，既不落在 1/1–1/5 也不落在 1/31–2/4 内 → 走「推断」分支而非「事实」分支。
        val prediction = calculator.calculate(records, d(2026, 3, 1))

        assertEquals(ConfidenceLevel.INSUFFICIENT_DATA, prediction.confidence)
        assertEquals(1, prediction.completedCycles)
        // 契约 3 与契约 9 是两条独立判据：平均值必须保留 30，不随 phase 变 null 而被清掉。
        assertEquals(30, prediction.averageCycleLengthDays)

        assertNull(prediction.phaseOnReferenceDate)
        assertNull(prediction.cycleDayOnReferenceDate)
        assertAllDatesNull(prediction)
        assertTrue(prediction.notes.contains(PredictionNote.NEED_MORE_RECORDS))
    }

    /**
     * 契约 9 第 1 段的防「修过头」用例：今天落在某条记录区间内是**观察事实**，
     * 与样本量无关 —— 只有 1 条记录（confidence 必为 INSUFFICIENT_DATA）也必须给出 MENSTRUAL。
     *
     * 若有人把新契约第 2 段实现成「数据不足时一律 null」，或让 UI 层加
     * `if (confidence == INSUFFICIENT_DATA) 不渲染 phase` 兜底，这条会立刻红。
     */
    @Test
    fun single_record_with_today_inside_it_still_reports_menstrual() {
        val records = listOf(record(d(2026, 3, 1), d(2026, 3, 5)))

        val prediction = calculator.calculate(records, d(2026, 3, 4))

        assertEquals(ConfidenceLevel.INSUFFICIENT_DATA, prediction.confidence)
        assertEquals(CyclePhase.MENSTRUAL, prediction.phaseOnReferenceDate)
        assertEquals(4, prediction.cycleDayOnReferenceDate) // 3/4 − 3/1 + 1

        // 事实分支只影响阶段，不凭空产生预测日期：五个日期仍全 null。
        assertAllDatesNull(prediction)
        assertNull(prediction.averageCycleLengthDays)
    }

    // ---------------------------------------------------------------- 契约 6：日期推算

    /** 契约 6 + 8：3 条记录、2 个等长间隔 → completedCycles=2、LOW，日期逐项核对。 */
    @Test
    fun three_records_produce_low_confidence_prediction() {
        val prediction = calculator.calculate(threeEvenRecords(), d(2026, 3, 25))

        assertEquals(ConfidenceLevel.LOW, prediction.confidence)
        assertEquals(2, prediction.completedCycles)
        assertEquals(30, prediction.averageCycleLengthDays)
        assertEquals(5, prediction.averagePeriodLengthDays)

        // 基准 = 最近一条记录起点 2026-03-02；30 天周期 → 4 月 1 日。
        assertEquals(d(2026, 4, 1), prediction.nextPeriodStart)
        assertEquals(d(2026, 4, 5), prediction.nextPeriodEnd)          // start + (5 - 1)
        assertEquals(d(2026, 3, 20), prediction.ovulationDate)         // start - luteal(12)
        assertEquals(d(2026, 3, 16), prediction.fertileWindowStart)    // 排卵 - 4
        assertEquals(d(2026, 3, 22), prediction.fertileWindowEnd)      // 排卵 + 2

        // 3/2 → 3/25 = 23 天，闭区间第 24 天；24 > 5 且 > 18+2 → 黄体期。
        assertEquals(CyclePhase.LUTEAL, prediction.phaseOnReferenceDate)
        assertEquals(24, prediction.cycleDayOnReferenceDate)

        // 干净结果只应有一条说明（契约 10）。
        assertEquals(listOf(PredictionNote.ESTIMATE_ONLY), prediction.notes)
    }

    /** 契约 8：7 条记录、6 个等长间隔 → HIGH。 */
    @Test
    fun seven_records_with_six_even_intervals_give_high_confidence() {
        val starts = listOf(
            d(2025, 1, 1), d(2025, 1, 31), d(2025, 3, 2), d(2025, 4, 1),
            d(2025, 5, 1), d(2025, 5, 31), d(2025, 6, 30),
        )
        val records = starts.map { start -> record(start, plusDays(start, 4)) }

        val prediction = calculator.calculate(records, d(2025, 7, 15))

        assertEquals(ConfidenceLevel.HIGH, prediction.confidence)
        assertEquals(6, prediction.completedCycles)
        assertEquals(30, prediction.averageCycleLengthDays)
        assertEquals(d(2025, 7, 30), prediction.nextPeriodStart)
        assertEquals(d(2025, 8, 3), prediction.nextPeriodEnd)
        assertEquals(d(2025, 7, 18), prediction.ovulationDate)
        assertEquals(d(2025, 7, 14), prediction.fertileWindowStart)
        assertEquals(d(2025, 7, 20), prediction.fertileWindowEnd)

        // 6/30 → 7/15 = 15 天 → 第 16 天，落在 [经期后, 排卵前) → 卵泡期。
        assertEquals(CyclePhase.FOLLICULAR, prediction.phaseOnReferenceDate)
        assertEquals(16, prediction.cycleDayOnReferenceDate)

        assertFalse(prediction.notes.contains(PredictionNote.IRREGULAR_CYCLE))
        assertFalse(prediction.notes.contains(PredictionNote.PREDICTION_DATE_PASSED))
        assertTrue(prediction.notes.contains(PredictionNote.ESTIMATE_ONLY))
    }

    /**
     * 契约 8：spread = 45 - 20 = 25 > regularSpreadToleranceDays(7)
     * → 附加 IRREGULAR_CYCLE 且置信度从 HIGH 降到 MEDIUM。
     */
    @Test
    fun irregular_spread_downgrades_confidence_one_level() {
        val starts = listOf(
            d(2026, 1, 1), d(2026, 1, 21), d(2026, 3, 7), d(2026, 3, 27),
            d(2026, 4, 16), d(2026, 5, 6), d(2026, 5, 26),
        )
        // 间隔序列：20, 45, 20, 20, 20, 20（completedCycles = 6，本应是 HIGH）
        val records = starts.map { record(it, plusDays(it, 4)) }

        val prediction = calculator.calculate(records, d(2026, 6, 10))

        assertEquals(6, prediction.completedCycles)
        // (20 * 5 + 45) / 6 = 145 / 6 = 24.17 → 四舍五入 24
        assertEquals(24, prediction.averageCycleLengthDays)
        assertTrue(prediction.notes.contains(PredictionNote.IRREGULAR_CYCLE))
        assertEquals(ConfidenceLevel.MEDIUM, prediction.confidence) // HIGH 下调一级
        assertEquals(d(2026, 6, 19), prediction.nextPeriodStart)    // 5/26 + 24
        assertFalse(prediction.notes.contains(PredictionNote.PREDICTION_DATE_PASSED))
    }

    /** 契约 8 边界：spread 恰好等于容差（7）不算不规律，置信度保持 HIGH。 */
    @Test
    fun spread_equal_to_tolerance_limit_is_not_flagged_irregular() {
        val starts = listOf(
            d(2026, 1, 1), d(2026, 1, 21), d(2026, 2, 17), d(2026, 3, 9),
            d(2026, 3, 29), d(2026, 4, 18), d(2026, 5, 8),
        )
        // 间隔序列：20, 27, 20, 20, 20, 20 → spread = 7
        val records = starts.map { record(it, plusDays(it, 4)) }

        val prediction = calculator.calculate(records, d(2026, 5, 20))

        assertEquals(6, prediction.completedCycles)
        // (20 * 5 + 27) / 6 = 127 / 6 = 21.17 → 21
        assertEquals(21, prediction.averageCycleLengthDays)
        assertFalse("spread == 容差 不应判为不规律", prediction.notes.contains(PredictionNote.IRREGULAR_CYCLE))
        assertEquals(ConfidenceLevel.HIGH, prediction.confidence)
        assertEquals(d(2026, 5, 29), prediction.nextPeriodStart) // 5/8 + 21
    }

    // ---------------------------------------------------------------- 契约 2：异常间隔过滤

    /**
     * 契约 2：间隔 5（< 15）与 90（> 60）都被剔除，既不进 completedCycles 也不进平均。
     * 保留的两个 30 天间隔决定结果。
     */
    @Test
    fun implausible_intervals_are_excluded_from_count_and_average() {
        val records = listOf(
            record(d(2026, 1, 1), d(2026, 1, 5)),
            record(d(2026, 1, 6), d(2026, 1, 10)),   // 间隔 5 → 剔除
            record(d(2026, 2, 5), d(2026, 2, 9)),    // 间隔 30 → 保留
            record(d(2026, 3, 7), d(2026, 3, 11)),   // 间隔 30 → 保留
            record(d(2026, 6, 5), d(2026, 6, 9)),    // 间隔 90 → 剔除
        )

        val prediction = calculator.calculate(records, d(2026, 6, 20))

        assertEquals(2, prediction.completedCycles)
        assertEquals(30, prediction.averageCycleLengthDays)
        assertEquals(d(2026, 7, 5), prediction.nextPeriodStart) // 6/5 + 30
        assertEquals(ConfidenceLevel.LOW, prediction.confidence)
        // 剔除后 spread = 0，不应因为脏间隔被判为不规律。
        assertFalse(prediction.notes.contains(PredictionNote.IRREGULAR_CYCLE))
        // 6/5 → 6/20 = 15 天 → 第 16 天 → 卵泡期。
        assertEquals(CyclePhase.FOLLICULAR, prediction.phaseOnReferenceDate)
        assertEquals(16, prediction.cycleDayOnReferenceDate)
    }

    // ---------------------------------------------------------------- 契约 3/4：四舍五入

    /** 契约 3 与 4：平均值必须是四舍五入（half-up），不是截断。 */
    @Test
    fun averages_are_rounded_half_up() {
        val records = listOf(
            record(d(2026, 1, 1), d(2026, 1, 4)),    // 4 天
            record(d(2026, 1, 30), d(2026, 2, 3)),   // 5 天，间隔 29
            record(d(2026, 3, 1), d(2026, 3, 5)),    // 5 天，间隔 30
        )

        val prediction = calculator.calculate(records, d(2026, 3, 20))

        assertEquals(2, prediction.completedCycles)
        // 29.5 → 30（截断会得 29）
        assertEquals(30, prediction.averageCycleLengthDays)
        // 14 / 3 = 4.67 → 5
        assertEquals(5, prediction.averagePeriodLengthDays)
        assertEquals(d(2026, 3, 31), prediction.nextPeriodStart) // 3/1 + 30
    }

    // ---------------------------------------------------------------- 契约 7：过期

    /** 契约 7：预计开始日 + 宽限 早于今天 → 提示已过期、置信度再降一级，日期保留。 */
    @Test
    fun overdue_prediction_is_flagged_and_downgraded_but_keeps_dates() {
        val prediction = calculator.calculate(fourEvenRecords(), d(2026, 5, 20))

        // 4 条记录 / 3 个间隔 → 基准 MEDIUM，过期后降为 LOW。
        assertEquals(3, prediction.completedCycles)
        assertEquals(ConfidenceLevel.LOW, prediction.confidence)
        assertTrue(prediction.notes.contains(PredictionNote.PREDICTION_DATE_PASSED))

        // 日期必须保留，界面要显示「预计已过 N 天」。
        assertEquals(d(2026, 5, 1), prediction.nextPeriodStart)
        assertEquals(d(2026, 5, 5), prediction.nextPeriodEnd)
        assertEquals(d(2026, 4, 19), prediction.ovulationDate)
        assertEquals(d(2026, 4, 15), prediction.fertileWindowStart)
        assertEquals(d(2026, 4, 21), prediction.fertileWindowEnd)

        // 4/1 → 5/20 = 49 天 → 第 50 天 → 黄体期。
        assertEquals(CyclePhase.LUTEAL, prediction.phaseOnReferenceDate)
        assertEquals(50, prediction.cycleDayOnReferenceDate)
    }

    /** 契约 7 边界：今天恰好等于 nextPeriodStart（宽限 0）不算过期，置信度保持 MEDIUM。 */
    @Test
    fun today_equal_to_predicted_start_is_not_overdue() {
        val prediction = calculator.calculate(fourEvenRecords(), d(2026, 5, 1))

        assertEquals(ConfidenceLevel.MEDIUM, prediction.confidence)
        assertFalse(prediction.notes.contains(PredictionNote.PREDICTION_DATE_PASSED))
        assertEquals(d(2026, 5, 1), prediction.nextPeriodStart)
    }

    /** 契约 7：宽限天数来自 CycleRules，不是硬编码的 0。 */
    @Test
    fun overdue_grace_days_are_taken_from_rules() {
        val graceful = DefaultCycleCalculator(rules.copy(overdueGraceDays = 2))

        val withinGrace = graceful.calculate(fourEvenRecords(), d(2026, 5, 3)) // 5/1 + 2
        assertEquals(ConfidenceLevel.MEDIUM, withinGrace.confidence)
        assertFalse(withinGrace.notes.contains(PredictionNote.PREDICTION_DATE_PASSED))

        val beyondGrace = graceful.calculate(fourEvenRecords(), d(2026, 5, 4)) // 5/1 + 2 + 1
        assertEquals(ConfidenceLevel.LOW, beyondGrace.confidence)
        assertTrue(beyondGrace.notes.contains(PredictionNote.PREDICTION_DATE_PASSED))
    }

    // ---------------------------------------------------------------- 契约 9：阶段判定

    /** 契约 9 第 1 条：今天落在某条记录区间内 → MENSTRUAL，周期天数从该记录起点算。 */
    @Test
    fun today_inside_a_record_is_menstrual_with_cycle_day_from_that_start() {
        val prediction = calculator.calculate(threeEvenRecords(), d(2026, 3, 4))

        assertEquals(CyclePhase.MENSTRUAL, prediction.phaseOnReferenceDate)
        assertEquals(3, prediction.cycleDayOnReferenceDate) // 3/4 - 3/2 + 1
        // 区间端点也必须算在内（闭区间）。
        val firstDay = calculator.calculate(threeEvenRecords(), d(2026, 3, 2))
        assertEquals(CyclePhase.MENSTRUAL, firstDay.phaseOnReferenceDate)
        assertEquals(1, firstDay.cycleDayOnReferenceDate)

        val lastDay = calculator.calculate(threeEvenRecords(), d(2026, 3, 6))
        assertEquals(CyclePhase.MENSTRUAL, lastDay.phaseOnReferenceDate)
        assertEquals(5, lastDay.cycleDayOnReferenceDate)
    }

    /**
     * 契约 9 第 2 条的分支边界（平均周期 30、黄体期 12、排卵后 2 天 → 排卵区间 cycleDay 18..20）：
     * 6..17 FOLLICULAR，18..20 OVULATION，21+ LUTEAL。
     */
    @Test
    fun phase_boundaries_follow_ovulation_window() {
        val cases = listOf(
            Triple(d(2026, 3, 7), CyclePhase.FOLLICULAR, 6),
            Triple(d(2026, 3, 18), CyclePhase.FOLLICULAR, 17),
            Triple(d(2026, 3, 19), CyclePhase.OVULATION, 18),
            Triple(d(2026, 3, 21), CyclePhase.OVULATION, 20),
            Triple(d(2026, 3, 22), CyclePhase.LUTEAL, 21),
        )

        cases.forEach { (today, expectedPhase, expectedCycleDay) ->
            val prediction = calculator.calculate(threeEvenRecords(), today)
            assertEquals("相位错误：today=$today", expectedPhase, prediction.phaseOnReferenceDate)
            assertEquals("周期天数错误：today=$today", expectedCycleDay, prediction.cycleDayOnReferenceDate)
        }
    }

    /**
     * 契约 9 第 2 条的 MENSTRUAL 分支：今天不在任何记录区间内，但 cycleDay <= 平均经期长度。
     * 三条记录为 5/5/2 天 → 平均经期 4 天；今天 3/5 是最近记录（3/2–3/3）之后的第 4 天。
     */
    @Test
    fun cycle_day_within_average_period_length_is_menstrual_even_outside_records() {
        val records = listOf(
            record(d(2026, 1, 1), d(2026, 1, 5)),
            record(d(2026, 1, 31), d(2026, 2, 4)),
            record(d(2026, 3, 2), d(2026, 3, 3)),
        )

        val prediction = calculator.calculate(records, d(2026, 3, 5))

        assertEquals(4, prediction.averagePeriodLengthDays)
        assertEquals(CyclePhase.MENSTRUAL, prediction.phaseOnReferenceDate)
        assertEquals(4, prediction.cycleDayOnReferenceDate)
    }

    @Test
    fun planned_period_cannot_supply_a_missing_interval() {
        val prediction = calculator.calculate(threeEvenRecords(), d(2026, 2, 15))
        assertEquals(1, prediction.completedCycles)
        assertAllDatesNull(prediction)
    }

    @Test
    fun planned_period_does_not_move_prediction_or_hide_current_phase() {
        val today = d(2026, 3, 10)
        assertEquals(calculator.calculate(threeEvenRecords(), today),
            calculator.calculate(fourEvenRecords(), today))
    }

    // ---------------------------------------------------------------- 契约 1 与纯函数性

    /** 契约 1：乱序输入与升序输入必须得到完全一致的结果。 */
    @Test
    fun unsorted_input_gives_identical_result_to_sorted_input() {
        val ascending = threeEvenRecords()
        val descending = ascending.reversed()
        val rotated = listOf(ascending[1], ascending[2], ascending[0])

        val expected = calculator.calculate(ascending, d(2026, 3, 25))
        assertEquals(expected, calculator.calculate(descending, d(2026, 3, 25)))
        assertEquals(expected, calculator.calculate(rotated, d(2026, 3, 25)))
    }

    /**
     * 契约 1：起点重复的记录不抛异常，且其 0 天间隔落在合理区间之外被剔除，
     * 不计入 completedCycles。
     */
    @Test
    fun duplicate_start_dates_are_filtered_and_do_not_crash() {
        val duplicate = record(d(2026, 3, 2), d(2026, 3, 6))
        val records = listOf(
            record(d(2026, 1, 1), d(2026, 1, 5)),
            record(d(2026, 1, 31), d(2026, 2, 4)),
            duplicate,
            duplicate,
        )

        val prediction = calculator.calculate(records, d(2026, 3, 25))

        assertEquals(2, prediction.completedCycles)
        assertEquals(30, prediction.averageCycleLengthDays)
        assertEquals(d(2026, 4, 1), prediction.nextPeriodStart)
        assertEquals(prediction, calculator.calculate(records.shuffled(), d(2026, 3, 25)))
    }

    /** 纯函数性：同一 (records, today, rules) 两次调用结果必须相等。 */
    @Test
    fun calculate_is_pure_and_repeatable() {
        val records = fourEvenRecords()
        val today = d(2026, 5, 20)

        assertEquals(calculator.calculate(records, today), calculator.calculate(records, today))
    }

    /** 契约 10：无论走哪条分支，结果都必须带 ESTIMATE_ONLY。 */
    @Test
    fun estimate_only_note_is_always_present() {
        val results = listOf(
            calculator.calculate(emptyList(), d(2026, 3, 1)),
            calculator.calculate(listOf(record(d(2026, 2, 10), d(2026, 2, 14))), d(2026, 3, 1)),
            calculator.calculate(threeEvenRecords(), d(2026, 3, 25)),
            calculator.calculate(fourEvenRecords(), d(2026, 5, 20)),
        )

        results.forEach { assertTrue(it.notes.contains(PredictionNote.ESTIMATE_ONLY)) }
    }

    // ---------------------------------------------------------------- 测试数据与工具

    /** 3 条记录、间隔 30/30、每条 5 天：1/1–1/5、1/31–2/4、3/2–3/6（2026 年，非闰年）。 */
    private fun threeEvenRecords(): List<CycleRecord> = listOf(
        record(d(2026, 1, 1), d(2026, 1, 5)),
        record(d(2026, 1, 31), d(2026, 2, 4)),
        record(d(2026, 3, 2), d(2026, 3, 6)),
    )

    /** 4 条记录、间隔 30/30/30、每条 5 天：1/1、1/31、3/2、4/1 → 基准 MEDIUM。 */
    private fun fourEvenRecords(): List<CycleRecord> = listOf(
        record(d(2026, 1, 1), d(2026, 1, 5)),
        record(d(2026, 1, 31), d(2026, 2, 4)),
        record(d(2026, 3, 2), d(2026, 3, 6)),
        record(d(2026, 4, 1), d(2026, 4, 5)),
    )

    private fun record(start: LocalDate, end: LocalDate): CycleRecord =
        CycleRecord(id = CycleRecord.NO_ID, startDate = start, endDate = end)

    /** 测试内部只做「按天数平移」这一件事，用于生成记录终点/连续起点，不参与期望值计算。 */
    private fun plusDays(date: LocalDate, days: Int): LocalDate =
        LocalDate.fromEpochDays(date.toEpochDays() + days)

    private fun d(year: Int, month: Int, day: Int): LocalDate = LocalDate(year, month, day)

    private fun assertAllDatesNull(prediction: com.xifei.cycle.domain.model.CyclePrediction) {
        assertNull(prediction.nextPeriodStart)
        assertNull(prediction.nextPeriodEnd)
        assertNull(prediction.ovulationDate)
        assertNull(prediction.fertileWindowStart)
        assertNull(prediction.fertileWindowEnd)
    }
}
