package com.xifei.cycle.ui.components

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.xifei.cycle.ui.theme.Dimens

/**
 * 主行动按钮。
 *
 * 三条硬约束：
 * 1. 高度 ≥ 48dp（[Dimens.MinTouchTarget]），单手可达。
 * 2. [loading] 为 true 时按钮 disabled 并显示进度环，从机制上防止重复提交，
 *    而不是靠业务代码里的防抖标志。
 * 3. disabled 时把 loading 状态写进语义树，读屏用户能听到「正在保存」。
 */
@Composable
fun PrimaryActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    loadingText: String? = null,
) {
    val interactionEnabled = enabled && !loading
    val label = if (loading && loadingText != null) loadingText else text

    Button(
        onClick = onClick,
        enabled = interactionEnabled,
        modifier = modifier
            .heightIn(min = Dimens.MinTouchTarget)
            .semantics { if (loading && loadingText != null) contentDescription = loadingText },
        shape = RoundedCornerShape(Dimens.RadiusMd),
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = LocalContentColor.current,
            )
            Spacer(Modifier.width(Dimens.SpaceSm))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
        )
    }
}
