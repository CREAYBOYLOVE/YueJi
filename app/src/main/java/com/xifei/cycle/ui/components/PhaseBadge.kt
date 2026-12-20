package com.xifei.cycle.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.xifei.cycle.domain.model.CyclePhase
import com.xifei.cycle.ui.theme.Dimens
import com.xifei.cycle.ui.theme.LocalCyclePalette

/**
 * 周期阶段徽标：阶段色底 + 阶段图标 + 中文阶段名。
 *
 * 信息通道是三重冗余的（颜色 / 图标 / 文字），因此色盲用户在灰度下也能读出阶段。
 * 颜色全部来自 [LocalCyclePalette]，不在组件里写死。
 */
@Composable
fun PhaseBadge(
    phase: CyclePhase,
    modifier: Modifier = Modifier,
) {
    val palette = LocalCyclePalette.current
    val colors = palette.colorsOf(phase)
    val visual = palette.visualOf(phase)
    val label = stringResource(visual.labelRes)

    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = colors.container,
        contentColor = colors.onContainer,
    ) {
        Row(
            modifier = Modifier.padding(start = Dimens.SpaceSm, end = Dimens.SpaceMd, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
        ) {
            Icon(
                imageVector = visual.icon,
                contentDescription = null,
                modifier = Modifier.size(Dimens.IconSm),
                tint = colors.onContainer,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = colors.onContainer,
            )
        }
    }
}
