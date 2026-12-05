package com.example.ui.screens

import android.net.Uri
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
import com.example.performance.rememberBlinkReduceMotion
import kotlinx.coroutines.delay
import java.text.NumberFormat
import java.util.Locale

/** Contact channels a seller can enable per listing. Names match the DB check constraint. */
object MarketContactChannel {
    const val BLINK_CHAT = "blink_chat"
    const val WHATSAPP = "whatsapp"
    const val PHONE = "phone"
    val DEFAULT = listOf(BLINK_CHAT, WHATSAPP)
}

/**
 * Pure, platform-independent contact rules. Kept free of Android types so it can move
 * to shared code for Windows parity (see AGENTS.md shared-first rule).
 */
object MarketContactPolicy {
    fun normalizeNigerianWhatsapp(raw: String): String {
        val digits = raw.filter(Char::isDigit)
        return when {
            digits.length == 13 && digits.startsWith("234") -> digits
            digits.length == 11 && digits.startsWith("0") -> "234" + digits.drop(1)
            digits.length == 10 -> "234" + digits
            else -> ""
        }
    }

    /** "Hi, I saw your {title} (₦{price}) on Blink. Is it still available? {link}" */
    fun whatsappMessage(title: String, price: Long, link: String): String {
        val formatted = NumberFormat.getNumberInstance(Locale.US).format(price)
        return "Hi, I saw your ${title.trim()} (₦$formatted) on Blink. Is it still available? ${link.trim()}".trim()
    }

    fun whatsappUri(rawNumber: String, title: String, price: Long, link: String): Uri? {
        val number = normalizeNigerianWhatsapp(rawNumber)
        if (number.isBlank()) return null
        return Uri.parse("https://wa.me/$number").buildUpon()
            .appendQueryParameter("text", whatsappMessage(title, price, link))
            .build()
    }

    /** Channels to show: what the seller enabled, limited to what is actually reachable. */
    fun visibleChannels(enabled: List<String>, hasUsername: Boolean, hasWhatsapp: Boolean): List<String> =
        (enabled.ifEmpty { MarketContactChannel.DEFAULT }).filter {
            when (it) {
                MarketContactChannel.BLINK_CHAT -> hasUsername
                MarketContactChannel.WHATSAPP -> hasWhatsapp
                else -> false // phone is reserved until a verified-phone display rule exists
            }
        }
}

/**
 * Animated Blink chat / WhatsApp buttons. Taps call [onContact] first so the caller can
 * record intent (record_market_contact RPC) before launching the target.
 */
@Composable
fun MarketContactButtons(
    channels: List<String>,
    onChat: () -> Unit,
    onWhatsapp: () -> Unit,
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
                label = "Chat on Blink",
                sentLabel = "Opening chat",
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
                label = "Chat on WhatsApp",
                sentLabel = "Opening WhatsApp",
                icon = { Icon(Icons.Default.Call, null, modifier = Modifier.size(17.dp)) },
                reduceMotion = reduceMotion,
                modifier = Modifier.weight(1f),
            ) {
                onContact(MarketContactChannel.WHATSAPP)
                onWhatsapp()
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
    val pressed by interaction.collectIsPressedAsStateCompat()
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

@Composable
private fun MutableInteractionSource.collectIsPressedAsStateCompat() =
    androidx.compose.foundation.interaction.run { this@collectIsPressedAsStateCompat.collectIsPressedAsState() }
