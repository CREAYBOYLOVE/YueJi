package com.xifei.cycle.ui.labels

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.xifei.cycle.R
import com.xifei.cycle.domain.model.CycleRecord
import kotlinx.datetime.LocalDate

/**
 * 日期相关的展示格式。
 *
 * 全部走 strings.xml 的格式化占位符（`%1$d月%2$d日`），不在这里手拼中文字符串，
 * 这样以后加语言只需新增 values-xx/strings.xml。
 * 注意：这里只做「展示格式化」，任何日期算术都在领域层用 LocalDate 完成。
 */

/** 「M月d日」 */
@Composable
fun monthDayText(date: LocalDate): String =
    stringResource(R.string.date_month_day, date.monthNumber, date.dayOfMonth)

/** 「yyyy年M月d日」 */
@Composable
fun fullDateText(date: LocalDate): String =
    stringResource(R.string.date_full, date.year, date.monthNumber, date.dayOfMonth)

/** 「M月d日 至 M月d日」，用于记录区间。 */
@Composable
fun rangeText(start: LocalDate, end: LocalDate): String =
    stringResource(R.string.record_range, monthDayText(start), monthDayText(end))

/** 「M月d日 至 M月d日」+ 天数由调用方用 stringResource(R.string.record_duration, days) 追加。 */
@Composable
fun recordRangeText(record: CycleRecord): String = rangeText(record.startDate, record.endDate)
