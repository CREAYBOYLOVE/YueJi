package com.xifei.cycle.ui.theme

import androidx.compose.ui.unit.dp

/**
 * 全应用共享的尺寸刻度。禁止在 composable 里散落魔法数字。
 *
 * [MinTouchTarget] 为无障碍硬约束：所有可点击组件的实际触控区不小于 48dp，
 * 实现方式为 `Modifier.sizeIn(minWidth/minHeight)`、`heightIn(min=...)` 或
 * Material3 的 `Modifier.minimumInteractiveComponentSize()`。
 */
object Dimens {
    /** Android 无障碍最小可点击尺寸。 */
    val MinTouchTarget = 48.dp

    val SpaceXs = 4.dp
    val SpaceSm = 8.dp
    val SpaceMd = 12.dp
    val SpaceLg = 16.dp
    val SpaceXl = 24.dp
    val SpaceXxl = 32.dp

    val RadiusSm = 8.dp
    val RadiusMd = 12.dp
    val RadiusLg = 20.dp
    val RadiusXl = 28.dp

    val CardBorder = 1.dp

    /** 月历单元格内的日期圆形直径。 */
    val DayCircle = 32.dp

    /** 月历「今天」的圆角方块边长。 */
    val DaySquare = 34.dp

    /** 月历标记圆点直径。 */
    val DayDot = 4.dp

    /** 图标默认尺寸（小）。 */
    val IconSm = 16.dp
    val IconMd = 20.dp
    val IconLg = 24.dp

    /**
     * 趋势页分布条的轨道高度。
     *
     * 取 12dp 的理由：条本身是图形元素（对比度门槛 3:1），但它是「辅助通道」，
     * 主要信息由每行左侧的文字标签与右侧的天数承担；太粗会让分布看起来比正文更重要。
     */
    val BarTrack = 12.dp
}
