package com.xifei.cycle.domain

import com.xifei.cycle.domain.impl.ReminderPlanOutcome
import com.xifei.cycle.domain.impl.ReminderPlanner
import com.xifei.cycle.domain.model.ConfidenceLevel
import com.xifei.cycle.domain.model.CyclePrediction
import com.xifei.cycle.domain.model.ReminderConfig
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 提醒日期推算的纯函数测试。
 *
 * 这些用例守护的是阶段 3 最重要的产品约束：**预测不足时绝不编日期**、**过期提醒不补发**。
 * 不依赖 Android / Robolectric，普通 JVM 即可运行。
 */
class ReminderPlannerTest {

    private fun config(
        enabled: Boolean = true,
        advanceDays: Int = 2,
    ) = ReminderConfig(
        enabled = enabled,
        advanceDays = advanceDays,
        hour = 9,
        minute = 0,
        updatedAtEpochMillis = 1L,
    )

    private fun prediction(
        start: LocalDate? = LocalDate(2026, 11, 30),
        confidence: ConfidenceLevel = ConfidenceLevel.LOW,
    ) = CyclePrediction(
        nextPeriodStart = start,
        confidence = confidence,
    )

    @Test
    fun disabled_config_never_produces_a_plan() {
        val outcome = ReminderPlanner.plan(
            config = config(enabled = false),
            prediction = prediction(),
            today = LocalDate(2026, 11, 20),
        )
        assertEquals(ReminderPlanOutcome.Disabled, outcome)
    }

    @Test
    fun insufficient_prediction_never_produces_a_plan() {
        val outcome = ReminderPlanner.plan(
            config = config(),
            // 即使调用方误传了日期，只要 confidence 不足也不能出计划。
            prediction = prediction(start = LocalDate(2026, 11, 30), confidence = ConfidenceLevel.INSUFFICIENT_DATA),
            today = LocalDate(2026, 11, 20),
        )
        assertEquals(ReminderPlanOutcome.PredictionUnavailable, outcome)
    }

    @Test
    fun missing_prediction_date_never_produces_a_plan() {
        val outcome = ReminderPlanner.plan(
            config = config(),
            prediction = prediction(start = null, confidence = ConfidenceLevel.MEDIUM),
            today = LocalDate(2026, 11, 20),
        )
        assertEquals(ReminderPlanOutcome.PredictionUnavailable, outcome)
    }

    @Test
    fun out_of_range_advance_days_is_rejected_instead_of_silently_clamped() {
        val tooMany = ReminderPlanner.plan(
            config = config(advanceDays = ReminderRules.maxAdvanceDays + 1),
            prediction = prediction(),
            today = LocalDate(2026, 11, 20),
        )
        val negative = ReminderPlanner.plan(
            config = config(advanceDays = ReminderRules.minAdvanceDays - 1),
            prediction = prediction(),
            today = LocalDate(2026, 11, 20),
        )
        assertEquals(ReminderPlanOutcome.PredictionUnavailable, tooMany)
        assertEquals(ReminderPlanOutcome.PredictionUnavailable, negative)
    }

    @Test
    fun notify_date_is_period_start_minus_advance_days() {
        val outcome = ReminderPlanner.plan(
            config = config(advanceDays = 3),
            prediction = prediction(start = LocalDate(2026, 12, 1)),
            today = LocalDate(2026, 11, 20),
        )
        assertEquals(
            ReminderPlanOutcome.Planned(
                com.xifei.cycle.domain.impl.ReminderPlan(
                    notifyDate = LocalDate(2026, 11, 28),
                    periodStartDate = LocalDate(2026, 12, 1),
                ),
            ),
            outcome,
        )
    }

    @Test
    fun zero_advance_days_notifies_on_period_start_day() {
        val outcome = ReminderPlanner.plan(
            config = config(advanceDays = 0),
            prediction = prediction(start = LocalDate(2026, 11, 25)),
            today = LocalDate(2026, 11, 20),
        )
        assertEquals(LocalDate(2026, 11, 25), (outcome as ReminderPlanOutcome.Planned).plan.notifyDate)
    }

    @Test
    fun notify_date_equal_to_today_is_planned() {
        val outcome = ReminderPlanner.plan(
            config = config(advanceDays = 2),
            prediction = prediction(start = LocalDate(2026, 11, 22)),
            today = LocalDate(2026, 11, 20),
        )
        assertEquals(LocalDate(2026, 11, 20), (outcome as ReminderPlanOutcome.Planned).plan.notifyDate)
    }

    @Test
    fun past_notify_date_is_not_backfilled() {
        val outcome = ReminderPlanner.plan(
            config = config(advanceDays = 3),
            prediction = prediction(start = LocalDate(2026, 11, 22)),
            today = LocalDate(2026, 11, 20),
        )
        assertEquals(ReminderPlanOutcome.AlreadyPassed, outcome)
    }

    @Test
    fun same_inputs_always_produce_same_output() {
        val cfg = config(advanceDays = 1)
        val pred = prediction(start = LocalDate(2026, 11, 28))
        val today = LocalDate(2026, 11, 20)
        assertEquals(
            ReminderPlanner.plan(cfg, pred, today),
            ReminderPlanner.plan(cfg, pred, today),
        )
    }
}
