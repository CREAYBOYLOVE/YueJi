package com.xifei.cycle.ui.backup

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xifei.cycle.R
import com.xifei.cycle.domain.backup.BackupMeta
import com.xifei.cycle.domain.backup.ImportStrategy
import com.xifei.cycle.ui.components.PrimaryActionButton
import com.xifei.cycle.ui.components.SectionCard
import com.xifei.cycle.ui.theme.Dimens
import com.xifei.cycle.ui.theme.LocalReduceMotion

/**
 * 导入页。
 *
 * 流程（两阶段 inspect，对应 [ImportPhase]）：
 * 选文件（[GetContent] → Uri）→ 复制到 `cacheDir/imports/` → 无密码 inspect（只看文件头）
 * → 检查通过 → 输入密码 → 带密码 inspect（解密读五项元数据）→ 核对展示
 * → 强制选策略（默认未选）→ 开始导入（REPLACE 需二次确认）→ 结果。
 *
 * - 密码用 `remember`（**不是** `rememberSaveable`）：明文不进 Bundle，旋转/进程重建后
 *   自然清空，用户重新输入；这是刻意的安全取舍，已在交付报告标注；
 * - 任何 FAILURE / CANCELLED / INSPECT_FAILED / REVEAL_FAILED 状态都不展示统计数字，
 *   并明确写出「未改动数据」，避免用户误以为导入已经发生。
 */
@Composable
fun ImportScreen(
    viewModel: ImportViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val reduceMotion = LocalReduceMotion.current

    // 明文密码不落 Bundle：用 remember 而非 rememberSaveable。
    var password by remember { mutableStateOf("") }
    val unknownName = stringResource(R.string.import_file_unknown)

    // 选文件：拿到 content Uri 后交给 ViewModel 复制到 cacheDir/imports/ 再检查，
    // 绝不把 Uri 直接传给服务层。
    val pickLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri: Uri? ->
        if (uri != null) {
            val name = queryDisplayName(context, uri) ?: unknownName
            // onFileChosen 内部会 cancelAll（含清理暂存的密码）并从干净状态重启整条流程。
            password = ""
            viewModel.onFileChosen(uri, name)
        }
    }

    // 替换二次确认对话框：正文明确「删除三张表 + 不可撤销」，必须显式点「确认替换」。
    if (state.showReplaceConfirm) {
        ReplaceConfirmDialog(
            onConfirm = viewModel::confirmReplace,
            onDismiss = viewModel::dismissReplaceConfirm,
        )
    }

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
        item(key = "import-intro") {
            SectionCard(title = stringResource(R.string.import_title)) {
                Text(
                    text = stringResource(R.string.import_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                PrimaryActionButton(
                    text = stringResource(R.string.import_action_pick),
                    onClick = { pickLauncher.launch("*/*") },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = state.phase != ImportPhase.COPYING &&
                        state.phase != ImportPhase.INSPECTING &&
                        state.phase != ImportPhase.REVEALING &&
                        state.phase != ImportPhase.IMPORTING,
                )
            }
        }

        when (state.phase) {
            ImportPhase.COPYING -> item(key = "import-copying") {
                ProgressLine(text = stringResource(R.string.import_is_copying))
            }

            ImportPhase.INSPECTING -> item(key = "import-inspecting") {
                ProgressLine(text = stringResource(R.string.import_is_inspecting))
            }

            ImportPhase.INSPECT_FAILED -> item(key = "import-inspect-failed") {
                BackupErrorBlock(
                    lines = listOfNotNull(
                        stringResource(R.string.import_inspect_failed_title),
                        state.inspectError?.let { stringResource(it.labelRes()) },
                        stringResource(R.string.import_failed_body),
                    ),
                    reduceMotion = reduceMotion,
                )
            }

            // 第一步通过、未输密码：展示文件信息与「检查通过」说明，输入密码查看元数据。
            ImportPhase.HEADER_OK -> {
                item(key = "import-header-ok") {
                    SectionCard(title = stringResource(R.string.import_meta_title)) {
                        FileInfo(state)
                        InspectionMeta(meta = null)
                    }
                }
                item(key = "import-reveal") {
                    SectionCard {
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text(stringResource(R.string.import_password_label)) },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = stringResource(R.string.import_password_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        PrimaryActionButton(
                            text = stringResource(R.string.import_action_reveal),
                            onClick = { viewModel.revealMeta(password.toCharArray()) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            ImportPhase.REVEALING -> item(key = "import-revealing") {
                ProgressLine(text = stringResource(R.string.import_is_revealing))
            }

            // 第二步失败：密码错/文件损坏/版本不符，各自文案；可重新输密码重试。
            ImportPhase.REVEAL_FAILED -> {
                item(key = "import-reveal-failed") {
                    BackupErrorBlock(
                        lines = listOfNotNull(
                            stringResource(R.string.import_reveal_failed_title),
                            state.revealError?.let { stringResource(it.labelRes()) },
                            stringResource(R.string.import_failed_body),
                        ),
                        reduceMotion = reduceMotion,
                    )
                }
                item(key = "import-reveal-retry") {
                    SectionCard {
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text(stringResource(R.string.import_password_label)) },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        PrimaryActionButton(
                            text = stringResource(R.string.import_action_reveal),
                            onClick = { viewModel.revealMeta(password.toCharArray()) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            // 第二步通过：五项元数据已核对，强制选策略，不再要求重复输入密码。
            ImportPhase.REVIEW -> {
                item(key = "import-file-info") {
                    SectionCard(title = stringResource(R.string.import_meta_title)) {
                        FileInfo(state)
                        InspectionMeta(meta = state.meta)
                    }
                }
                item(key = "import-strategy") {
                    StrategySelector(
                        selected = state.strategy,
                        onSelect = viewModel::selectStrategy,
                    )
                }
                item(key = "import-start") {
                    SectionCard {
                        if (state.strategy == null) {
                            Text(
                                text = stringResource(R.string.import_strategy_required),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        PrimaryActionButton(
                            text = stringResource(R.string.import_action_start),
                            onClick = viewModel::startImport,
                            modifier = Modifier.fillMaxWidth(),
                            enabled = state.canStartImport,
                        )
                    }
                }
            }

            ImportPhase.IMPORTING -> item(key = "import-importing") {
                SectionCard {
                    ProgressLine(text = stringResource(R.string.import_is_importing))
                    // 取消要真正终止任务：ViewModel.cancelImport() 会 cancel 协程 Job。
                    TextButton(
                        onClick = viewModel::cancelImport,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = Dimens.MinTouchTarget),
                    ) {
                        Text(
                            text = stringResource(R.string.import_action_cancel),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }

            ImportPhase.SUCCESS -> item(key = "import-success") {
                val stats = state.stats
                if (stats != null) {
                    SectionCard(title = stringResource(R.string.import_success_title)) {
                        Text(
                            text = stringResource(R.string.import_stats_cycles, stats.cycleInserted),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.import_stats_daily, stats.dailyInserted),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.import_stats_reminders, stats.reminderInserted),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.import_stats_skipped, stats.skippedDuplicates),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (stats.replaced) {
                            Text(
                                text = stringResource(R.string.import_stats_replaced),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        PrimaryActionButton(
                            text = stringResource(R.string.import_action_pick_again),
                            onClick = viewModel::reset,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            ImportPhase.CANCELLED -> item(key = "import-cancelled") {
                SectionCard {
                    Text(
                        text = stringResource(R.string.import_cancelled),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    PrimaryActionButton(
                        text = stringResource(R.string.import_action_pick_again),
                        onClick = viewModel::reset,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            ImportPhase.FAILURE -> item(key = "import-failure") {
                BackupErrorBlock(
                    lines = listOfNotNull(
                        stringResource(R.string.import_failed_title),
                        state.failure?.let { stringResource(it.labelRes()) },
                        stringResource(R.string.import_failed_body),
                    ),
                    reduceMotion = reduceMotion,
                )
                PrimaryActionButton(
                    text = stringResource(R.string.import_action_pick_again),
                    onClick = viewModel::reset,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            ImportPhase.PICK_FILE -> Unit
        }
    }
}

/** 文件基本信息（两步共用），放在元信息卡顶部。 */
@Composable
private fun FileInfo(state: ImportUiState) {
    Text(
        text = stringResource(R.string.import_file_name, state.displayName),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
    )
    Text(
        text = stringResource(R.string.import_file_size, fileSizeText(state.fileSizeBytes)),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
    )
}

/**
 * 元信息展示（两阶段）：
 * - HEADER_OK（[meta] 为 null）：如实说明「头部检查通过，条数/时间在加密内容里」，
 *   **绝不显示 0 或任何编造数字**；
 * - REVIEW（[meta] 非 null）：展示带密码 inspect 解密出的 schemaVersion / 导出时间 / 三张表条数。
 */
@Composable
private fun InspectionMeta(meta: BackupMeta?) {
    if (meta != null) {
        Text(
            text = stringResource(R.string.import_meta_schema, meta.schemaVersion),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.import_meta_exported_at, epochMillisText(meta.exportedAtEpochMillis)),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.import_meta_cycles, meta.cycleCount),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.import_meta_daily, meta.dailyLogCount),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.import_meta_reminders, meta.reminderConfigCount),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    } else {
        Text(
            text = stringResource(R.string.import_inspect_ok_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.import_meta_encrypted_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 策略单选：默认未选，两个选项各自 ≥48dp，`selectableGroup` 让读屏把两项当成一个单选组。
 * REPLACE 选项用 errorContainer + Warning 图标 + 明确文字，不只靠颜色。
 */
@Composable
private fun StrategySelector(
    selected: ImportStrategy?,
    onSelect: (ImportStrategy) -> Unit,
) {
    SectionCard(title = stringResource(R.string.import_strategy_title)) {
        Column(modifier = Modifier.selectableGroup()) {
            StrategyRow(
                label = stringResource(R.string.import_strategy_merge),
                selected = selected == ImportStrategy.MERGE,
                danger = false,
                onClick = { onSelect(ImportStrategy.MERGE) },
            )
            StrategyRow(
                label = stringResource(R.string.import_strategy_replace),
                selected = selected == ImportStrategy.REPLACE,
                danger = true,
                onClick = { onSelect(ImportStrategy.REPLACE) },
            )
        }
    }
}

@Composable
private fun StrategyRow(
    label: String,
    selected: Boolean,
    danger: Boolean,
    onClick: () -> Unit,
) {
    val container = if (danger && selected) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val content = if (danger && selected) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = Dimens.MinTouchTarget)
            .clip(RoundedCornerShape(Dimens.RadiusSm))
            .background(container)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = Dimens.SpaceMd, vertical = Dimens.SpaceSm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
    ) {
        RadioButton(selected = selected, onClick = null)
        if (danger) {
            Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = null,
                modifier = Modifier.size(Dimens.IconSm),
                tint = content,
            )
        }
        Text(text = label, style = MaterialTheme.typography.bodyMedium, color = content)
    }
}

/** 替换二次确认：危险操作用 errorContainer + Warning 图标 + 明确文字，需要显式点「确认替换」。 */
@Composable
private fun ReplaceConfirmDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = {
            Text(
                text = stringResource(R.string.import_replace_warning_title),
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        text = {
            Text(
                text = stringResource(R.string.import_replace_warning_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.heightIn(min = Dimens.MinTouchTarget),
            ) {
                Text(
                    text = stringResource(R.string.import_replace_confirm),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = Dimens.MinTouchTarget),
            ) {
                Text(text = stringResource(R.string.action_cancel))
            }
        },
        containerColor = MaterialTheme.colorScheme.errorContainer,
    )
}

@Composable
private fun ProgressLine(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = Dimens.MinTouchTarget),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMd),
    ) {
        CircularProgressIndicator(modifier = Modifier.size(Dimens.IconLg), strokeWidth = Dimens.CardBorder)
        Text(text = text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** 从 content Uri 读 DISPLAY_NAME；读不到返回 null，界面用兜底文案。 */
private fun queryDisplayName(context: android.content.Context, uri: Uri): String? = runCatching {
    val cursor = context.contentResolver.query(
        uri,
        arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
        null,
        null,
        null,
    )
    cursor?.use {
        val index = it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
        if (index >= 0 && it.moveToFirst()) it.getString(index) else null
    }
}.getOrNull()
