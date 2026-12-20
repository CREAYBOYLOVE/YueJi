package com.xifei.cycle.ui.backup

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xifei.cycle.R
import com.xifei.cycle.ui.components.PrimaryActionButton
import com.xifei.cycle.ui.components.SelectableChip
import com.xifei.cycle.ui.components.SectionCard
import com.xifei.cycle.ui.theme.Dimens

/**
 * 分享摘要页。
 *
 * - 预览框载入 [buildShareSummary] 生成的真实文本（默认脱敏：只含区间/有记录天数/流量分布）；
 * - 四个开关默认全不勾选，勾选后只影响内部生成结果：
 *   * 未编辑态 → 预览立即刷新；
 *   * 已编辑态 → 预览不被覆盖，显示提示 + 「恢复自动生成」；
 * - 分享按钮用 ACTION_SEND 纯文本（EXTRA_TEXT），**不附带备份文件、不自动发送**；
 * - 按钮与说明上都写明「发送前请确认预览内容」。
 */
@Composable
fun ShareSummaryScreen(
    viewModel: ShareSummaryViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val chooserTitle = stringResource(R.string.share_chooser_title)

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
        item(key = "share-intro") {
            SectionCard(title = stringResource(R.string.share_title)) {
                Text(
                    text = stringResource(R.string.share_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm)) {
                    Text(
                        text = stringResource(R.string.share_range_title),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                }
                Row(
                    modifier = Modifier.selectableGroup().fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
                ) {
                    SelectableChip(
                        label = stringResource(R.string.share_range_7),
                        selected = state.range == ShareRange.DAYS_7,
                        onClick = { viewModel.setRange(ShareRange.DAYS_7) },
                        modifier = Modifier.weight(1f),
                    )
                    SelectableChip(
                        label = stringResource(R.string.share_range_30),
                        selected = state.range == ShareRange.DAYS_30,
                        onClick = { viewModel.setRange(ShareRange.DAYS_30) },
                        modifier = Modifier.weight(1f),
                    )
                    SelectableChip(
                        label = stringResource(R.string.share_range_all),
                        selected = state.range == ShareRange.ALL,
                        onClick = { viewModel.setRange(ShareRange.ALL) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        item(key = "share-options") {
            SectionCard(title = stringResource(R.string.share_options_title)) {
                ToggleRow(
                    label = stringResource(R.string.share_option_note),
                    checked = state.options.includeNotes,
                    onCheckedChange = { viewModel.setOption(includeNotes = it) },
                )
                ToggleRow(
                    label = stringResource(R.string.share_option_pain),
                    checked = state.options.includePain,
                    onCheckedChange = { viewModel.setOption(includePain = it) },
                )
                ToggleRow(
                    label = stringResource(R.string.share_option_mood),
                    checked = state.options.includeMood,
                    onCheckedChange = { viewModel.setOption(includeMood = it) },
                )
                ToggleRow(
                    label = stringResource(R.string.share_option_sleep),
                    checked = state.options.includeSleep,
                    onCheckedChange = { viewModel.setOption(includeSleep = it) },
                )
            }
        }

        item(key = "share-preview") {
            SectionCard {
                OutlinedTextField(
                    value = state.preview,
                    onValueChange = viewModel::onPreviewChanged,
                    label = { Text(stringResource(R.string.share_preview_label)) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.MinTouchTarget * 4),
                    minLines = 6,
                )
                if (state.userEdited) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Info,
                            contentDescription = null,
                            modifier = Modifier.size(Dimens.IconSm),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = stringResource(R.string.share_edited_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    TextButton(
                        onClick = viewModel::resetPreview,
                        modifier = Modifier.heightIn(min = Dimens.MinTouchTarget),
                    ) {
                        Text(text = stringResource(R.string.share_action_reset_preview))
                    }
                }
            }
        }

        item(key = "share-actions") {
            SectionCard {
                Text(
                    text = stringResource(R.string.share_share_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                PrimaryActionButton(
                    text = stringResource(R.string.share_action_share_confirm),
                    onClick = { sharePlainText(context, state.preview, chooserTitle) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = state.preview.isNotBlank(),
                )
            }
        }
    }
}

/** 整行可点击的勾选行：Role.Checkbox + ≥48dp，读屏一次播报。 */
@Composable
private fun ToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = Dimens.MinTouchTarget)
            .toggleable(
                value = checked,
                role = Role.Checkbox,
                onValueChange = onCheckedChange,
            )
            .padding(vertical = Dimens.SpaceXs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/**
 * 纯文本分享：ACTION_SEND + EXTRA_TEXT，type=text/plain。
 * 不 EXTRA_STREAM、不附带任何备份文件，也不调用 startActivity 之外的自动发送逻辑。
 */
private fun sharePlainText(context: Context, text: String, chooserTitle: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    runCatching { context.startActivity(Intent.createChooser(send, chooserTitle)) }
}
