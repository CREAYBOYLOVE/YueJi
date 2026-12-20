package com.xifei.cycle.domain

import com.xifei.cycle.domain.impl.RecordValidator
import com.xifei.cycle.domain.model.CycleRecord
import com.xifei.cycle.domain.model.ValidationError
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [RecordValidator] 的契约测试。纯 JVM，不读系统时钟 —— 「今天」全部以参数注入固定日期。
 *
 * 显式构造 [CycleRules]（而不是 `CycleRules.Default`），并把 `maxRecordedPeriodDays`
 * 特意设为 12（默认 15），以证明校验器读取的是规则而不是硬编码常量。
 *
 * 校验结果顺序契约（见 RecordValidator KDoc）：
 * END_BEFORE_START → 时长错误 → FUTURE_DATE → OVERLAPS_EXISTING，测试按此顺序断言。
 */
class RecordValidatorTest {

    private val rules = CycleRules(
        defaultPeriodLengthDays = 5,
        lutealPhaseDays = 12,
        fertileWindowDaysBeforeOvulation = 4,
        fertileWindowDaysAfterOvulation = 2,
        minPlausibleCycleDays = 15,
        maxPlausibleCycleDays = 60,
        minRecordedPeriodDays = 1,
        maxRecordedPeriodDays = 12,
        minCompletedCyclesForPrediction = 2,
        mediumConfidenceMinCycles = 3,
        highConfidenceMinCycles = 6,
        regularSpreadToleranceDays = 7,
        overdueGraceDays = 0,
        maxFutureDaysAllowed = 0,
    )

    private val validator = RecordValidator(rules)

    /** 所有用例共用的「今天」：固定常量，绝不读取系统时间。 */
    private val today = d(2026, 3, 10)

    // ---------------------------------------------------------------- 合法输入

    @Test
    fun valid_record_returns_no_errors() {
        val errors = validator.validate(
            candidate = record(d(2026, 3, 1), d(2026, 3, 5)),
            existing = emptyList(),
            today = today,
        )

        assertEquals(emptyList<ValidationError>(), errors)
    }

    @Test
    fun single_day_record_is_allowed() {
        // 时长下限为 1：起止同一天是合法的「单日经期」。
        val errors = validator.validate(
            candidate = record(d(2026, 3, 1), d(2026, 3, 1)),
            existing = emptyList(),
            today = today,
        )

        assertEquals(emptyList<ValidationError>(), errors)
    }

    @Test
    fun duration_equal_to_max_recorded_period_days_is_allowed() {
        // 2/20–3/3 = 12 天，正好等于规则上限；且终点早于「今天」（3/10），不会触发 FUTURE_DATE。
        val errors = validator.validate(
            candidate = record(d(2026, 2, 20), d(2026, 3, 3)),
            existing = emptyList(),
            today = today,
        )

        assertEquals(emptyList<ValidationError>(), errors)
    }

    // ---------------------------------------------------------------- END_BEFORE_START 与时长

    /**
     * 契约：终点早于起点时**只**报 END_BEFORE_START，不叠加 PERIOD_TOO_SHORT。
     * （此时 durationDays = -3，若不特判就会同时触发时长下限。）
     */
    @Test
    fun end_before_start_reports_only_end_before_start() {
        val errors = validator.validate(
            candidate = record(d(2026, 3, 5), d(2026, 3, 1)),
            existing = emptyList(),
            today = today,
        )

        assertEquals(listOf(ValidationError.END_BEFORE_START), errors)
    }

    /**
     * 任务要求里的「时长 0 非法」在当前契约下无法用 PERIOD_TOO_SHORT 表达：
     * durationDays = (end - start) + 1，只要 end >= start 就一定 >= 1。
     * 「时长 0」只能由 end = start - 1 造成，那属于 END_BEFORE_START，
     * 所以这里锁定的是「不叠加时长错误」这一真实行为。
     */
    @Test
    fun zero_duration_collapses_into_end_before_start() {
        val errors = validator.validate(
            candidate = record(d(2026, 3, 1), d(2026, 2, 28)), // duration = 0 天
            existing = emptyList(),
            today = today,
        )

        assertEquals(listOf(ValidationError.END_BEFORE_START), errors)
    }

    @Test
    fun duration_above_max_is_rejected_as_too_long() {
        // 2/20–3/4 = 13 天 = 上限 12 + 1（终点在过去，排除 FUTURE_DATE 干扰）
        val errors = validator.validate(
            candidate = record(d(2026, 2, 20), d(2026, 3, 4)),
            existing = emptyList(),
            today = today,
        )

        assertEquals(listOf(ValidationError.PERIOD_TOO_LONG), errors)
    }

    /**
     * PERIOD_TOO_SHORT 分支只在下限 > 1 时可达（默认下限为 1 时该分支是死代码）。
     * 用 rules.copy(minRecordedPeriodDays = 3) 显式覆盖，保证枚举被真正使用。
     */
    @Test
    fun duration_below_configured_minimum_is_rejected_as_too_short() {
        val strictValidator = RecordValidator(rules.copy(minRecordedPeriodDays = 3))

        val errors = strictValidator.validate(
            candidate = record(d(2026, 3, 1), d(2026, 3, 2)), // 2 天 < 3
            existing = emptyList(),
            today = today,
        )

        assertEquals(listOf(ValidationError.PERIOD_TOO_SHORT), errors)
    }

    @Test
    fun duration_equal_to_configured_minimum_is_allowed() {
        val strictValidator = RecordValidator(rules.copy(minRecordedPeriodDays = 3))

        val errors = strictValidator.validate(
            candidate = record(d(2026, 3, 1), d(2026, 3, 3)), // 正好 3 天
            existing = emptyList(),
            today = today,
        )

        assertEquals(emptyList<ValidationError>(), errors)
    }

    // ---------------------------------------------------------------- FUTURE_DATE

    @Test
    fun future_start_date_is_rejected() {
        val errors = validator.validate(
            candidate = record(d(2026, 3, 11), d(2026, 3, 12)), // 起点 = 今天 + 1
            existing = emptyList(),
            today = today,
        )

        assertEquals(listOf(ValidationError.FUTURE_DATE), errors)
    }

    @Test
    fun future_end_date_is_rejected() {
        val errors = validator.validate(
            candidate = record(d(2026, 3, 8), d(2026, 3, 11)), // 终点 = 今天 + 1
            existing = emptyList(),
            today = today,
        )

        assertEquals(listOf(ValidationError.FUTURE_DATE), errors)
    }

    @Test
    fun today_itself_is_not_a_future_date() {
        val errors = validator.validate(
            candidate = record(d(2026, 3, 9), d(2026, 3, 10)), // 终点 = 今天
            existing = emptyList(),
            today = today,
        )

        assertEquals(emptyList<ValidationError>(), errors)
    }

    /** maxFutureDaysAllowed 来自规则：允许 2 天未来时，今天+2 合法、今天+3 非法。 */
    @Test
    fun max_future_days_allowed_is_taken_from_rules() {
        val lenient = RecordValidator(rules.copy(maxFutureDaysAllowed = 2))

        val allowed = lenient.validate(
            candidate = record(d(2026, 3, 11), d(2026, 3, 12)), // 今天 + 1 / + 2
            existing = emptyList(),
            today = today,
        )
        assertEquals(emptyList<ValidationError>(), allowed)

        val rejected = lenient.validate(
            candidate = record(d(2026, 3, 11), d(2026, 3, 13)), // 今天 + 3
            existing = emptyList(),
            today = today,
        )
        assertEquals(listOf(ValidationError.FUTURE_DATE), rejected)
    }

    // 产品默认窗口（CycleRules.Default.maxFutureDaysAllowed = 30）：窗口内放行、越界仍拦截。

    @Test
    fun default_rules_window_is_30_days() {
        // 锁定产品决定：默认允许预先登记未来 30 天，防止默认值被误改回 0。
        assertEquals(30, CycleRules.Default.maxFutureDaysAllowed)
    }

    @Test
    fun default_rules_allow_future_date_within_30_days() {
        // 用户场景：今天 3/10 开始，往后登记 7 天（到 3/17）。默认窗口 30 天，应放行。
        val errors = RecordValidator(CycleRules.Default).validate(
            candidate = record(d(2026, 3, 10), d(2026, 3, 17)),
            existing = emptyList(),
            today = today,
        )

        assertEquals(emptyList<ValidationError>(), errors)
    }

    @Test
    fun default_rules_allow_future_date_at_window_boundary() {
        // 今天 + 30 = 4/9，正好落在边界上，含端点应放行。
        val errors = RecordValidator(CycleRules.Default).validate(
            candidate = record(d(2026, 4, 9), d(2026, 4, 9)),
            existing = emptyList(),
            today = today,
        )

        assertEquals(emptyList<ValidationError>(), errors)
    }

    @Test
    fun default_rules_reject_future_date_beyond_30_days() {
        // 今天 + 31 = 4/10，越过默认窗口，仍应报 FUTURE_DATE。
        val errors = RecordValidator(CycleRules.Default).validate(
            candidate = record(d(2026, 4, 10), d(2026, 4, 10)),
            existing = emptyList(),
            today = today,
        )

        assertEquals(listOf(ValidationError.FUTURE_DATE), errors)
    }

    // ---------------------------------------------------------------- OVERLAPS_EXISTING

    @Test
    fun sharing_a_single_endpoint_counts_as_overlap() {
        // 已有 3/1–3/5，候选 3/5–3/9：共享 3/5 这一天 → 重叠。
        val errors = validator.validate(
            candidate = record(d(2026, 3, 5), d(2026, 3, 9)),
            existing = listOf(existingRecord(id = 1, start = d(2026, 3, 1), end = d(2026, 3, 5))),
            today = today,
        )

        assertEquals(listOf(ValidationError.OVERLAPS_EXISTING), errors)
    }

    @Test
    fun adjacent_but_non_overlapping_range_is_allowed() {
        // 已有 3/1–3/5，候选 3/6–3/9：相邻但不共享任何一天 → 合法。
        val errors = validator.validate(
            candidate = record(d(2026, 3, 6), d(2026, 3, 9)),
            existing = listOf(existingRecord(id = 1, start = d(2026, 3, 1), end = d(2026, 3, 5))),
            today = today,
        )

        assertEquals(emptyList<ValidationError>(), errors)
    }

    @Test
    fun candidate_containing_existing_range_is_overlapping() {
        // 2/26–3/6（9 天，未超上限）完整包含已有的 3/1–3/5
        val errors = validator.validate(
            candidate = record(d(2026, 2, 26), d(2026, 3, 6)),
            existing = listOf(existingRecord(id = 1, start = d(2026, 3, 1), end = d(2026, 3, 5))),
            today = today,
        )

        assertEquals(listOf(ValidationError.OVERLAPS_EXISTING), errors)
    }

    /** 编辑自身不应与自己重叠：同 id 同日期必须通过。 */
    @Test
    fun updating_a_record_with_identical_dates_is_not_self_overlap() {
        val existing = existingRecord(id = 7, start = d(2026, 3, 1), end = d(2026, 3, 5))

        val errors = validator.validate(
            candidate = existing,
            existing = listOf(existing),
            today = today,
        )

        assertEquals(emptyList<ValidationError>(), errors)
    }

    /** 编辑自身且改了日期：只有「自己」会重叠，其他记录不相交 → 合法。 */
    @Test
    fun updating_a_record_with_new_dates_ignores_its_old_range() {
        val existing = listOf(
            existingRecord(id = 7, start = d(2026, 3, 1), end = d(2026, 3, 5)),
            existingRecord(id = 8, start = d(2026, 2, 1), end = d(2026, 2, 5)),
        )

        val errors = validator.validate(
            candidate = existingRecord(id = 7, start = d(2026, 3, 3), end = d(2026, 3, 9)),
            existing = existing,
            today = today,
        )

        assertEquals(emptyList<ValidationError>(), errors)
    }

    /**
     * 脏数据兜底：历史记录存在 endDate < startDate（3/10 → 3/5）时，
     * 按端点规范化后的区间 3/5..3/10 参与判断，不能漏判重叠。
     */
    @Test
    fun reversed_dirty_existing_record_is_normalized_before_overlap_check() {
        val errors = validator.validate(
            candidate = record(d(2026, 3, 1), d(2026, 3, 6)),
            existing = listOf(existingRecord(id = 1, start = d(2026, 3, 10), end = d(2026, 3, 5))),
            today = today,
        )

        assertEquals(listOf(ValidationError.OVERLAPS_EXISTING), errors)
    }

    /** 候选自身是反向区间时，既要报 END_BEFORE_START，也必须仍能判出重叠。 */
    @Test
    fun reversed_candidate_is_still_checked_for_overlap() {
        val errors = validator.validate(
            candidate = record(d(2026, 3, 5), d(2026, 3, 1)), // 规范化后为 3/1..3/5
            existing = listOf(existingRecord(id = 1, start = d(2026, 2, 25), end = d(2026, 3, 1))),
            today = today,
        )

        assertEquals(listOf(ValidationError.END_BEFORE_START, ValidationError.OVERLAPS_EXISTING), errors)
    }

    // ---------------------------------------------------------------- 多错误顺序

    @Test
    fun multiple_errors_follow_documented_order() {
        // 终点早于起点（4/10 → 4/5）+ 起点在未来（今天 3/10）+ 与 2/1–2/5 不重叠。
        val errors = validator.validate(
            candidate = record(d(2026, 4, 10), d(2026, 4, 5)),
            existing = listOf(existingRecord(id = 1, start = d(2026, 2, 1), end = d(2026, 2, 5))),
            today = today,
        )

        assertEquals(listOf(ValidationError.END_BEFORE_START, ValidationError.FUTURE_DATE), errors)
    }

    @Test
    fun errors_are_distinct_and_not_duplicated() {
        val errors = validator.validate(
            candidate = record(d(2026, 3, 10), d(2026, 3, 12)),
            existing = listOf(existingRecord(id = 1, start = d(2026, 3, 11), end = d(2026, 3, 13))),
            today = today,
        )

        assertEquals(listOf(ValidationError.FUTURE_DATE, ValidationError.OVERLAPS_EXISTING), errors)
        assertTrue(errors.size == errors.distinct().size)
    }

    // ---------------------------------------------------------------- 工具

    private fun record(start: LocalDate, end: LocalDate): CycleRecord =
        CycleRecord(id = CycleRecord.NO_ID, startDate = start, endDate = end)

    private fun existingRecord(id: Long, start: LocalDate, end: LocalDate): CycleRecord =
        CycleRecord(id = id, startDate = start, endDate = end)

    private fun d(year: Int, month: Int, day: Int): LocalDate = LocalDate(year, month, day)
}
