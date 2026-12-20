package com.xifei.cycle.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import com.xifei.cycle.ui.theme.Dimens

/**
 * 全应用统一的内容卡片。
 *
 * 用极弱的纵向渐变（surfaceContainerLow → surfaceContainer）代替重阴影，
 * 在深色模式下也不会出现「灰雾」，同时保持与背景可区分。
 * 圆角与内边距来自 [Dimens]，保证各页面视觉一致。
 */
@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(Dimens.RadiusLg)
    val top = MaterialTheme.colorScheme.surfaceContainerLow
    val bottom = MaterialTheme.colorScheme.surfaceContainer

    Column(
        modifier = modifier
            .fillMaxWidth()
            .border(Dimens.CardBorder, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), shape)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(top, bottom)))
            .padding(Dimens.SpaceLg),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
    ) {
        if (title != null) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
        content()
    }
}
