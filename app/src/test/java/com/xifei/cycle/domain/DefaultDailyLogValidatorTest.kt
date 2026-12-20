package com.xifei.cycle.domain

import com.xifei.cycle.domain.impl.DefaultDailyLogValidator
import com.xifei.cycle.domain.model.DailyLog
import com.xifei.cycle.domain.model.DailyLogValidationError
import com.xifei.cycle.domain.model.FlowLevel
import com.xifei.cycle.domain.model.MoodLevel
import com.xifei.cycle.domain.model.PainLevel
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [DefaultDailyLogValidator] 的边界测试。纯 JVM，不读系统时钟 —— 「今天」以参数注入固定日期。
 *
 * 阈值全部读 [DailyLogRules] 的真实常量（500 / 0 / 1440 / 0），测试里**不写死魔数**：
 * 未来如果规则调整，这里会随之调整期望值，而不是变成一组「测试自己也错了」的假绿。
 * 同时显式断言四个常量的当前取值，让「规则被悄悄改动」这件事在测试里显形。
 *
 * 顺序契约（见校验器 KDoc）：FUTURE_DATE → NOTE_TOO_LONG → SLEEP_OUT_OF_RANGE → EMPTY_ENTRY。
 */
class DefaultDailyLogValidatorTest {

    private val validator = DefaultDailyLogValidator()

    /** 所有用例共用的「今天」：固定常量，绝不读取系统时间。 */
    private val today = d(2026, 3, 10)

    // ---------------------------------------------------------------- 规则常量护栏

    /**
     * 这几个数字是产品硬边界，被 UI（字数计数器、睡眠提示）与校验器共用。
     * 一旦有人改了 `DailyLogRules`，这条会先红，提醒同步更新边界用例。
     */
    @Test
    fun documented_rule_constants_are_unchanged() {
        assertEquals(500, DailyLogRules.maxNoteLength)
        assertEquals(0, DailyLogRules.minSleepMinutes)
        assertEquals(1440, DailyLogRules.maxSleepMinutes)
        assertEquals(0, DailyLogRules.maxFutureDaysAllowed)
    }

    // ---------------------------------------------------------------- 合法输入

    @Test
    fun complete_valid_entry_has_no_errors() {
        val errors = validator.validate(
            DailyLog(
                date = today,
                flow = FlowLevel.MEDIUM,
                pain = PainLevel.MILD,
                mood = MoodLevel.CALM,
                sleepMinutes = 435,
                note = "正常的一天",
            ),
            today = today,
        )

        assertEquals(emptyList<DailyLogValidationError>(), errors)
    }

    // ---------------------------------------------------------------- 日期边界

    @Test
    fun today_is_allowed() {
        val errors = validator.validate(log(date = today, flow = FlowLevel.LIGHT), today = today)

        assertEquals(emptyList<DailyLogValidationError>(), errors)
    }

    @Test
    fun yesterday_is_allowed() {
        val errors = validator.validate(
            log(date = d(2026, 3, 9), flow = FlowLevel.LIGHT),
            today = today,
        )

        assertEquals(emptyList<DailyLogValidationError>(), errors)
    }

    @Test
    fun distant_past_date_is_allowed() {
        val errors = validator.validate(
            log(date = d(2020, 1, 1), flow = FlowLevel.HEAVY),
            today = today,
        )

        assertEquals(emptyList<DailyLogValidationError>(), errors)
    }

    @Test
    fun tomorrow_is_rejected_as_future_date() {
        val errors = validator.validate(
            log(date = d(2026, 3, 11), flow = FlowLevel.LIGHT),
            today = today,
        )

        assertEquals(listOf(DailyLogValidationError.FUTURE_DATE), errors)
    }

    /** 跨月/跨年也要正确判断（+1 天不是「同月 +1」）。 */
    @Test
    fun month_and_year_boundaries_are_handled() {
        assertEquals(
            listOf(DailyLogValidationError.FUTURE_DATE),
            validator.validate(log(date = d(2026, 4, 1), flow = FlowLevel.LIGHT), today = d(2026, 3, 31)),
        )
        assertEquals(
            emptyList<DailyLogValidationError>(),
            validator.validate(log(date = d(2025, 12, 31), flow = FlowLevel.LIGHT), today = d(2026, 1, 1)),
        )
    }

    /** 闰日：2028-02-29 存在，2032-03-01 的「昨天」是 2 月 29 日。 */
    @Test
    fun leap_day_is_treated_as_a_normal_past_date() {
        val errors = validator.validate(
            log(date = d(2028, 2, 29), flow = FlowLevel.LIGHT),
            today = d(2028, 3, 1),
        )

        assertEquals(emptyList<DailyLogValidationError>(), errors)
    }

    // ---------------------------------------------------------------- 备注长度

    @Test
    fun note_with_exactly_max_length_passes() {
        val errors = validator.validate(
            log(note = "字".repeat(DailyLogRules.maxNoteLength)),
            today = today,
        )

        assertEquals(emptyList<DailyLogValidationError>(), errors)
    }

    @Test
    fun note_one_over_max_length_is_rejected() {
        val errors = validator.validate(
            log(note = "字".repeat(DailyLogRules.maxNoteLength + 1)),
            today = today,
        )

        assertEquals(listOf(DailyLogValidationError.NOTE_TOO_LONG), errors)
    }

    /** 长度按 `trim()` 后计算：前后空白不该把 500 字上限卡成 498。 */
    @Test
    fun surrounding_whitespace_does_not_count_toward_note_length() {
        val note = "   " + "字".repeat(DailyLogRules.maxNoteLength) + "   "

        val errors = validator.validate(log(note = note), today = today)

        assertEquals(emptyList<DailyLogValidationError>(), errors)
    }

    /** 反过来：真实内容超限 + 前后空白，仍必须被拒绝。 */
    @Test
    fun trimmed_content_over_limit_is_still_rejected() {
        val note = "  " + "字".repeat(DailyLogRules.maxNoteLength + 1) + "  "

        val errors = validator.validate(log(note = note), today = today)

        assertEquals(listOf(DailyLogValidationError.NOTE_TOO_LONG), errors)
    }

    /** null 备注不触发长度错误（「没写」不是「写太长」）。 */
    @Test
    fun null_note_is_not_a_length_error() {
        val errors = validator.validate(log(flow = FlowLevel.LIGHT, note = null), today = today)

        assertEquals(emptyList<DailyLogValidationError>(), errors)
    }

    // ---------------------------------------------------------------- 睡眠边界

    @Test
    fun sleep_zero_minutes_is_allowed() {
        val errors = validator.validate(log(sleepMinutes = 0), today = today)

        assertEquals(emptyList<DailyLogValidationError>(), errors)
    }

    @Test
    fun sleep_24_hours_is_allowed() {
        val errors = validator.validate(log(sleepMinutes = 1440), today = today)

        assertEquals(emptyList<DailyLogValidationError>(), errors)
    }

    @Test
    fun sleep_negative_is_rejected() {
        val errors = validator.validate(log(sleepMinutes = -1), today = today)

        assertEquals(listOf(DailyLogValidationError.SLEEP_OUT_OF_RANGE), errors)
    }

    @Test
    fun sleep_over_24_hours_is_rejected() {
        val errors = validator.validate(log(sleepMinutes = 1441), today = today)

        assertEquals(listOf(DailyLogValidationError.SLEEP_OUT_OF_RANGE), errors)
    }

    @Test
    fun sleep_null_is_allowed() {
        val errors = validator.validate(log(flow = FlowLevel.LIGHT, sleepMinutes = null), today = today)

        assertEquals(emptyList<DailyLogValidationError>(), errors)
    }

    @Test
    fun extreme_sleep_values_are_rejected_without_overflow() {
        assertEquals(
            listOf(DailyLogValidationError.SLEEP_OUT_OF_RANGE),
            validator.validate(log(sleepMinutes = Int.MIN_VALUE), today = today),
        )
        assertEquals(
            listOf(DailyLogValidationError.SLEEP_OUT_OF_RANGE),
            validator.validate(log(sleepMinutes = Int.MAX_VALUE), today = today),
        )
    }

    // ---------------------------------------------------------------- 空记录

    @Test
    fun all_fields_null_counts_as_empty_entry() {
        val errors = validator.validate(log(), today = today)

        assertEquals(listOf(DailyLogValidationError.EMPTY_ENTRY), errors)
    }

    /** 只有空白字符的备注等于「什么都没写」。 */
    @Test
    fun whitespace_only_note_counts_as_empty_entry() {
        val errors = validator.validate(log(note = "   \t \n "), today = today)

        assertEquals(listOf(DailyLogValidationError.EMPTY_ENTRY), errors)
    }

    /** 空字符串备注同样算空。 */
    @Test
    fun empty_string_note_counts_as_empty_entry() {
        val errors = validator.validate(log(note = ""), today = today)

        assertEquals(listOf(DailyLogValidationError.EMPTY_ENTRY), errors)
    }

    /** 任意一项非空即通过：逐项验证五个字段各自都能「撑起」一条记录。 */
    @Test
    fun any_single_non_null_field_is_enough() {
        val candidates = listOf(
            log(flow = FlowLevel.SPOTTING),
            log(pain = PainLevel.NONE),
            log(mood = MoodLevel.LOW),
            log(sleepMinutes = 0),
            log(note = "a"),
        )

        candidates.forEach { candidate ->
            assertEquals(
                "字段 ${candidate.flow}/${candidate.pain}/${candidate.mood}/" +
                    "${candidate.sleepMinutes}/${candidate.note} 应被视为非空记录",
                emptyList<DailyLogValidationError>(),
                validator.validate(candidate, today = today),
            )
        }
    }

    /**
     * `pain = NONE`（明确记录「不痛」）与 `pain = null`（未记录）必须区分：
     * 前者是有效记录，后者参与 EMPTY_ENTRY 判断。
     */
    @Test
    fun explicit_pain_none_is_a_real_entry_but_null_pain_is_not() {
        assertEquals(
            emptyList<DailyLogValidationError>(),
            validator.validate(log(pain = PainLevel.NONE), today = today),
        )
        assertEquals(
            listOf(DailyLogValidationError.EMPTY_ENTRY),
            validator.validate(log(pain = null), today = today),
        )
    }

    // ---------------------------------------------------------------- 多错误与顺序

    @Test
    fun three_errors_are_returned_in_documented_order() {
        val errors = validator.validate(
            log(
                date = d(2026, 3, 20), // 未来
                sleepMinutes = 2000, // 越界
                note = "字".repeat(DailyLogRules.maxNoteLength + 1), // 超长
            ),
            today = today,
        )

        assertEquals(
            listOf(
                DailyLogValidationError.FUTURE_DATE,
                DailyLogValidationError.NOTE_TOO_LONG,
                DailyLogValidationError.SLEEP_OUT_OF_RANGE,
            ),
            errors,
        )
    }

    /** 空记录 + 未来日期：EMPTY_ENTRY 排在最后。 */
    @Test
    fun future_date_and_empty_entry_are_both_reported_with_empty_last() {
        val errors = validator.validate(log(date = d(2026, 4, 1)), today = today)

        assertEquals(
            listOf(DailyLogValidationError.FUTURE_DATE, DailyLogValidationError.EMPTY_ENTRY),
            errors,
        )
    }

    /** 备注超长时不能同时被判成「空记录」——EMPTY_ENTRY 的判定必须与长度检查独立。 */
    @Test
    fun over_long_note_does_not_trigger_empty_entry() {
        // 备注超长 → 不算空白记录；因此 EMPTY_ENTRY 不会出现，这里锁定「不误报 EMPTY_ENTRY」。
        val errors = validator.validate(
            log(date = d(2026, 5, 1), sleepMinutes = -5, note = "x".repeat(600)),
            today = today,
        )

        assertEquals(
            listOf(
                DailyLogValidationError.FUTURE_DATE,
                DailyLogValidationError.NOTE_TOO_LONG,
                DailyLogValidationError.SLEEP_OUT_OF_RANGE,
            ),
            errors,
        )
        assertTrue(DailyLogValidationError.EMPTY_ENTRY !in errors)
    }

    /** 同一输入两次调用结果必须完全一致（界面依赖稳定顺序逐条展示）。 */
    @Test
    fun error_order_is_stable_across_repeated_calls() {
        val candidate = log(
            date = d(2026, 3, 20),
            sleepMinutes = 5000,
            note = "字".repeat(700),
        )

        val first = validator.validate(candidate, today = today)
        val second = validator.validate(candidate, today = today)

        assertEquals(first, second)
        assertTrue("错误列表不得有重复项", first.size == first.distinct().size)
    }

    /** 校验是纯函数：不修改传入对象（值类型，但显式锁定一次，防止将来引入可变状态）。 */
    @Test
    fun validation_does_not_mutate_the_candidate() {
        val candidate = log(
            date = d(2026, 3, 9),
            flow = FlowLevel.LIGHT,
            note = "  保留原样  ",
        )
        val snapshot = candidate.copy()

        validator.validate(candidate, today = today)

        assertEquals(snapshot, candidate)
    }

    // ---------------------------------------------------------------- 工具

    /** 只覆盖本用例关心的字段，其余保持 null（= 未记录）。 */
    private fun log(
        date: LocalDate = today,
        flow: FlowLevel? = null,
        pain: PainLevel? = null,
        mood: MoodLevel? = null,
        sleepMinutes: Int? = null,
        note: String? = null,
    ): DailyLog = DailyLog(
        date = date,
        flow = flow,
        pain = pain,
        mood = mood,
        sleepMinutes = sleepMinutes,
        note = note,
    )

    private fun d(year: Int, month: Int, day: Int): LocalDate = LocalDate(year, month, day)
}
