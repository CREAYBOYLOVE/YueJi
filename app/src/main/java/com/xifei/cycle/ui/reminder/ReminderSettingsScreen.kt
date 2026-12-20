package com.xifei.cycle.ui.reminder

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xifei.cycle.R
import com.xifei.cycle.data.reminder.ReminderPlanState
import com.xifei.cycle.domain.ReminderRules
import com.xifei.cycle.ui.components.EmptyState
import com.xifei.cycle.ui.components.PrimaryActionButton
import com.xifei.cycle.ui.components.SectionCard
import com.xifei.cycle.ui.components.SelectableChip
import com.xifei.cycle.ui.labels.monthDayText
import com.xifei.cycle.ui.theme.Dimens
import com.xifei.cycle.ui.theme.LocalReduceMotion
import kotlinx.coroutines.launch

/**
 * 经期提醒设置页（全屏目的地，从首页「提醒」卡进入）。
 *
 * 页面分四块：开关 → 提前天数 → 提醒时间 → **当前状态**。
 *
 * 状态区是本页的重点：七种 [ReminderPlanState] 必须**逐项可区分**，
 * 每种都有自己的图标 + 标题 + 说明（+ 可执行动作），颜色只是第三层强化。
 * 尤其不允许把下面三种情况混成一句「提醒已关闭」：
 * - 用户自己关的（`Disabled`）；
 * - 系统不让发通知（`PermissionMissing`，必须给出「去开启」的出入口）；
 * - 记录还不够、算不出日期（`PredictionUnavailable`，**绝不显示任何日期**）。
 *
 * 权限说明（Android 13+ / API 33）：
 * - 未授予时先尝试 `POST_NOTIFICATIONS` 运行时请求；
 * - 已被永久拒绝（系统不再弹窗，`shouldShowRequestPermissionRationale == false`）
 *   或系统层面关闭了通知 → 直接跳 `ACTION_APP_NOTIFICATION_SETTINGS`；
 * - 两种情况的按钮都可点击，不会只提示不给路。
 * Android 13 以下不请求任何运行时权限（`POST_NOTIFICATIONS` 不存在），
 * 但「系统层面关掉通知」仍然可能发生，所以照样给系统设置的出口。
 *
 * 时间选择用 Material3 的 [TimePicker]（对话框内），小时 0..23、分钟 0..59 由控件本身约束；
 * 提前天数的区间取自 [ReminderRules]，页面里**没有**写死的 7。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReminderSettingsScreen(
    viewModel: ReminderSettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val ready = state as? ReminderSettingsUiState.Ready

    BackHandler(onBack = onBack)

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val savedMessage = stringResource(R.string.reminder_saved_message)
    val settingsUnavailableMessage = stringResource(R.string.reminder_hint_settings_unavailable)

    LaunchedEffect(viewModel, savedMessage) {
        viewModel.events.collect { event ->
            when (event) {
                ReminderEvent.Saved -> snackbarHostState.showSnackbar(savedMessage)
            }
        }
    }

    // ---- 通知权限：状态探测 + 请求 + 跳系统设置 ----
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    var permissionRequested by rememberSaveable { mutableStateOf(false) }
    // 权限不变化但用户可能刚从系统设置回来，用一个计数器强制重算。
    var permissionCheckKey by remember { mutableIntStateOf(0) }

    val notificationsAllowed = remember(context, permissionCheckKey) {
        areNotificationsAllowed(context)
    }
    val rationaleVisible = remember(activity, permissionCheckKey) {
        activity?.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) == true
    }
    // 还能发起运行时请求的条件：系统需要该权限（API 33+）且当前未授予，
    // 并且「没请求过」或「上次是软拒绝（仍可解释）」——硬拒绝后不再空转请求。
    val canRequestPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        !notificationsAllowed &&
        (!permissionRequested || rationaleVisible)

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { _ ->
        permissionRequested = true
        permissionCheckKey += 1
    }

    // 权限「从否到是」的那一刻让数据层重排一次：权限变化不是配置变化，
    // 不做这一步状态区会一直停在 PermissionMissing。
    var previousAllowed by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(notificationsAllowed) {
        if (previousAllowed == false && notificationsAllowed) {
            viewModel.onNotificationPermissionGranted()
        }
        previousAllowed = notificationsAllowed
    }

    // 从系统设置页返回时重新读一次权限（用户可能在里面打开了通知）。
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) permissionCheckKey += 1
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val openSystemSettings: () -> Unit = {
        if (!openAppNotificationSettings(context)) {
            scope.launch { snackbarHostState.showSnackbar(settingsUnavailableMessage) }
        }
    }

    var showTimePicker by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(R.string.reminder_settings_title)) },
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
                ReminderSettingsUiState.Loading -> item(key = "reminder-loading") { LoadingBlock() }

                is ReminderSettingsUiState.Failed -> item(key = "reminder-failed") {
                    EmptyState(
                        icon = Icons.Filled.Warning,
                        title = stringResource(R.string.reminder_load_failed_title),
                        description = stringResource(current.messageRes),
                        actionLabel = stringResource(R.string.action_retry),
                        onAction = { viewModel.retry() },
                    )
                }

                is ReminderSettingsUiState.Ready -> {
                    item(key = "reminder-switch") {
                        SwitchCard(
                            enabled = current.draft.enabled,
                            canEdit = current.canEdit,
                            onCheckedChange = { viewModel.setEnabled(it) },
                        )
                    }
                    item(key = "reminder-advance") {
                        AdvanceDaysCard(
                            selectedDays = current.draft.advanceDays,
                            // 保存中不让改：chip 没有 enabled 参数，这里以 no-op 的方式暂时冻结输入。
                            onSelect = { if (current.canEdit) viewModel.setAdvanceDays(it) },
                        )
                    }
                    item(key = "reminder-time") {
                        TimeCard(
                            hour = current.draft.hour,
                            minute = current.draft.minute,
                            canEdit = current.canEdit,
                            onOpenPicker = { showTimePicker = true },
                        )
                    }
                    item(key = "reminder-status") {
                        ReminderStatusCard(
                            plan = current.plan,
                            isRescheduling = current.isRescheduling,
                            onRetry = { viewModel.retryPlan() },
                            permissionActions = {
                                PermissionActions(
                                    canRequest = canRequestPermission,
                                    onRequest = {
                                        permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    },
                                    onOpenSettings = openSystemSettings,
                                )
                            },
                        )
                    }
                    item(key = "reminder-errors") {
                        ErrorBlock(
                            errorResIds = buildList {
                                current.errors.forEach { add(it.labelRes()) }
                                if (current.saveFailed) add(R.string.reminder_save_failed)
                            },
                        )
                    }
                    item(key = "reminder-actions") {
                        ActionBlock(
                            canEdit = current.canEdit,
                            isSaving = current.isSaving,
                            hasUnsavedChanges = current.hasUnsavedChanges,
                            onSave = { viewModel.save() },
                        )
                    }
                }
            }
        }
    }

    if (showTimePicker && ready != null) {
        ReminderTimePickerDialog(
            initialHour = ready.draft.hour,
            initialMinute = ready.draft.minute,
            onDismiss = { showTimePicker = false },
            onConfirm = { hour, minute ->
                viewModel.setTime(hour = hour, minute = minute)
                showTimePicker = false
            },
        )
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

/**
 * 开关行。
 *
 * 整行都是可点击区域（[toggleable]，语义角色 [Role.Switch]），而不是只有右侧那个
 * 小小的 Switch 本体 —— 这样点触面积远大于 48dp，读屏也只会播报一个「开关」，
 * 不会出现「文字一个焦点 + 开关一个焦点」的重复。
 */
@Composable
private fun SwitchCard(
    enabled: Boolean,
    canEdit: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    SectionCard(title = stringResource(R.string.reminder_switch_label)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = Dimens.MinTouchTarget)
                .toggleable(
                    value = enabled,
                    enabled = canEdit,
                    role = Role.Switch,
                    onValueChange = onCheckedChange,
                )
                .padding(vertical = Dimens.SpaceXs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.reminder_switch_desc),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(Dimens.SpaceMd))
            // onCheckedChange = null：点击交给外层 toggleable，避免出现两个可点区域与重复播报。
            Switch(checked = enabled, onCheckedChange = null, enabled = canEdit)
        }
    }
}

/**
 * 提前天数：0..[ReminderRules.maxAdvanceDays] 的离散选择。
 *
 * 区间来自 [ReminderRules]，页面里没有写死的上限；`selectableGroup()` 让读屏把这一排
 * 当成一个单选组播报。选中态由 [SelectableChip] 提供三重线索（勾选图标 + 2dp 描边 + 字重）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AdvanceDaysCard(
    selectedDays: Int,
    onSelect: (Int) -> Unit,
) {
    SectionCard(title = stringResource(R.string.reminder_advance_title)) {
        Text(
            text = reminderAdvanceText(selectedDays),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
        ) {
            (ReminderRules.minAdvanceDays..ReminderRules.maxAdvanceDays).forEach { days ->
                SelectableChip(
                    label = if (days <= ReminderRules.minAdvanceDays) {
                        stringResource(R.string.reminder_advance_chip_today)
                    } else {
                        stringResource(R.string.reminder_advance_chip, days)
                    },
                    selected = selectedDays == days,
                    onClick = { onSelect(days) },
                )
            }
        }
        Text(
            text = stringResource(
                R.string.reminder_advance_hint,
                ReminderRules.minAdvanceDays,
                ReminderRules.maxAdvanceDays,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 提醒时间：显示当前墙钟时刻 + 一个打开时间选择器的按钮。 */
@Composable
private fun TimeCard(
    hour: Int,
    minute: Int,
    canEdit: Boolean,
    onOpenPicker: () -> Unit,
) {
    SectionCard(title = stringResource(R.string.reminder_time_title)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = reminderTimeText(hour = hour, minute = minute),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            TextButton(
                onClick = onOpenPicker,
                enabled = canEdit,
                modifier = Modifier.minimumInteractiveComponentSize(),
            ) {
                Text(
                    text = stringResource(R.string.reminder_time_change),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

/**
 * 时间选择对话框。
 *
 * 用 Material3 的 [TimePicker]（24 小时制）：小时 0..23、分钟 0..59 由控件本身约束，
 * 界面拿不到越界值；真正的校验仍在仓库侧（[com.xifei.cycle.domain.model.ReminderValidationError.TIME_OUT_OF_RANGE]）。
 *
 * 为什么用 `Dialog + Surface` 而不是 `AlertDialog`：TimePicker 的时钟盘 + 数字输入框
 * 横向排布需要约 328dp 宽，而 `AlertDialog` 的内容宽度被框架夹在更窄的范围内，
 * 窄屏上会把时钟盘裁掉一截。`Dialog` 的窗口宽度是 wrap_content，放得下整块控件。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReminderTimePickerDialog(
    initialHour: Int,
    initialMinute: Int,
    onDismiss: () -> Unit,
    onConfirm: (hour: Int, minute: Int) -> Unit,
) {
    val timePickerState = rememberTimePickerState(
        initialHour = initialHour,
        initialMinute = initialMinute,
        is24Hour = true,
    )

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(Dimens.RadiusXl),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier.padding(Dimens.SpaceLg),
                verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
            ) {
                Text(
                    text = stringResource(R.string.reminder_time_dialog_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                TimePicker(state = timePickerState)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.minimumInteractiveComponentSize(),
                    ) {
                        Text(text = stringResource(R.string.action_cancel))
                    }
                    TextButton(
                        onClick = { onConfirm(timePickerState.hour, timePickerState.minute) },
                        modifier = Modifier.minimumInteractiveComponentSize(),
                    ) {
                        Text(text = stringResource(R.string.action_confirm))
                    }
                }
            }
        }
    }
}

/**
 * 当前状态卡。
 *
 * 结构固定为「图标 + 标题 + 说明（+ 动作）」，颜色来自 [reminderStatusTone]。
 * 动作槽只在需要用户动手的状态出现：`PermissionMissing` → 权限入口，
 * `Failed` → 重试；其余状态不该出现任何按钮（没有可执行的事就不要放按钮）。
 */
@Composable
private fun ReminderStatusCard(
    plan: ReminderPlanState,
    isRescheduling: Boolean,
    onRetry: () -> Unit,
    permissionActions: @Composable ColumnScope.() -> Unit,
) {
    val tone = reminderStatusTone(plan)
    val shape = RoundedCornerShape(Dimens.RadiusLg)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(tone.container)
            .padding(Dimens.SpaceLg),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
    ) {
        Text(
            text = stringResource(R.string.reminder_status_title),
            style = MaterialTheme.typography.titleMedium,
            color = tone.content,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
        ) {
            Icon(
                imageVector = reminderStatusIcon(plan),
                // 图标是装饰通道：状态已经由下面的文字完整表达，读屏不必再念一遍。
                contentDescription = null,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(Dimens.IconMd),
                tint = tone.content,
            )
            Column(
                // 标题与说明合并成一个语义节点，读屏一次念完，不停顿在「标题」「说明」之间。
                modifier = Modifier
                    .weight(1f)
                    .semantics(mergeDescendants = true) {},
                verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
            ) {
                Text(
                    text = reminderStatusTitle(plan),
                    style = MaterialTheme.typography.titleSmall,
                    color = tone.content,
                )
                reminderStatusDescription(plan)?.let { description ->
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = tone.content,
                    )
                }
                if (plan is ReminderPlanState.Scheduled) {
                    Text(
                        text = stringResource(
                            R.string.reminder_status_next,
                            reminderNotifyText(plan),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = tone.content,
                    )
                    Text(
                        text = stringResource(
                            R.string.reminder_status_period_start,
                            monthDayText(plan.periodStartDate),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = tone.content,
                    )
                    // 闹钟是非精确的（ReminderRules.alarmWindowMillis），
                    // 不能把「09:00」写成精确承诺，这里如实说明可能的误差。
                    Text(
                        text = stringResource(R.string.reminder_status_scheduled_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = tone.content,
                    )
                }
            }
        }

        when (plan) {
            ReminderPlanState.PermissionMissing -> permissionActions()
            is ReminderPlanState.Failed -> PrimaryActionButton(
                text = stringResource(R.string.action_retry),
                onClick = onRetry,
                modifier = Modifier.fillMaxWidth(),
                enabled = !isRescheduling,
                loading = isRescheduling,
                loadingText = stringResource(R.string.reminder_is_rescheduling),
            )

            else -> Unit
        }
    }
}

/**
 * 权限缺失时的出路。
 *
 * - 还能弹系统权限框 → 主按钮「去开启」走 `POST_NOTIFICATIONS` 运行时请求，
 *   同时保留一个「系统设置」的次要入口（被永久拒绝过的用户不必先白点一次）；
 * - 已经无法再弹（永久拒绝 / 系统层面关闭 / Android 13 以下关掉了通知）→
 *   主按钮直接变「去系统设置」。
 *
 * 两条路径都能真的跳转，不存在「只提示不给路」的情况。
 */
@Composable
private fun PermissionActions(
    canRequest: Boolean,
    onRequest: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    if (canRequest) {
        PrimaryActionButton(
            text = stringResource(R.string.reminder_action_enable_permission),
            onClick = onRequest,
            modifier = Modifier.fillMaxWidth(),
        )
        TextButton(
            onClick = onOpenSettings,
            modifier = Modifier
                .fillMaxWidth()
                .minimumInteractiveComponentSize(),
        ) {
            Text(
                text = stringResource(R.string.reminder_action_open_settings_short),
                style = MaterialTheme.typography.labelLarge,
            )
        }
    } else {
        PrimaryActionButton(
            text = stringResource(R.string.reminder_action_open_settings),
            onClick = onOpenSettings,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * 保存按钮与「未保存」提示。
 *
 * 保存中 [PrimaryActionButton] 自身 disabled 并显示进度环（防双击由机制保证）；
 * 草稿与已保存配置不一致时明确提示一句，避免用户以为「开关拨过去就生效了」。
 */
@Composable
private fun ActionBlock(
    canEdit: Boolean,
    isSaving: Boolean,
    hasUnsavedChanges: Boolean,
    onSave: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm)) {
        if (hasUnsavedChanges) {
            Text(
                text = stringResource(R.string.reminder_unsaved_changes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        PrimaryActionButton(
            text = stringResource(R.string.action_save),
            onClick = onSave,
            modifier = Modifier.fillMaxWidth(),
            enabled = canEdit,
            loading = isSaving,
            loadingText = stringResource(R.string.reminder_is_saving),
        )
    }
}

/**
 * 错误块：每条原因**独立成句**逐条显示。
 *
 * 与每日记录页同一套视觉（errorContainer + Warning 图标 + 文字），文字取 onErrorContainer，
 * 保证底色上的正文对比度 ≥4.5:1。动画尊重 [LocalReduceMotion]。
 */
@Composable
private fun ErrorBlock(errorResIds: List<Int>) {
    val reduceMotion = LocalReduceMotion.current
    val containerColor = MaterialTheme.colorScheme.errorContainer
    val contentColor = MaterialTheme.colorScheme.onErrorContainer

    AnimatedVisibility(
        visible = errorResIds.isNotEmpty(),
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
            errorResIds.forEach { errorRes ->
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

/**
 * 系统当前是否允许本应用发通知。
 *
 * 两个条件都要满足：
 * 1. 应用/渠道级别通知总开关是开的（[NotificationManagerCompat.areNotificationsEnabled]，
 *    覆盖用户在系统设置里关掉通知的情况）；
 * 2. Android 13+ 还必须持有 `POST_NOTIFICATIONS` 运行时权限。
 *
 * 注意：这里**只做只读探测**用于决定「请求权限」还是「跳系统设置」，
 * 不发送任何通知、也不注册闹钟 —— 那些是数据层 `ReminderScheduler` 的职责。
 */
private fun areNotificationsAllowed(context: Context): Boolean {
    if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
    return ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS,
    ) == PackageManager.PERMISSION_GRANTED
}

/**
 * 跳到本应用的通知设置页；系统没有这个页面时退回应用详情页。
 *
 * 优先 `ACTION_APP_NOTIFICATION_SETTINGS` + `EXTRA_APP_PACKAGE`（API 26+，minSdk 已满足），
 * 这样用户直接落在「通知」那一页，而不是在应用详情里再找一层。
 *
 * @return false 表示两种 Intent 都没能启动（极少数定制系统），调用方需给出提示。
 */
private fun openAppNotificationSettings(context: Context): Boolean {
    val notificationSettings = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (runCatching { context.startActivity(notificationSettings) }.isSuccess) return true

    val appDetails = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return runCatching { context.startActivity(appDetails) }.isSuccess
}

/** 从任意 Context 里取宿主 Activity（判断「是否还能弹权限框」必须用 Activity）。 */
private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
