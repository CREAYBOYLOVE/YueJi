package com.xifei.cycle.data.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.xifei.cycle.CycleApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 「环境变了，重建提醒计划」的接收器。`android:exported="false"`。
 *
 * 监听四个系统广播（见 `AndroidManifest.xml` 的 `intent-filter`）：
 *
 * | action | 为什么必须重建 |
 * |---|---|
 * | `BOOT_COMPLETED` | 闹钟不会跨重启存活（系统会清空所有 `AlarmManager` 闹钟），不重建就彻底哑掉。需要 `RECEIVE_BOOT_COMPLETED` 权限。 |
 * | `TIME_SET` | 用户手动改了系统时间。`RTC_WAKEUP` 的触发点是绝对时刻，「今天」却变了：原来算出的「明天 9 点」可能已经是过去，也可能变成后天。 |
 * | `TIMEZONE_CHANGED` | 时区变了：同一个 `notifyDate` 的 9 点对应另一个绝对时刻，必须按新时区重算。 |
 * | `MY_PACKAGE_REPLACED` | 应用升级/覆盖安装会清掉已注册的闹钟（且旧版本的调度逻辑可能已经变了），升级后必须重建一次。 |
 *
 * 这四个广播的共同点是「收到时系统状态已经变了，我们缓存的触发时刻不再可信」，
 * 所以处理方式统一：**全部重新算一遍**（读配置 → 读预测 → 取消旧闹钟 → 注册新闹钟），
 * 不做任何增量修补 —— 增量修补需要判断「到底哪一部分失效了」，
 * 而那个判断本身就是 bug 的来源。
 *
 * 注意：`exported="false"` 不影响接收系统广播。系统广播由 system_server 发出，
 * 不属于「其它应用」的范畴；把接收器导出反而会让任意应用都能触发一次重建（无谓的读库/闹钟操作）。
 */
class ReminderRescheduleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        // 只处理清单里声明的四个受保护广播。exported=false 已挡住绝大多数外部显式调用，
        // 但 lint 的 UnsafeProtectedBroadcastReceiver 提醒仍成立：不校验 action 时，
        // 任意无 action 的 intent 也能触发一次读库 + 重建闹钟。这里显式白名单化。
        if (intent.action !in setOf(
                Intent.ACTION_BOOT_COMPLETED,
                // ACTION_TIME_CHANGED 的常量值就是 "android.intent.action.TIME_SET"（Manifest 所用）。
                Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED,
                Intent.ACTION_MY_PACKAGE_REPLACED,
            )
        ) {
            return
        }
        val app = context.applicationContext as? CycleApp ?: return
        val container = app.container

        // 重建要读加密数据库（可能还要先解密打开），不能占着 onReceive 的主线程。
        val pendingResult = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                // ensureStorage() 内部幂等：进程刚启动时它会真正打开库，已打开时直接返回缓存状态。
                container.rescheduleRemindersNow()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 见 ReminderReceiver 的同款注释：接收器里抛异常会崩进程，
                // 而这里的失败没有任何补偿动作。状态由调度器自己记录（planState = Failed(...)）。
            } finally {
                runCatching { pendingResult.finish() }
                scope.cancel()
            }
        }
    }
}
