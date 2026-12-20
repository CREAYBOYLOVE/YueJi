package com.xifei.cycle.data.widget

import android.content.Context
import com.xifei.cycle.data.AppContainer
import com.xifei.cycle.data.StorageState
import com.xifei.cycle.data.SystemNowProvider
import com.xifei.cycle.domain.NowProvider
import kotlinx.coroutines.CancellationException

/**
 * 小部件数据读取入口，供 Receiver 在**应用进程内**调用（不另起进程、不另建数据库实例）。
 *
 * ## 取数路径（全部复用 [appContainer]，不创建第二个 Room/SQLCipher 连接）
 * 1. [AppContainer.ensureStorage] 幂等打开加密库：
 *    - 返回 [StorageState.Unavailable] ⇒ [WidgetAvailability.LOCKED]（密钥不可用/库打不开）；
 *    - 返回 [StorageState.Ready] ⇒ 继续。
 * 2. `nowProvider.today()` 取一次「今天」，`repository.records()` 读真实经期记录，
 *    `dailyLogs.get(today)` 读真实每日记录，`calculator.calculate(records, today)` 得真实预测。
 * 3. 交给纯函数 [buildSnapshot] 做字段映射。
 *
 * ## 异常兜底
 * [load] 对 Receiver **永不抛业务异常**：任何失败都收敛为 [WidgetAvailability.LOCKED] /
 * [WidgetAvailability.ERROR] 快照，界面据此显示「去应用查看」，绝不编造日期或 0。
 * 唯一例外是 [CancellationException]——按 Kotlin 协程契约原样上抛，使 Receiver 的
 * `goAsync` 协程在取消时能正常收尾（它不是错误，也不会让应用崩溃）。
 *
 * 不打印任何日志（尤其不打印健康数据与密钥上下文）。
 *
 * @param context 仅用于 [resolveLabel] 把快照中的字符串 key 解析为文案，不参与取数。
 */
class WidgetDataProvider(
    private val context: Context,
    private val appContainer: AppContainer,
    private val nowProvider: NowProvider = SystemNowProvider(),
) {

    /**
     * 加载一次真实快照。建议在 Receiver 的 `goAsync()` + IO 协程中调用，
     * 并在拿到结果后更新 RemoteViews。
     *
     * [WidgetSnapshot.generatedAtEpochMillis] 在此取一次系统墙钟时间（epoch 毫秒），
     * 供界面显示「更新于 HH:mm」——[NowProvider] 只提供「今天」的日期，没有毫秒精度，
     * 因此墙钟时刻单独取一次，与日期语义互不混淆。
     */
    suspend fun load(): WidgetSnapshot {
        val generatedAt = System.currentTimeMillis()
        return try {
            when (val state = appContainer.ensureStorage()) {
                is StorageState.Ready -> {
                    val today = nowProvider.today()
                    val records = state.repository.records()
                    val todayLog = state.dailyLogs.get(today)
                    val prediction = appContainer.calculator.calculate(records, today)
                    buildSnapshot(prediction, todayLog, today, generatedAt)
                }
                is StorageState.Unavailable -> unavailableSnapshot(
                    availability = WidgetAvailability.LOCKED,
                    generatedAt = generatedAt,
                )
            }
        } catch (e: CancellationException) {
            // 协程取消是控制流而非故障：必须原样上抛，否则会破坏 Receiver 的结构化并发。
            throw e
        } catch (t: Throwable) {
            // 其余任何异常（口令、SQLCipher、Room、计算器、状态矛盾）都兜底成 ERROR，
            // 不抛给 Receiver；不记录异常内容，避免健康数据/密钥线索落到日志里。
            unavailableSnapshot(availability = WidgetAvailability.ERROR, generatedAt = generatedAt)
        }
    }

    /**
     * 把快照里的字符串 key 解析为文案，供 UI 侧拼装 RemoteViews 时复用，
     * 避免 UI 再写一遍 key → 字符串资源的映射（即「不新造命名体系」）。
     *
     * key 与 strings.xml 资源名一致（`phase_*`、`confidence_*`、`dailylog_flow_*`）。
     * 找不到资源或解析抛错时返回 null——由调用方按「没有依据」处理，不回退成编造文案。
     */
    fun resolveLabel(key: String?): String? {
        if (key == null) return null
        return try {
            val id = context.resources.getIdentifier(key, "string", context.packageName)
            if (id == 0) null else context.resources.getString(id)
        } catch (t: Throwable) {
            null
        }
    }

    /** LOCKED/ERROR 的唯一构造点：除时刻与可用性外一律「没有依据」。 */
    private fun unavailableSnapshot(
        availability: WidgetAvailability,
        generatedAt: Long,
    ): WidgetSnapshot = WidgetSnapshot(
        generatedAtEpochMillis = generatedAt,
        phaseLabelKey = null,
        cycleDay = null,
        daysUntilNextPeriod = null,
        todayLogged = false,
        todayFlowLabelKey = null,
        confidenceKey = null,
        availability = availability,
    )
}
