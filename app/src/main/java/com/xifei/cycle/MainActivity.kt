package com.xifei.cycle

import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.xifei.cycle.data.AppContainer
import com.xifei.cycle.data.AppLocale
import com.xifei.cycle.data.LocaleRepository
import com.xifei.cycle.ui.AppRoot
import com.xifei.cycle.ui.theme.XifeiCycleTheme

/**
 * 唯一 Activity。
 *
 * - [enableEdgeToEdge] 在 super.onCreate 之前调用：状态栏/导航栏透明，
 *   由 Material3 的 Scaffold + WindowInsets 自行处理安全区。
 * - 主题在这里注入，深色模式跟随系统（isSystemInDarkTheme 默认值）。
 * - 语言偏好在 [attachBaseContext] 里应用：这是 Activity 拿 Resources 之前唯一的
 *   统一入口，`recreate()`、旋转、进程重建都会再次经过它，因此偏好天然持久生效。
 * - 只做 setContent，业务全在 ui/ 与 viewModel 中。
 */
class MainActivity : ComponentActivity() {

    override fun attachBaseContext(base: Context) {
        // 用 applicationContext 读偏好：此时 Activity 尚未 attach，但 Application 已经就绪。
        val locale = LocaleRepository(base).current()
        val localized = if (locale == AppLocale.SYSTEM) {
            base
        } else {
            val config = Configuration(base.resources.configuration)
            config.setLocale(java.util.Locale.forLanguageTag(locale.tag))
            base.createConfigurationContext(config)
        }
        super.attachBaseContext(localized)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val container: AppContainer = (application as CycleApp).container

        setContent {
            XifeiCycleTheme {
                AppRoot(container = container)
            }
        }
    }
}
