package com.xifei.cycle.data.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * 小部件主动刷新入口。数据一变（经期记录、每日记录、备份导入）或系统状态一变（开机、
 * 改时区、应用升级），由 `AppContainer` 调 [refresh] 给两款 provider 各发一次显式
 * `ACTION_APPWIDGET_UPDATE`；真正的取数与渲染仍在 `PeriodWidgetBaseReceiver.onUpdate`
 * → `WidgetUpdater`（保持 `goAsync()` 的存活期语义），这里不读数据库、不碰 RemoteViews。
 *
 * 只对**确实存在实例**的 provider 发广播：桌面通常只放其中一款，对没有实例的 provider
 * 发广播会让系统白拉起一次进程。组件用显式 ComponentName 限定，第三方无法伪造刷新。
 *
 * 不打印任何日志（健康数据不落日志）；整个流程用 `runCatching` 兜底，任何失败都退化成
 * 「这次没刷新」，绝不影响保存记录/导入/启动等主流程。
 */
internal object WidgetRefresher {

    /** 两款 provider 固定顺序，便于测试逐一断言。 */
    private val PROVIDER_CLASSES = listOf(
        PeriodWidgetReceiver::class.java,
        PeriodWidgetMediumReceiver::class.java,
    )

    /** 生产入口：调用方（AppContainer）只需要知道这一个方法。 */
    fun refresh(context: Context) {
        refreshWith(context, ::queryWidgetIds, ::sendUpdate)
    }

    /**
     * 可注入的内部入口，仅用于测试替换「查实例」与「发广播」两步：
     * Robolectric 下 `AppWidgetManager.getAppWidgetIds` 不能可靠造出实例，注入后
     * 即可断言两次广播的 ComponentName 与 EXTRA_APPWIDGET_IDS。
     *
     * 两个 lambda 的默认值就是生产行为；[refreshWith] 自身同样吞掉所有异常。
     */
    internal fun refreshWith(
        context: Context,
        queryIds: (Context, ComponentName) -> IntArray? = ::queryWidgetIds,
        send: (Context, Intent) -> Unit = ::sendUpdate,
    ) {
        runCatching outer@{
            // ApplicationProvider 给到的可能已是 applicationContext；兜底用原 context，
            // 避免少数测试替身里 applicationContext 为 null 时白丢一次刷新。
            val appContext = context.applicationContext ?: context
            PROVIDER_CLASSES.forEach { provider ->
                // 单个 provider 失败不能连累另一个（例如桌面正巧在卸载小部件）。
                runCatching inner@{
                    val component = ComponentName(appContext, provider)
                    val ids = queryIds(appContext, component)
                    if (ids == null || ids.isEmpty()) return@inner
                    val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                        .setComponent(component)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                    send(appContext, intent)
                }
            }
        }
    }

    private fun queryWidgetIds(context: Context, component: ComponentName): IntArray? = runCatching {
        AppWidgetManager.getInstance(context).getAppWidgetIds(component)
    }.getOrNull()

    private fun sendUpdate(context: Context, intent: Intent) {
        context.sendBroadcast(intent)
    }
}
