package com.xifei.cycle.data.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 主动刷新链路的契约：两款 provider 各查一次实例、各发一次**显式**更新广播，
 * 且 EXTRA_APPWIDGET_IDS 是各自真实的实例 id；没有实例就完全不发。
 *
 * Robolectric 下无法可靠造出 AppWidgetManager 里的实例，所以用 [WidgetRefresher.refreshWith]
 * 注入 query/send 两个 lambda：断言仍然覆盖 ComponentName 构造、Intent action / component /
 * extra 这些生产路径的关键字段，而不是只验证「调用不抛异常」。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WidgetRefresherTest {

    private lateinit var context: Context
    private lateinit var small: ComponentName
    private lateinit var medium: ComponentName

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        small = ComponentName(context, PeriodWidgetReceiver::class.java)
        medium = ComponentName(context, PeriodWidgetMediumReceiver::class.java)
    }

    @Test
    fun refresh_sends_one_explicit_update_broadcast_per_provider_with_own_ids() {
        val queried = mutableListOf<ComponentName>()
        val sent = mutableListOf<Intent>()

        WidgetRefresher.refreshWith(
            context = context,
            queryIds = { _, component ->
                queried += component
                if (component == small) intArrayOf(11, 12) else intArrayOf(21)
            },
            send = { _, intent -> sent += intent },
        )

        assertEquals(listOf(small, medium), queried)
        assertEquals(2, sent.size)

        assertEquals(AppWidgetManager.ACTION_APPWIDGET_UPDATE, sent[0].action)
        assertEquals(small, sent[0].component)
        assertArrayEquals(intArrayOf(11, 12), sent[0].getIntArrayExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS))

        assertEquals(AppWidgetManager.ACTION_APPWIDGET_UPDATE, sent[1].action)
        assertEquals(medium, sent[1].component)
        assertArrayEquals(intArrayOf(21), sent[1].getIntArrayExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS))
    }

    @Test
    fun refresh_without_any_widget_instance_sends_nothing() {
        val queried = mutableListOf<ComponentName>()
        val sent = mutableListOf<Intent>()

        WidgetRefresher.refreshWith(
            context = context,
            queryIds = { _, component ->
                queried += component
                intArrayOf()
            },
            send = { _, intent -> sent += intent },
        )

        // 两款都要查（不能因为第一款没实例就跳过第二款），但一个广播都不发。
        assertEquals(listOf(small, medium), queried)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun refresh_with_null_ids_sends_nothing() {
        var sent = 0
        WidgetRefresher.refreshWith(
            context = context,
            queryIds = { _, _ -> null },
            send = { _, _ -> sent++ },
        )
        assertEquals(0, sent)
    }

    @Test
    fun refresh_swallows_query_and_send_failures_and_still_visits_both_providers() {
        val queried = mutableListOf<ComponentName>()

        WidgetRefresher.refreshWith(
            context = context,
            queryIds = { _, component ->
                queried += component
                if (component == small) error("查询第一款时出错") else intArrayOf(7)
            },
            send = { _, _ -> error("发广播时出错") },
        )

        assertEquals(listOf(small, medium), queried)
    }

    @Test
    fun production_refresh_never_throws_under_robolectric() {
        // 真实 AppWidgetManager 在 Robolectric 里没有实例，默认路径应安静地什么都不做。
        WidgetRefresher.refresh(context)
    }
}
