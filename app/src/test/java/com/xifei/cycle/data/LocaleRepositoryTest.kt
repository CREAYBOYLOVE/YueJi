package com.xifei.cycle.data

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 语言偏好的持久化契约。
 *
 * 这是「切换后立即生效」的地基：`MainActivity.attachBaseContext` 每次都读它，
 * 写盘失败或读到脏值都会直接表现为界面语言不对。因此这里把默认态、四种取值的
 * 往返、SYSTEM 的显式保存、脏值回退都钉死，并验证它与数据库口令文件互不干扰。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocaleRepositoryTest {

    private lateinit var context: Context
    private lateinit var prefs: SharedPreferences
    private lateinit var repository: LocaleRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        // SharedPreferences 在同一个 Robolectric sandbox 内跨用例保留，必须显式清空。
        prefs.edit().clear().commit()
        repository = LocaleRepository(context)
    }

    @Test
    fun fresh_install_defaults_to_system() {
        assertEquals(AppLocale.SYSTEM, repository.current())
        assertEquals("", repository.currentTag())
    }

    @Test
    fun every_explicit_locale_round_trips_through_a_new_instance() {
        val explicit = listOf(AppLocale.ZH_CN, AppLocale.EN, AppLocale.ZH_TW)
        explicit.forEach { locale ->
            repository.save(locale)

            // 用新实例读：验证的是真正的持久化，而不是内存里的临时状态。
            val restored = LocaleRepository(context)
            assertEquals(locale, restored.current())
            assertEquals(locale.tag, restored.currentTag())
            assertEquals(locale.tag, prefs.getString(KEY_LOCALE, null))
        }
    }

    @Test
    fun system_can_be_saved_explicitly() {
        repository.save(AppLocale.EN)
        repository.save(AppLocale.SYSTEM)

        assertEquals(AppLocale.SYSTEM, repository.current())
        // SYSTEM 存空串：attachBaseContext 据此跳过 createConfigurationContext。
        assertEquals("", prefs.getString(KEY_LOCALE, null))
    }

    @Test
    fun unknown_stored_value_falls_back_to_system() {
        prefs.edit().putString(KEY_LOCALE, "klingon").commit()

        assertEquals(AppLocale.SYSTEM, repository.current())
        assertEquals("", repository.currentTag())
    }

    @Test
    fun language_prefs_are_isolated_from_db_key_prefs() {
        repository.save(AppLocale.ZH_TW)

        val dbKeyPrefs = context.getSharedPreferences("cycle_secure_prefs", Context.MODE_PRIVATE)
        assertFalse(dbKeyPrefs.contains("wrapped_db_passphrase"))
        assertFalse(dbKeyPrefs.contains(KEY_LOCALE))
    }

    private companion object {
        const val PREFS_NAME = "cycle_locale_prefs"
        const val KEY_LOCALE = "app_locale"
    }
}
