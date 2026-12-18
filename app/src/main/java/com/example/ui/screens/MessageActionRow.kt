package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.MessagePalette

@Composable
internal fun MessageActionRow(
    icon: ImageVector,
    label: String,
    palette: MessagePalette,
    danger: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (pressed && enabled) .97f else 1f,
        animationSpec = androidx.compose.animation.core.spring(stiffness = 700f),
        label = "message_action_press"
    )
    val foreground = when {
        !enabled -> palette.textMuted.copy(alpha = .55f)
        danger -> palette.danger
        else -> palette.textPrimary
    }
    Row(
        modifier = Modifier.fillMaxWidth()
            .scale(scale)
            .clickable(
                interactionSource = interactionSource, indication = null,
                enabled = enabled, onClick = onClick
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = label, tint = foreground, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, color = foreground, fontSize = 13.sp,
            fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
    }
}
