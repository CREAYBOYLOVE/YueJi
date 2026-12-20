package com.xifei.cycle.ui.reminder

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.xifei.cycle.R
import com.xifei.cycle.data.reminder.ReminderFailureReason
import com.xifei.cycle.data.reminder.ReminderPlanState
import com.xifei.cycle.domain.CycleRules
import com.xifei.cycle.domain.model.ReminderValidationError
import com.xifei.cycle.ui.labels.monthDayText
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * 提醒相关的「枚举 → 文案 / 图标 / 颜色」唯一映射。
 *
 * 为什么集中在一个文件里（与 `ui/labels/EnumLabels.kt` 同一套理由）：
 * 1. `when` 强制穷举 —— 将来 `ReminderPlanState` 或 `ReminderFailureReason` 新增分支时，
 *    这里会直接编译失败，而不是悄悄落到某个 `else` 分支显示错误的文案；
 * 2. 状态三重冗余（图标 + 文字 + 颜色）必须**成对**给出，分散写很容易漏掉某一路通道。
 *
 * 颜色只用 `MaterialTheme.colorScheme` 的语义色对（container / onXxx），不新增色板。
 * 每对按 WCAG 2.1 相对亮度实算（正文门槛 4.5:1）：
 * - `secondaryContainer` / `onSecondaryContainer`：亮色 #CDEFEA / #023A35 = 10.32:1，
 *   暗色 #103B38 / #C4F3ED = 10.20:1 —— 「已安排成功」用它，而不是自造一个绿色常量；
 * - `errorContainer` / `onErrorContainer`：亮色 #F9DEDC / #410E0B = 12.78:1，
 *   暗色 #93000A / #FFDAD6 = 7.24:1 —— 权限缺失与计划失败，两种都需要用户动手；
 * - `surfaceContainerHigh` / `onSurface`：亮色 #F5E1DF / #241A1E = 14.75:1，
 *   暗色 #2C2227 / #F0E4E8 = 12.43:1 —— 中性信息态（未设置 / 已关闭 / 预测不足 / 已过期）。
 * 六种组合最低 7.24:1，全部高于 4.5:1；深色模式跟随系统自动切换，无需另写一套。
 */
@Immutable
data class ReminderStatusTone(
    /** 状态块的底色。 */
    val container: Color,
    /** 状态块里的文字与图标颜色；对 [container] ≥4.5:1。 */
    val content: Color,
)

/** 状态块的图标：形状通道，灰度模式下也能区分七种状态。 */
fun reminderStatusIcon(plan: ReminderPlanState): ImageVector = when (plan) {
    is ReminderPlanState.Scheduled -> Icons.Filled.NotificationsActive
    ReminderPlanState.Disabled -> Icons.Filled.NotificationsOff
    ReminderPlanState.PermissionMissing -> Icons.Filled.Lock
    ReminderPlanState.PredictionUnavailable -> Icons.Filled.Info
    ReminderPlanState.AlreadyPassed -> Icons.Filled.Schedule
    ReminderPlanState.Unconfigured -> Icons.Filled.Notifications
    is ReminderPlanState.Failed -> Icons.Filled.Warning
}

/** 状态块的配色：颜色通道（仅作强化，不承担唯一信息通道）。 */
@Composable
fun reminderStatusTone(plan: ReminderPlanState): ReminderStatusTone = when (plan) {
    is ReminderPlanState.Scheduled -> ReminderStatusTone(
        container = MaterialTheme.colorScheme.secondaryContainer,
        content = MaterialTheme.colorScheme.onSecondaryContainer,
    )

    ReminderPlanState.PermissionMissing, is ReminderPlanState.Failed -> ReminderStatusTone(
        container = MaterialTheme.colorScheme.errorContainer,
        content = MaterialTheme.colorScheme.onErrorContainer,
    )

    ReminderPlanState.Disabled,
    ReminderPlanState.PredictionUnavailable,
    ReminderPlanState.AlreadyPassed,
    ReminderPlanState.Unconfigured,
    -> ReminderStatusTone(
        container = MaterialTheme.colorScheme.surfaceContainerHigh,
        content = MaterialTheme.colorScheme.onSurface,
    )
}

/**
 * 直接画在普通面（surface / 卡片）上的强调色，用于首页入口卡的图标着色。
 *
 * 与 [reminderStatusTone] 的区别：那个返回的是「块底色 + 块上文字色」，
 * 这里返回的是「单独一个图形元素在 surface 上」的颜色，因此必须满足
 * 图形元素 ≥3:1、正文 ≥4.5:1 的门槛（按 WCAG 2.1 相对亮度实算）：
 * - `secondary`：亮色 #0B6E66 对 #FFF7F5 = 5.78:1，暗色 #4FD1C5 对 #151014 = 10.09:1；
 * - `error`：亮色 #B3261E 对 #FFF7F5 = 6.18:1，暗色 #FFB4AB 对 #151014 = 11.09:1；
 * - `onSurfaceVariant`：亮色 #55424A 对 #FFF7F5 = 8.78:1，暗色 #D6C2C8 对 #151014 = 11.12:1。
 * 三者都远超 4.5:1，因此文字可以放心用同一个颜色，不会出现「灰度下看不见」。
 */
@Composable
fun reminderAccentColor(plan: ReminderPlanState): Color = when (plan) {
    is ReminderPlanState.Scheduled -> MaterialTheme.colorScheme.secondary
    ReminderPlanState.PermissionMissing, is ReminderPlanState.Failed -> MaterialTheme.colorScheme.error
    ReminderPlanState.Disabled,
    ReminderPlanState.PredictionUnavailable,
    ReminderPlanState.AlreadyPassed,
    ReminderPlanState.Unconfigured,
    -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** 状态标题：一句话说清「现在到底有没有提醒」。 */
@Composable
fun reminderStatusTitle(plan: ReminderPlanState): String = when (plan) {
    is ReminderPlanState.Scheduled -> stringResource(R.string.reminder_status_scheduled)
    ReminderPlanState.Disabled -> stringResource(R.string.reminder_status_disabled)
    ReminderPlanState.PermissionMissing -> stringResource(R.string.reminder_status_permission_missing)
    ReminderPlanState.PredictionUnavailable ->
        stringResource(R.string.reminder_status_prediction_unavailable)

    ReminderPlanState.AlreadyPassed -> stringResource(R.string.reminder_status_already_passed)
    ReminderPlanState.Unconfigured -> stringResource(R.string.reminder_status_unconfigured)
    is ReminderPlanState.Failed -> stringResource(R.string.reminder_status_failed)
}

/**
 * 状态说明（第二行）。
 *
 * `Scheduled` 返回 null：它的说明是两行真实日期（下次提醒 / 预计经期），由界面单独渲染，
 * 塞不进一句静态文案里。
 */
@Composable
fun reminderStatusDescription(plan: ReminderPlanState): String? = when (plan) {
    is ReminderPlanState.Scheduled -> null
    ReminderPlanState.Disabled -> stringResource(R.string.reminder_status_disabled_desc)
    ReminderPlanState.PermissionMissing ->
        stringResource(R.string.reminder_status_permission_missing_desc)

    ReminderPlanState.PredictionUnavailable -> stringResource(
        R.string.reminder_status_prediction_unavailable_desc,
        // 阈值取自领域常量，不在文案里写死「2」：算法调整时文案自动跟随。
        CycleRules.Default.minCompletedCyclesForPrediction,
    )

    ReminderPlanState.AlreadyPassed -> stringResource(R.string.reminder_status_already_passed_desc)
    ReminderPlanState.Unconfigured -> stringResource(R.string.reminder_status_unconfigured_desc)
    is ReminderPlanState.Failed -> stringResource(plan.reason.labelRes())
}

/** 计划失败的三套原因文案：三者成因不同，绝不合并成一句「失败了」。 */
@StringRes
fun ReminderFailureReason.labelRes(): Int = when (this) {
    ReminderFailureReason.ALARM_REJECTED -> R.string.reminder_failure_alarm_rejected
    ReminderFailureReason.SCHEDULE_EXCEPTION -> R.string.reminder_failure_schedule_exception
    ReminderFailureReason.NOTIFICATION_POST_FAILED -> R.string.reminder_failure_notification_post_failed
}

/** 保存被拒绝时逐条内联显示的错误文案。 */
@StringRes
fun ReminderValidationError.labelRes(): Int = when (this) {
    ReminderValidationError.ADVANCE_DAYS_OUT_OF_RANGE -> R.string.reminder_error_advance_days
    ReminderValidationError.TIME_OUT_OF_RANGE -> R.string.reminder_error_time
}

/** 「M月d日 HH:mm」。日期与时间各自走资源，避免在代码里拼中文。 */
@Composable
fun reminderDateTimeText(date: LocalDate, hour: Int, minute: Int): String =
    stringResource(
        R.string.reminder_datetime,
        monthDayText(date),
        reminderTimeText(hour = hour, minute = minute),
    )

/** 「HH:mm」。用 `%1$02d` 补零，保证 09:05 而不是 9:5。 */
@Composable
fun reminderTimeText(hour: Int, minute: Int): String =
    stringResource(R.string.reminder_time_value, hour, minute)

/** 已安排提醒的「M月d日 HH:mm」：日期与时间都从同一个 epoch 毫秒换算，保证两者同源。 */
@Composable
fun reminderNotifyText(plan: ReminderPlanState.Scheduled): String {
    val local = runCatching {
        Instant.fromEpochMilliseconds(plan.notifyAtEpochMillis)
            .toLocalDateTime(TimeZone.currentSystemDefault())
    }.getOrNull()
    // 换算失败（理论上不会发生）时退回数据层给的日期，绝不显示一个编造的时刻。
    return if (local == null) {
        monthDayText(plan.notifyDate)
    } else {
        reminderDateTimeText(date = local.date, hour = local.hour, minute = local.minute)
    }
}

/** 提前天数的展示：0 天是「当天提醒」，不是「提前 0 天」。 */
@Composable
fun reminderAdvanceText(days: Int): String =
    if (days <= 0) {
        stringResource(R.string.reminder_advance_value_today)
    } else {
        stringResource(R.string.reminder_advance_value, days)
    }

/**
 * 首页入口卡的一句话摘要。
 *
 * 每个状态都必须有自己的句子：把「权限没给」写成「已关闭」会把用户引到错的地方。
 */
@Composable
fun reminderSummaryText(plan: ReminderPlanState): String = when (plan) {
    is ReminderPlanState.Scheduled -> stringResource(
        R.string.reminder_summary_scheduled,
        reminderNotifyText(plan),
    )

    ReminderPlanState.Disabled -> stringResource(R.string.reminder_summary_disabled)
    ReminderPlanState.PermissionMissing -> stringResource(R.string.reminder_summary_permission_missing)
    ReminderPlanState.PredictionUnavailable ->
        stringResource(R.string.reminder_summary_prediction_unavailable)

    ReminderPlanState.AlreadyPassed -> stringResource(R.string.reminder_summary_already_passed)
    ReminderPlanState.Unconfigured -> stringResource(R.string.reminder_summary_unconfigured)
    is ReminderPlanState.Failed -> stringResource(R.string.reminder_summary_failed)
}
