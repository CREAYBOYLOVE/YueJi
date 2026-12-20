package com.xifei.cycle.ui.theme

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Brightness2
import androidx.compose.material.icons.filled.Spa
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.xifei.cycle.domain.model.CyclePhase
import com.xifei.cycle.ui.labels.labelRes

/**
 * 一个周期阶段的四色语义 token。
 *
 * - [container] / [onContainer]：柔和底色与其上的文字色，用于徽标、信息块。
 * - [accent] / [onAccent]：强强调色（圆点、描边、实心填充）与其上的文字色。
 *
 * 对比度基线（WCAG 2.1）：
 * - onContainer 对 container ≥ 4.5:1（正文文字）
 * - onAccent 对 accent ≥ 4.5:1（实心块上的文字）
 * - accent 对 surface ≥ 3:1（图形元素）
 * 具体数值见 [CyclePalette] 的注释，均在 ui/theme 的取值阶段用脚本逐对校验过。
 */
@Immutable
data class PhaseColors(
    val container: Color,
    val onContainer: Color,
    val accent: Color,
    val onAccent: Color,
)

/**
 * 把「颜色 + 图标 + 中文标签」绑定在一起。
 *
 * 这是本应用无障碍策略的核心结构：任何阶段信息都必须同时具备
 * 形状/图标与文字，颜色只作为辅助强化，不承担唯一的信息通道。
 */
@Immutable
data class PhaseVisual(
    val phase: CyclePhase,
    val color: Color,
    val onColor: Color,
    val icon: ImageVector,
    val labelRes: Int,
)

/**
 * 亮/暗两套阶段色板。
 *
 */
@Immutable
class CyclePalette(
    val menstrual: PhaseColors,
    val follicular: PhaseColors,
    val ovulation: PhaseColors,
    val luteal: PhaseColors,
    val isDark: Boolean,
) {
    fun colorsOf(phase: CyclePhase): PhaseColors = when (phase) {
        CyclePhase.MENSTRUAL -> menstrual
        CyclePhase.FOLLICULAR -> follicular
        CyclePhase.OVULATION -> ovulation
        CyclePhase.LUTEAL -> luteal
    }

    fun iconOf(phase: CyclePhase): ImageVector = when (phase) {
        CyclePhase.MENSTRUAL -> Icons.Filled.WaterDrop
        CyclePhase.FOLLICULAR -> Icons.Filled.WbSunny
        CyclePhase.OVULATION -> Icons.Filled.Spa
        CyclePhase.LUTEAL -> Icons.Filled.Brightness2
    }

    /** 颜色 + 图标 + 标签三位一体，避免出现「只有颜色」的信息表达。 */
    fun visualOf(phase: CyclePhase): PhaseVisual {
        val colors = colorsOf(phase)
        return PhaseVisual(
            phase = phase,
            color = colors.accent,
            onColor = colors.onAccent,
            icon = iconOf(phase),
            labelRes = phase.labelRes(),
        )
    }

    companion object {
        val Light: CyclePalette = CyclePalette(
            menstrual = PhaseColors(
                container = Color(0xFFFFE3E6),
                onContainer = Color(0xFF870E26),
                accent = Color(0xFFCE1635),
                onAccent = Color(0xFFFFFFFF),
            ),
            follicular = PhaseColors(
                container = Color(0xFFFDECC8),
                onContainer = Color(0xFF5E3A00),
                accent = Color(0xFFA05F00),
                onAccent = Color(0xFFFFFFFF),
            ),
            ovulation = PhaseColors(
                container = Color(0xFFDCE8FF),
                onContainer = Color(0xFF082E76),
                accent = Color(0xFF154FC5),
                onAccent = Color(0xFFFFFFFF),
            ),
            luteal = PhaseColors(
                container = Color(0xFFE2E7FF),
                onContainer = Color(0xFF192860),
                accent = Color(0xFF4053A4),
                onAccent = Color(0xFFFFFFFF),
            ),
            isDark = false,
        )

        val Dark: CyclePalette = CyclePalette(
            menstrual = PhaseColors(
                container = Color(0xFF66132A),
                onContainer = Color(0xFFFFE0E5),
                accent = Color(0xFFFF8292),
                onAccent = Color(0xFF500014),
            ),
            follicular = PhaseColors(
                container = Color(0xFF4A3211),
                onContainer = Color(0xFFFFE7C2),
                accent = Color(0xFFFFC46B),
                onAccent = Color(0xFF3A2600),
            ),
            ovulation = PhaseColors(
                container = Color(0xFF153F82),
                onContainer = Color(0xFFDAEBFF),
                accent = Color(0xFF92BDFF),
                onAccent = Color(0xFF002B65),
            ),
            luteal = PhaseColors(
                container = Color(0xFF253D80),
                onContainer = Color(0xFFE3EBFF),
                accent = Color(0xFFAAB9FF),
                onAccent = Color(0xFF142358),
            ),
            isDark = true,
        )
    }
}
