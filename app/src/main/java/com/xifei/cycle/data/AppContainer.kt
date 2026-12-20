package com.xifei.cycle.data

import android.content.Context
import com.xifei.cycle.data.backup.BackupServiceImpl
import com.xifei.cycle.data.content.CareTipsLoader
import com.xifei.cycle.data.local.DatabaseBootstrapper
import com.xifei.cycle.data.reminder.AlarmReminderScheduler
import com.xifei.cycle.data.reminder.ReminderPlanState
import com.xifei.cycle.data.reminder.ReminderScheduler
import com.xifei.cycle.data.widget.WidgetRefresher
import com.xifei.cycle.domain.CycleCalculator
import com.xifei.cycle.domain.NowProvider
import com.xifei.cycle.domain.backup.BackupService
import com.xifei.cycle.domain.ReminderRepository
import com.xifei.cycle.domain.impl.DefaultCycleCalculator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 极简手动依赖容器。不引入 DI 框架，避免为一个单模块应用增加编译期复杂度。
 *
 * 生命周期：随 Application 创建，唯一实例。
 *
 * [storage] 为 null 表示「尚未尝试打开本地存储」，界面应显示加载态；
 * 打开动作通过 [ensureStorage] 触发（内部在 IO 上完成，幂等）。
 *
 * [careTips] 为 null 表示「尚未读取注意事项内容」，与 [storage] **互相独立**：
 * 内容文件读不出来不应该让整个应用进不去，存储打不开也不该让注意事项页无法显示。
 * 两条加载路径各自一把锁、各自幂等，不要把它们合并成一个「全部就绪」状态 ——
 * 那会把两个无关的失败面耦合成一个。
 *
 * ## 提醒相关（阶段 3 新增）为什么放在容器上而不是 [StorageState]
 * [StorageState.Ready] 已经是界面侧解构过的形状（`repository` + `dailyLogs`），
 * 为一个「通知设置」往里塞第三个字段，会让已验收的界面代码全部要改。因此：
 * - [reminderRepository] / [reminderScheduler] 直接从容器取；
 * - 它们的可用性由 [storage] 决定（存储没打开就没有提醒仓库），
 *   且**不引入第二个「半就绪」状态** —— [reminderRepository] 为 null 当且仅当
 *   存储还没打开或打不开，与 [storage] 一一对应。
 *
 * ## 备份服务（阶段 4）同样放在容器上
 * [backupService] 是非空 `lateinit`：在 [ensureStorage] 里**先赋值、再发布** `StorageState.Ready`，
 * 所以界面在 Ready 分支里可以直接用 `container.backupService`，不需要 `?.let`。
 * 它必须与提醒仓库共用 `DatabaseBootstrapper` 返回的**同一个** [CycleDatabase] 实例，
 * 否则跨表事务与 SQLCipher 口令复用都会失效。[StorageState.Ready] 的形状不变。
 */
class AppContainer(context: Context) {

    private val appContext: Context = context.applicationContext

    /** 纯领域计算器，无 Android 依赖。 */
    val calculator: CycleCalculator = DefaultCycleCalculator()

    /** 全局唯一的「今天」来源，便于测试与一致的时间语义。 */
    val nowProvider: NowProvider = SystemNowProvider()

    /**
     * 容器自己的协程作用域。只有一个职责：把「重建提醒计划」这类**附加效果**
     * 从调用方（保存记录、Application.onCreate、广播接收器）的执行路径上挪开，
     * 让它们不必等待、也不会因为失败而反向影响主流程。
     *
     * `SupervisorJob`：一个重建任务失败不应该连带取消其它重建任务。
     * `Dispatchers.Default`：真正的 IO（读库）在仓库内部自己切 IO，这里只做编排。
     */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val openMutex = Mutex()
    private val _storage = MutableStateFlow<StorageState?>(null)

    /** null = 未就绪（首次打开中），非 null 后不再变化。 */
    val storage: StateFlow<StorageState?> = _storage.asStateFlow()

    /**
     * 提醒配置仓库。null = 存储尚未打开（或打不开）。
     *
     * 之所以是「可空属性」而不是 `StateFlow`：它的生命周期与 [storage] 完全同步，
     * 再造一个 Flow 只会让界面多一层「两个状态谁先到」的判断，而底层根本不存在
     * 「存储可用但提醒仓库不可用」这种状态。
     */
    @Volatile
    var reminderRepository: ReminderRepository? = null
        private set

    /**
     * 本地加密备份 / 导入服务（非空类型，界面可直接 `container.backupService` 访问）。
     *
     * 生命周期与 [storage] 对齐：**先赋值、再发布 [StorageState.Ready]**，所以界面只要在
     * `storage is StorageState.Ready` 分支里取用，就一定是已初始化状态。存储打不开时
     * 本属性不会被初始化，任何在 Ready 分支之外访问它的代码都是逻辑错误（与
     * [reminderScheduler] 的约束同类）。
     */
    lateinit var backupService: BackupService
        private set

    /**
     * 提醒调度器。**首次访问必须在存储就绪之后**（否则没有仓库与经期记录可读）。
     * 所有内部调用点都先检查 [storage] 是 `Ready` 再取它。
     *
     * 用 `lazy` 而不是在构造时创建：容器的构造发生在 `Application.onCreate`，
     * 那时数据库还没打开；而调度器一旦被创建就会持有仓库引用。
     */
    private val reminderSchedulerLazy = lazy {
        val ready = requireNotNull(_storage.value as? StorageState.Ready) {
            "提醒调度器只能在存储就绪后使用"
        }
        AlarmReminderScheduler(
            context = appContext,
            reminderRepository = requireNotNull(reminderRepository) {
                "提醒调度器只能在存储就绪后使用"
            },
            cycleRepository = ready.repository,
            calculator = calculator,
            nowProvider = nowProvider,
        )
    }

    val reminderScheduler: ReminderScheduler
        get() = reminderSchedulerLazy.value

    /** 只读 asset，构造不碰磁盘（真正的 IO 在 [ensureCareTips] 里）。 */
    private val careTipsLoader = CareTipsLoader(appContext.assets)

    private val careTipsMutex = Mutex()
    private val _careTips = MutableStateFlow<CareTipsState?>(null)

    /**
     * null = 尚未加载。加载完成后**不再变化**——包括 [CareTipsState.Fallback]：
     * 降级结果同样是「本进程内的最终结论」，反复重试只会让界面在加载态与降级态之间闪，
     * 而 asset 在进程生命周期内不可能变成另一个内容（换内容必须重新发版）。
     */
    val careTips: StateFlow<CareTipsState?> = _careTips.asStateFlow()

    /**
     * 幂等地打开本地存储。重复调用不会重复打开数据库；内部在 IO 线程完成。
     *
     * 打开成功后**顺手触发一次提醒计划重建**：这是「应用启动 / 存储恢复」这个联动点的
     * 唯一实现处（界面不需要知道提醒的存在）。触发是异步的，不会拖慢首屏。
     */
    suspend fun ensureStorage(): StorageState {
        // 快路径：已经打开过就直接返回，不去抢锁（界面每次重组都可能调用本方法）。
        _storage.value?.let { return it }

        return openMutex.withLock {
            _storage.value ?: run {
                val opened = withContext(Dispatchers.IO) {
                    // 经期记录变化 → 由仓库回调这里 → 重建提醒计划 + 刷新桌面小部件。
                    // 两条联动并列，不能互相替换：提醒与小部件各自独立消费同一变更。
                    DatabaseBootstrapper.open(
                        context = appContext,
                        onRecordsChanged = {
                            requestReminderReschedule()
                            requestWidgetRefresh()
                        },
                        // 每日记录变化只影响小部件的「今日状态 / 今日流量」，与提醒无关。
                        onDailyLogsChanged = { requestWidgetRefresh() },
                    )
                }
                reminderRepository = opened.reminderDao?.let { dao ->
                    ReminderRepositoryImpl(dao) { requestReminderReschedule() }
                }
                if (opened.state is StorageState.Ready) {
                    // Ready ⇒ 备份服务必定已赋值；requireNotNull 让「Ready 但没库」这种
                    // 不可能状态在发布 Ready 之前就炸掉，而不是让界面踩到未初始化的 lateinit。
                    val openedDatabase = requireNotNull(opened.database) {
                        "存储就绪时必须持有数据库实例"
                    }
                    backupService = BackupServiceImpl(
                        database = openedDatabase,
                        cycleRecordDao = openedDatabase.dao(),
                        dailyLogDao = openedDatabase.dailyLogDao(),
                        reminderConfigDao = openedDatabase.reminderConfigDao(),
                        nowProvider = nowProvider,
                        onImported = {
                            requestReminderReschedule()
                            requestWidgetRefresh()
                        },
                    )
                }
                _storage.value = opened.state
                if (opened.state is StorageState.Ready) {
                    // 启动 / 存储恢复：提醒与小部件都补一次，别让桌面留着上次进程的快照。
                    requestReminderReschedule()
                    requestWidgetRefresh()
                }
                opened.state
            }
        }
    }

    /**
     * 幂等地加载注意事项内容。重复调用不会重复读 asset；内部在 IO 线程完成。
     *
     * 返回的 `Fallback` 也会被缓存（见 [careTips] 的说明），所以调用方不需要重试逻辑。
     */
    suspend fun ensureCareTips(): CareTipsState = careTipsMutex.withLock {
        _careTips.value ?: withContext(Dispatchers.IO) {
            careTipsLoader.load()
        }.also { _careTips.value = it }
    }

    /**
     * 请求「按最新配置与最新预测重建提醒计划」。**异步、幂等、永不抛异常**。
     *
     * 这是所有「变更联动」的**唯一入口**（见 `ReminderScheduler` 的实现说明）：
     * - 经期记录新增/修改/删除（由 `CycleRepositoryImpl` 回调）；
     * - 提醒配置保存/清除（由 `ReminderRepositoryImpl` 回调）；
     * - 应用启动（`CycleApp.onCreate`）、存储刚打开（[ensureStorage]）；
     * - 开机 / 改时间 / 改时区 / 应用升级（`ReminderRescheduleReceiver` 走 [rescheduleRemindersNow]）。
     *
     * [openStorage] = true 时先确保存储已打开（开机广播等「进程刚起来、界面还没出现」
     * 的场景需要它）；为 false 时只在存储已就绪时动作，适合高频调用点。
     *
     * 返回 [Job] 只是为了让广播接收器能 `invokeOnCompletion { pendingResult.finish() }`，
     * 业务代码不需要等它。
     */
    fun requestReminderReschedule(openStorage: Boolean = false): Job = appScope.launch {
        try {
            if (openStorage) ensureStorage()
            if (_storage.value is StorageState.Ready) {
                reminderScheduler.reschedule()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 见 KDoc「永不抛异常」：调用方可能是 Application.onCreate、BroadcastReceiver
            // 或一次保存操作，任何一处抛出都会变成崩溃或误报失败。真正的失败原因由
            // 调度器写入 planState（Failed(...)），界面能如实显示。
        }
    }

    /**
     * 请求刷新两款桌面小部件。**异步、幂等、永不抛异常**，与提醒重建并列的另一条
     * 变更联动入口。覆盖所有联动点：经期记录保存/删除、每日记录保存/删除、备份导入、
     * 应用启动（[ensureStorage]）、开机/改时区/应用升级（[rescheduleRemindersNow]）。
     *
     * 真正取数在 `WidgetRefresher` → 系统广播 → `onUpdate` → `WidgetUpdater` 里做；
     * 这里只把广播投递挪到容器作用域，不阻塞保存/启动路径。存储未就绪也可以调用：
     * SmallWidget 的降级渲染由 `WidgetDataProvider` 负责，不能因为数据库没打开就不刷新。
     */
    fun requestWidgetRefresh(): Job = appScope.launch {
        try {
            WidgetRefresher.refresh(appContext)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 永不抛异常：调用方可能是仓库的保存回调或 Application.onCreate，
            // 抛出去会把「保存成功」变成崩溃/误报失败。刷新本身不写日志（健康数据）。
        }
    }

    /**
     * 「确保存储已打开 → 重建提醒计划」的同步（挂起）版本，专供广播接收器使用
     * （它们需要在 `goAsync()` 结束前把活干完，而不是丢一个 Job 就走）。
     *
     * 返回 null 表示存储打不开（此时不会碰闹钟，也不会伪造状态）。
     */
    suspend fun rescheduleRemindersNow(): ReminderPlanState? {
        val state = ensureStorage()
        // 广播路径（开机/改时区/应用升级）也要覆盖：跨天后「更新于 HH:mm」与今日状态
        // 不能一直停在旧快照。放在返回前，存储打不开的分支同样会尝试刷新（降级渲染）。
        requestWidgetRefresh()
        if (state !is StorageState.Ready) return null
        return reminderScheduler.reschedule()
    }
}
