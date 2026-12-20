package com.xifei.cycle.domain

import com.xifei.cycle.domain.backup.ShareOptions
import com.xifei.cycle.domain.backup.buildShareSummary
import com.xifei.cycle.domain.model.DailyLog
import com.xifei.cycle.domain.model.FlowLevel
import com.xifei.cycle.domain.model.MoodLevel
import com.xifei.cycle.domain.model.PainLevel
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [buildShareSummary] 的脱敏口径测试。**纯 JUnit**：函数是纯函数，不读时钟/文件/Context。
 *
 * ## 锁定的契约
 * - 默认 [ShareOptions] 四个开关全 false：只有区间、有记录天数、流量分布；
 * - 每个开关只追加自己那一段，四个全开时全部出现；
 * - 闭区间过滤（含两端），区间外不进摘要；空输入给明确空文案而不是示例数据；
 * - 任何情况下都不出现备注原文（除非显式打开 includeNotes）、密码、文件路径、加密材料。
 *
 * ## 为什么用 `SECRET_NOTE_XYZ` 这种独特值
 * 如果只断言「不包含某条普通备注」，可能因为摘要本来就没写备注而假绿。独特哨兵值
 * 让「泄露」与「没输出」可区分；同时它出现在**入参**里，能真正检验脱敏过滤。
 */
class ShareSummaryTest {

    // ---------------------------------------------------------------- 默认口径（脱敏）

    /** 默认口径只暴露统计信息：区间 + 有记录天数 + 流量分布。 */
    @Test
    fun default_options_expose_only_range_logged_days_and_flow() {
        val summary = buildShareSummary(sampleLogs(), FROM, TO)

        assertTrue(summary.contains("月迹分享摘要"))
        assertTrue("统计区间必须在摘要里", summary.contains("统计区间：2026-03-01 至 2026-03-07"))
        assertTrue(summary.contains("有记录天数：3"))
        assertTrue("流量分布必须在摘要里", summary.contains("流量分布："))
        assertTrue("流量按等级+天数输出", summary.contains("少量 1 天"))
        assertTrue(summary.contains("中等 1 天"))
        assertTrue(summary.contains("大量 1 天"))
    }

    /** 核心脱敏断言：入参里有敏感备注/疼痛/情绪/睡眠，默认摘要里一个都不能漏出去。 */
    @Test
    fun default_options_never_leak_note_pain_mood_or_sleep_details() {
        val summary = buildShareSummary(sampleLogs(), FROM, TO)

        assertFalse("备注原文绝不能出现在默认摘要", summary.contains(SECRET_NOTE))
        assertFalse(summary.contains("疼痛分布"))
        assertFalse(summary.contains("情绪分布"))
        assertFalse(summary.contains("睡眠："))
        assertFalse(summary.contains("备注："))
        // 用只在 pain/mood 里出现的中文名做反证，避免「标签没输出但值漏了」。
        assertFalse("PainLevel.SEVERE 的文案不得泄露", summary.contains("严重"))
        assertFalse("MoodLevel.HAPPY 的文案不得泄露", summary.contains("愉快"))
    }

    // ---------------------------------------------------------------- 四个开关各自独立

    @Test
    fun include_pain_only_adds_pain_section() {
        val summary = buildShareSummary(sampleLogs(), FROM, TO, ShareOptions(includePain = true))

        assertTrue(summary.contains("疼痛分布："))
        assertTrue(summary.contains("严重 1 天"))
        assertFalse(summary.contains("情绪分布"))
        assertFalse(summary.contains("睡眠："))
        assertFalse(summary.contains("备注："))
        assertFalse(summary.contains(SECRET_NOTE))
    }

    @Test
    fun include_mood_only_adds_mood_section() {
        val summary = buildShareSummary(sampleLogs(), FROM, TO, ShareOptions(includeMood = true))

        assertTrue(summary.contains("情绪分布："))
        assertTrue(summary.contains("愉快 1 天"))
        assertFalse(summary.contains("疼痛分布"))
        assertFalse(summary.contains("睡眠："))
        assertFalse(summary.contains("备注："))
    }

    @Test
    fun include_sleep_only_adds_sleep_section() {
        val summary = buildShareSummary(sampleLogs(), FROM, TO, ShareOptions(includeSleep = true))

        // 3 天各 480 分钟 → 平均 480 → 8 小时 0 分（整数除法）。
        assertTrue("睡眠段应出现", summary.contains("睡眠："))
        assertTrue(summary.contains("已记录 3 天，平均 8 小时 0 分"))
        assertFalse(summary.contains("疼痛分布"))
        assertFalse(summary.contains("情绪分布"))
        assertFalse(summary.contains("备注："))
    }

    @Test
    fun include_notes_only_adds_note_section_with_secret_value() {
        val summary = buildShareSummary(sampleLogs(), FROM, TO, ShareOptions(includeNotes = true))

        assertTrue(summary.contains("备注："))
        assertTrue("显式打开后备注才出现，且值正确", summary.contains(SECRET_NOTE))
        assertFalse(summary.contains("疼痛分布"))
        assertFalse(summary.contains("情绪分布"))
        assertFalse(summary.contains("睡眠："))
    }

    /** 四个全开：四段都在，且各自的中文名/值都对得上。 */
    @Test
    fun all_options_on_adds_every_section() {
        val summary = buildShareSummary(
            sampleLogs(),
            FROM,
            TO,
            ShareOptions(includeNotes = true, includePain = true, includeMood = true, includeSleep = true),
        )

        assertTrue(summary.contains("流量分布："))
        assertTrue(summary.contains("疼痛分布："))
        assertTrue(summary.contains("情绪分布："))
        assertTrue(summary.contains("睡眠："))
        assertTrue(summary.contains("备注："))
        assertTrue(summary.contains(SECRET_NOTE))
        assertTrue(summary.contains("严重 1 天"))
        assertTrue(summary.contains("愉快 1 天"))
    }

    // ---------------------------------------------------------------- 区间过滤 / 空输入

    /** 闭区间：from/to 两端命中，区间外的备注哨兵不得出现。 */
    @Test
    fun records_outside_range_are_excluded() {
        val logs = listOf(
            DailyLog(date = d(2026, 2, 28), note = "OUTSIDE_BEFORE_XYZ"),
            DailyLog(date = FROM, flow = FlowLevel.LIGHT, note = "INSIDE_XYZ"),
            DailyLog(date = d(2026, 3, 8), note = "OUTSIDE_AFTER_XYZ"),
        )

        val summary = buildShareSummary(logs, FROM, TO, ShareOptions(includeNotes = true))

        assertTrue(summary.contains("INSIDE_XYZ"))
        assertFalse(summary.contains("OUTSIDE_BEFORE_XYZ"))
        assertFalse(summary.contains("OUTSIDE_AFTER_XYZ"))
        assertTrue("只有 1 天在区间内", summary.contains("有记录天数：1"))
    }

    /** 空列表给明确空文案（有记录天数 0、流量分布「无」），不编造示例数据。 */
    @Test
    fun empty_logs_give_explicit_empty_text_not_sample_data() {
        val summary = buildShareSummary(emptyList(), FROM, TO)

        assertTrue(summary.contains("有记录天数：0"))
        assertTrue(summary.contains("流量分布：无"))
        assertFalse(summary.contains("少量 1 天"))
        assertFalse(summary.contains("示例"))
    }

    /** 备注里的换行被压成单行，避免破坏「一行一条」的可读性或夹带诱导文本。 */
    @Test
    fun note_newlines_are_flattened_into_a_single_line() {
        val logs = listOf(DailyLog(date = FROM, note = "第一行\n诱导第二行"))

        val summary = buildShareSummary(logs, FROM, TO, ShareOptions(includeNotes = true))

        assertTrue("换行应被替换成空格", summary.contains("第一行 诱导第二行"))
        assertEquals(
            "两条文字必须在同一行",
            1,
            summary.lines().count { it.contains("诱导第二行") },
        )
    }

    // ---------------------------------------------------------------- 接口层面的不可泄露

    /** 签名里根本没有密码/路径/加密材料入参；此处再断言输出中不出现这些字符串。 */
    @Test
    fun summary_never_contains_paths_passwords_or_crypto_material() {
        val summary = buildShareSummary(
            sampleLogs(),
            FROM,
            TO,
            ShareOptions(includeNotes = true, includePain = true, includeMood = true, includeSleep = true),
        )

        val forbidden = listOf(
            "/data/data", "file://", ".xbf", "XIFEIBACKUP1", "PBKDF2", "AES/GCM", "password", "密码", "密钥",
        )
        forbidden.forEach { needle ->
            assertFalse("摘要不得包含「$needle」", summary.contains(needle, ignoreCase = true))
        }
    }

    // ---------------------------------------------------------------- 工具

    private fun sampleLogs(): List<DailyLog> = listOf(
        DailyLog(
            date = d(2026, 3, 2),
            flow = FlowLevel.LIGHT,
            pain = PainLevel.SEVERE,
            mood = MoodLevel.HAPPY,
            sleepMinutes = 480,
            note = SECRET_NOTE,
        ),
        DailyLog(
            date = d(2026, 3, 4),
            flow = FlowLevel.MEDIUM,
            pain = PainLevel.MILD,
            mood = MoodLevel.CALM,
            sleepMinutes = 480,
        ),
        DailyLog(
            date = d(2026, 3, 6),
            flow = FlowLevel.HEAVY,
            pain = PainLevel.NONE,
            mood = MoodLevel.LOW,
            sleepMinutes = 480,
        ),
    )

    private fun d(year: Int, month: Int, day: Int): LocalDate = LocalDate(year, month, day)

    private companion object {
        const val SECRET_NOTE = "SECRET_NOTE_XYZ"
        val FROM: LocalDate = LocalDate(2026, 3, 1)
        val TO: LocalDate = LocalDate(2026, 3, 7)
    }
}
