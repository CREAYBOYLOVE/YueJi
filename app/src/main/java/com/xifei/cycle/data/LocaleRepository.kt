package com.xifei.cycle.data

import android.content.Context

/**
 * 应用内界面语言。
 *
 * [tag] 直接传给 [java.util.Locale.forLanguageTag]，与 `res/values-*` 目录一一对应：
 * - [SYSTEM]：不覆盖系统配置，资源由系统 locale 决定；
 * - [ZH_CN]：对应 `values/`（简中，默认资源）；
 * - [EN]：对应 `values-en/`；
 * - [ZH_TW]：对应 `values-zh-rTW/`。
 *
 * 刻意不引入 Android 13+ 的 per-app locale（LocaleManager.setApplicationLocales）：
 * 那样会同时存在「系统 per-app 语言」与「本偏好」两个事实源，切换后难以解释
 * 为什么系统设置里显示的语言与实际界面不一致。全版本统一走
 * `Activity.attachBaseContext` + `createConfigurationContext` 这一条路径。
 */
enum class AppLocale(val tag: String) {
    SYSTEM(""),
    ZH_CN("zh-CN"),
    EN("en"),
    ZH_TW("zh-TW"),
}

/**
 * 界面语言偏好的唯一事实源。
 *
 * 用**独立**的 SharedPreferences 文件（`cycle_locale_prefs`），与数据库口令的
 * `cycle_secure_prefs` 完全隔离：语言代码不是秘密，不需要 Keystore 包裹；
 * 反过来也不能让语言读写碰到加密口令文件。
 *
 * 读写都是同步的：偏好只有几个字节，`attachBaseContext` 与设置页都需要在
 * 当前调用栈里立刻拿到结果，不值得为此引入协程或 StateFlow。
 * 不合法的旧值（例如手写过的脏数据）一律回退到 [AppLocale.SYSTEM]，
 * 避免把一个系统不认识的语言标签传给 `Configuration.setLocale`。
 */
class LocaleRepository(context: Context) {

    private val appContext = context.applicationContext

    private val prefs by lazy {
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    /** 当前偏好；从未保存过或值不可识别时返回 [AppLocale.SYSTEM]。 */
    fun current(): AppLocale {
        val stored = prefs.getString(KEY_LOCALE, null)?.trim().orEmpty()
        return AppLocale.entries.firstOrNull { it.tag.equals(stored, ignoreCase = true) }
            ?: AppLocale.SYSTEM
    }

    /** BCP-47 语言标签；[AppLocale.SYSTEM] 返回空串，调用方据此跳过 locale 覆盖。 */
    fun currentTag(): String = current().tag

    /**
     * 保存偏好。
     *
     * 用 `commit()` 而不是 `apply()`：设置页保存后会立刻 `activity.recreate()`，
     * 磁盘写入必须在新 Activity 读取之前完成，不能依赖异步落盘的时序。
     */
    fun save(locale: AppLocale) {
        prefs.edit().putString(KEY_LOCALE, locale.tag).commit()
    }

    private companion object {
        const val PREFS_NAME = "cycle_locale_prefs"
        const val KEY_LOCALE = "app_locale"
    }
}
