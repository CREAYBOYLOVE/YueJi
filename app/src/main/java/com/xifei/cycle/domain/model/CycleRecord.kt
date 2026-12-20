package com.xifei.cycle.domain.model

import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil

/**
 * 一次已记录的经期，起止日期均为「日期」而不是日期时间。
 *
 * 约定：
 * - [startDate] 与 [endDate] 都是闭区间端点，即单日经期的 start == end。
 * - [id] 为 0 表示尚未落库；落库后由数据库分配。
 * - 本类型是领域模型，不含任何 Android / Room 类型，保证可在 JVM 单元测试中直接构造。
 */
data class CycleRecord(
    val id: Long = NO_ID,
    val startDate: LocalDate,
    val endDate: LocalDate,
) {
    /** 经期持续天数（闭区间，含首尾），例如 3/1–3/5 为 5 天。 */
    val durationDays: Int
        get() = startDate.daysUntil(endDate) + 1

    companion object {
        const val NO_ID: Long = 0L
    }
}
