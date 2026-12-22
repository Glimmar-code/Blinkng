package com.example.ui.components

import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.supabase.BlinkWelcomeOfferService
import com.example.data.supabase.WelcomeOffer
import kotlinx.coroutines.delay
import java.security.MessageDigest
import java.util.Locale

/**
 * New-user 3x coin offer. Mounted from BlinkSpinEntry so it needs no changes to MainActivity.
 * - Registers this phone for the offer (server blocks a second account on the same device).
 * - If the server says the signup window is open, shows ONE full-screen offer (only a Cancel button) with a live
 *   countdown, at most 3 times per account, then leaves the user alone.
 * - The coins are computed on the server when the Paystack order is created; the packs list may still show the
 *   regular coin amount until the Coins page is updated to read the order response.
 */
@Composable
fun BlinkWelcomeOfferHost() {
    val context = LocalContext.current
    val service = remember { BlinkWelcomeOfferService() }
    var offer by remember { mutableStateOf<WelcomeOffer?>(null) }
    var show by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        service.registerDevice(deviceKey(context))
        val o = service.offer().getOrNull() ?: return@LaunchedEffect
        val open = o.endsAtMs > System.currentTimeMillis() && (o.eligible || o.reason == "PHONE_REQUIRED")
        if (!open) return@LaunchedEffect
        val prefs = context.getSharedPreferences("blink_welcome_offer_prefs", Context.MODE_PRIVATE)
        val key = "shows_" + o.endsAtMs
        val shows = prefs.getInt(key, 0)
        if (shows < 3) {
            prefs.edit().putInt(key, shows + 1).apply()
            offer = o
            BlinkSpinBridge.welcomeOfferActive = true
            show = true
        }
    }

    val current = offer
    if (show && current != null) {
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(Unit) {
            while (true) {
                delay(1000)
                now = System.currentTimeMillis()
                if (current.endsAtMs - now <= 0) { show = false; BlinkSpinBridge.welcomeOfferActive = false; break }
            }
        }
        fun close() { show = false; BlinkSpinBridge.welcomeOfferActive = false }
        Dialog(
            onDismissRequest = { close() },
            properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)
        ) {
            Box(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding()) {
                TextButton(
                    onClick = { close() },
                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).testTag("welcome_offer_cancel")
                ) { Text("Cancel", color = Color.White, fontSize = 16.sp) }

                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 56.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text("NEW MEMBER OFFER", color = Color(0xFFB3B3B3), fontSize = 13.sp, letterSpacing = 3.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(12.dp))
                    Text("3X", color = Color.White, fontSize = 132.sp, fontWeight = FontWeight.Black, lineHeight = 132.sp)
                    Text("COINS", color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.Black, letterSpacing = 6.sp)
                    Spacer(Modifier.height(18.dp))
                    Text(
                        "Buy coins in the next 24 hours and get triple.",
                        color = Color.White, fontSize = 18.sp, textAlign = TextAlign.Center, fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.height(16.dp))
                    Column(
                        modifier = Modifier.fillMaxWidth().border(1.dp, Color(0xFF3A3A3A), RoundedCornerShape(18.dp)).padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("Pay \u20A61,000  \u2192  get 3,000 coins", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "On your first \u20A6${String.format(Locale.US, "%,d", current.capNgn)} of coin purchases. It replaces the regular pack bonus.",
                            color = Color(0xFFB3B3B3), fontSize = 12.sp, textAlign = TextAlign.Center
                        )
                    }
                    Spacer(Modifier.height(22.dp))
                    Text("Offer ends in", color = Color(0xFFB3B3B3), fontSize = 13.sp)
                    Text(
                        formatOfferCountdown(current.endsAtMs - now),
                        color = Color.White, fontSize = 44.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp
                    )
                    if (current.reason == "PHONE_REQUIRED") {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "Add your phone number in your profile to unlock this offer.",
                            color = Color(0xFFFFC233), fontSize = 14.sp, textAlign = TextAlign.Center, fontWeight = FontWeight.Medium
                        )
                    }
                    Spacer(Modifier.height(24.dp))
                    Button(
                        onClick = { close(); BlinkSpinBridge.onGetCoins?.invoke() },
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                        modifier = Modifier.fillMaxWidth().height(56.dp).testTag("welcome_offer_cta")
                    ) { Text("Get 3X coins", fontSize = 18.sp, fontWeight = FontWeight.Black) }
                }
            }
        }
    }
}

private fun formatOfferCountdown(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return String.format(Locale.US, "%02d:%02d:%02d", total / 3600, (total % 3600) / 60, total % 60)
}

/** Stable per-install key for abuse checks: SHA-256 of package + ANDROID_ID (changes after a factory reset). */
private fun deviceKey(context: Context): String {
    val id = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID).orEmpty()
    val digest = MessageDigest.getInstance("SHA-256").digest(("blink|" + context.packageName + "|" + id).toByteArray())
    return digest.joinToString("") { "%02x".format(it) }
}
