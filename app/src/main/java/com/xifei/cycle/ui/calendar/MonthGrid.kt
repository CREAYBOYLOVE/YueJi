package com.xifei.cycle.ui.calendar

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus

/**
 * 月历网格的纯计算逻辑，刻意与 Compose 解耦，方便用 JVM 单元测试直接守护。
 *
 * 约定：
 * - 周一为首日（与中文日历习惯一致）。
 * - 网格首尾用 null 占位补齐，保证长度是 7 的整数倍，方便上层按 7 个一行铺开。
 */

const val DAYS_PER_WEEK: Int = 7

/** 年月组合，避免在多处传 (year, month) 两个裸 Int。 */
data class YearMonth(
    val year: Int,
    val month: Int,
) {
    val previous: YearMonth
        get() = if (month == 1) YearMonth(year - 1, 12) else YearMonth(year, month - 1)

    val next: YearMonth
        get() = if (month == 12) YearMonth(year + 1, 1) else YearMonth(year, month + 1)

    companion object {
        fun of(date: LocalDate): YearMonth = YearMonth(date.year, date.monthNumber)
    }
}

/** 该月天数。1 号加上一个 DatePeriod 再求天数差，天然处理闰年与月长。 */
fun daysInMonth(year: Int, month: Int): Int {
    val first = LocalDate(year, month, 1)
    val firstOfNextMonth = first.plus(DatePeriod(months = 1))
    return first.daysUntil(firstOfNextMonth)
}

/**
 * 生成月历网格。第一个元素对应「该月 1 号所在的周」的周一。
 *
 * 例：2026 年 2 月 1 日是周日，则前 6 个元素为 null，第 7 个元素为 2 月 1 日。
 *
 * 列索引直接用 [LocalDate.dayOfWeek] 的 ordinal：kotlinx-datetime 与
 * java.time.DayOfWeek 的声明顺序都是 MONDAY(0) … SUNDAY(6)，
 * 因此 ordinal 就是「周一为首日」的偏移量，不需要额外换算表。
 */
fun buildMonthGrid(year: Int, month: Int): List<LocalDate?> {
    val first = LocalDate(year, month, 1)
    val leadingBlanks = first.dayOfWeek.ordinal
    val totalDays = daysInMonth(year, month)

    val cells = ArrayList<LocalDate?>(leadingBlanks + totalDays + DAYS_PER_WEEK)
    repeat(leadingBlanks) { cells.add(null) }
    for (day in 1..totalDays) {
        cells.add(LocalDate(year, month, day))
    }
    while (cells.size % DAYS_PER_WEEK != 0) {
        cells.add(null)
    }
    return cells
}
