package com.example.ui.components

import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.supabase.BlinkSpinService
import com.example.data.supabase.SpinState
import com.example.ui.screens.BlinkSpinPage
import kotlinx.coroutines.delay

/**
 * Small bridge so the Spin page and the 3x offer can open the existing Coins page and show the balance without
 * changing MainActivity or PremiumFeedScreen. FeedReferenceStatsRow registers the callbacks.
 * TODO: replace with explicit parameters when PremiumFeedScreen is next edited.
 */
object BlinkSpinBridge {
    @Volatile var onGetCoins: (() -> Unit)? = null
    @Volatile var coinBalance: Long = 0L
    /** True while the full-screen 3x offer is open, so the spin banner waits its turn. */
    @Volatile var welcomeOfferActive: Boolean = false
}

private val SpinPurple = Color(0xFF7C5CE8)
private val SpinDark = Color(0xFF1F1F23)
private val SpinGold = Color(0xFFFFC233)

/**
 * Home feed spin entry, shown above the Create button.
 * - A small spinning-wheel circle (red dot when the free spin is ready).
 * - Once per Lagos day (when the feed first opens) it expands into a banner that rotates the top
 *   prizes of the 1,000-coin wheel for about 3 seconds, then shrinks back to the circle.
 *   If the new-user 3x offer is on screen, the banner waits until it is closed (offers take turns).
 * - Tapping it opens the full-screen Spin page.
 */
@Composable
fun BlinkSpinEntry(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val service = remember { BlinkSpinService() }
    var state by remember { mutableStateOf<SpinState?>(null) }
    var showPage by rememberSaveable { mutableStateOf(false) }
    var banner by remember { mutableStateOf(false) }
    var bannerIndex by remember { mutableIntStateOf(0) }

    // New-user 3x offer (shows only inside the first 24 hours after signup).
    BlinkWelcomeOfferHost()

    LaunchedEffect(Unit) {
        val loaded = service.state().getOrNull() ?: return@LaunchedEffect
        state = loaded
        val prefs = context.getSharedPreferences("blink_spin_prefs", Context.MODE_PRIVATE)
        if (loaded.lagosDate.isNotBlank() && prefs.getString("banner_day", null) != loaded.lagosDate) {
            prefs.edit().putString("banner_day", loaded.lagosDate).apply()
            delay(2500)
            while (BlinkSpinBridge.welcomeOfferActive) delay(500)
            banner = true
            repeat(3) { delay(1000); bannerIndex++ }
            banner = false
        }
    }

    val top = remember(state) {
        state?.wheels?.firstOrNull { it.tier == "spin_1000" }?.prizes
            ?.sortedByDescending { it.value }?.take(3).orEmpty()
    }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.End
    ) {
        AnimatedVisibility(
            visible = banner && top.isNotEmpty(),
            enter = fadeIn(tween(180)) + expandHorizontally(tween(260), expandFrom = Alignment.End),
            exit = fadeOut(tween(160)) + shrinkHorizontally(tween(240), shrinkTowards = Alignment.End)
        ) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(end = 8.dp).widthIn(max = 300.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f, fill = false)) {
                        Text(
                            "Spin and win", color = MaterialTheme.colorScheme.surface,
                            fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1
                        )
                        AnimatedContent(targetState = bannerIndex % top.size.coerceAtLeast(1), label = "spinBannerPrize") { i ->
                            Text(
                                text = top.getOrNull(i)?.label.orEmpty(),
                                color = MaterialTheme.colorScheme.surface,
                                fontSize = 17.sp, fontWeight = FontWeight.Black,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (state?.freeAvailable == true) {
                        Text("FREE SPIN", color = SpinGold, fontSize = 12.sp, fontWeight = FontWeight.Black, maxLines = 1)
                    }
                }
            }
        }
        SpinCircle(freeAvailable = state?.freeAvailable == true, onClick = { showPage = true })
    }

    if (showPage) {
        Dialog(
            onDismissRequest = { showPage = false },
            properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)
        ) {
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                BlinkSpinPage(
                    initialState = state,
                    onClose = { showPage = false },
                    onStateChanged = { state = it }
                )
            }
        }
    }
}

@Composable
private fun SpinCircle(freeAvailable: Boolean, onClick: () -> Unit) {
    val transition = rememberInfiniteTransition(label = "spinCircleTurn")
    val angle by transition.animateFloat(
        initialValue = 0f, targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(14000, easing = LinearEasing), RepeatMode.Restart),
        label = "spinCircleAngle"
    )
    Box(
        modifier = Modifier
            .size(54.dp)
            .shadow(8.dp, CircleShape, clip = false)
            .background(MaterialTheme.colorScheme.onSurface, CircleShape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f), CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = if (freeAvailable) "Open Spin, free spin ready" else "Open Spin" }
            .testTag("spin_entry"),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(34.dp)) {
            val s = Size(size.minDimension, size.minDimension)
            for (i in 0 until 8) {
                drawArc(
                    color = if (i % 2 == 0) SpinPurple else SpinGold,
                    startAngle = i * 45f + angle, sweepAngle = 45f, useCenter = true, size = s
                )
            }
            drawCircle(color = SpinDark, radius = size.minDimension * 0.16f)
        }
        if (freeAvailable) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 2.dp).size(11.dp)
                    .background(Color(0xFFF12D45), CircleShape)
                    .border(1.5.dp, MaterialTheme.colorScheme.surface, CircleShape)
            )
        }
    }
}
