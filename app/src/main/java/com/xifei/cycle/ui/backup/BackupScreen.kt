package com.xifei.cycle.ui.backup

import android.content.ClipData
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xifei.cycle.R
import com.xifei.cycle.domain.backup.BackupLimits
import com.xifei.cycle.ui.components.PrimaryActionButton
import com.xifei.cycle.ui.components.SectionCard
import com.xifei.cycle.ui.theme.Dimens
import com.xifei.cycle.ui.theme.LocalReduceMotion

/**
 * 导出页。
 *
 * 密码两个输入框用 `remember` 持有（**不是** `rememberSaveable`）：明文密码不进
 * SavedStateHandle / Bundle，旋转或进程重建后自然清空、由用户重新输入，是刻意的安全取舍。
 * 点击导出时把 `CharArray` 一次性交给服务，服务内部复制后清零副本。
 *
 * 失败文案逐项来自 [BackupError.labelRes]，容器用 `errorContainer` + Warning 图标 + 文字，
 * 动画尊重 [LocalReduceMotion]。
 */
@Composable
fun BackupScreen(
    viewModel: BackupViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val event by viewModel.events.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val reduceMotion = LocalReduceMotion.current

    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    val mismatch = password != confirm
    val chooserTitle = stringResource(R.string.backup_share_chooser_title)

    // 分享是一次性事件：发给系统后立刻消费，避免重组/旋转时重复弹分享面板。
    LaunchedEffect(event) {
        if (event == null) return@LaunchedEffect
        val target = (event as BackupEvent.ShareFile).file
        viewModel.consumeEvent()
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            target,
        )
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_STREAM, uri)
            // clipData 让 Uri 的读授权随 chooser 传递到目标应用；
            // 只授予 FLAG_GRANT_READ_URI_PERMISSION（最小必要），绝不加 PERSISTABLE。
            clipData = ClipData.newRawUri(target.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { context.startActivity(Intent.createChooser(send, chooserTitle)) }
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
        item(key = "backup-export-form") {
            SectionCard(title = stringResource(R.string.backup_export_title)) {
                Text(
                    text = stringResource(R.string.backup_export_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(stringResource(R.string.backup_password_label)) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    enabled = state !is BackupUiState.Exporting,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = confirm,
                    onValueChange = { confirm = it },
                    label = { Text(stringResource(R.string.backup_password_confirm_label)) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    enabled = state !is BackupUiState.Exporting,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(
                        R.string.backup_password_min,
                        BackupLimits.MIN_PASSWORD_LENGTH,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.backup_password_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // 一致性只做本地即时提示；长度阈值仍由服务层的 PASSWORD_TOO_SHORT 判定，
                // 界面不写死阈值之外的规则。
                AnimatedVisibility(
                    visible = mismatch && (password.isNotEmpty() || confirm.isNotEmpty()),
                    enter = if (reduceMotion) EnterTransition.None else fadeIn(),
                    exit = if (reduceMotion) ExitTransition.None else fadeOut(),
                ) {
                    ErrorLine(text = stringResource(R.string.backup_password_mismatch))
                }
                PrimaryActionButton(
                    text = stringResource(R.string.backup_action_export),
                    onClick = { viewModel.export(password.toCharArray()) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !mismatch && state !is BackupUiState.Exporting,
                    loading = state is BackupUiState.Exporting,
                    loadingText = stringResource(R.string.backup_is_exporting),
                )
            }
        }

        when (state) {
            is BackupUiState.Success -> {
                val file = (state as BackupUiState.Success).file
                item(key = "backup-export-success") {
                    SectionCard(title = stringResource(R.string.backup_export_success_title)) {
                        Text(
                            text = stringResource(R.string.backup_export_file_name, file.name),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.backup_export_file_size, fileSizeText(file.length())),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(
                                R.string.backup_export_file_time,
                                epochMillisText(file.lastModified()),
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        PrimaryActionButton(
                            text = stringResource(R.string.backup_action_share_file),
                            onClick = { viewModel.prepareShare(file) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = stringResource(R.string.backup_share_file_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            is BackupUiState.Failure -> {
                item(key = "backup-export-failure") {
                    val error = (state as BackupUiState.Failure).error
                    BackupErrorBlock(
                        lines = listOf(
                            stringResource(R.string.backup_export_failed_title),
                            stringResource(error.labelRes()),
                        ),
                        reduceMotion = reduceMotion,
                    )
                }
            }

            else -> Unit
        }
    }
}

/** 内联的一行错误（密码不一致）：同样是图标 + 文字双通道。 */
@Composable
private fun ErrorLine(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(Dimens.MinTouchTarget),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Filled.Warning,
            contentDescription = null,
            modifier = Modifier.size(Dimens.IconSm),
            tint = MaterialTheme.colorScheme.error,
        )
        Spacer(Modifier.size(Dimens.SpaceSm))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

/** 供导入页复用的错误块（同包内可见）。 */
@Composable
internal fun BackupErrorBlock(
    lines: List<String>,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = true,
        enter = if (reduceMotion) EnterTransition.None else fadeIn(),
        exit = if (reduceMotion) ExitTransition.None else fadeOut(),
    ) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Dimens.RadiusMd))
                .background(MaterialTheme.colorScheme.errorContainer)
                .padding(Dimens.SpaceLg),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Filled.Warning,
                    contentDescription = null,
                    modifier = Modifier.size(Dimens.IconMd),
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                )
                Spacer(Modifier.size(Dimens.SpaceSm))
                Text(
                    text = lines.firstOrNull().orEmpty(),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            lines.drop(1).forEach { line ->
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
    }
}
