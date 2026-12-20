package com.xifei.cycle.data.reminder

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.xifei.cycle.MainActivity
import com.xifei.cycle.R
import com.xifei.cycle.domain.ReminderRules
import kotlinx.datetime.LocalDate

/**
 * 经期提醒通知：渠道创建、权限检查、通知构造与投递。
 *
 * ## 隐私约束（改本文件前必读）
 * 本应用的全部价值建立在「不联网、只本地存储」上，而**通知会出现在锁屏上**，
 * 这是数据唯一会离开应用界面的出口。因此通知内容严格限制为：
 * - 一个日期（「预计 M月d日 开始」）；
 * - 一句「点开查看」。
 *
 * **禁止**把流量、疼痛、情绪、睡眠、备注等任何每日记录内容写进通知，也禁止写
 * 「你的周期是 28 天」「今天适合……」这类从数据推断出来的结论 ——
 * 锁屏是旁人最容易看到的地方。加内容前请先假设「这条通知会被同事看到」。
 *
 * ## 为什么渠道名/描述/标题/正文都走 `R.string`
 * 文案归界面侧统一维护（含将来的多语言），数据层只引用 id。本文件引用的四个 id 是：
 * [R.string.notif_channel_name]、[R.string.notif_channel_desc]、[R.string.notif_title]、
 * [R.string.notif_body]；正文占位符 `%1$s` 由本类填入「M月d日」（复用已有的
 * [R.string.date_month_day]，不新增日期格式 id）。
 */
object ReminderNotifications {

    /**
     * 通知渠道 id。**固定字符串，不要改**：改了等于换一个新渠道，
     * 用户此前对该渠道做的「关闭/静音」设置会全部失效，旧渠道还会留在系统设置里。
     */
    const val CHANNEL_ID: String = "period_reminder"

    /**
     * 幂等地创建通知渠道。由 `CycleApp.onCreate()` 调用。
     *
     * 重复调用是安全的：`createNotificationChannel` 对已存在的 id 是「更新名称/描述」，
     * 不会清空用户的渠道设置，也不会重复创建。名称或重要性一旦变化**不会**影响已有渠道
     * （重要性由系统按用户意愿决定，应用只能建议）。
     */
    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notif_channel_name),
            // IMPORTANCE_DEFAULT：有声但不过度打扰。用 HIGH 会变成横幅弹窗，
            // 对一个「提前几天提醒」的场景太重；用 LOW 则容易被用户彻底忽略。
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.notif_channel_desc)
            setShowBadge(true)
        }
        manager.createNotificationChannel(channel)
    }

    /**
     * 当前是否**真的**能发通知。两个条件都必须满足：
     * 1. 应用级通知总开关没被关闭（Android 8+ 每个渠道另有开关，但渠道被关时
     *    `areNotificationsEnabled()` 仍可能为 true —— 那种情况只能靠 `notify` 不生效，
     *    没有可靠的查询 API，所以这里不假装能判断）；
     * 2. Android 13+ 的运行时权限 `POST_NOTIFICATIONS` 已授予。
     *
     * 任一不满足都返回 false。**不允许**把「不确定」当成 true：
     * 那会让界面显示「已设置提醒」，而实际上什么都不会响。
     */
    fun canPostNotifications(context: Context): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    /**
     * 构造提醒通知。[periodStartDate] 是预测的经期开始日，**只**用于正文里的日期。
     *
     * 点击行为：打开 [MainActivity]（`FLAG_ACTIVITY_CLEAR_TOP` 让已有实例复用，
     * 不在返回栈里叠出第二个界面）。`PendingIntent` 必须是 `FLAG_IMMUTABLE`：
     * Android 12+ 要求显式声明可变性，可变 PendingIntent 会让其它应用有机会改写目标。
     *
     * `setVisibility(PRIVATE)`：锁屏上只显示「有一条通知」，展开才看日期 ——
     * 这是与「通知内容最小化」配套的第二道防线。
     */
    fun buildNotification(context: Context, periodStartDate: LocalDate): Notification {
        val dateText = context.getString(
            R.string.date_month_day,
            periodStartDate.monthNumber,
            periodStartDate.dayOfMonth,
        )
        val contentIntent = PendingIntent.getActivity(
            context,
            ReminderRules.notificationId,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle(context.getString(R.string.notif_title))
            .setContentText(context.getString(R.string.notif_body, dateText))
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setOnlyAlertOnce(true)
            .build()
    }

    /**
     * 投递通知。返回 `true` 表示「`notify` 没有抛异常」——**不代表用户看到了**。
     *
     * 刻意先查 [canPostNotifications]：在 Android 13+ 无权限时 `notify` 不会抛异常、
     * 只是静默丢弃，不查就会把「没发出去」误判成成功（[ReminderFailureReason.NOTIFICATION_POST_FAILED]
     * 也就永远触发不了）。
     */
    fun notifyPeriodReminder(context: Context, periodStartDate: LocalDate): Boolean {
        if (!canPostNotifications(context)) return false
        // 再确保一次渠道存在。`CycleApp.onCreate` 已经建过，但这一行的成本是一次
        // 幂等的系统调用，换来的是「渠道因为任何原因缺失时通知被静默丢弃」这一类
        // 只有真机上才复现的 bug 直接消失（Android 8+ 不存在的渠道不会抛异常）。
        ensureChannel(context)
        return try {
            NotificationManagerCompat.from(context)
                .notify(ReminderRules.notificationId, buildNotification(context, periodStartDate))
            true
        } catch (e: SecurityException) {
            // 权限在「检查」与「投递」之间被撤销（用户切到设置里关掉了）。
            false
        }
    }
}
