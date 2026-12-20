package com.xifei.cycle.ui.calendar

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xifei.cycle.R
import com.xifei.cycle.domain.CycleRules
import com.xifei.cycle.ui.components.EmptyState
import com.xifei.cycle.ui.components.PrimaryActionButton
import com.xifei.cycle.ui.components.SectionCard
import com.xifei.cycle.ui.dailylog.DailyLogSummaryLines
import com.xifei.cycle.ui.labels.fullDateText
import com.xifei.cycle.ui.theme.Dimens
import com.xifei.cycle.ui.theme.LocalCyclePalette
import kotlinx.datetime.LocalDate

/**
 * 日历页：手写月历网格（周一为首日）+ 图例 + 选中日详情。
 *
 * 手写而不是用 Material3 DatePicker 的原因：本页需要同时叠加四类语义标记
 * （已记录经期 / 预计经期 / 易孕窗口 / 排卵日），DatePicker 无法表达。
 *
 * 标记的表达一律是「形状 + 文字」，颜色只做强化：
 * - 已记录经期：实心圆
 * - 预计经期：空心圆（描边）
 * - 易孕窗口：日期下方小圆点
 * - 排卵日：加粗描边
 * - 今天：圆角方框 + 加粗数字 + 下方短横线
 */
@Composable
fun CalendarScreen(
    viewModel: CalendarViewModel,
    onRecordFromDay: (LocalDate) -> Unit,
    onOpenDailyLog: (LocalDate) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Dimens.SpaceSm),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMd),
    ) {
        when (val current = state) {
            CalendarUiState.Loading -> LoadingBlock()

            CalendarUiState.Failed -> EmptyState(
                icon = Icons.Filled.Warning,
                title = stringResource(R.string.home_failed_title),
                description = stringResource(R.string.calendar_failed),
                actionLabel = stringResource(R.string.action_retry),
                onAction = onRetry,
            )

            is CalendarUiState.Ready -> {
                MonthHeader(
                    month = current.displayedMonth,
                    onPrevious = { viewModel.showPreviousMonth() },
                    onNext = { viewModel.showNextMonth() },
                    onToday = viewModel::showToday,
                )
                WeekdayHeader()
                MonthGridSection(
                    state = current,
                    onSelect = { viewModel.selectDate(it) },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SelectedDaySection(
                    state = current,
                    onRecordFromDay = onRecordFromDay,
                    onOpenDailyLog = onOpenDailyLog,
                )
                Legend()
                Spacer(Modifier.height(Dimens.SpaceMd))
            }
        }
    }
}

@Composable
private fun LoadingBlock() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Dimens.SpaceXxl),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
    }
}

@Composable
private fun MonthHeader(
    month: YearMonth,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onToday: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = onPrevious,
            modifier = Modifier.minimumInteractiveComponentSize(),
        ) {
            Icon(
                imageVector = Icons.Filled.KeyboardArrowLeft,
                contentDescription = stringResource(R.string.calendar_prev_month),
            )
        }
        Text(
            text = stringResource(R.string.calendar_month_title, month.year, month.month),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        TextButton(onClick = onToday) {
            Text(stringResource(R.string.label_today))
        }
        IconButton(
            onClick = onNext,
            modifier = Modifier.minimumInteractiveComponentSize(),
        ) {
            Icon(
                imageVector = Icons.Filled.KeyboardArrowRight,
                contentDescription = stringResource(R.string.calendar_next_month),
            )
        }
    }
}

@Composable
private fun WeekdayHeader() {
    val labels = listOf(
        R.string.calendar_weekday_mon,
        R.string.calendar_weekday_tue,
        R.string.calendar_weekday_wed,
        R.string.calendar_weekday_thu,
        R.string.calendar_weekday_fri,
        R.string.calendar_weekday_sat,
        R.string.calendar_weekday_sun,
    )
    Row(modifier = Modifier.fillMaxWidth()) {
        labels.forEach { labelRes ->
            Text(
                text = stringResource(labelRes),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun MonthGridSection(
    state: CalendarUiState.Ready,
    onSelect: (LocalDate) -> Unit,
) {
    // 每天的状态只与（记录集合 / 预测 / 今天 / 当前月份格子）有关，
    // 缓存一次避免每帧重算 42 个格子；cells 必须进 keys，否则切月会读到旧缓存。
    val statuses = remember(state.cells, state.records, state.prediction, state.today) {
        state.cells.filterNotNull().associateWith { date ->
            dayStatusOf(date, state.today, state.records, state.prediction)
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        state.cells.chunked(DAYS_PER_WEEK).forEach { week ->
            Row(modifier = Modifier.fillMaxWidth()) {
                week.forEach { date ->
                    if (date == null) {
                        Spacer(
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(1f),
                        )
                    } else {
                        DayCell(
                            date = date,
                            status = statuses[date] ?: DayStatus(),
                            selected = state.selectedDate == date,
                            onClick = { onSelect(date) },
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DayCell(
    date: LocalDate,
    status: DayStatus,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalCyclePalette.current
    val menstrual = palette.menstrual
    val ovulation = palette.ovulation

    val shape = if (status.isToday) RoundedCornerShape(Dimens.RadiusSm) else CircleShape
    val fill = when {
        status.isRecordedPeriod -> menstrual.accent
        status.isToday -> MaterialTheme.colorScheme.surfaceContainerHighest
        else -> Color.Transparent
    }
    val markBorder = when {
        status.isOvulation -> BorderStroke(2.dp, ovulation.accent)
        status.isPredictedPeriod && !status.isRecordedPeriod -> BorderStroke(1.5.dp, menstrual.accent)
        else -> null
    }
    val numberColor = when {
        status.isRecordedPeriod -> menstrual.onAccent
        status.isPredictedPeriod -> menstrual.accent
        status.isOvulation -> ovulation.accent
        else -> MaterialTheme.colorScheme.onSurface
    }

    val selectLabel = stringResource(R.string.action_select_date)
    val todayDescription = if (status.isToday) {
        stringResource(R.string.cd_today_cell, date.dayOfMonth)
    } else {
        null
    }

    Box(
        modifier = modifier
            .clickable(onClickLabel = selectLabel, onClick = onClick)
            .semantics { if (todayDescription != null) contentDescription = todayDescription },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .size(if (status.isToday) Dimens.DaySquare else Dimens.DayCircle)
                    .clip(shape)
                    .background(fill)
                    .then(
                        if (markBorder != null) Modifier.border(markBorder, shape) else Modifier,
                    )
                    .then(
                        if (selected) {
                            Modifier.border(
                                BorderStroke(2.dp, MaterialTheme.colorScheme.onSurface),
                                shape,
                            )
                        } else {
                            Modifier
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = date.dayOfMonth.toString(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = numberColor,
                    fontWeight = if (status.isToday) FontWeight.Bold else null,
                )
            }
            if (status.isFertile) {
                Box(
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .size(Dimens.DayDot)
                        .clip(CircleShape)
                        .background(ovulation.accent),
                )
            }
            if (status.isToday) {
                Box(
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .width(12.dp)
                        .height(2.dp)
                        .clip(RoundedCornerShape(1.dp))
                        .background(MaterialTheme.colorScheme.primary),
                )
            }
        }
    }
}

@Composable
private fun Legend() {
    val palette = LocalCyclePalette.current
    SectionCard(title = stringResource(R.string.calendar_legend_title)) {
        LegendRow(text = stringResource(R.string.calendar_legend_recorded)) {
            Box(
                modifier = Modifier
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(palette.menstrual.accent),
            )
        }
        LegendRow(text = stringResource(R.string.calendar_legend_predicted)) {
            Box(
                modifier = Modifier
                    .size(14.dp)
                    .clip(CircleShape)
                    .border(BorderStroke(1.5.dp, palette.menstrual.accent), CircleShape),
            )
        }
        LegendRow(text = stringResource(R.string.calendar_legend_fertile)) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(palette.ovulation.accent),
            )
        }
        LegendRow(text = stringResource(R.string.calendar_legend_ovulation)) {
            Box(
                modifier = Modifier
                    .size(14.dp)
                    .clip(CircleShape)
                    .border(BorderStroke(2.dp, palette.ovulation.accent), CircleShape),
            )
        }
        LegendRow(text = stringResource(R.string.calendar_legend_today)) {
            Box(
                modifier = Modifier
                    .size(14.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outline,
                        shape = RoundedCornerShape(4.dp),
                    ),
            )
        }
    }
}

@Composable
private fun LegendRow(text: String, swatch: @Composable () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
    ) {
        Box(modifier = Modifier.size(Dimens.IconMd), contentAlignment = Alignment.Center) {
            swatch()
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SelectedDaySection(
    state: CalendarUiState.Ready,
    onRecordFromDay: (LocalDate) -> Unit,
    onOpenDailyLog: (LocalDate) -> Unit,
) {
    val palette = LocalCyclePalette.current
    val selected = state.selectedDate
    val status = state.selectedStatus

    SectionCard(title = stringResource(R.string.calendar_day_info_title)) {
        if (selected == null || status == null) {
            Text(
                text = stringResource(R.string.calendar_select_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@SectionCard
        }

        Text(
            text = fullDateText(selected),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (status.isToday) {
            StatusLine(
                text = stringResource(R.string.label_today),
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (status.isRecordedPeriod) {
            StatusLine(
                text = stringResource(R.string.calendar_day_recorded),
                color = palette.menstrual.accent,
            )
        }
        if (status.isPredictedPeriod) {
            StatusLine(
                text = stringResource(R.string.calendar_day_predicted),
                color = palette.menstrual.accent,
            )
        }
        if (status.isFertile) {
            StatusLine(
                text = stringResource(R.string.calendar_day_fertile),
                color = palette.ovulation.accent,
            )
        }
        if (status.isOvulation) {
            StatusLine(
                text = stringResource(R.string.calendar_day_ovulation),
                color = palette.ovulation.accent,
            )
        }
        if (!status.hasCycleMark) {
            Text(
                text = stringResource(R.string.calendar_day_no_mark),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // ---- 阶段 2 增量：这一天的每日记录（未来日期不显示，避免暗示可以记录未来） ----
        if (selected <= state.today) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(
                text = stringResource(R.string.calendar_day_log_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val dailyLog = state.selectedDailyLog
            if (dailyLog == null) {
                Text(
                    text = stringResource(R.string.calendar_day_log_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                DailyLogSummaryLines(log = dailyLog)
            }
            OutlinedButton(
                onClick = { onOpenDailyLog(selected) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = Dimens.MinTouchTarget),
            ) {
                Text(
                    text = stringResource(
                        if (dailyLog == null) {
                            R.string.action_record_this_day
                        } else {
                            R.string.action_edit_this_day_log
                        },
                    ),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
        }
        // ---- 增量结束 ----

        // 「以此为开始日记录」是经期记录入口：经期允许预先登记未来日期，
        // 上界与 RecordValidator 共用 CycleRules.maxFutureDaysAllowed，杜绝两处口径漂移。
        // 上面 469 行的每日记录区仍只到今天 —— 每日症状记录不允许未来，两者语义不同。
        val maxFutureDay = LocalDate.fromEpochDays(
            state.today.toEpochDays() + CycleRules.Default.maxFutureDaysAllowed,
        )
        if (selected <= maxFutureDay) {
            PrimaryActionButton(
                text = stringResource(R.string.calendar_record_from_day),
                onClick = { onRecordFromDay(selected) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun StatusLine(text: String, color: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(color),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
