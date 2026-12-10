package com.gpic.android.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.gpic.android.ui.theme.GpicBrandColors

@Composable
fun StatusCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    status: StatusCardState,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val emeraldAccent = GpicBrandColors.emeraldAccent()
    val containerColor = when (status) {
        StatusCardState.OK -> GpicBrandColors.emeraldContainer()
        StatusCardState.WARN -> MaterialTheme.colorScheme.tertiaryContainer
        StatusCardState.ERROR -> MaterialTheme.colorScheme.errorContainer
        StatusCardState.NEUTRAL -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = when (status) {
        StatusCardState.OK -> GpicBrandColors.onEmeraldContainer()
        StatusCardState.WARN -> MaterialTheme.colorScheme.onTertiaryContainer
        StatusCardState.ERROR -> MaterialTheme.colorScheme.onErrorContainer
        StatusCardState.NEUTRAL -> MaterialTheme.colorScheme.onSurface
    }
    val subtitleColor = when (status) {
        StatusCardState.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> contentColor.copy(alpha = 0.85f)
    }
    val borderColor = when (status) {
        StatusCardState.OK -> emeraldAccent.copy(alpha = 0.35f)
        StatusCardState.WARN -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)
        StatusCardState.ERROR -> MaterialTheme.colorScheme.error.copy(alpha = 0.35f)
        StatusCardState.NEUTRAL -> GpicBrandColors.hairlineBorder()
    }
    val iconContainer = when (status) {
        StatusCardState.OK -> emeraldAccent.copy(alpha = 0.16f)
        StatusCardState.WARN -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f)
        StatusCardState.ERROR -> MaterialTheme.colorScheme.error.copy(alpha = 0.16f)
        StatusCardState.NEUTRAL -> MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val iconTint = when (status) {
        StatusCardState.OK -> emeraldAccent
        StatusCardState.WARN -> MaterialTheme.colorScheme.tertiary
        StatusCardState.ERROR -> MaterialTheme.colorScheme.error
        StatusCardState.NEUTRAL -> MaterialTheme.colorScheme.primary
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor, contentColor = contentColor),
        border = BorderStroke(1.dp, borderColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = iconContainer,
                contentColor = iconTint,
                modifier = Modifier.size(40.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = subtitleColor,
                )
            }
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.width(8.dp))
                FilledTonalButton(
                    onClick = onAction,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Text(actionLabel)
                }
            }
        }
    }
}

enum class StatusCardState { OK, WARN, ERROR, NEUTRAL }
