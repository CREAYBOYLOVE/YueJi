package com.xifei.cycle.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.xifei.cycle.domain.model.ConfidenceLevel
import com.xifei.cycle.ui.labels.labelRes
import com.xifei.cycle.ui.theme.Dimens

/**
 * 置信度胶囊。
 *
 * 四级各自有不同图标 + 不同文案，颜色只是第三重强化：
 * 高=实心对勾圆，中=对勾，低=警告三角，数据不足=信息图标。
 * 这四个图标在灰度下形状差异明显，满足「不只靠颜色表达」。
 */
@Composable
fun ConfidencePill(
    level: ConfidenceLevel,
    modifier: Modifier = Modifier,
) {
    val icon = when (level) {
        ConfidenceLevel.HIGH -> Icons.Filled.CheckCircle
        ConfidenceLevel.MEDIUM -> Icons.Filled.Check
        ConfidenceLevel.LOW -> Icons.Filled.Warning
        ConfidenceLevel.INSUFFICIENT_DATA -> Icons.Filled.Info
    }
    val contentColor = when (level) {
        ConfidenceLevel.HIGH -> MaterialTheme.colorScheme.onPrimaryContainer
        ConfidenceLevel.MEDIUM -> MaterialTheme.colorScheme.onSurfaceVariant
        ConfidenceLevel.LOW -> MaterialTheme.colorScheme.onErrorContainer
        ConfidenceLevel.INSUFFICIENT_DATA -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val containerColor = when (level) {
        ConfidenceLevel.HIGH -> MaterialTheme.colorScheme.primaryContainer
        ConfidenceLevel.MEDIUM -> MaterialTheme.colorScheme.surfaceContainerHigh
        ConfidenceLevel.LOW -> MaterialTheme.colorScheme.errorContainer
        ConfidenceLevel.INSUFFICIENT_DATA -> MaterialTheme.colorScheme.surfaceVariant
    }

    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Dimens.SpaceMd, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(Dimens.IconSm),
                tint = contentColor,
            )
            Text(
                text = stringResource(level.labelRes()),
                style = MaterialTheme.typography.labelLarge,
                color = contentColor,
            )
        }
    }
}
