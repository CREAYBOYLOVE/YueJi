package com.xifei.cycle.ui.backup

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.xifei.cycle.R
import com.xifei.cycle.domain.backup.BackupError
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * 备份模块「枚举 → 文案 / 展示格式」的唯一映射。
 *
 * 集中在一处的原因与 `ui/reminder/ReminderLabels.kt` 相同：[BackupError] 的 `when` 必须穷举，
 * 数据层将来新增错误分支时这里会直接编译失败，而不是悄悄落进某个默认文案。
 *
 * 颜色与图标由各页面就地取 `MaterialTheme.colorScheme.error*` + `Icons.Filled.Warning`，
 * 保证「红色 + 图标 + 文字」三重通道，不靠颜色单独表达危险。
 */

@StringRes
fun BackupError.labelRes(): Int = when (this) {
    BackupError.EMPTY_PASSWORD -> R.string.backup_error_empty_password
    BackupError.PASSWORD_TOO_SHORT -> R.string.backup_error_password_too_short
    BackupError.FILE_TOO_LARGE -> R.string.backup_error_file_too_large
    BackupError.INVALID_FORMAT -> R.string.backup_error_invalid_format
    BackupError.UNSUPPORTED_VERSION -> R.string.backup_error_unsupported_version
    // 契约明确要求：密码错与文件被篡改合并成一句，不暗示「只是密码错」。
    BackupError.WRONG_PASSWORD -> R.string.backup_error_wrong_password
    BackupError.CORRUPTED_FILE -> R.string.backup_error_corrupted_file
    BackupError.IO_ERROR -> R.string.backup_error_io_error
    BackupError.CANCELLED -> R.string.backup_error_cancelled
}

/** 文件大小：按 B / KB / MB 分档，全部走 strings.xml 的占位符，不在代码里拼中文单位。 */
@Composable
fun fileSizeText(bytes: Long): String {
    val value = bytes.coerceAtLeast(0L)
    return when {
        value < 1024L -> stringResource(R.string.backup_export_size_bytes, value.toInt())
        value < 1024L * 1024L -> stringResource(R.string.backup_export_size_kb, (value / 1024L).toInt())
        else -> stringResource(R.string.backup_export_size_mb, (value / (1024L * 1024L)).toInt())
    }
}

/**
 * epoch 毫秒 → 「yyyy年M月d日 HH:mm」。
 *
 * 换算失败（理论上不会发生）时返回 strings.xml 的「未知」，绝不显示一个编造的时刻。
 */
@Composable
fun epochMillisText(epochMillis: Long): String {
    val local = runCatching {
        Instant.fromEpochMilliseconds(epochMillis)
            .toLocalDateTime(TimeZone.currentSystemDefault())
    }.getOrNull()
    return if (local == null) {
        stringResource(R.string.backup_unknown)
    } else {
        stringResource(
            R.string.backup_datetime,
            stringResource(
                R.string.date_full,
                local.date.year,
                local.date.monthNumber,
                local.date.dayOfMonth,
            ),
            stringResource(R.string.backup_clock, local.hour, local.minute),
        )
    }
}
