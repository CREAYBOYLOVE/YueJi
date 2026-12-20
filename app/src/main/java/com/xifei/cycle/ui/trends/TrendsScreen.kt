package com.xifei.cycle.ui.trends

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xifei.cycle.R
import com.xifei.cycle.domain.model.FlowLevel
import com.xifei.cycle.domain.model.MoodLevel
import com.xifei.cycle.domain.model.PainLevel
import com.xifei.cycle.domain.model.TrendSummary
import com.xifei.cycle.ui.components.EmptyState
import com.xifei.cycle.ui.components.SectionCard
import com.xifei.cycle.ui.components.SelectableChip
import com.xifei.cycle.ui.dailylog.sleepDurationText
import com.xifei.cycle.ui.labels.labelRes
import com.xifei.cycle.ui.labels.monthDayText
import com.xifei.cycle.ui.theme.Dimens
import com.xifei.cycle.ui.theme.LocalCyclePalette
import com.xifei.cycle.ui.theme.LocalReduceMotion

/**
 * 趋势页（底部第 3 个 tab）。
 *
 * 三条硬规则：
 * 1. **不自己统计**：数字全部来自 `TrendCalculator.calculate` 的返回值，UI 只做渲染；
 * 2. **不显示假数据**：区间内一条记录都没有时走空态（[EmptyState]），
 *    绝不显示「0 天」的分布、示例条或空白图表；
 * 3. **每条都有文字 + 数值**（如「中等 3 天」），颜色只作辅助强化，
 *    分布条本身是纯装饰，读屏与灰度模式下信息不丢。
 */
@Composable
fun TrendsScreen(
    viewModel: TrendsViewModel,
    onRecordToday: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val selectedRange by viewModel.selectedRange.collectAsStateWithLifecycle()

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
        item(key = "trends-title") {
            Text(
                text = stringResource(R.string.trends_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }

        item(key = "trends-range") {
            RangeSelector(
                selected = selectedRange,
                onSelect = { viewModel.selectRange(it) },
            )
        }

        when (val current = state) {
            TrendsUiState.Loading -> item(key = "trends-loading") { LoadingBlock() }

            TrendsUiState.Failed -> item(key = "trends-failed") {
                EmptyState(
                    icon = Icons.Filled.Warning,
                    title = stringResource(R.string.home_failed_title),
                    description = stringResource(R.string.trends_failed),
                    actionLabel = stringResource(R.string.action_retry),
                    onAction = { viewModel.retry() },
                )
            }

            is TrendsUiState.Ready -> {
                item(key = "trends-span") {
                    Text(
                        text = stringResource(
                            R.string.trends_range_span,
                            monthDayText(current.from),
                            monthDayText(current.to),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                item(key = "trends-logged") {
                    LoggedDaysCard(current.summary)
                }

                if (current.isEmpty) {
                    item(key = "trends-empty") {
                        EmptyState(
                            icon = Icons.Filled.Info,
                            title = stringResource(R.string.trends_empty_title),
                            description = stringResource(R.string.trends_empty_body),
                            actionLabel = stringResource(R.string.trends_empty_action),
                            onAction = onRecordToday,
                        )
                    }
                } else {
                    item(key = "trends-flow") {
                        FlowDistributionCard(current.summary)
                    }
                    item(key = "trends-pain") {
                        PainDistributionCard(current.summary)
                    }
                    item(key = "trends-mood") {
                        MoodDistributionCard(current.summary)
                    }
                    item(key = "trends-sleep") {
                        SleepCard(current.summary)
                    }
                    item(key = "trends-disclaimer") {
                        Text(
                            text = stringResource(R.string.trends_disclaimer),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RangeSelector(
    selected: TrendRange,
    onSelect: (TrendRange) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm)) {
        Text(
            text = stringResource(R.string.trends_range_label),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // 单选组：两个范围互斥，读屏会播报「已选中」。
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
        ) {
            TrendRange.entries.forEach { range ->
                SelectableChip(
                    label = stringResource(range.labelRes),
                    selected = selected == range,
                    onClick = { onSelect(range) },
                )
            }
        }
    }
}

@Composable
private fun LoadingBlock() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Dimens.SpaceXl),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
    }
}

@Composable
private fun LoggedDaysCard(summary: TrendSummary) {
    SectionCard {
        Text(
            text = stringResource(
                R.string.trends_logged_days,
                summary.loggedDays,
                summary.daysInRange,
            ),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.trends_logged_days_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun FlowDistributionCard(summary: TrendSummary) {
    val palette = LocalCyclePalette.current
    val rows = FlowLevel.entries.mapNotNull { level ->
        val count = summary.flowCounts[level] ?: 0
        if (count <= 0) {
            null
        } else {
            DistributionRow(
                label = stringResource(level.labelRes()),
                count = count,
                maxCount = summary.flowCounts.values.maxOrNull() ?: count,
                barColor = palette.menstrual.accent,
            )
        }
    }
    DistributionCard(title = stringResource(R.string.trends_section_flow), rows = rows)
}

@Composable
private fun PainDistributionCard(summary: TrendSummary) {
    val palette = LocalCyclePalette.current
    val rows = PainLevel.entries.mapNotNull { level ->
        val count = summary.painCounts[level] ?: 0
        if (count <= 0) {
            null
        } else {
            DistributionRow(
                label = stringResource(level.labelRes()),
                count = count,
                maxCount = summary.painCounts.values.maxOrNull() ?: count,
                barColor = palette.luteal.accent,
            )
        }
    }
    DistributionCard(title = stringResource(R.string.trends_section_pain), rows = rows)
}

@Composable
private fun MoodDistributionCard(summary: TrendSummary) {
    val palette = LocalCyclePalette.current
    val rows = MoodLevel.entries.mapNotNull { level ->
        val count = summary.moodCounts[level] ?: 0
        if (count <= 0) {
            null
        } else {
            DistributionRow(
                label = stringResource(level.labelRes()),
                count = count,
                maxCount = summary.moodCounts.values.maxOrNull() ?: count,
                barColor = palette.ovulation.accent,
            )
        }
    }
    DistributionCard(title = stringResource(R.string.trends_section_mood), rows = rows)
}

/**
 * 一组分布条。
 *
 * [rows] 为空表示这一组**一项都没有记录**（例如区间内有记录但没人填过疼痛），
 * 此时如实显示「暂无」，而不是画一排 0 长度的条。
 */
@Composable
private fun DistributionCard(
    title: String,
    rows: List<DistributionRow>,
) {
    SectionCard(title = title) {
        if (rows.isEmpty()) {
            Text(
                text = stringResource(R.string.trends_group_none),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@SectionCard
        }
        rows.forEach { row -> DistributionBar(row) }
    }
}

/** 一行分布数据：文字标签 + 天数 + 条形（条形是辅助通道）。 */
private data class DistributionRow(
    val label: String,
    val count: Int,
    val maxCount: Int,
    val barColor: Color,
)

/** 分布条增长动画时长。短到不打断阅读，长到能看出「哪一条更长」的变化。 */
private const val BAR_ANIMATION_MILLIS = 300

@Composable
private fun DistributionBar(row: DistributionRow) {
    val reduceMotion = LocalReduceMotion.current
    val target = if (row.maxCount <= 0) 0f else row.count.toFloat() / row.maxCount.toFloat()
    val fraction by animateFloatAsState(
        targetValue = target,
        // reduce-motion 开启时直接跳到终值（snap），否则用固定时长的 tween：
        // 刻意不用 spring，避免回弹让条长短暂超过目标值（那会让数字与图形一时不一致）。
        animationSpec = if (reduceMotion) snap() else tween(durationMillis = BAR_ANIMATION_MILLIS),
        label = "trendBar",
    )
    val shape = RoundedCornerShape(Dimens.SpaceXs)
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest

    Column(
        modifier = Modifier
            .fillMaxWidth()
            // 合并成一个无障碍节点，读屏一次念完「中等 3 天」。
            .semantics(mergeDescendants = true) {}
            .padding(vertical = Dimens.SpaceXs),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = row.label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.trends_count_days, row.count),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(Dimens.BarTrack)
                .clip(shape)
                .background(trackColor),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .clip(shape)
                    .background(row.barColor),
            )
        }
    }
}

@Composable
private fun SleepCard(summary: TrendSummary) {
    SectionCard(title = stringResource(R.string.trends_section_sleep)) {
        val average = summary.averageSleepMinutes
        if (summary.sleepSampleDays == 0 || average == null) {
            // sleepSampleDays == 0 时**绝不显示 0**：没有数据就是没有数据。
            Text(
                text = stringResource(R.string.trends_sleep_none),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            return@SectionCard
        }
        Text(
            text = sleepDurationText(average),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.trends_sleep_samples, summary.sleepSampleDays),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
