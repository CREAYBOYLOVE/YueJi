package com.xifei.cycle.data.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.xifei.cycle.CycleApp
import com.xifei.cycle.data.AppContainer
import com.xifei.cycle.data.StorageState
import com.xifei.cycle.domain.model.ConfidenceLevel
import com.xifei.cycle.domain.model.ReminderType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 提醒闹钟的接收器。由 [AlarmReminderScheduler] 注册的 `PendingIntent` 触发，
 * `android:exported="false"`（只有本应用能发给它；系统闹钟服务持有的是我们自己的
 * PendingIntent，投递时身份仍是本应用，所以不导出也收得到）。
 *
 * ## 为什么收到后还要重新校验一遍
 * 闹钟注册到真正响之间可能隔好几天，这期间世界会变：
 * - 用户把提醒关掉了 → 配置 `enabled = false`，**不能**再发；
 * - 用户在系统设置里关掉了通知权限 → 发了也到不了，**不要**弹；
 * - 用户删掉了经期记录，预测变成「数据不足」→ 不能凭旧预测编一个日期；
 * - 用户记录了一条新经期，预测已经往后推 → 不能再用旧日期说「预计今天开始」。
 *
 * 所以这里**不复用**注册时算出的日期，而是重新读配置、重新算预测。代价是一次
 * 读库 + 一次纯函数计算；收益是「发出去的每一条通知都基于当下的真实数据」。
 *
 * ## 权限缺失时什么都不做
 * 不弹任何东西、也不伪造一条「已提醒」的状态 —— 用户只是关掉了通知，
 * 应用没有理由在后台做别的动作。状态由随后的 `reschedule()` 更新为
 * `PermissionMissing`，界面在用户下次打开时如实显示。
 *
 * ## 发完必须重建计划
 * 这里是**一次性**闹钟（`setWindow` 不是 repeating），响过之后系统里就没有这个闹钟了。
 * 如果不在发完通知后重新算一次并注册下一期，这个功能会从此彻底哑掉（直到用户
 * 下次改配置或重启设备）。因此 `finally` 之外的主流程里一定会走一次
 * `reschedule()`；它同时会把「今天已经响过」的情况收敛成 `AlreadyPassed`，
 * 不会再次注册一个过去的时刻（详见 `AlarmReminderScheduler` 的 KDoc 第 6 条）。
 */
class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        // 只处理自己注册的 action；其它广播（理论上到不了，因为不导出）直接忽略。
        if (intent.action != null && intent.action != ACTION_PERIOD_REMINDER) return

        val app = context.applicationContext as? CycleApp ?: return
        val container = app.container

        // onReceive 必须快速返回，所以用 goAsync() 把「读库 + 发通知 + 重建」挪到协程里。
        // 注意：goAsync 之后 10 秒内必须 finish()，否则系统会认为接收器超时（ANR 级问题），
        // 因此 finally 里无条件 finish，且 scope 在结束时立刻 cancel（不泄漏）。
        val pendingResult = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                // 数据库可能还没打开（进程刚被闹钟拉起时，Application.onCreate 只做异步预热）。
                val storage = container.ensureStorage()
                if (storage !is StorageState.Ready) return@launch

                deliverIfStillWanted(context, container, storage)

                // 一次性闹钟响过即消失：无论上面是否真的发出通知，都要重新落一次计划。
                container.reminderScheduler.reschedule()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 这里**不能**抛出：BroadcastReceiver 里抛异常会直接崩进程，而此刻没有任何
                // 可以「补偿」的动作（通知发不出就是发不出）。真正的失败原因由
                // reschedule() 落到 planState（Failed(...)），界面下次打开能如实显示。
            } finally {
                runCatching { pendingResult.finish() }
                scope.cancel()
            }
        }
    }

    /**
     * 重新校验并投递通知。所有「不满足条件」的分支都是**静默返回**（有意的）：
     * 见类 KDoc「权限缺失时什么都不做」。
     */
    private suspend fun deliverIfStillWanted(
        context: Context,
        container: AppContainer,
        storage: StorageState.Ready,
    ) {
        val repository = container.reminderRepository ?: return
        val config = repository.get(ReminderType.PERIOD_START) ?: return
        if (!config.enabled) return
        if (!ReminderNotifications.canPostNotifications(context)) return

        val today = container.nowProvider.today()
        val prediction = container.calculator.calculate(storage.repository.records(), today)
        if (prediction.confidence == ConfidenceLevel.INSUFFICIENT_DATA) return
        val periodStart = prediction.nextPeriodStart ?: return

        // 通知内容只有日期 + 「点开查看」（见 ReminderNotifications 的隐私约束）。
        ReminderNotifications.notifyPeriodReminder(context, periodStart)
    }

    companion object {
        /**
         * 闹钟 Intent 的 action。**固定字符串，不要改**：`AlarmManager.cancel()` 依赖
         * `(组件, action, requestCode)` 三者一致，改了会让旧版本注册的闹钟永远取消不掉。
         */
        const val ACTION_PERIOD_REMINDER: String = "com.xifei.cycle.action.PERIOD_REMINDER"
    }
}
