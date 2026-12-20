package com.xifei.cycle.ui.record

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xifei.cycle.R
import com.xifei.cycle.domain.CycleRules
import com.xifei.cycle.domain.model.CycleRecord
import com.xifei.cycle.ui.components.EmptyState
import com.xifei.cycle.ui.components.PrimaryActionButton
import com.xifei.cycle.ui.components.SectionCard
import com.xifei.cycle.ui.labels.monthDayText
import com.xifei.cycle.ui.labels.recordRangeText
import com.xifei.cycle.ui.theme.Dimens
import com.xifei.cycle.ui.theme.LocalReduceMotion
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime

/**
 * 记录页（全屏目的地）。
 *
 * 状态覆盖：
 * - Loading：数据库首次回包前的极短窗口
 * - Failed：读取失败，给出可读错误而不是白屏
 * - Ready + 空库：真实的空状态文案，绝不预填任何示例记录
 * - Ready + 有数据：全部记录可编辑、可删除（删除必须二次确认）
 *
 * 日期选择用 Material3 DatePickerDialog，并通过 [SelectableDates] 从机制上
 * 禁止选择未来日期（不是靠事后校验报错）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordScreen(
    viewModel: RecordViewModel,
    initialStartDate: LocalDate?,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    // 同一次导航在旋转后复用标识，重新从首页或日历进入时才初始化表单。
    val entryId = rememberSaveable { java.util.UUID.randomUUID().toString() }
    LaunchedEffect(entryId) { viewModel.prepareNewRecord(initialStartDate, entryId) }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                RecordEvent.Saved -> onBack()
            }
        }
    }

    // 弹窗显示态进 Bundle：旋转/进程重建后若弹窗正开着仍能恢复，不再被静默关掉。
    var showStartPicker by rememberSaveable { mutableStateOf(false) }
    var showEndPicker by rememberSaveable { mutableStateOf(false) }

    // 全屏目的地自己拥有返回语义（阶段 2 起路由在 AppRoot 手写，不经 navigation 库）。
    BackHandler(onBack = onBack)

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(R.string.records_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.cd_close),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(
                start = Dimens.SpaceLg,
                end = Dimens.SpaceLg,
                top = Dimens.SpaceSm,
                bottom = Dimens.SpaceXl,
            ),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMd),
        ) {
            when (val current = state) {
                RecordUiState.Loading -> item(key = "record-loading") {
                    LoadingBlock()
                }

                RecordUiState.Failed -> item(key = "record-failed") {
                    EmptyState(
                        icon = Icons.Filled.Warning,
                        title = stringResource(R.string.home_failed_title),
                        description = stringResource(R.string.record_failed),
                        actionLabel = stringResource(R.string.action_retry),
                        onAction = onRetry,
                    )
                }

                is RecordUiState.Ready -> {
                    item(key = "record-form") {
                        FormCard(
                            form = current.form,
                            onStartClick = { showStartPicker = true },
                            onEndClick = { showEndPicker = true },
                            onSave = { viewModel.save() },
                            onCancelEditing = { viewModel.cancelEditing() },
                        )
                    }
                    item(key = "record-list") {
                        RecordListCard(
                            records = current.records,
                            onEdit = { viewModel.editRecord(it) },
                            onDelete = { viewModel.requestDelete(it) },
                        )
                    }
                }
            }
        }

        val ready = state as? RecordUiState.Ready
        if (ready != null) {
            if (showStartPicker) {
                CycleDatePickerDialog(
                    initialDate = ready.form.startDate ?: ready.today,
                    today = ready.today,
                    onDismiss = { showStartPicker = false },
                    onConfirm = { date ->
                        viewModel.setStartDate(date)
                        showStartPicker = false
                    },
                )
            }
            if (showEndPicker) {
                CycleDatePickerDialog(
                    initialDate = ready.form.endDate ?: ready.form.startDate ?: ready.today,
                    today = ready.today,
                    onDismiss = { showEndPicker = false },
                    onConfirm = { date ->
                        viewModel.setEndDate(date)
                        showEndPicker = false
                    },
                )
            }
            ready.pendingDelete?.let { target ->
                DeleteConfirmDialog(
                    record = target,
                    isDeleting = ready.form.isDeleting,
                    onConfirm = { viewModel.confirmDelete() },
                    onDismiss = { viewModel.cancelDelete() },
                )
            }
        }
    }
}

@Composable
private fun LoadingBlock() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Dimens.SpaceXl),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
        Text(
            text = stringResource(R.string.storage_loading_title),
            modifier = Modifier.padding(start = Dimens.SpaceMd),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun FormCard(
    form: RecordForm,
    onStartClick: () -> Unit,
    onEndClick: () -> Unit,
    onSave: () -> Unit,
    onCancelEditing: () -> Unit,
) {
    val reduceMotion = LocalReduceMotion.current
    val title = if (form.isEditing) {
        stringResource(R.string.record_form_title_edit)
    } else {
        stringResource(R.string.record_form_title_new)
    }

    SectionCard(title = title) {
        Text(
            text = stringResource(R.string.record_form_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        DateField(
            label = stringResource(R.string.record_start_date),
            date = form.startDate,
            onClick = onStartClick,
        )
        DateField(
            label = stringResource(R.string.record_end_date),
            date = form.endDate,
            onClick = onEndClick,
        )

        form.durationDays?.let { days ->
            Text(
                text = stringResource(R.string.record_duration_label, days),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }

        AnimatedVisibility(
            visible = form.errorResIds.isNotEmpty(),
            enter = if (reduceMotion) EnterTransition.None else fadeIn() + expandVertically(),
            exit = if (reduceMotion) ExitTransition.None else fadeOut() + shrinkVertically(),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs)) {
                form.errorResIds.forEach { errorRes ->
                    Text(
                        text = stringResource(errorRes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        PrimaryActionButton(
            text = stringResource(R.string.action_save),
            onClick = onSave,
            modifier = Modifier.fillMaxWidth(),
            enabled = !form.isDeleting,
            loading = form.isSaving,
            loadingText = stringResource(R.string.record_is_saving),
        )

        if (form.isEditing) {
            TextButton(
                onClick = onCancelEditing,
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize(),
            ) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@Composable
private fun DateField(
    label: String,
    date: LocalDate?,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = Dimens.MinTouchTarget),
        shape = RoundedCornerShape(Dimens.RadiusMd),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.SpaceLg, vertical = Dimens.SpaceMd),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = date?.let { monthDayText(it) }
                    ?: stringResource(R.string.record_not_selected),
                style = MaterialTheme.typography.titleSmall,
                color = if (date != null) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                textAlign = TextAlign.End,
            )
        }
    }
}

@Composable
private fun RecordListCard(
    records: List<CycleRecord>,
    onEdit: (CycleRecord) -> Unit,
    onDelete: (CycleRecord) -> Unit,
) {
    SectionCard(title = stringResource(R.string.record_list_title)) {
        if (records.isEmpty()) {
            Text(
                text = stringResource(R.string.record_list_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@SectionCard
        }
        records.forEach { record ->
            RecordListRow(
                record = record,
                onEdit = { onEdit(record) },
                onDelete = { onDelete(record) },
            )
        }
    }
}

@Composable
private fun RecordListRow(
    record: CycleRecord,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Dimens.SpaceXs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = recordRangeText(record),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.record_duration, record.durationDays),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(
            onClick = onEdit,
            modifier = Modifier.minimumInteractiveComponentSize(),
        ) {
            Icon(
                imageVector = Icons.Filled.Edit,
                contentDescription = stringResource(R.string.action_edit),
            )
        }
        IconButton(
            onClick = onDelete,
            modifier = Modifier.minimumInteractiveComponentSize(),
        ) {
            Icon(
                imageVector = Icons.Filled.Delete,
                contentDescription = stringResource(R.string.action_delete),
            )
        }
    }
}

@Composable
private fun DeleteConfirmDialog(
    record: CycleRecord,
    isDeleting: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.record_delete_title)) },
        text = {
            Text(
                text = stringResource(
                    R.string.record_delete_message,
                    recordRangeText(record),
                ),
            )
        },
        confirmButton = {
            // 与 isSaving 的保存按钮同口径：删除执行中禁用确认按钮，防重复点击。
            TextButton(onClick = onConfirm, enabled = !isDeleting) {
                Text(text = stringResource(R.string.action_delete))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.action_cancel))
            }
        },
    )
}

/**
 * 允许选择「今天 + maxFutureDaysAllowed」及以前的所有日期。
 *
 * 过去日期始终可选（补记历史经期是核心场景），只把未来上界从「今天」放宽到
 * 「今天 + maxFutureDaysAllowed」。上界与领域层 [com.xifei.cycle.domain.impl.RecordValidator]
 * 共用 [CycleRules.maxFutureDaysAllowed]，保证「能选到」与「能保存」口径一致，
 * 也不会放开到无限未来。年份上限同步放宽到上界所在年份（含跨年）。
 *
 * DatePicker 内部使用 UTC 毫秒，因此比较基准也取 [TimeZone.UTC] 的当天零点，
 * 与 [toUtcLocalDate] 的反解保持一致，避免时区偏移造成「边界日不可选」这类问题。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CycleDatePickerDialog(
    initialDate: LocalDate,
    today: LocalDate,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate) -> Unit,
    maxFutureDaysAllowed: Int = CycleRules.Default.maxFutureDaysAllowed,
) {
    val lastSelectableDate = LocalDate.fromEpochDays(today.toEpochDays() + maxFutureDaysAllowed)
    val limitMillis = lastSelectableDate.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
    val selectableDates = remember(limitMillis) {
        object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long): Boolean =
                utcTimeMillis <= limitMillis

            override fun isSelectableYear(year: Int): Boolean = year <= lastSelectableDate.year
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
        DatePicker(state = datePickerState)
    }
}

private fun Long.toUtcLocalDate(): LocalDate =
    Instant.fromEpochMilliseconds(this).toLocalDateTime(TimeZone.UTC).date
