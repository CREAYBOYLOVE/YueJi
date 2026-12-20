package com.xifei.cycle.ui.calendar

import com.xifei.cycle.domain.model.CyclePrediction
import com.xifei.cycle.domain.model.CycleRecord
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [dayStatusOf] 的纯函数测试：日历上「哪一天画什么标记」的唯一来源。
 *
 * 关键点：
 * - 所有区间都是**闭区间**，端点必须被标记；
 * - 反向区间（endDate < startDate）的脏数据也必须被规范化后标出（界面工程师刚加的兜底）；
 * - 预测日期为 null 时绝不产生预测类标记（界面不可能凭空画出预计经期）。
 * 日期全部为固定常量，不读系统时钟。
 */
class DayStatusTest {

    private val today = d(2026, 3, 10)

    // ---------------------------------------------------------------- 历史记录

    @Test
    fun recorded_period_days_are_marked_including_both_endpoints() {
        val records = listOf(record(d(2026, 3, 1), d(2026, 3, 5)))

        listOf(d(2026, 3, 1), d(2026, 3, 3), d(2026, 3, 5)).forEach { date ->
            val status = dayStatusOf(date, today, records, emptyPrediction())
            assertTrue("$date 应标记为历史经期", status.isRecordedPeriod)
            assertTrue(status.hasCycleMark)
        }

        listOf(d(2026, 2, 28), d(2026, 3, 6)).forEach { date ->
            val status = dayStatusOf(date, today, records, emptyPrediction())
            assertFalse("$date 不应标记为历史经期", status.isRecordedPeriod)
            assertFalse(status.hasCycleMark)
        }
    }

    /** 脏数据兜底：记录 endDate < startDate 时按 min..max 规范化，仍要标出这几天。 */
    @Test
    fun reversed_record_marks_the_normalized_range() {
        val records = listOf(record(d(2026, 3, 10), d(2026, 3, 5))) // 反向

        listOf(d(2026, 3, 5), d(2026, 3, 7), d(2026, 3, 10)).forEach { date ->
            val status = dayStatusOf(date, today, records, emptyPrediction())
            assertTrue("$date 落在规范化区间 3/5..3/10 内，应标记", status.isRecordedPeriod)
        }

        listOf(d(2026, 3, 4), d(2026, 3, 11)).forEach { date ->
            val status = dayStatusOf(date, today, records, emptyPrediction())
            assertFalse("$date 超出规范化区间，不应标记", status.isRecordedPeriod)
        }
    }

    @Test
    fun single_day_record_marks_only_that_day() {
        val records = listOf(record(d(2026, 3, 7), d(2026, 3, 7)))

        assertTrue(dayStatusOf(d(2026, 3, 7), today, records, emptyPrediction()).isRecordedPeriod)
        assertFalse(dayStatusOf(d(2026, 3, 6), today, records, emptyPrediction()).isRecordedPeriod)
        assertFalse(dayStatusOf(d(2026, 3, 8), today, records, emptyPrediction()).isRecordedPeriod)
    }

    // ---------------------------------------------------------------- 预测经期

    @Test
    fun predicted_period_range_is_marked_on_both_endpoints() {
        val prediction = prediction(
            nextPeriodStart = d(2026, 4, 1),
            nextPeriodEnd = d(2026, 4, 5),
        )

        listOf(d(2026, 4, 1), d(2026, 4, 3), d(2026, 4, 5)).forEach { date ->
            val status = dayStatusOf(date, today, emptyList(), prediction)
            assertTrue("$date 应标记为预计经期", status.isPredictedPeriod)
            assertTrue(status.hasCycleMark)
        }

        listOf(d(2026, 3, 31), d(2026, 4, 6)).forEach { date ->
            assertFalse(
                "$date 不在预计经期区间内",
                dayStatusOf(date, today, emptyList(), prediction).isPredictedPeriod,
            )
        }
    }

    /** 预测字段只有一个非 null（半截脏数据）时，不得标记任何预计经期。 */
    @Test
    fun incomplete_prediction_range_marks_nothing() {
        val onlyStart = prediction(nextPeriodStart = d(2026, 4, 1), nextPeriodEnd = null)

        assertFalse(dayStatusOf(d(2026, 4, 1), today, emptyList(), onlyStart).isPredictedPeriod)
        assertFalse(dayStatusOf(d(2026, 4, 1), today, emptyList(), onlyStart).hasCycleMark)
    }

    // ---------------------------------------------------------------- 易孕窗口与排卵

    @Test
    fun fertile_window_is_marked_on_both_endpoints() {
        val prediction = prediction(
            fertileWindowStart = d(2026, 3, 16),
            fertileWindowEnd = d(2026, 3, 22),
        )

        listOf(d(2026, 3, 16), d(2026, 3, 19), d(2026, 3, 22)).forEach { date ->
            val status = dayStatusOf(date, today, emptyList(), prediction)
            assertTrue("$date 应在易孕窗口内", status.isFertile)
            assertTrue(status.hasCycleMark)
        }

        listOf(d(2026, 3, 15), d(2026, 3, 23)).forEach { date ->
            assertFalse(
                "$date 不在易孕窗口内",
                dayStatusOf(date, today, emptyList(), prediction).isFertile,
            )
        }
    }

    @Test
    fun ovulation_is_marked_only_on_the_exact_day() {
        val prediction = prediction(ovulationDate = d(2026, 3, 20))

        assertTrue(dayStatusOf(d(2026, 3, 20), today, emptyList(), prediction).isOvulation)
        assertFalse(dayStatusOf(d(2026, 3, 19), today, emptyList(), prediction).isOvulation)
        assertFalse(dayStatusOf(d(2026, 3, 21), today, emptyList(), prediction).isOvulation)
    }

    /** 排卵日通常也落在易孕窗口内 → 两个标记同时为真，互不排斥。 */
    @Test
    fun ovulation_day_can_also_be_fertile() {
        val prediction = prediction(
            ovulationDate = d(2026, 3, 20),
            fertileWindowStart = d(2026, 3, 16),
            fertileWindowEnd = d(2026, 3, 22),
        )

        val status = dayStatusOf(d(2026, 3, 20), today, emptyList(), prediction)

        assertTrue(status.isOvulation)
        assertTrue(status.isFertile)

        // 前一天仍在窗口内，但不是排卵日。
        val previousDay = dayStatusOf(d(2026, 3, 19), today, emptyList(), prediction)
        assertTrue(previousDay.isFertile)
        assertFalse(previousDay.isOvulation)
    }

    // ---------------------------------------------------------------- 今天

    @Test
    fun today_flag_is_set_only_for_today_and_is_not_a_cycle_mark() {
        val status = dayStatusOf(today, today, emptyList(), emptyPrediction())

        assertTrue(status.isToday)
        // 契约：今天标记不计入 hasCycleMark。
        assertFalse(status.hasCycleMark)

        val other = dayStatusOf(d(2026, 3, 11), today, emptyList(), emptyPrediction())
        assertFalse(other.isToday)
    }

    @Test
    fun today_flag_is_independent_of_cycle_marks() {
        val records = listOf(record(today, today))
        val status = dayStatusOf(today, today, records, emptyPrediction())

        assertTrue(status.isToday)
        assertTrue(status.isRecordedPeriod)
        assertTrue(status.hasCycleMark)
    }

    // ---------------------------------------------------------------- 空输入

    @Test
    fun empty_records_and_empty_prediction_produce_no_marks() {
        val status = dayStatusOf(d(2026, 3, 15), today, emptyList(), emptyPrediction())

        assertFalse(status.isToday)
        assertFalse(status.isRecordedPeriod)
        assertFalse(status.isPredictedPeriod)
        assertFalse(status.isFertile)
        assertFalse(status.isOvulation)
        assertFalse(status.hasCycleMark)
    }

    /** 综合场景：同一天命中全部标记，逐项核对，防止标记之间互相吞噬。 */
    @Test
    fun all_flags_can_coexist_on_one_day() {
        val records = listOf(record(d(2026, 3, 20), d(2026, 3, 20)))
        val prediction = prediction(
            nextPeriodStart = d(2026, 3, 20),
            nextPeriodEnd = d(2026, 3, 24),
            ovulationDate = d(2026, 3, 20),
            fertileWindowStart = d(2026, 3, 16),
            fertileWindowEnd = d(2026, 3, 22),
        )

        val status = dayStatusOf(d(2026, 3, 20), d(2026, 3, 20), records, prediction)

        assertTrue(status.isToday)
        assertTrue(status.isRecordedPeriod)
        assertTrue(status.isPredictedPeriod)
        assertTrue(status.isFertile)
        assertTrue(status.isOvulation)
        assertTrue(status.hasCycleMark)
    }

    // ---------------------------------------------------------------- 工具

    private fun record(start: LocalDate, end: LocalDate): CycleRecord =
        CycleRecord(id = CycleRecord.NO_ID, startDate = start, endDate = end)

    private fun emptyPrediction(): CyclePrediction = CyclePrediction()

    private fun prediction(
        nextPeriodStart: LocalDate? = null,
        nextPeriodEnd: LocalDate? = null,
        ovulationDate: LocalDate? = null,
        fertileWindowStart: LocalDate? = null,
        fertileWindowEnd: LocalDate? = null,
    ): CyclePrediction = CyclePrediction(
        nextPeriodStart = nextPeriodStart,
        nextPeriodEnd = nextPeriodEnd,
        ovulationDate = ovulationDate,
        fertileWindowStart = fertileWindowStart,
        fertileWindowEnd = fertileWindowEnd,
    )

    private fun d(year: Int, month: Int, day: Int): LocalDate = LocalDate(year, month, day)
}
