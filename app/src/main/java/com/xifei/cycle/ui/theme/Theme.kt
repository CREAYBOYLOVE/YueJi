package com.xifei.cycle.ui.theme

import android.provider.Settings
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/**
 * 全应用唯一主题入口。
 *
 * - 语义色板通过 [LocalCyclePalette] 下发，页面/组件只读 token，不自己写颜色常量。
 * - 减弱动画偏好通过 [LocalReduceMotion] 下发；为 true 时所有过渡必须退化为无动画。
 * - Material3 ColorScheme 被重校准为「经期红 / 排卵蓝 / 黄体靛蓝」三角色体系，
 *   并显式给出所有 surfaceContainer* 层级，避免深色模式落到框架默认紫色基线。
 */
@Composable
fun XifeiCycleTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) CyclePalette.Dark else CyclePalette.Light
    val colorScheme = if (darkTheme) DarkXifeiColorScheme else LightXifeiColorScheme
    val reduceMotion = rememberReduceMotion()

    CompositionLocalProvider(
        LocalCyclePalette provides palette,
        LocalReduceMotion provides reduceMotion,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content,
        )
    }
}

/** 当前生效的阶段色板。默认给亮色，便于 Preview 与测试单独使用组件。 */
val LocalCyclePalette = staticCompositionLocalOf { CyclePalette.Light }

/**
 * 是否应减弱/关闭动画。
 *
 * 真机来源是系统设置里的「动画程序时长缩放」：值为 0 表示用户已经关闭动画，
 * 此时所有过渡都必须退化为瞬时切换（不可用动画偷懒跳过状态更新）。
 * 默认 false，方便 Preview 与单元测试在不读系统设置的情况下渲染。
 */
val LocalReduceMotion = staticCompositionLocalOf { false }

/**
 * 读取系统动画时长缩放并换算成「减弱动画」布尔值。
 *
 * 说明与限制：只在进入组合时读取一次。用户在应用运行期间修改该设置，
 * 需要重建界面（重建 Activity）才会生效 —— 阶段 1 接受这个代价，
 * 因为监听 Settings.Global 变更需要额外的 ContentObserver，收益极低。
 */
@Composable
fun rememberReduceMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        val scale = Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        )
        scale == 0f
    }
}

// ---------------------------------------------------------------------------
// 亮色配色：背景 #E5EFFF（与 colors.xml 的 window_background 一致，避免启动白闪）
// ---------------------------------------------------------------------------
private val LightXifeiColorScheme = lightColorScheme(
    primary = Color(0xFF0752CE),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD7E7FF),
    onPrimaryContainer = Color(0xFF062963),
    inversePrimary = Color(0xFF93BFFF),

    secondary = Color(0xFF083B9C),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDCE8FF),
    onSecondaryContainer = Color(0xFF082E76),

    tertiary = Color(0xFF4053A4),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE2E7FF),
    onTertiaryContainer = Color(0xFF192860),

    background = Color(0xFFE5EFFF),
    onBackground = Color(0xFF101F3E),
    surface = Color(0xFFE5EFFF),
    onSurface = Color(0xFF101F3E),
    surfaceVariant = Color(0xFFE0E9F8),
    onSurfaceVariant = Color(0xFF455776),
    surfaceTint = Color(0xFF0752CE),

    inverseSurface = Color(0xFF172844),
    inverseOnSurface = Color(0xFFF2F6FF),

    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),

    outline = Color(0xFF627596),
    outlineVariant = Color(0xFFABC9F8),
    scrim = Color(0xFF000000),

    surfaceBright = Color(0xFFE5EFFF),
    surfaceDim = Color(0xFFD1DCEE),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFEFF6FF),
    surfaceContainerHigh = Color(0xFFE6EEFA),
    surfaceContainerHighest = Color(0xFFDDE8F9),
)

// ---------------------------------------------------------------------------
// 暗色配色：背景 #080F20（与 values-night 的 window_background_night 一致）。
// ---------------------------------------------------------------------------
private val DarkXifeiColorScheme = darkColorScheme(
    primary = Color(0xFF80B5FF),
    onPrimary = Color(0xFF002961),
    primaryContainer = Color(0xFF103F87),
    onPrimaryContainer = Color(0xFFD7E9FF),
    inversePrimary = Color(0xFF0752CE),

    secondary = Color(0xFFA1CDFF),
    onSecondary = Color(0xFF002B65),
    secondaryContainer = Color(0xFF153F82),
    onSecondaryContainer = Color(0xFFDAEBFF),

    tertiary = Color(0xFFAAB9FF),
    onTertiary = Color(0xFF142358),
    tertiaryContainer = Color(0xFF253D80),
    onTertiaryContainer = Color(0xFFE3EBFF),

    background = Color(0xFF080F20),
    onBackground = Color(0xFFEDF3FF),
    surface = Color(0xFF080F20),
    onSurface = Color(0xFFEDF3FF),
    surfaceVariant = Color(0xFF233554),
    onSurfaceVariant = Color(0xFFBDCCE5),
    surfaceTint = Color(0xFF80B5FF),

    inverseSurface = Color(0xFFEDF3FF),
    inverseOnSurface = Color(0xFF101F3E),

    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),

    outline = Color(0xFF91A5C5),
    outlineVariant = Color(0xFF304361),
    scrim = Color(0xFF000000),

    surfaceBright = Color(0xFF263859),
    surfaceDim = Color(0xFF080F20),
    surfaceContainerLowest = Color(0xFF060B18),
    surfaceContainerLow = Color(0xFF0C2450),
    surfaceContainer = Color(0xFF102E60),
    surfaceContainerHigh = Color(0xFF1D3050),
    surfaceContainerHighest = Color(0xFF253A5B),
)
