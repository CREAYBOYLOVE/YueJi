package com.xifei.cycle.data.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.xifei.cycle.CycleApp
import com.xifei.cycle.MainActivity
import com.xifei.cycle.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * 4 格（2×2）小部件接收器。对应 `@xml/widget_small_info` / `@layout/widget_small`。
 * 只声明布局，取数与渲染逻辑全在基类与 [WidgetUpdater]，两款共用。
 */
class PeriodWidgetReceiver : PeriodWidgetBaseReceiver() {
    override val layoutRes: Int = R.layout.widget_small
}

/**
 * 8 格（4×2）小部件接收器。对应 `@xml/widget_medium_info` / `@layout/widget_medium`。
 */
class PeriodWidgetMediumReceiver : PeriodWidgetBaseReceiver() {
    override val layoutRes: Int = R.layout.widget_medium
}

/** 两款接收器的公共壳：`goAsync()` 把广播的存活期交给 [WidgetUpdater] 的协程。 */
abstract class PeriodWidgetBaseReceiver : AppWidgetProvider() {
    protected abstract val layoutRes: Int

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val result = goAsync()
        WidgetUpdater.update(
            appContext = context.applicationContext,
            manager = appWidgetManager,
            ids = appWidgetIds,
            layoutRes = layoutRes,
            result = result,
        )
    }
}

/**
 * 小部件刷新编排。运行在进程级 IO 作用域：`goAsync` 已为本次广播申请了存活期，
 * 必须在 [BroadcastReceiver.PendingResult.finish] 前完成取数与 `updateAppWidget`。
 *
 * 不打印任何日志（健康数据不落日志）。任何失败都退化为「去应用查看」渲染，绝不崩溃。
 */
internal object WidgetUpdater {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun update(
        appContext: Context,
        manager: AppWidgetManager,
        ids: IntArray,
        layoutRes: Int,
        result: BroadcastReceiver.PendingResult,
    ) {
        scope.launch {
            try {
                render(appContext, manager, ids, layoutRes)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                // 连 Provider 的兜底都没兜住（极端情况）：用 ERROR 快照再渲染一次。
                // 仍不写日志，避免异常里夹带健康数据。
                try {
                    val views = buildViews(appContext, layoutRes, buildRenderSpec(errorSnapshot(), 0, 0))
                    ids.forEach { manager.updateAppWidget(it, views) }
                } catch (ignored: Throwable) {
                    // 兜底渲染也失败：放弃本次刷新，不崩溃。
                }
            } finally {
                result.finish()
            }
        }
    }

    private suspend fun render(appContext: Context, manager: AppWidgetManager, ids: IntArray, layoutRes: Int) {
        val container = (appContext as CycleApp).container
        val provider = WidgetDataProvider(appContext, container)
        val snapshot = provider.load()
        val (hour, minute) = localClockParts(snapshot.generatedAtEpochMillis)
        val views = buildViews(appContext, layoutRes, buildRenderSpec(snapshot, hour, minute))
        ids.forEach { manager.updateAppWidget(it, views) }
    }

    /**
     * 把 [WidgetRenderSpec] 应用到 RemoteViews。RemoteViews 不支持 Compose/主题 token，
     * 文本大小/颜色/背景全部来自布局 XML 的固定 `sp` 与固定 hex drawable（见布局与 drawable 的 KDoc）。
     */
    private fun buildViews(context: Context, layoutRes: Int, spec: WidgetRenderSpec): RemoteViews {
        val views = RemoteViews(context.packageName, layoutRes)
        setField(views, R.id.widget_phase, spec.phase, context)
        setField(views, R.id.widget_cycle_day, spec.cycleDay, context)
        setField(views, R.id.widget_countdown, spec.countdown, context)
        setField(views, R.id.widget_today_status, spec.todayStatus, context)
        setField(views, R.id.widget_hint, spec.hint, context)
        if (layoutRes == R.layout.widget_medium) {
            setField(views, R.id.widget_flow, spec.flow, context)
            setField(views, R.id.widget_confidence, spec.confidence, context)
            setField(views, R.id.widget_updated, spec.updated, context)
            setField(views, R.id.widget_disclaimer, spec.disclaimer, context)
        }
        views.setOnClickPendingIntent(R.id.widget_root, openAppPendingIntent(context))
        return views
    }

    /** 解析一个字段：隐藏 → GONE；key 解析不到 → GONE（不显示 key 原文，宁缺勿错）。 */
    private fun setField(views: RemoteViews, viewId: Int, field: WidgetText, context: Context) {
        if (!field.visible) {
            views.setViewVisibility(viewId, View.GONE)
            return
        }
        val text = resolveText(context, field)
        if (text == null) {
            views.setViewVisibility(viewId, View.GONE)
            return
        }
        views.setViewVisibility(viewId, View.VISIBLE)
        views.setTextViewText(viewId, text)
    }

    private fun resolveText(context: Context, field: WidgetText): String? {
        val key = field.stringKey ?: return null
        val resId = context.resources.getIdentifier(key, "string", context.packageName)
        if (resId == 0) return null
        if (field.args.isEmpty()) return context.getString(resId)
        val args = field.args.map { arg ->
            when (arg) {
                is WidgetArg.Number -> arg.value as Any
                is WidgetArg.LabelKey -> resolveText(context, WidgetText(stringKey = arg.key)) ?: ""
                is WidgetArg.Literal -> arg.value as Any
            }
        }.toTypedArray()
        return try {
            context.getString(resId, *args)
        } catch (t: Throwable) {
            null
        }
    }

    /** 点击整块小部件打开 MainActivity；FLAG_IMMUTABLE 防止第三方篡改 intent。 */
    private fun openAppPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun localClockParts(epochMillis: Long): Pair<Int, Int> = try {
        val local = Instant.fromEpochMilliseconds(epochMillis)
            .toLocalDateTime(TimeZone.currentSystemDefault())
        local.hour to local.minute
    } catch (t: Throwable) {
        0 to 0
    }

    private fun errorSnapshot(): WidgetSnapshot = WidgetSnapshot(
        generatedAtEpochMillis = System.currentTimeMillis(),
        phaseLabelKey = null,
        cycleDay = null,
        daysUntilNextPeriod = null,
        todayLogged = false,
        todayFlowLabelKey = null,
        confidenceKey = null,
        availability = WidgetAvailability.ERROR,
    )
}
