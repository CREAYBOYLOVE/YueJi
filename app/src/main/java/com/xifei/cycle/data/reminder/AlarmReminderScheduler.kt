package com.xifei.cycle.data.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.xifei.cycle.domain.CycleCalculator
import com.xifei.cycle.domain.CycleRepository
import com.xifei.cycle.domain.NowProvider
import com.xifei.cycle.domain.ReminderRepository
import com.xifei.cycle.domain.ReminderRules
import com.xifei.cycle.domain.impl.ReminderPlanOutcome
import com.xifei.cycle.domain.impl.ReminderPlanner
import com.xifei.cycle.domain.model.ReminderConfig
import com.xifei.cycle.domain.model.ReminderType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant

/**
 * [ReminderScheduler] 的实现：一次**非精确**系统闹钟 + 一条本地通知。
 *
 * 没有 WorkManager（本机离线，`androidx.work` 不在缓存里），也不用前台服务
 * （一个「提前几天提醒」的场景不值得常驻通知栏）。因此这里的正确性几乎全部依赖
 * 三条纪律，**逐条写清楚，改动前请逐条确认**：
 *
 * ## 1. 只用非精确闹钟
 * 注册走 `AlarmManager.setWindow(RTC_WAKEUP, triggerAt, ReminderRules.alarmWindowMillis, pi)`。
 * 本类**不得**使用任何精确闹钟 API（也不得去查询/申请精确调度的特权权限）——
 * 那属于系统调度特权，与「不联网、不索取额外权限」的产品约束冲突；
 * 而且精确闹钟在 Android 12+ 需要用户到设置里单独授权，未授权时调用会抛
 * `SecurityException`，是很常见的线上崩溃点。15 分钟窗口（[ReminderRules.alarmWindowMillis]）
 * 对「提前几天提醒」毫无体验损失。
 * `RTC_WAKEUP` 而不是 `ELAPSED_REALTIME`：这里要的是「某天的 9 点」，
 * 与墙钟对齐；`ELAPSED_REALTIME` 不随用户改时间/时区而调整。
 *
 * ## 2. PendingIntent 三要素固定，重建前先 cancel
 * `requestCode = ReminderRules.alarmRequestCode`、`FLAG_UPDATE_CURRENT or FLAG_IMMUTABLE`、
 * 组件固定 `ReminderReceiver` + 固定 action。三要素任一不同，`cancel()` 就取消不到旧闹钟，
 * 结果就是「改了配置 → 旧日期和新日期各响一次」。所以 [reschedule] **无条件先
 * [cancelAlarm]**，再按结果决定是否注册 —— 顺序不能反过来（先注册再取消会把刚建好的取消掉）。
 *
 * ## 3. 状态必须是真的
 * [planState] 的每个分支都由「能验证的事实」推出，不允许为了界面好看而猜测：
 * 权限缺失要压过「已计划」展示；注册失败必须落 `Failed(...)`；异常不得吞成 `Scheduled`。
 *
 * ## 时间与可测试性
 * 「今天」来自注入的 [NowProvider]（与全应用一致），毫秒墙钟来自 [nowMillis]，
 * 时区来自 [timeZone] —— 三个都可替换，测试里可以直接给固定值，不需要伪造系统时钟。
 * 日期推算本身不在本类，而在纯函数 [ReminderPlanner]（JVM 可测）。
 *
 * ## 首次状态
 * [planState] 初值是 [ReminderPlanState.Unconfigured]。严格说它表示「**尚未计算过**」，
 * 因为真正的配置要读库才知道。这是刻意的最小谎言：应用启动时会立刻触发一次
 * `reschedule()`（见 `AppContainer.ensureStorage` / `CycleApp.onCreate`），
 * 界面拿到准确状态之前只会短暂看到这个初值；换成一个 `Unknown` 分支则要界面为
 * 一个转瞬即逝的状态写文案，不划算。
 *
 * ## 时区 / DST 的处理
 * `triggerAt = LocalDateTime(notifyDate, hour, minute).toInstant(timeZone())`。
 * 夏令时「跳过」的那一小时，kotlinx-datetime 会顺移到有效时刻；「重复」的那一小时
 * 取较早的一次。两者都不需要特判（提醒早/晚一小时没有实际影响），
 * 但**时区本身变化**必须重建，否则会按旧时区算出一个错误的绝对时刻 ——
 * 这由 `ReminderRescheduleReceiver`（`TIMEZONE_CHANGED`）兜底。
 */
class AlarmReminderScheduler(
    context: Context,
    private val reminderRepository: ReminderRepository,
    private val cycleRepository: CycleRepository,
    private val calculator: CycleCalculator,
    private val nowProvider: NowProvider,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val timeZone: () -> TimeZone = { TimeZone.currentSystemDefault() },
) : ReminderScheduler {

    private val appContext: Context = context.applicationContext

    /**
     * 一把锁串行化「取消旧闹钟 → 计算 → 注册新闹钟」。
     * 没有它的话，「保存配置」与「保存经期记录」同时触发重建时，两个协程可能交错成
     * 「A 取消 → B 取消 → A 注册 → B 注册」，最后留下哪个取决于调度顺序（不可复现的 bug）。
     */
    private val scheduleLock = Mutex()

    private val _planState = MutableStateFlow<ReminderPlanState>(ReminderPlanState.Unconfigured)

    override fun planState(): StateFlow<ReminderPlanState> = _planState.asStateFlow()

    /**
     * 取消旧计划 + 按最新配置/预测重建。
     *
     * 完整流程（顺序即语义，不要调整）：
     * 1. **先取消**：无论后面算出什么，旧闹钟都不能留（否则旧日期还会响）。
     * 2. 读配置：`null` → [ReminderPlanState.Unconfigured]；`enabled = false` →
     *    [ReminderPlanState.Disabled]。
     * 3. 读全部经期记录并调用 [CycleCalculator]（**不改预测算法**，只是消费它的结果）。
     * 4. [ReminderPlanner.plan] 得出日期结论：`PredictionUnavailable` / `AlreadyPassed` 直接返回。
     * 5. 只有 `Planned` 才继续：先查通知权限（缺失 → [ReminderPlanState.PermissionMissing]，
     *    不注册闹钟 —— 注册了也算不响），再算触发毫秒。
     * 6. 触发时刻 `<= now` 时返回 [ReminderPlanState.AlreadyPassed]：
     *    **这是防死循环的关键**。闹钟在 `notifyDate` 当天响过之后，接收器会再调一次
     *    `reschedule()`；如果这时仍然注册一个「今天 9:00」的过去时刻，`setWindow` 会
     *    立刻送达 → 又发一条通知 → 又重建 → 无限弹通知。
     * 7. `setWindow` 注册，成功 → [ReminderPlanState.Scheduled]；抛异常 →
     *    [ReminderPlanState.Failed]（`SecurityException` 归 `ALARM_REJECTED`，其余归
     *    `SCHEDULE_EXCEPTION`）。异常绝不吞成 `Scheduled`。
     *
     * 每一步的读库/预测异常同样落到 `Failed(SCHEDULE_EXCEPTION)`，而不是抛给调用方：
     * 调用方可能是 `Application.onCreate` 或广播接收器，那里抛异常等于崩进程。
     */
    override suspend fun reschedule(): ReminderPlanState = scheduleLock.withLock {
        cancelAlarm()
        val state = computeAndSchedule()
        _planState.value = state
        state
    }

    /**
     * 只撤销系统闹钟。见接口 KDoc：**不改** [planState]（那里描述的是「配置 + 预测」的结论，
     * 不描述「有没有注册过闹钟」）。需要状态准确时请调 [reschedule]。
     */
    override suspend fun cancel() {
        scheduleLock.withLock { cancelAlarm() }
    }

    // ---------------------------------------------------------------- 计算与注册

    private suspend fun computeAndSchedule(): ReminderPlanState {
        val config = try {
            reminderRepository.get(ReminderType.PERIOD_START)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return ReminderPlanState.Failed(ReminderFailureReason.SCHEDULE_EXCEPTION)
        }
        // 「读不到配置」与「读配置抛异常」必须分开：前者是正常的「用户从未设置」，
        // 后者是故障。把两者混成一个 Failed 会让首次安装的用户看到一条错误提示。
        if (config == null) return ReminderPlanState.Unconfigured

        if (!config.enabled) return ReminderPlanState.Disabled

        val today = nowProvider.today()
        val prediction = try {
            calculator.calculate(cycleRepository.records(), today)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return ReminderPlanState.Failed(ReminderFailureReason.SCHEDULE_EXCEPTION)
        }

        return when (val outcome = ReminderPlanner.plan(config, prediction, today)) {
            ReminderPlanOutcome.Disabled -> ReminderPlanState.Disabled
            ReminderPlanOutcome.PredictionUnavailable -> ReminderPlanState.PredictionUnavailable
            ReminderPlanOutcome.AlreadyPassed -> ReminderPlanState.AlreadyPassed
            is ReminderPlanOutcome.Planned -> schedulePlanned(config, outcome)
        }
    }

    private fun schedulePlanned(
        config: ReminderConfig,
        planned: ReminderPlanOutcome.Planned,
    ): ReminderPlanState {
        // 权限检查放在注册之前，且放在「已过期」判定之前：明明发不出去却显示
        // 「已设置提醒」是最坏的骗人方式；而通知权限是用户自己能修的动作，优先暴露。
        if (!ReminderNotifications.canPostNotifications(appContext)) {
            return ReminderPlanState.PermissionMissing
        }

        val notifyDate = planned.plan.notifyDate
        val triggerAtMillis = triggerAtMillis(notifyDate, config.hour, config.minute)

        // 见 KDoc 第 6 条：已经过去的时刻绝不再注册（否则 setWindow 会立即送达 → 反复弹通知）。
        if (triggerAtMillis <= nowMillis()) {
            return ReminderPlanState.AlreadyPassed
        }

        val alarmManager = appContext.getSystemService(AlarmManager::class.java)
            ?: return ReminderPlanState.Failed(ReminderFailureReason.ALARM_REJECTED)

        return try {
            alarmManager.setWindow(
                AlarmManager.RTC_WAKEUP,
                triggerAtMillis,
                ReminderRules.alarmWindowMillis,
                alarmPendingIntent(),
            )
            ReminderPlanState.Scheduled(
                notifyAtEpochMillis = triggerAtMillis,
                notifyDate = notifyDate,
                periodStartDate = planned.plan.periodStartDate,
            )
        } catch (e: SecurityException) {
            // 系统层面拒绝（后台被限制、厂商 ROM 的策略等）。不重试、不伪造成功。
            ReminderPlanState.Failed(ReminderFailureReason.ALARM_REJECTED)
        } catch (e: Exception) {
            ReminderPlanState.Failed(ReminderFailureReason.SCHEDULE_EXCEPTION)
        }
    }

    /**
     * `notifyDate` 当天的 `hour:minute`（本地时区）→ UTC 毫秒。
     *
     * 用 [LocalDateTime] 而不是手动拼 `LocalDate.atStartOfDay + 毫秒偏移`：
     * 后者在夏令时切换当天会算错一小时（那天的 9 点不一定是「0 点 + 9 小时」）。
     */
    private fun triggerAtMillis(notifyDate: LocalDate, hour: Int, minute: Int): Long =
        // 位置参数（不写参数名）：kotlinx-datetime 在不同小版本间改过构造参数的命名，
        // 位置传参可以让这段代码在升级依赖时不必跟着改名。
        LocalDateTime(
            notifyDate.year,
            notifyDate.monthNumber,
            notifyDate.dayOfMonth,
            hour,
            minute,
        ).toInstant(timeZone()).toEpochMilliseconds()

    // ---------------------------------------------------------------- PendingIntent

    /**
     * 闹钟用的 PendingIntent。**三要素必须与 [cancelAlarm] 完全相同**，否则取消不到。
     *
     * `FLAG_IMMUTABLE`：Android 12+ 强制显式声明可变性，可变 PendingIntent 允许
     * 接收方（这里是系统闹钟服务）改写 Intent 内容，是不必要的攻击面。
     * `FLAG_UPDATE_CURRENT`：复用已有 PendingIntent 并更新 extras，
     * 避免 `FLAG_CANCEL_CURRENT` 那种「先销毁再重建」的竞态。
     */
    private fun alarmPendingIntent(): PendingIntent = PendingIntent.getBroadcast(
        appContext,
        ReminderRules.alarmRequestCode,
        Intent(appContext, ReminderReceiver::class.java).apply {
            action = ReminderReceiver.ACTION_PERIOD_REMINDER
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /**
     * 撤销已注册的闹钟。`cancel` 对「本来就没有」的 PendingIntent 是安全的空操作，
     * 所以不需要先查有没有注册过（`AlarmManager` 也没有这个查询 API）。
     */
    private fun cancelAlarm() {
        runCatching {
            val alarmManager = appContext.getSystemService(AlarmManager::class.java) ?: return
            alarmManager.cancel(alarmPendingIntent())
        }
    }
}
