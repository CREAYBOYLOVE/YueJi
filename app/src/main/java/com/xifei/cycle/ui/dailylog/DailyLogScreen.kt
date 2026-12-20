package com.xifei.cycle.ui.dailylog

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xifei.cycle.R
import com.xifei.cycle.domain.DailyLogRules
import com.xifei.cycle.domain.model.FlowLevel
import com.xifei.cycle.domain.model.MoodLevel
import com.xifei.cycle.domain.model.PainLevel
import com.xifei.cycle.ui.components.EmptyState
import com.xifei.cycle.ui.components.PastOnlyDatePickerDialog
import com.xifei.cycle.ui.components.PrimaryActionButton
import com.xifei.cycle.ui.components.SectionCard
import com.xifei.cycle.ui.components.SelectableChip
import com.xifei.cycle.ui.labels.fullDateText
import com.xifei.cycle.ui.labels.labelRes
import com.xifei.cycle.ui.theme.Dimens
import com.xifei.cycle.ui.theme.LocalReduceMotion
import kotlinx.datetime.LocalDate

/**
 * 每日记录页（全屏目的地）。
 *
 * 状态覆盖：
 * - Loading：仓库首次回包前的极短窗口；
 * - Failed：读取失败，给出**可读原因** + 「重试」，不白屏；
 * - Ready + 无记录：输入区可用，删除按钮不出现（无事可删）；
 * - Ready + 已有记录：四个字段用已存值回填，删除按钮出现且必须二次确认；
 * - 保存中：保存按钮 disabled + 进度环，从机制上防重复写；
 * - 被拒绝：保留**全部**输入，逐条内联显示每条错误的独立文案；
 * - 保存成功：留在本页，弹一条 Snackbar 轻提示（不强制返回，用户可能想接着补一行备注）。
 *
 * 日期可通过标题处的按钮修改，未来日期由 [PastOnlyDatePickerDialog] 在机制上禁止。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DailyLogScreen(
    viewModel: DailyLogViewModel,
    initialDate: LocalDate?,
    entryToken: Int,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val ready = state as? DailyLogUiState.Ready

    // 只有「入场令牌」变化时才重新定位日期：旋转/进程重建会重放这个 effect，
    // 但令牌没变，ViewModel 会直接返回，从而保住用户已经改过的日期。
    LaunchedEffect(entryToken) { viewModel.enter(initialDate, entryToken) }

    val snackbarHostState = remember { SnackbarHostState() }
    val savedMessage = stringResource(R.string.dailylog_saved_message)
    LaunchedEffect(viewModel, savedMessage) {
        viewModel.events.collect { event ->
            when (event) {
                DailyLogEvent.Saved -> snackbarHostState.showSnackbar(savedMessage)
                DailyLogEvent.Deleted -> onBack()
            }
        }
    }

    BackHandler(onBack = onBack)

    // 弹窗显示态进 Bundle：旋转/进程重建后若日期弹窗正开着仍能恢复。
    var showDatePicker by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    if (ready == null) {
                        Text(text = stringResource(R.string.dailylog_title))
                    } else {
                        TextButton(
                            onClick = { showDatePicker = true },
                            modifier = Modifier.minimumInteractiveComponentSize(),
                        ) {
                            Text(
                                text = fullDateText(ready.date),
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Icon(
                                imageVector = Icons.Filled.Edit,
                                contentDescription = stringResource(R.string.dailylog_change_date_cd),
                                modifier = Modifier
                                    .padding(start = Dimens.SpaceXs)
                                    .size(Dimens.IconSm),
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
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
                DailyLogUiState.Loading -> item(key = "dailylog-loading") { LoadingBlock() }

                is DailyLogUiState.Failed -> item(key = "dailylog-failed") {
                    EmptyState(
                        icon = Icons.Filled.Warning,
                        title = stringResource(R.string.home_failed_title),
                        description = stringResource(current.messageRes),
                        actionLabel = stringResource(R.string.action_retry),
                        onAction = { viewModel.retry() },
                    )
                }

                is DailyLogUiState.Ready -> {
                    item(key = "dailylog-status") { StatusLine(current) }
                    item(key = "dailylog-flow") {
                        FlowCard(
                            selected = current.draft.flow,
                            onSelect = { viewModel.selectFlow(it) },
                        )
                    }
                    item(key = "dailylog-pain") {
                        PainCard(
                            selected = current.draft.pain,
                            onSelect = { viewModel.selectPain(it) },
                        )
                    }
                    item(key = "dailylog-mood") {
                        MoodCard(
                            selected = current.draft.mood,
                            onSelect = { viewModel.selectMood(it) },
                        )
                    }
                    item(key = "dailylog-sleep") {
                        SleepCard(
                            draft = current.draft,
                            onHoursChange = { viewModel.setSleepHours(it) },
                            onMinutesChange = { viewModel.setSleepMinutes(it) },
                        )
                    }
                    item(key = "dailylog-note") {
                        NoteCard(
                            draft = current.draft,
                            onNoteChange = { viewModel.setNote(it) },
                        )
                    }
                    item(key = "dailylog-errors") { ErrorBlock(errors = current.errorResIds) }
                    item(key = "dailylog-actions") {
                        ActionBlock(
                            state = current,
                            onSave = { viewModel.save() },
                            onDelete = { viewModel.requestDelete() },
                        )
                    }
                }
            }
        }

        if (showDatePicker && ready != null) {
            PastOnlyDatePickerDialog(
                initialDate = ready.date,
                today = ready.today,
                onDismiss = { showDatePicker = false },
                onConfirm = { date ->
                    viewModel.setDate(date)
                    showDatePicker = false
                },
            )
        }

        if (ready != null && ready.showDeleteConfirm) {
            AlertDialog(
                onDismissRequest = { viewModel.cancelDelete() },
                title = { Text(text = stringResource(R.string.dailylog_delete_title)) },
                text = {
                    Text(
                        text = stringResource(
                            R.string.dailylog_delete_message,
                            fullDateText(ready.date),
                        ),
                    )
                },
                confirmButton = {
                    TextButton(onClick = { viewModel.confirmDelete() }) {
                        Text(text = stringResource(R.string.action_delete))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { viewModel.cancelDelete() }) {
                        Text(text = stringResource(R.string.action_cancel))
                    }
                },
            )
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

/** 顶部状态行：只陈述事实（这天有没有记录），不做任何鼓励性/医疗性表述。 */
@Composable
private fun StatusLine(state: DailyLogUiState.Ready) {
    Text(
        text = stringResource(
            if (state.savedLog == null) R.string.dailylog_new_hint else R.string.dailylog_saved_hint,
        ),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowCard(
    selected: FlowLevel?,
    onSelect: (FlowLevel?) -> Unit,
) {
    SectionCard(title = stringResource(R.string.dailylog_section_flow)) {
        ChipGroup {
            FlowLevel.entries.forEach { level ->
                SelectableChip(
                    label = stringResource(level.labelRes()),
                    selected = selected == level,
                    onClick = { onSelect(level) },
                )
            }
            UnsetChip(
                selected = selected == null,
                onClick = { onSelect(null) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PainCard(
    selected: PainLevel?,
    onSelect: (PainLevel?) -> Unit,
) {
    SectionCard(title = stringResource(R.string.dailylog_section_pain)) {
        ChipGroup {
            PainLevel.entries.forEach { level ->
                SelectableChip(
                    label = stringResource(level.labelRes()),
                    selected = selected == level,
                    onClick = { onSelect(level) },
                )
            }
            UnsetChip(
                selected = selected == null,
                onClick = { onSelect(null) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MoodCard(
    selected: MoodLevel?,
    onSelect: (MoodLevel?) -> Unit,
) {
    SectionCard(title = stringResource(R.string.dailylog_section_mood)) {
        ChipGroup {
            MoodLevel.entries.forEach { level ->
                SelectableChip(
                    label = stringResource(level.labelRes()),
                    selected = selected == level,
                    onClick = { onSelect(level) },
                )
            }
            UnsetChip(
                selected = selected == null,
                onClick = { onSelect(null) },
            )
        }
    }
}

/**
 * 一组互斥 chip 的容器。
 *
 * `selectableGroup()` 让读屏把整组当成一个单选组播报，并支持组内方向键切换；
 * 这是「选中态不能只靠颜色」之外的第二层无障碍保障。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipGroup(content: @Composable () -> Unit) {
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
    ) {
        content()
    }
}

/** 「未记录」chip：把某个字段显式清空回 null，与「填了但值是 0/无」区分开。 */
@Composable
private fun UnsetChip(
    selected: Boolean,
    onClick: () -> Unit,
) {
    SelectableChip(
        label = stringResource(R.string.dailylog_option_unset),
        selected = selected,
        onClick = onClick,
    )
}

@Composable
private fun SleepCard(
    draft: DailyLogDraft,
    onHoursChange: (String) -> Unit,
    onMinutesChange: (String) -> Unit,
) {
    SectionCard(title = stringResource(R.string.dailylog_section_sleep)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMd),
        ) {
            OutlinedTextField(
                value = draft.sleepHoursText,
                onValueChange = onHoursChange,
                label = { Text(text = stringResource(R.string.dailylog_sleep_hours)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = Dimens.MinTouchTarget),
            )
            OutlinedTextField(
                value = draft.sleepMinutesText,
                onValueChange = onMinutesChange,
                label = { Text(text = stringResource(R.string.dailylog_sleep_minutes)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = Dimens.MinTouchTarget),
            )
        }
        Text(
            text = stringResource(R.string.dailylog_sleep_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun NoteCard(
    draft: DailyLogDraft,
    onNoteChange: (String) -> Unit,
) {
    SectionCard(title = stringResource(R.string.dailylog_section_note)) {
        OutlinedTextField(
            value = draft.note,
            onValueChange = onNoteChange,
            placeholder = { Text(text = stringResource(R.string.dailylog_note_hint)) },
            minLines = 3,
            maxLines = 6,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = Dimens.MinTouchTarget),
        )
        // 实时字数：不做硬截断，让用户自己决定删哪句；超限时给文字提示（不只靠颜色），
        // 真正的拒绝仍由仓库的 NOTE_TOO_LONG 决定。
        Text(
            text = stringResource(
                R.string.dailylog_note_counter,
                draft.note.length,
                DailyLogRules.maxNoteLength,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = if (draft.isNoteTooLong) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        if (draft.isNoteTooLong) {
            Text(
                text = stringResource(R.string.dailylog_note_over_limit),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

/**
 * 错误块：每条错误**独立成句**逐条显示，绝不合并成一句「保存失败」。
 *
 * 视觉上用 errorContainer 底色 + Warning 图标 + 文字三重表达；文字取 onErrorContainer，
 * 保证在 errorContainer 上仍有 ≥4.5:1 的正文对比度（Material3 语义色对本身就按此校准）。
 */
@Composable
private fun ErrorBlock(errors: List<Int>) {
    val reduceMotion = LocalReduceMotion.current
    val containerColor = MaterialTheme.colorScheme.errorContainer
    val contentColor = MaterialTheme.colorScheme.onErrorContainer

    AnimatedVisibility(
        visible = errors.isNotEmpty(),
        enter = if (reduceMotion) EnterTransition.None else fadeIn() + expandVertically(),
        exit = if (reduceMotion) ExitTransition.None else fadeOut() + shrinkVertically(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Dimens.RadiusMd))
                .background(containerColor)
                .padding(Dimens.SpaceLg),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
        ) {
            errors.forEach { errorRes ->
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm)) {
                    Icon(
                        imageVector = Icons.Filled.Warning,
                        contentDescription = null,
                        modifier = Modifier.size(Dimens.IconSm),
                        tint = contentColor,
                    )
                    Text(
                        text = stringResource(errorRes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentColor,
                    )
                }
            }
        }
    }
}

@Composable
private fun ActionBlock(
    state: DailyLogUiState.Ready,
    onSave: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm)) {
        PrimaryActionButton(
            text = stringResource(R.string.action_save),
            onClick = onSave,
            modifier = Modifier.fillMaxWidth(),
            enabled = state.canSave,
            loading = state.isSaving,
            loadingText = stringResource(R.string.dailylog_is_saving),
        )
        // 删除只在这一天已有记录时出现。
        if (state.canDelete) {
            OutlinedButton(
                onClick = onDelete,
                enabled = state.canSave,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = Dimens.MinTouchTarget),
            ) {
                if (state.isDeleting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(Dimens.SpaceSm))
                } else {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = null,
                        modifier = Modifier.size(Dimens.IconSm),
                    )
                    Spacer(Modifier.width(Dimens.SpaceSm))
                }
                Text(
                    text = stringResource(
                        if (state.isDeleting) R.string.dailylog_is_deleting else R.string.action_delete,
                    ),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
        }
    }
}
