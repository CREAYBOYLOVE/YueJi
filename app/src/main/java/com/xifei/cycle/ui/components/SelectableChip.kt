package com.xifei.cycle.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xifei.cycle.ui.theme.Dimens

/**
 * 单选 chip：用于每日记录的流量 / 疼痛 / 情绪三组选项。
 *
 * 为什么不用 Material3 的 `FilterChip`：FilterChip 的固有高度是 32dp，
 * 无论怎么加 `heightIn` 都不会真正把可点击区域抬到 48dp，而 48dp 是本项目的
 * 无障碍硬约束（[Dimens.MinTouchTarget]）。这里用 `Row + selectable` 自己铺，
 * 高度天然由 `heightIn(min = 48.dp)` 保证。
 *
 * 选中态**不只靠颜色**，共有三条冗余线索：
 * 1. 左侧出现勾选图标（形状通道，灰度下依然可辨）；
 * 2. 描边从 1dp outline 变为 2dp primary（形状 + 线宽通道）；
 * 3. 文字加粗（字重通道）。
 *
 * 语义角色为 [Role.RadioButton]：同一组内是互斥单选，读屏会播报「已选中 / 未选中」。
 * 调用方需要把同一组 chip 放进 [androidx.compose.foundation.selection.selectableGroup] 容器里。
 */
@Composable
fun SelectableChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(Dimens.MinTouchTarget / 2)
    val background = if (selected) colorScheme.primaryContainer else colorScheme.surfaceContainerHigh
    val contentColor = if (selected) colorScheme.onPrimaryContainer else colorScheme.onSurface
    val border = if (selected) {
        BorderStroke(2.dp, colorScheme.primary)
    } else {
        BorderStroke(Dimens.CardBorder, colorScheme.outline)
    }

    Row(
        modifier = modifier
            .heightIn(min = Dimens.MinTouchTarget)
            .clip(shape)
            .background(background)
            .border(border, shape)
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(horizontal = Dimens.SpaceLg, vertical = Dimens.SpaceSm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
    ) {
        if (selected) {
            Icon(
                imageVector = Icons.Filled.Check,
                // 选中状态已经由 selectable 的语义播报，图标仅作视觉强化。
                contentDescription = null,
                modifier = Modifier.size(Dimens.IconSm),
                tint = contentColor,
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = contentColor,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        )
    }
}
