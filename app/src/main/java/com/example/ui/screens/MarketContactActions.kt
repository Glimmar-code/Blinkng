package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.blinkng.shared.MarketContactChannel
import com.blinkng.shared.MarketContactPolicy
import com.example.performance.rememberBlinkReduceMotion
import kotlinx.coroutines.delay

/**
 * Android presentation for Blink/WhatsApp Market contact buttons. The actual contact
 * rules (number normalization, message text, which channels to show) live in the
 * shared module as [MarketContactPolicy] / [MarketContactChannel] so Windows can reuse
 * them without duplicating this logic.
 */

/**
 * Animated Blink chat / WhatsApp buttons. Taps call [onContact] first so the caller can
 * record intent (record_market_contact RPC) before launching the target.
 */
@Composable
fun MarketContactButtons(
    channels: List<String>,
    onChat: () -> Unit,
    onWhatsapp: () -> Unit,
    onPhone: () -> Unit,
    onContact: (channel: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = rememberBlinkReduceMotion()
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (MarketContactChannel.BLINK_CHAT in channels) {
            ContactButton(
                label = "Chat",
                sentLabel = "Opening…",
                icon = { Icon(Icons.Default.Chat, null, modifier = Modifier.size(17.dp)) },
                reduceMotion = reduceMotion,
                modifier = Modifier.weight(1f),
            ) {
                onContact(MarketContactChannel.BLINK_CHAT)
                onChat()
            }
        }
        if (MarketContactChannel.WHATSAPP in channels) {
            ContactButton(
                label = "WhatsApp",
                sentLabel = "Opening…",
                icon = { Icon(Icons.Default.Call, null, modifier = Modifier.size(17.dp)) },
                reduceMotion = reduceMotion,
                modifier = Modifier.weight(1f),
            ) {
                onContact(MarketContactChannel.WHATSAPP)
                onWhatsapp()
            }
        }
        if (MarketContactChannel.PHONE in channels) {
            ContactButton(
                label = "Call",
                sentLabel = "Opening…",
                icon = { Icon(Icons.Default.Phone, null, modifier = Modifier.size(17.dp)) },
                reduceMotion = reduceMotion,
                modifier = Modifier.weight(1f),
            ) {
                onContact(MarketContactChannel.PHONE)
                onPhone()
            }
        }
    }
}

@Composable
private fun ContactButton(
    label: String,
    sentLabel: String,
    icon: @Composable () -> Unit,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reduceMotion) 0.96f else 1f,
        animationSpec = if (reduceMotion) snap() else spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium),
        label = "marketContactPress",
    )
    var confirming by remember { mutableStateOf(false) }
    LaunchedEffect(confirming) {
        if (confirming) {
            delay(900)
            confirming = false
        }
    }
    OutlinedButton(
        onClick = {
            confirming = true
            onClick()
        },
        interactionSource = interaction,
        shape = RoundedCornerShape(MarketTokens.PillRadius),
        contentPadding = PaddingValues(horizontal = 12.dp),
        modifier = modifier.graphicsLayer { scaleX = scale; scaleY = scale },
    ) {
        AnimatedContent(
            targetState = confirming,
            transitionSpec = {
                if (reduceMotion) fadeIn(snap()) togetherWith fadeOut(snap())
                else (fadeIn() + scaleIn(initialScale = 0.85f)) togetherWith (fadeOut() + scaleOut(targetScale = 0.85f))
            },
            label = "marketContactLabel",
        ) { done ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (done) Icon(Icons.Default.Check, null, modifier = Modifier.size(17.dp)) else icon()
                Spacer(Modifier.width(5.dp))
                Text(if (done) sentLabel else label, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
    }
}
