package com.xifei.cycle.ui.dailylog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.xifei.cycle.R
import com.xifei.cycle.domain.model.DailyLog
import com.xifei.cycle.ui.labels.labelRes
import com.xifei.cycle.ui.theme.Dimens

/**
 * 每日记录摘要：首页「今天」卡与日历「这一天的信息」共用同一份呈现。
 *
 * 设计约束：
 * - 只显示**真实存在的项**，null 的项不显示，不补「未记录：—」这类占位；
 * - 每行都是「字段名：值」的文字标签，不依赖颜色或图标传达信息；
 * - 备注最多 3 行后省略，避免一条长备注把首页挤满。
 */
@Composable
fun DailyLogSummaryLines(
    log: DailyLog,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
    ) {
        log.flow?.let { level ->
            SummaryLine(
                text = stringResource(R.string.dailylog_summary_flow, stringResource(level.labelRes())),
            )
        }
        log.pain?.let { level ->
            SummaryLine(
                text = stringResource(R.string.dailylog_summary_pain, stringResource(level.labelRes())),
            )
        }
        log.mood?.let { level ->
            SummaryLine(
                text = stringResource(R.string.dailylog_summary_mood, stringResource(level.labelRes())),
            )
        }
        log.sleepMinutes?.let { minutes ->
            SummaryLine(
                text = stringResource(R.string.dailylog_summary_sleep, sleepDurationText(minutes)),
            )
        }
        log.note?.takeIf { it.isNotBlank() }?.let { note ->
            SummaryLine(
                text = stringResource(R.string.dailylog_summary_note, note),
                maxLines = NOTE_SUMMARY_MAX_LINES,
            )
        }
    }
}

@Composable
private fun SummaryLine(
    text: String,
    maxLines: Int = Int.MAX_VALUE,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * 睡眠分钟数 → 中文时长。
 *
 * 0 分钟按「0 分钟」显示而不是隐藏：`sleepMinutes = 0` 是用户明确填写的值，
 * 属于真实数据；真正「没有数据」的情形是 null，由调用方决定不显示。
 */
@Composable
fun sleepDurationText(minutes: Int): String {
    val hours = minutes / 60
    val rest = minutes % 60
    return when {
        hours == 0 -> stringResource(R.string.dailylog_sleep_value_minutes, rest)
        rest == 0 -> stringResource(R.string.dailylog_sleep_value_hours, hours)
        else -> stringResource(R.string.dailylog_sleep_value_both, hours, rest)
    }
}

private const val NOTE_SUMMARY_MAX_LINES = 3
