package com.example.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MonetizationOn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.supabase.BlinkSpinService
import com.example.data.supabase.SpinResult
import com.example.data.supabase.SpinState
import com.example.ui.components.BlinkSpinBridge
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale
import kotlin.random.Random

private val WheelPurple = Color(0xFF7C5CE8)
private val WheelGold = Color(0xFFFFC233)
private val WheelDark = Color(0xFF26262B)

private data class TierInfo(val id: String, val title: String, val subtitle: String)

private val Tiers = listOf(
    TierInfo("free", "Free", "once a day"),
    TierInfo("spin_100", "100", "coins"),
    TierInfo("spin_500", "500", "coins"),
    TierInfo("spin_1000", "1,000", "coins")
)

/**
 * Full-screen Spin page: Free / 100 / 500 / 1,000 wheels, lucky hour, tickets, odds list and result.
 * All results come from the server (spin_blink_wheel). The wheel drawing is decorative: it spins while
 * the server decides, then slows down. Rewards are in-app only.
 */
@Composable
fun BlinkSpinPage(
    initialState: SpinState?,
    onClose: () -> Unit,
    onStateChanged: (SpinState) -> Unit
) {
    val service = remember { BlinkSpinService() }
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf(initialState) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var tier by remember { mutableStateOf("free") }
    var spinning by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<SpinResult?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var balance by remember { mutableLongStateOf(BlinkSpinBridge.coinBalance) }
    var showOdds by remember { mutableStateOf(false) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val rotation = remember { Animatable(0f) }
    val number = remember { NumberFormat.getIntegerInstance() }

    suspend fun reload() {
        val r = service.state()
        val s = r.getOrNull()
        if (s != null) { state = s; onStateChanged(s); loadError = null } else loadError = r.exceptionOrNull()?.message
    }

    LaunchedEffect(Unit) { if (state == null) reload() }
    LaunchedEffect(Unit) { while (true) { delay(1000); nowMs = System.currentTimeMillis() } }

    val s = state
    val wheel = s?.wheels?.firstOrNull { it.tier == tier }
    val cost = wheel?.cost ?: when (tier) { "spin_100" -> 100; "spin_500" -> 500; "spin_1000" -> 1000; else -> 0 }
    val isFree = tier == "free"
    val ticketCount = s?.tickets?.get(tier) ?: 0
    val nextFreeMs = s?.nextFreeAt?.let { runCatching { java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() } ?: 0L
    val countdown = formatCountdown(nextFreeMs - nowMs)
    val luckyOnPaid = s?.luckyActive == true && !isFree
    val canAfford = balance >= cost

    fun startSpin(useTicket: Boolean) {
        if (spinning) return
        spinning = true
        message = null
        scope.launch {
            val visual = launch { rotation.animateTo(rotation.value + 7200f, tween(20000, easing = LinearEasing)) }
            val outcome = service.spin(tier, useTicket)
            visual.cancel()
            rotation.animateTo(rotation.value + 540f + Random.nextFloat() * 360f, tween(1600, easing = FastOutSlowInEasing))
            val r = outcome.getOrNull()
            if (r != null) {
                result = r
                balance = r.balance
                BlinkSpinBridge.coinBalance = r.balance
                reload()
            } else {
                message = outcome.exceptionOrNull()?.message ?: "Spin failed. Please try again."
            }
            spinning = false
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Box(
                Modifier.size(44.dp).clickable(onClick = onClose),
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Default.Close, contentDescription = "Close Spin") }
            Text("Spin", fontSize = 24.sp, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f).padding(start = 4.dp))
            Row(
                Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.MonetizationOn, contentDescription = null, tint = WheelGold, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text(number.format(balance), fontWeight = FontWeight.Bold)
            }
        }

        if (s?.luckyActive == true) {
            Spacer(Modifier.height(10.dp))
            Surface(shape = RoundedCornerShape(14.dp), color = WheelGold.copy(alpha = 0.18f), modifier = Modifier.fillMaxWidth()) {
                Text(
                    "Lucky hour is on until 1:00 AM. Paid wheels show only their best prizes.",
                    modifier = Modifier.padding(12.dp), fontSize = 13.sp, fontWeight = FontWeight.Medium
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Tiers.forEach { t ->
                val selected = t.id == tier
                val tickets = s?.tickets?.get(t.id) ?: 0
                Column(
                    modifier = Modifier.weight(1f)
                        .border(
                            if (selected) 2.dp else 1.dp,
                            if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant,
                            RoundedCornerShape(14.dp)
                        )
                        .clickable(enabled = !spinning) { tier = t.id; message = null }
                        .padding(vertical = 10.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(t.title, fontSize = 18.sp, fontWeight = FontWeight.Black)
                    Text(t.subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (t.id == "free" && s?.freeAvailable == true) Text("Ready", fontSize = 11.sp, color = Color(0xFF22C55E), fontWeight = FontWeight.Bold)
                    if (tickets > 0) Text("$tickets ticket" + if (tickets > 1) "s" else "", fontSize = 11.sp, color = WheelPurple, fontWeight = FontWeight.Bold)
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            WheelGraphic(rotation.value)
        }

        if (loadError != null && s == null) {
            Text(
                loadError ?: "", color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
            )
            TextButton(onClick = { scope.launch { reload() } }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Try again") }
        }

        Spacer(Modifier.height(16.dp))
        if (isFree) {
            val ready = s?.freeAvailable == true
            Button(
                onClick = { startSpin(false) }, enabled = ready && !spinning && s != null,
                modifier = Modifier.fillMaxWidth().height(52.dp)
            ) { Text(if (ready) "Spin free" else "Next free spin in $countdown", fontWeight = FontWeight.Bold) }
            Text(
                "Free spin streak: ${s?.streakDays ?: 0}/7 days. Spin free 7 days in a row to earn a free 100-coin spin ticket.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp)
            )
        } else {
            if (canAfford) {
                Button(
                    onClick = { startSpin(false) }, enabled = !spinning && s != null,
                    modifier = Modifier.fillMaxWidth().height(52.dp)
                ) { Text("Spin for ${number.format(cost)} coins", fontWeight = FontWeight.Bold) }
            } else {
                Text(
                    "You need ${number.format(cost)} coins for this wheel. Earn or buy coins to spin.",
                    fontSize = 14.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { onClose(); BlinkSpinBridge.onGetCoins?.invoke() },
                        modifier = Modifier.weight(1f).height(48.dp)
                    ) { Text("Buy coins") }
                    OutlinedButton(
                        onClick = { onClose(); BlinkSpinBridge.onGetCoins?.invoke() },
                        modifier = Modifier.weight(1f).height(48.dp)
                    ) { Text("Earn coins") }
                }
            }
            if (ticketCount > 0) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { startSpin(true) }, enabled = !spinning,
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) { Text("Use a free ticket ($ticketCount left)") }
            }
            val misses = s?.pity?.get(tier) ?: 0
            Text(
                "Bonus protection: $misses/10. After 10 spins without a prize worth the cost, your next spin is guaranteed to be.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
        if (message != null) {
            Text(message ?: "", color = MaterialTheme.colorScheme.error, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
        }

        Spacer(Modifier.height(16.dp))
        TextButton(onClick = { showOdds = !showOdds }) {
            Text(if (showOdds) "Hide prizes and odds" else "See all 25 prizes and odds", fontWeight = FontWeight.Bold)
        }
        if (showOdds && wheel != null) {
            val rows = wheel.prizes.filter { !luckyOnPaid || it.luckyChance != null }
                .sortedByDescending { if (luckyOnPaid) it.luckyChance ?: 0.0 else it.chance }
            if (luckyOnPaid) Text("Lucky hour odds", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            rows.forEach { p ->
                val pct = if (luckyOnPaid) p.luckyChance ?: 0.0 else p.chance
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(p.label, modifier = Modifier.weight(1f), fontSize = 14.sp)
                    Text(String.format(Locale.US, "%.2f%%", pct), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            "Rewards are in-app items and coins only. Results are decided on BLINK servers and the odds above are the real odds.",
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(32.dp))
    }

    val shown = result
    if (shown != null) {
        AlertDialog(
            onDismissRequest = { result = null },
            title = { Text(if (shown.value >= cost && cost > 0) "Nice win!" else "You got") },
            text = {
                Column {
                    Text(shown.label, fontSize = 22.sp, fontWeight = FontWeight.Black)
                    when (shown.kind) {
                        "coins" -> Text("Coins were added to your balance.")
                        "ticket" -> Text("Your spin ticket was added. Use it on the matching wheel.")
                        else -> Text("Added to your inventory. Open the Store or Items to use it.")
                    }
                    if (shown.luckyHour) Text("Lucky hour spin", color = WheelGold, fontWeight = FontWeight.Bold)
                    if (shown.pityApplied) Text("Bonus protection prize", color = WheelPurple, fontWeight = FontWeight.Bold)
                    if (shown.streakReward) Text("7-day streak reward: a free 100-coin spin ticket was added!", fontWeight = FontWeight.Bold)
                }
            },
            confirmButton = { TextButton(onClick = { result = null }) { Text("Done") } }
        )
    }
}

@Composable
private fun WheelGraphic(rotation: Float) {
    Box(Modifier.size(270.dp), contentAlignment = Alignment.TopCenter) {
        Canvas(Modifier.fillMaxSize().padding(top = 14.dp).graphicsLayer { }) {
            val side = size.minDimension
            val full = Size(side, side)
            val colors = listOf(WheelPurple, WheelGold, WheelDark, Color(0xFFFF4D8D))
            for (i in 0 until 12) {
                drawArc(
                    color = colors[i % colors.size], startAngle = i * 30f + rotation, sweepAngle = 30f,
                    useCenter = true, size = full
                )
            }
            drawCircle(Color.White, radius = side * 0.13f)
            drawCircle(WheelDark, radius = side * 0.09f)
        }
        Canvas(Modifier.size(34.dp)) {
            val p = Path().apply {
                moveTo(size.width / 2f, size.height)
                lineTo(0f, 0f)
                lineTo(size.width, 0f)
                close()
            }
            drawPath(p, Color.White)
        }
    }
}

private fun formatCountdown(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return String.format(Locale.US, "%02d:%02d:%02d", total / 3600, (total % 3600) / 60, total % 60)
}
