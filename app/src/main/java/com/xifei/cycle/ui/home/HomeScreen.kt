package com.xifei.cycle.ui.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xifei.cycle.R
import com.xifei.cycle.data.reminder.ReminderPlanState
import com.xifei.cycle.domain.model.CycleRecord
import com.xifei.cycle.domain.model.PredictionNote
import com.xifei.cycle.ui.components.ConfidencePill
import com.xifei.cycle.ui.components.EmptyState
import com.xifei.cycle.ui.components.PhaseBadge
import com.xifei.cycle.ui.components.SectionCard
import com.xifei.cycle.ui.dailylog.DailyLogSummaryLines
import com.xifei.cycle.ui.labels.labelRes
import com.xifei.cycle.ui.labels.monthDayText
import com.xifei.cycle.ui.labels.recordRangeText
import com.xifei.cycle.ui.reminder.reminderAccentColor
import com.xifei.cycle.ui.reminder.reminderStatusIcon
import com.xifei.cycle.ui.reminder.reminderSummaryText
import com.xifei.cycle.ui.theme.Dimens
import com.xifei.cycle.ui.theme.LocalCyclePalette
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil

/**
 * 首页：预测卡片 + 今天 + 估算说明 + 最近记录 + 主按钮 + 注意事项入口 + 提醒入口。
 *
 * 所有数据来自 [HomeViewModel]，本文件不做任何日期计算、不持有任何示例数据。
 * 状态覆盖：加载中 / 读取失败 / 有预测 / 数据不足（空库与记录不够都属于此分支）。
 *
 * 阶段 3 只做增量插入：新增「提醒」入口卡（[reminderPlan] 由 AppRoot 从
 * `ReminderScheduler.planState()` 取得）。预测卡片、今天卡、本期注意事项入口等
 * 既有结构与文案一律未改。
 */
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onAddRecord: () -> Unit,
    onOpenRecords: () -> Unit,
    onOpenTodayLog: () -> Unit,
    onOpenCareTips: () -> Unit,
    reminderPlan: ReminderPlanState,
    onOpenReminder: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenLanguage: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = Dimens.SpaceLg,
            end = Dimens.SpaceLg,
            top = Dimens.SpaceSm,
            bottom = Dimens.SpaceXl,
        ),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMd),
    ) {
        when (val current = state) {
            HomeUiState.Loading -> item(key = "home-loading") { LoadingSection() }

            HomeUiState.Failed -> item(key = "home-failed") {
                EmptyState(
                    icon = Icons.Filled.Warning,
                    title = stringResource(R.string.home_failed_title),
                    description = stringResource(R.string.home_failed),
                    actionLabel = stringResource(R.string.action_retry),
                    onAction = onRetry,
                )
            }

            is HomeUiState.Ready -> {
                item(key = "home-prediction") { PredictionCard(current) }
                item(key = "home-actions") {
                    Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMd)) {
                        val red = LocalCyclePalette.current.menstrual
                        Button(
                            onClick = onAddRecord,
                            modifier = Modifier.weight(1f).heightIn(min = Dimens.MinTouchTarget),
                            shape = RoundedCornerShape(Dimens.RadiusMd),
                            colors = ButtonDefaults.buttonColors(red.accent, red.onAccent),
                        ) {
                            Text(stringResource(R.string.action_record_period))
                        }
                        Button(
                            onClick = onOpenTodayLog,
                            modifier = Modifier.weight(1f).heightIn(min = Dimens.MinTouchTarget),
                            shape = RoundedCornerShape(Dimens.RadiusMd),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                        ) {
                            Text(stringResource(if (current.todayLog == null) R.string.action_record_today
                                else R.string.action_edit_today_log))
                        }
                    }
                }
                item(key = "home-today") { TodayLogCard(current) }
                item(key = "home-recent") { RecentRecordsCard(current, onOpenRecords) }
                item(key = "home-notes") { NotesCard(current.prediction.notes) }
                item(key = "home-care-tips") {
                    CareTipsEntry(state = current, onOpen = onOpenCareTips)
                }
                item(key = "home-reminder") {
                    ReminderEntry(plan = reminderPlan, onOpen = onOpenReminder)
                }
                item(key = "home-backup") {
                    BackupEntry(onOpen = onOpenBackup)
                }
                item(key = "home-language") {
                    LanguageEntry(onOpen = onOpenLanguage)
                }
            }
        }
    }
}

@Composable
private fun LoadingSection() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Dimens.SpaceXl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(28.dp),
            strokeWidth = 2.dp,
        )
        Spacer(Modifier.height(Dimens.SpaceMd))
        Text(
            text = stringResource(R.string.storage_loading_title),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun PredictionCard(state: HomeUiState.Ready) {
    val prediction = state.prediction
    val next = prediction.nextPeriodStart
    val muted = Color(0xFFE0EFFF)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Dimens.RadiusXl))
            .background(Brush.linearGradient(listOf(Color(0xFF05256C), Color(0xFF0765EC))))
            .drawBehind {
                val hub = Offset(size.width - 62.dp.toPx(), 64.dp.toPx())
                val silk = Color.White.copy(alpha = 0.19f)
                val rays = List(12) { i ->
                    val angle = i * Math.PI / 6
                    Offset(kotlin.math.cos(angle).toFloat(), kotlin.math.sin(angle).toFloat())
                }
                val web = Path()
                for ((i, ray) in rays.withIndex()) {
                    val nextRay = rays[(i + 1) % rays.size]
                    drawLine(silk, hub, hub + ray * 158.dp.toPx(), 1.dp.toPx())
                    for (radius in 58..158 step 25) {
                        val r = radius.dp.toPx()
                        val start = hub + ray * r
                        val end = hub + nextRay * r
                        val control = hub + (ray + nextRay) * (r * 0.42f)
                        web.moveTo(start.x, start.y)
                        web.quadraticTo(control.x, control.y, end.x, end.y)
                    }
                }
                drawPath(web, silk, style = Stroke(1.dp.toPx()))
            }
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMd),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs)) {
                Text(stringResource(R.string.home_prediction_title), color = muted,
                    style = MaterialTheme.typography.titleSmall)
                if (state.hasPrediction && next != null) {
                    Text(monthDayText(next), color = Color.White,
                        style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                    Text(distanceText(state.today, next), color = Color.White)
                } else {
                    Text(stringResource(R.string.home_insufficient_title), color = Color.White,
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.home_insufficient_progress,
                        prediction.completedCycles, state.minCyclesForPrediction),
                        color = muted, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Image(painterResource(R.drawable.ic_launcher), null, Modifier.size(84.dp))
        }
        if (state.hasPrediction || prediction.phaseOnReferenceDate != null) {
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm)) {
                if (state.hasPrediction) ConfidencePill(level = prediction.confidence)
                prediction.phaseOnReferenceDate?.let { PhaseBadge(phase = it) }
            }
        }
        prediction.cycleDayOnReferenceDate?.let {
            Text(stringResource(R.string.home_cycle_day, it), color = Color.White)
        }
        Text(stringResource(if (state.hasPrediction) R.string.home_disclaimer else R.string.home_insufficient_hint),
            style = MaterialTheme.typography.bodySmall, color = muted)
    }
}

@Composable
private fun distanceText(today: LocalDate, nextStart: LocalDate): String {
    val days = today.daysUntil(nextStart)
    return when {
        days > 0 -> stringResource(R.string.home_prediction_days_until, days)
        days == 0 -> stringResource(R.string.home_prediction_today)
        else -> stringResource(R.string.home_prediction_days_passed, -days)
    }
}

@Composable
private fun NotesCard(notes: List<PredictionNote>) {
    SectionCard(title = stringResource(R.string.home_notes_title)) {
        notes.forEach { note ->
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm)) {
                Icon(
                    imageVector = Icons.Filled.Info,
                    contentDescription = null,
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .size(Dimens.IconSm),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(note.labelRes()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        HorizontalDivider(modifier = Modifier.padding(vertical = Dimens.SpaceXs))
        Text(
            text = stringResource(R.string.home_disclaimer),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun RecentRecordsCard(state: HomeUiState.Ready, onOpenRecords: () -> Unit) {
    SectionCard(title = stringResource(R.string.home_recent_title)) {
        if (state.recentRecords.isEmpty()) {
            Text(
                text = stringResource(R.string.home_recent_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        } else {
            state.recentRecords.forEach { record ->
                RecordRow(record)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.totalRecordCount > 0) {
                Text(
                    text = stringResource(R.string.home_records_total, state.totalRecordCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Spacer(Modifier.height(Dimens.SpaceXs))
            }
            TextButton(
                onClick = onOpenRecords,
                modifier = Modifier.minimumInteractiveComponentSize(),
            ) {
                Text(
                    text = stringResource(R.string.action_view_all),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@Composable
private fun RecordRow(record: CycleRecord) {
    val palette = LocalCyclePalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Dimens.SpaceXs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = recordRangeText(record),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.record_duration, record.durationDays),
            style = MaterialTheme.typography.bodySmall,
            color = palette.menstrual.accent,
        )
    }
}

@Composable
private fun TodayLogCard(state: HomeUiState.Ready) {
    SectionCard(title = stringResource(R.string.home_today_title)) {
        val log = state.todayLog
        if (log == null) {
            Text(
                text = stringResource(R.string.home_today_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.home_today_empty_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            DailyLogSummaryLines(log = log)
        }
    }
}

/**
 * 「本期注意事项」入口（阶段 2 新增）。
 *
 * 入口上直接给出**当前阶段徽标**（颜色 + 图标 + 中文阶段名三重冗余）；
 * 数据不足时如实说明「暂时无法判断当前阶段」，不会随便挑一个阶段显示。
 */
@Composable
private fun CareTipsEntry(
    state: HomeUiState.Ready,
    onOpen: () -> Unit,
) {
    SectionCard(title = stringResource(R.string.home_care_tips_title)) {
        val phase = state.prediction.phaseOnReferenceDate
        if (phase != null) {
            PhaseBadge(phase = phase)
        } else {
            Text(
                text = stringResource(R.string.home_care_tips_no_phase),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = stringResource(R.string.home_care_tips_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(
            onClick = onOpen,
            modifier = Modifier
                .fillMaxWidth()
                .minimumInteractiveComponentSize(),
        ) {
            Text(
                text = stringResource(R.string.action_open_care_tips),
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

/**
 * 「提醒」入口（阶段 3 新增）。
 *
 * 入口上直接给出**当前计划状态的一句话摘要**，而不是「去设置提醒」这种不提状态的文案：
 * 「已开启 · 11月30日 09:00」与「通知权限未授予」对用户的意义完全不同，
 * 把权限问题藏在设置页里，用户会以为提醒已经生效了。
 *
 * 信息冗余与无障碍：
 * - 图标（[reminderStatusIcon]）+ 文字摘要（[reminderSummaryText]）+ 颜色（[reminderAccentColor]）；
 * - 图标 `contentDescription = null`：摘要把状态说全了，读屏不必重复念一遍图标；
 * - 文字取 `onSurface`，图标取 `reminderAccentColor`（对 surface ≥4.5:1），
 *   灰度模式下仍然靠图标形状与文字区分；
 * - 点击区由 `TextButton + minimumInteractiveComponentSize()` 保证 ≥48dp。
 */
@Composable
private fun ReminderEntry(
    plan: ReminderPlanState,
    onOpen: () -> Unit,
) {
    SectionCard(title = stringResource(R.string.reminder_home_card_title)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
        ) {
            Icon(
                imageVector = reminderStatusIcon(plan),
                contentDescription = null,
                modifier = Modifier.size(Dimens.IconMd),
                tint = reminderAccentColor(plan),
            )
            Text(
                text = reminderSummaryText(plan),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Text(
            text = stringResource(R.string.reminder_home_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(
            onClick = onOpen,
            modifier = Modifier
                .fillMaxWidth()
                .minimumInteractiveComponentSize(),
        ) {
            Text(
                text = stringResource(R.string.reminder_home_action),
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

/**
 * 「本地备份与分享」入口（阶段 4 新增，纯增量插入）。
 *
 * 明确写出「仅在本机，不联网」，避免用户误以为会上传。
 * 图标 + 文字双通道；点击区由 `TextButton + minimumInteractiveComponentSize()` 保证 ≥48dp。
 */
@Composable
private fun BackupEntry(onOpen: () -> Unit) {
    SectionCard(title = stringResource(R.string.home_backup_card_title)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
        ) {
            Icon(
                imageVector = Icons.Filled.Storage,
                contentDescription = null,
                modifier = Modifier.size(Dimens.IconMd),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.home_backup_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        TextButton(
            onClick = onOpen,
            modifier = Modifier
                .fillMaxWidth()
                .minimumInteractiveComponentSize(),
        ) {
            Text(
                text = stringResource(R.string.home_backup_action),
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

/**
 * 「语言」入口（纯增量插入，紧跟在备份卡之后）。
 *
 * 仿 [BackupEntry] 的结构：图标 + 说明 + 48dp 的 TextButton。
 * 文案全部来自三语资源，卡片标题本身也会随当前语言变化。
 */
@Composable
private fun LanguageEntry(onOpen: () -> Unit) {
    SectionCard(title = stringResource(R.string.home_language_card_title)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
        ) {
            Icon(
                imageVector = Icons.Filled.Language,
                contentDescription = null,
                modifier = Modifier.size(Dimens.IconMd),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.home_language_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        TextButton(
            onClick = onOpen,
            modifier = Modifier
                .fillMaxWidth()
                .minimumInteractiveComponentSize(),
        ) {
            Text(
                text = stringResource(R.string.home_language_action),
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}
