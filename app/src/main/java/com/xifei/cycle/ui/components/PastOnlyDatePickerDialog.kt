package com.xifei.cycle.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.xifei.cycle.R
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime

/**
 * 只允许选择「今天及以前」的日期选择对话框。
 *
 * 未来日期是在**机制上**被禁止的（[SelectableDates]），而不是让用户选到未来再报错。
 *
 * 时区说明：DatePicker 内部用 UTC 毫秒表示日期，因此比较基准取「今天」在
 * [TimeZone.UTC] 的零点，回读时也用同一个时区反解。两端用同一把尺子，
 * 东八区用户在早上 08:00 之前不会出现「昨天变成不可选」这类偏移问题。
 *
 * 与 `ui/record/RecordScreen.kt` 里同名的私有实现目前是重复的：本轮被禁止构建，
 * 为了不动已经验证过的阶段 1 文件，暂不把它抽走，留作后续统一。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PastOnlyDatePickerDialog(
    initialDate: LocalDate,
    today: LocalDate,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate) -> Unit,
) {
    val limitMillis = today.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
    val selectableDates = remember(limitMillis) {
        object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long): Boolean =
                utcTimeMillis <= limitMillis

            override fun isSelectableYear(year: Int): Boolean = year <= today.year
        }
    }
    val datePickerState = rememberDatePickerState(
        initialSelectedDateMillis = initialDate.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds(),
        selectableDates = selectableDates,
    )

    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    val millis = datePickerState.selectedDateMillis
                    if (millis == null) onDismiss() else onConfirm(millis.toUtcLocalDate())
                },
            ) {
                Text(text = stringResource(R.string.action_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.action_cancel))
            }
        },
    ) {
        DatePicker(state = datePickerState, modifier = Modifier.fillMaxWidth())
    }
}

private fun Long.toUtcLocalDate(): LocalDate =
    Instant.fromEpochMilliseconds(this).toLocalDateTime(TimeZone.UTC).date
