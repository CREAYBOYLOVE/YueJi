package com.xifei.cycle.ui.calendar

import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [buildMonthGrid] / [daysInMonth] / [YearMonth] 的纯函数测试。
 *
 * 所有「某月 1 号是星期几」以及月份天数都是**独立核对过的常量**（用 java.time 复核，见下），
 * 不在测试里用被测代码自身的日期运算推导，避免自我验证。
 *
 * 一周首日为周一，偏移量（leadingBlanks）= 该月 1 号相对周一的列索引：
 * 2026-01→3(周四)、02→6(周日)、03→6(周日)、04→2(周三)、05→4(周五)、06→0(周一)、
 * 07→2(周三)、08→5(周六)、09→1(周二)、10→3(周四)、11→6(周日)、12→1(周二)；
 * 2025-02→5、2028-02→1。
 */
class MonthGridTest {

    private val months = listOf(
        // year, month, 期望偏移, 期望天数
        Month(2026, 1, 3, 31),
        Month(2026, 2, 6, 28),
        Month(2026, 3, 6, 31),
        Month(2026, 4, 2, 30),
        Month(2026, 5, 4, 31),
        Month(2026, 6, 0, 30),
        Month(2026, 7, 2, 31),
        Month(2026, 8, 5, 31),
        Month(2026, 9, 1, 30),
        Month(2026, 10, 3, 31),
        Month(2026, 11, 6, 30),
        Month(2026, 12, 1, 31),
        Month(2025, 2, 5, 28),
        Month(2028, 2, 1, 29),
    )

    @Test
    fun grid_size_is_always_a_multiple_of_seven() {
        months.forEach { m ->
            val grid = buildMonthGrid(m.year, m.month)
            assertEquals(
                "网格长度必须是 7 的倍数：${m.year}-${m.month} size=${grid.size}",
                0,
                grid.size % DAYS_PER_WEEK,
            )
        }
    }

    @Test
    fun leading_blanks_equal_offset_of_first_day() {
        months.forEach { m ->
            val grid = buildMonthGrid(m.year, m.month)
            val leading = grid.take(m.offset)
            assertTrue(
                "1 号之前必须全部是占位 null：${m.year}-${m.month}",
                leading.all { it == null },
            )
            assertEquals(
                "偏移位置必须是 1 号：${m.year}-${m.month}",
                LocalDate(m.year, m.month, 1),
                grid[m.offset],
            )
        }
    }

    @Test
    fun every_day_of_month_appears_exactly_once_in_ascending_order() {
        months.forEach { m ->
            val days = buildMonthGrid(m.year, m.month).filterNotNull()
            assertEquals(
                "非空格数量必须等于当月天数：${m.year}-${m.month}",
                m.length,
                days.size,
            )
            assertEquals(
                "日期必须从 1 号到月末按序递增：${m.year}-${m.month}",
                (1..m.length).map { LocalDate(m.year, m.month, it) },
                days,
            )
        }
    }

    /** 具体形状核对：2026 年 2 月 1 日是周日 → 前 6 个 null，2/1 在第 7 格，共 35 格。 */
    @Test
    fun february_2026_grid_has_expected_shape() {
        val grid = buildMonthGrid(2026, 2)

        assertEquals(35, grid.size)
        assertEquals(6, grid.takeWhile { it == null }.size)
        assertEquals(LocalDate(2026, 2, 1), grid[6])
        assertEquals(LocalDate(2026, 2, 28), grid[33])
        assertNull(grid[34])
        assertEquals(1, grid.count { it == null } - 6) // 仅 1 个尾部占位
    }

    /** 1 号就是周一时没有前置占位，30 天 → 补齐到 35 格（5 个尾部占位）。 */
    @Test
    fun june_2026_has_no_leading_blanks() {
        val grid = buildMonthGrid(2026, 6)

        assertEquals(35, grid.size)
        assertEquals(0, grid.takeWhile { it == null }.size)
        assertEquals(LocalDate(2026, 6, 1), grid[0])
        assertEquals(LocalDate(2026, 6, 30), grid[29])
        assertEquals(5, grid.drop(30).count { it == null })
    }

    /** 闰年 2 月：2028-02-01 是周二 → 1 个前置占位，29 天，补齐到 35 格。 */
    @Test
    fun leap_year_february_has_29_days() {
        val grid = buildMonthGrid(2028, 2)

        assertEquals(29, daysInMonth(2028, 2))
        assertEquals(35, grid.size)
        assertEquals(1, grid.takeWhile { it == null }.size)
        assertEquals(LocalDate(2028, 2, 1), grid[1])
        assertEquals(LocalDate(2028, 2, 29), grid[29])
        assertEquals(29, grid.filterNotNull().size)
    }

    @Test
    fun non_leap_february_has_28_days() {
        assertEquals(28, daysInMonth(2026, 2))
        assertEquals(28, daysInMonth(2025, 2))
        assertEquals(29, daysInMonth(2024, 2))
    }

    /**
     * 4 行短网格：2021-02-01 是周一（偏移 0）且当月 28 天 → 恰好 **28 格 / 4 行**。
     *
     * 这条钉死「补齐到下个 7 的倍数，而不是固定 42 格 / 6 行」这个约定。
     * 若有人为了「行数稳定」把网格改成固定 6 行，2 月会多出一整行空白，此用例立刻红。
     */
    @Test
    fun february_2021_fits_four_rows_with_28_cells() {
        val grid = buildMonthGrid(2021, 2)

        assertEquals(28, grid.size)
        assertEquals(0, grid.size % DAYS_PER_WEEK)
        assertEquals(4, grid.size / DAYS_PER_WEEK)
        // 1 号即周一 → 没有任何前置占位，也没有尾部占位。
        assertEquals(0, grid.count { it == null })
        assertEquals(LocalDate(2021, 2, 1), grid[0])
        assertEquals(LocalDate(2021, 2, 28), grid[27])
        assertEquals(28, grid.filterNotNull().size)
    }

    /**
     * 双向一致性：`daysInMonth` 与网格必须互相印证，两个方向都查。
     * - 方向一（天数 → 格子）：非空格数 == daysInMonth；
     * - 方向二（格子 → 天数）：末格 == 该月最后一天，且总格数 == 行数 × 7（行数 = 向上取整）。
     * 只查一个方向时，「两者一起错」不会被发现。
     */
    @Test
    fun grid_and_days_in_month_agree_in_both_directions() {
        val cases = months.map { it.year to it.month } + (2021 to 2)

        cases.forEach { (year, month) ->
            val expectedDays = daysInMonth(year, month)
            val grid = buildMonthGrid(year, month)
            val days = grid.filterNotNull()

            assertEquals("非空格数应等于 daysInMonth：$year-$month", expectedDays, days.size)
            assertEquals(
                "末格必须是该月最后一天：$year-$month",
                LocalDate(year, month, expectedDays),
                days.last(),
            )
            val leading = grid.takeWhile { it == null }.size
            val rows = (leading + expectedDays + DAYS_PER_WEEK - 1) / DAYS_PER_WEEK
            assertEquals("总格数必须等于行数 × 7：$year-$month", rows * DAYS_PER_WEEK, grid.size)
        }
    }

    @Test
    fun days_in_month_matches_calendar_facts() {
        assertEquals(31, daysInMonth(2026, 1))
        assertEquals(30, daysInMonth(2026, 4))
        assertEquals(31, daysInMonth(2026, 12))
    }

    @Test
    fun year_month_previous_and_next_cross_year_boundaries() {
        assertEquals(YearMonth(2025, 12), YearMonth(2026, 1).previous)
        assertEquals(YearMonth(2026, 2), YearMonth(2026, 1).next)
        assertEquals(YearMonth(2027, 1), YearMonth(2026, 12).next)
        assertEquals(YearMonth(2026, 11), YearMonth(2026, 12).previous)
        assertEquals(YearMonth(2026, 3), YearMonth.of(LocalDate(2026, 3, 15)))
    }

    /** 网格里不得出现本月以外的日期（占位只能是 null）。 */
    @Test
    fun grid_contains_only_dates_of_requested_month() {
        months.forEach { m ->
            buildMonthGrid(m.year, m.month).forEach { date ->
                if (date != null) {
                    assertEquals("月份越界：$date（请求 ${m.year}-${m.month}）", m.year, date.year)
                    assertEquals("月份越界：$date（请求 ${m.year}-${m.month}）", m.month, date.monthNumber)
                }
            }
        }
    }

    private data class Month(val year: Int, val month: Int, val offset: Int, val length: Int)
}
