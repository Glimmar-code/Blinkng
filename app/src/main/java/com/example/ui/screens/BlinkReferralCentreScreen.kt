package com.example.ui.screens

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.blinkng.shared.discovery.BlinkReferralActivityEvent
import com.blinkng.shared.discovery.BlinkReferralCoinStatus
import com.blinkng.shared.discovery.BlinkReferralGrowthStats
import com.blinkng.shared.discovery.BlinkReferralImpressionStats
import com.blinkng.shared.discovery.BlinkReferralLeaderboardEntry
import com.blinkng.shared.discovery.BlinkReferralLinkStats
import com.blinkng.shared.discovery.BlinkReferralPolicy
import com.blinkng.shared.discovery.BlinkReferralSourceStats
import com.blinkng.shared.discovery.BlinkReferralStats
import com.example.data.supabase.BlinkReferralClient
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream

private val ReferralBackground = Color(0xFF090A10)
private val ReferralSurface = Color(0xFF151723)
private val ReferralRaised = Color(0xFF202235)
private val ReferralLine = Color(0xFF303244)
private val ReferralAccent = Color(0xFF9B70F5)
private val ReferralAccentSoft = Color(0xFF38284E)
private val ReferralText = Color(0xFFF6F3FC)
private val ReferralMuted = Color(0xFFAAA6B8)

@Composable
internal fun BlinkReferralCentreScreen(username: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val safeUsername = username.trim().removePrefix("@")
    val inviteUrl = remember(safeUsername) {
        runCatching { BlinkReferralPolicy.inviteUrl(safeUsername) }.getOrNull()
    }
    var refreshKey by remember(safeUsername) { mutableIntStateOf(0) }
    var copied by remember(safeUsername) { mutableStateOf(false) }
    var customMessage by remember(safeUsername) {
        mutableStateOf("Join me on BLINK — connect, discover students and grow your campus community.")
    }
    var loading by remember(safeUsername) { mutableStateOf(true) }
    var statsError by remember(safeUsername) { mutableStateOf<String?>(null) }
    var activityUnavailable by remember(safeUsername) { mutableStateOf(false) }
    var stats by remember(safeUsername) { mutableStateOf<BlinkReferralStats?>(null) }
    var growth by remember(safeUsername) { mutableStateOf<BlinkReferralGrowthStats?>(null) }
    var coins by remember(safeUsername) { mutableStateOf<BlinkReferralCoinStatus?>(null) }
    var sources by remember(safeUsername) { mutableStateOf<BlinkReferralSourceStats?>(null) }
    var impressions by remember(safeUsername) { mutableStateOf<BlinkReferralImpressionStats?>(null) }
    var linkStats by remember(safeUsername) { mutableStateOf<BlinkReferralLinkStats?>(null) }
    var leaders by remember(safeUsername) { mutableStateOf<List<BlinkReferralLeaderboardEntry>>(emptyList()) }
    var activity by remember(safeUsername) { mutableStateOf<List<BlinkReferralActivityEvent>>(emptyList()) }
    val qrBitmap = remember(inviteUrl) { inviteUrl?.let { createReferralQr(it, 320) } }

    LaunchedEffect(safeUsername, refreshKey) {
        loading = true
        statsError = null
        activityUnavailable = false
        coroutineScope {
            val dashboardJob = async { runCatching { BlinkReferralClient.dashboard() } }
            val growthJob = async { runCatching { BlinkReferralClient.growthStats() } }
            val coinsJob = async { runCatching { BlinkReferralClient.coinRewardStatus() } }
            val sourcesJob = async { runCatching { BlinkReferralClient.sourceStats() } }
            val impressionsJob = async { runCatching { BlinkReferralClient.impressionStats() } }
            val linksJob = async { runCatching { BlinkReferralClient.linkStats() } }
            val leadersJob = async { runCatching { BlinkReferralClient.leaderboard() } }
            val activityJob = async { runCatching { BlinkReferralClient.referralActivity() } }
            val dashboardResult = dashboardJob.await()
            stats = dashboardResult.getOrNull()
            statsError = dashboardResult.exceptionOrNull()?.message
                ?: if (stats == null) "Your referral dashboard is temporarily unavailable." else null
            growth = growthJob.await().getOrNull()
            coins = coinsJob.await().getOrNull()
            sources = sourcesJob.await().getOrNull()
            impressions = impressionsJob.await().getOrNull()
            linkStats = linksJob.await().getOrNull()
            leaders = leadersJob.await().getOrDefault(emptyList()).take(5)
            val activityResult = activityJob.await()
            activity = activityResult.getOrDefault(emptyList())
            activityUnavailable = activityResult.isFailure
        }
        loading = false
    }

    fun invitationText(): String {
        val url = inviteUrl ?: return customMessage.trim()
        return customMessage.trim().ifBlank { BlinkReferralPolicy.INVITATION_MESSAGE } + "\n\n" + url
    }

    fun recordShare() {
        scope.launch { runCatching { BlinkReferralClient.recordShareAction("share") } }
    }

    fun shareInvite(packageName: String? = null, sms: Boolean = false) {
        val body = invitationText()
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Join me on BLINK")
            putExtra(Intent.EXTRA_TEXT, body)
        }
        var launched = runCatching {
            when {
                sms -> context.startActivity(
                    Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")).putExtra("sms_body", body)
                )
                packageName != null -> context.startActivity(Intent(intent).setPackage(packageName))
                else -> context.startActivity(Intent.createChooser(intent, "Share your BLINK invitation"))
            }
        }.isSuccess
        if (!launched && packageName != null) {
            launched = runCatching {
                context.startActivity(Intent.createChooser(intent, "Share your BLINK invitation"))
            }.isSuccess
        }
        if (launched) recordShare()
    }

    fun sharePoster() {
        val url = inviteUrl ?: return
        val uri = createReferralPoster(context, safeUsername, url) ?: return
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_SUBJECT, "Join me on BLINK")
            putExtra(Intent.EXTRA_TEXT, invitationText())
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(context.contentResolver, "BLINK invitation poster", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            context.startActivity(Intent.createChooser(intent, "Share your BLINK invitation poster"))
            recordShare()
        }
    }

    BackHandler(onBack = onDismiss)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = ReferralBackground, shape = RoundedCornerShape(0.dp)) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = ReferralText)
                    }
                    Column(Modifier.weight(1f)) {
                        Text("BLINK", color = ReferralText, fontSize = 15.sp, fontWeight = FontWeight.Black, letterSpacing = 3.sp)
                        Text("REFERRAL CENTRE", color = ReferralMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp)
                    }
                    IconButton(onClick = { refreshKey++ }, enabled = !loading) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = ReferralAccent)
                    }
                }

                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    ReferralHero(safeUsername)

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        ReferralSectionTitle("Your invitation", "Your personal BLINK link and scannable QR code")
                        Card(
                            shape = RoundedCornerShape(22.dp),
                            colors = CardDefaults.cardColors(containerColor = ReferralSurface),
                            border = androidx.compose.foundation.BorderStroke(1.dp, ReferralLine),
                        ) {
                            Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
                                    if (qrBitmap != null) {
                                        Surface(Modifier.size(112.dp), shape = RoundedCornerShape(15.dp), color = Color.White) {
                                            Image(qrBitmap.asImageBitmap(), contentDescription = "Your BLINK referral QR code",
                                                Modifier.fillMaxSize().padding(7.dp))
                                        }
                                    } else {
                                        Box(Modifier.size(112.dp).clip(RoundedCornerShape(15.dp)).background(ReferralRaised),
                                            contentAlignment = Alignment.Center) {
                                            Icon(Icons.Default.QrCode, contentDescription = null, tint = ReferralMuted, modifier = Modifier.size(40.dp))
                                        }
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Text("YOUR PERSONAL INVITE", color = ReferralMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                                        Text("@$safeUsername", color = ReferralText, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                                        Text(inviteUrl ?: "Your invitation link is unavailable for this username.", color = ReferralMuted, fontSize = 10.sp)
                                        Text("Scan to open your invitation.", color = ReferralMuted, fontSize = 10.sp)
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                    Button(
                                        onClick = {
                                            inviteUrl?.let {
                                                clipboard.setText(AnnotatedString(it))
                                                copied = true
                                                scope.launch { runCatching { BlinkReferralClient.recordShareAction("copy") } }
                                            }
                                        },
                                        enabled = inviteUrl != null,
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(13.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = ReferralAccent, contentColor = Color.White),
                                    ) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(if (copied) "Copied" else "Copy link", fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        onClick = { sharePoster() },
                                        enabled = inviteUrl != null && qrBitmap != null,
                                        shape = RoundedCornerShape(13.dp),
                                        border = androidx.compose.foundation.BorderStroke(1.dp, ReferralLine),
                                    ) {
                                        Icon(Icons.Default.Share, contentDescription = null, tint = ReferralAccent, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(5.dp))
                                        Text("Poster", color = ReferralText, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        ReferralSectionTitle("Share with your community", "Personalise your invitation and choose a channel")
                        OutlinedTextField(
                            value = customMessage,
                            onValueChange = { customMessage = it.take(240) },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Invitation message") },
                            supportingText = { Text("Your referral link is added when you share.") },
                            minLines = 2,
                            maxLines = 3,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, keyboardType = KeyboardType.Text),
                            shape = RoundedCornerShape(15.dp),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ReferralShareButton("WhatsApp", Modifier.weight(1f)) { shareInvite("com.whatsapp") }
                            ReferralShareButton("Telegram", Modifier.weight(1f)) { shareInvite("org.telegram.messenger") }
                            ReferralShareButton("More", Modifier.weight(1f)) { shareInvite() }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ReferralShareButton("SMS", Modifier.weight(1f)) { shareInvite(sms = true) }
                            ReferralShareButton("Android share sheet", Modifier.weight(2f)) { shareInvite() }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        ReferralSectionTitle("Referral performance", "Account activity returned by BLINK")
                        if (loading && stats == null) LinearProgressIndicator(Modifier.fillMaxWidth(), color = ReferralAccent)
                        if (statsError != null && stats == null) ReferralInfo(statsError ?: "Referral data unavailable.", true)
                        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            ReferralMetric("Confirmed referrals", stats?.total?.toString() ?: "—", "Lifetime total", Modifier.weight(1f))
                            ReferralMetric("Active referrals", stats?.activeLast30Days?.toString() ?: "—", "Last 30 days", Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            ReferralMetric("Discovery points", stats?.visibilityPoints?.toString() ?: "—", stats?.visibilityLabel ?: "Current status", Modifier.weight(1f))
                            ReferralMetric("Share actions", growth?.shareActions?.toString() ?: "—", "Recorded actions", Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            ReferralMetric("Profile views", growth?.profileViewsThisWeek?.toString() ?: "—", "This week", Modifier.weight(1f))
                            ReferralMetric("Followers gained", growth?.followersGainedThisWeek?.toString() ?: "—", "This week", Modifier.weight(1f))
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        ReferralSectionTitle("Discovery boost", "Temporary visibility benefits from confirmed referrals")
                        Card(
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = ReferralSurface),
                            border = androidx.compose.foundation.BorderStroke(1.dp, ReferralLine),
                        ) {
                            Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("CURRENT DISCOVERY STATUS", color = ReferralMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                                        Text(stats?.visibilityLabel ?: "Loading status", color = ReferralText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                    }
                                    Text((stats?.visibilityPoints ?: 0).toString() + " pts", color = ReferralAccent, fontSize = 24.sp, fontWeight = FontWeight.Black)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                    ReferralBoost("Days 1–10", "+3", Modifier.weight(1f))
                                    ReferralBoost("Days 11–20", "+2", Modifier.weight(1f))
                                    ReferralBoost("Days 21–30", "+1", Modifier.weight(1f))
                                }
                                Text("Each new confirmed referral adds 3 points for 10 days, then 2 for 10 days, then 1 for 10 days. The temporary boost expires after 30 days; achievements remain.",
                                    color = ReferralMuted, fontSize = 11.sp, lineHeight = 16.sp)
                                if (stats?.visibilityLabel?.contains("paused", ignoreCase = true) == true) {
                                    ReferralInfo("Your discovery boost is paused for review. Your confirmed referral achievements remain.", true)
                                }
                            }
                        }
                        ReferralInfo("Discovery activity does not guarantee views, followers, recommendations or BLINK Coins. Credits and ranking remain server-controlled.")
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        ReferralSectionTitle("Achievements", "Permanent milestones earned from confirmed referrals")
                        val milestones = listOf(1L to "Starter", 5L to "Builder", 10L to "Advocate",
                            25L to "Connector", 50L to "Champion", 100L to "Ambassador")
                        milestones.chunked(2).forEach { pair ->
                            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                pair.forEach { (target, title) ->
                                    ReferralAchievement(title, target, (stats?.total ?: 0L) >= target, Modifier.weight(1f))
                                }
                            }
                        }
                        val next = stats?.nextAchievementTarget
                        val progress = if (next == null) 1f else ((stats?.total ?: 0L).toFloat() / next.coerceAtLeast(1)).coerceIn(0f, 1f)
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(ReferralSurface).padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stats?.let { BlinkReferralPolicy.milestoneLabel(it) } ?: "Your next achievement will appear when data loads.",
                                color = ReferralText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Box(Modifier.fillMaxWidth().height(7.dp).clip(CircleShape).background(ReferralRaised)) {
                                Box(Modifier.fillMaxHeight().fillMaxWidth(progress).clip(CircleShape).background(ReferralAccent))
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        ReferralSectionTitle("Referral activity", "A private timeline of invite and signup events")
                        Card(shape = RoundedCornerShape(19.dp),
                            colors = CardDefaults.cardColors(containerColor = ReferralSurface),
                            border = androidx.compose.foundation.BorderStroke(1.dp, ReferralLine)) {
                            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                                if (loading && activity.isEmpty()) {
                                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = ReferralAccent)
                                } else if (activityUnavailable) {
                                    Text("Your referral timeline will appear when the activity update is available.", color = ReferralMuted, fontSize = 11.sp)
                                } else if (activity.isEmpty()) {
                                    Text("No referral activity yet. Share your invitation to start your timeline.", color = ReferralMuted, fontSize = 11.sp)
                                } else {
                                    activity.take(12).forEachIndexed { index, event ->
                                        ReferralActivityRow(event)
                                        if (index < activity.take(12).lastIndex) HorizontalDivider(color = ReferralLine)
                                    }
                                }
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        ReferralSectionTitle("Reach insights", "Measured activity shown separately from referral credits")
                        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            ReferralMetric("Invite link opens", linkStats?.estimatedUniqueOpens30Days?.toString() ?: "—", "Estimated · 30 days", Modifier.weight(1f))
                            ReferralMetric("Confirmed signups", linkStats?.confirmedSignups30Days?.toString() ?: "—", "Last 30 days", Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            ReferralMetric("Search profile opens", sources?.searchProfileOpens?.toString() ?: "—", "Recorded source", Modifier.weight(1f))
                            ReferralMetric("Recommendation opens", sources?.recommendationProfileOpens?.toString() ?: "—", "Recorded source", Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            ReferralMetric("Search card views", impressions?.searchImpressions7d?.toString() ?: "—", "Estimated · 7 days", Modifier.weight(1f))
                            ReferralMetric("Recommended card views", impressions?.recommendationImpressions7d?.toString() ?: "—", "Estimated · 7 days", Modifier.weight(1f))
                        }
                        ReferralInfo("Profile opens, link opens and estimated card views are analytics only. They do not create referral credits.")
                    }

                    coins?.let { coinStatus ->
                        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            ReferralSectionTitle("BLINK Coin milestones", "Rewards appear only when enabled by BLINK")
                            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp)).background(ReferralSurface).padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(if (coinStatus.rewardEnabled) coinStatus.earnedCoins.toString() + " Coins earned" else "Coin awards are not active",
                                    color = ReferralText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    if (coinStatus.rewardEnabled && coinStatus.nextMilestone != null)
                                        "Next reward: " + coinStatus.nextMilestone + " confirmed referrals · " + coinStatus.nextRewardCoins + " Coins"
                                    else if (coinStatus.rewardEnabled) "All available Coin milestones are unlocked."
                                    else "Referral discovery benefits do not automatically grant spendable Coins.",
                                    color = ReferralMuted, fontSize = 11.sp,
                                )
                            }
                        }
                    }

                    if (leaders.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            ReferralSectionTitle("Top connectors", "Public leaderboard · this week")
                            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp)).background(ReferralSurface).padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                leaders.forEachIndexed { index, person ->
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Text("#" + person.position, color = ReferralAccent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                        Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(person.fullName.ifBlank { "@" + person.username }, color = ReferralText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                            Text("@" + person.username, color = ReferralMuted, fontSize = 10.sp)
                                        }
                                        Text(person.confirmedReferrals.toString(), color = ReferralText, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    }
                                    if (index != leaders.lastIndex) HorizontalDivider(color = ReferralLine)
                                }
                                leaders.firstOrNull { it.username.equals(safeUsername, ignoreCase = true) }?.let {
                                    Text("Your position this week: #" + it.position, color = ReferralAccent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }

                Row(
                    Modifier.fillMaxWidth().background(ReferralSurface).border(1.dp, ReferralLine).padding(horizontal = 15.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Grow your BLINK circle", color = ReferralText, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text("Invite a friend to join your community.", color = ReferralMuted, fontSize = 10.sp)
                    }
                    Button(onClick = { shareInvite() }, enabled = inviteUrl != null,
                        shape = RoundedCornerShape(13.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = ReferralAccent)) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Invite friends", fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReferralHero(username: String) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF342349), Color(0xFF211A31), Color(0xFF171A28))))
            .border(1.dp, Color(0xFF5A426D), RoundedCornerShape(24.dp)).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(shape = RoundedCornerShape(40.dp), color = Color(0xFF4A3166)) {
            Text("INVITE & GROW", Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                color = Color(0xFFE6D5FF), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp)
        }
        Text("Your community.\nYour influence. Your growth.", color = ReferralText,
            fontSize = 25.sp, lineHeight = 30.sp, fontWeight = FontWeight.ExtraBold)
        Text("Invite your friends to BLINK and build a stronger campus community, one connection at a time.",
            color = Color(0xFFD0C6DE), fontSize = 12.sp, lineHeight = 18.sp)
        Text("@" + username + "  ·  A personal BLINK invitation", color = Color(0xFFE4D3FF), fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ReferralSectionTitle(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, color = ReferralText, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text(subtitle, color = ReferralMuted, fontSize = 10.sp)
    }
}

@Composable
private fun ReferralMetric(title: String, value: String, caption: String, modifier: Modifier = Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(17.dp)).background(ReferralSurface)
            .border(1.dp, ReferralLine, RoundedCornerShape(17.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(title, color = ReferralMuted, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
        Text(value, color = ReferralText, fontSize = 23.sp, fontWeight = FontWeight.ExtraBold)
        Text(caption, color = ReferralMuted, fontSize = 9.sp, lineHeight = 12.sp)
    }
}

@Composable
private fun ReferralShareButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = modifier.heightIn(min = 44.dp),
        shape = RoundedCornerShape(12.dp), border = androidx.compose.foundation.BorderStroke(1.dp, ReferralLine),
        contentPadding = PaddingValues(horizontal = 7.dp, vertical = 8.dp)) {
        Text(label, color = ReferralText, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ReferralBoost(label: String, points: String, modifier: Modifier = Modifier) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(ReferralAccentSoft).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = Color(0xFFD3C0F4), fontSize = 8.sp, fontWeight = FontWeight.SemiBold)
        Text(points, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold)
        Text("points", color = Color(0xFFBDA9DB), fontSize = 8.sp)
    }
}

@Composable
private fun ReferralAchievement(name: String, target: Long, unlocked: Boolean, modifier: Modifier = Modifier) {
    val tint = if (unlocked) Color(0xFFE0BD76) else ReferralMuted
    Column(modifier.clip(RoundedCornerShape(15.dp)).background(ReferralSurface)
        .border(1.dp, if (unlocked) Color(0xFF6C573A) else ReferralLine, RoundedCornerShape(15.dp))
        .padding(11.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (unlocked) Icons.Default.CheckCircle else Icons.Default.Lock,
                contentDescription = if (unlocked) "Unlocked" else "Locked", tint = tint, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(5.dp))
            Text(if (unlocked) "UNLOCKED" else "LOCKED", color = tint, fontSize = 8.sp, fontWeight = FontWeight.Bold)
        }
        Text(name, color = ReferralText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text("$target confirmed referrals", color = ReferralMuted, fontSize = 9.sp)
    }
}

@Composable
private fun ReferralInfo(message: String, warning: Boolean = false) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp))
        .background(if (warning) Color(0xFF2B251F) else ReferralRaised).padding(11.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        Icon(Icons.Default.Info, contentDescription = null,
            tint = if (warning) Color(0xFFE2B56E) else ReferralMuted, modifier = Modifier.size(15.dp))
        Text(message, color = if (warning) Color(0xFFE5D4B8) else ReferralMuted, fontSize = 10.sp, lineHeight = 15.sp)
    }
}

@Composable
private fun ReferralActivityRow(event: BlinkReferralActivityEvent) {
    val isShare = event.eventType == "share"
    val confirmed = event.status == "confirmed"
    val title = when {
        isShare && event.channel == "copy" -> "Invitation link copied"
        isShare -> "Invitation share opened"
        confirmed -> "Referral confirmed"
        else -> "Signup awaiting confirmation"
    }
    val detail = when {
        isShare && event.channel == "copy" -> "You copied your personal BLINK invitation."
        isShare -> "You opened a share action for your BLINK invitation."
        confirmed -> "A new account confirmed and counted towards your referral total."
        else -> "A new account used your link and is waiting for confirmation."
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        Box(Modifier.size(29.dp).clip(CircleShape).background(if (confirmed) ReferralAccentSoft else ReferralRaised),
            contentAlignment = Alignment.Center) {
            Icon(if (isShare) Icons.Default.Share else if (confirmed) Icons.Default.CheckCircle else Icons.Default.History,
                contentDescription = null, tint = if (confirmed) ReferralAccent else ReferralMuted, modifier = Modifier.size(15.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = ReferralText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            Text(detail, color = ReferralMuted, fontSize = 9.sp, lineHeight = 13.sp)
        }
        Text(event.eventAt.replace("T", " ").take(16), color = ReferralMuted, fontSize = 8.sp)
    }
}

private fun createReferralQr(content: String, size: Int): Bitmap? = runCatching {
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
    val pixels = IntArray(size * size) { index ->
        val x = index % size
        val y = index / size
        if (matrix.get(x, y)) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }
    Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}.getOrNull()

private fun createReferralPoster(context: Context, username: String, url: String): Uri? {
    val qr = createReferralQr(url, 400) ?: return null
    val width = 1080
    val height = 1350
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    return try {
        val canvas = Canvas(bitmap)
        val gradient = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, width.toFloat(), height.toFloat(),
                intArrayOf(0xFF171321.toInt(), 0xFF35234E.toInt(), 0xFF111827.toInt()),
                null, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), gradient)
        val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x336F4E9E }
        canvas.drawCircle(920f, 250f, 230f, glow)
        canvas.drawCircle(150f, 1120f, 190f, glow)
        drawReferralPosterText(canvas, "BLINK", 245f, 118f, 0xFFFFFFFF.toInt(), Typeface.create("sans-serif-black", Typeface.BOLD))
        drawReferralPosterText(canvas, "YOUR COMMUNITY.", 385f, 48f, 0xFFE9DFFF.toInt(), Typeface.create("sans-serif", Typeface.BOLD))
        drawReferralPosterText(canvas, "YOUR PEOPLE.", 450f, 48f, 0xFFE9DFFF.toInt(), Typeface.create("sans-serif", Typeface.BOLD))
        drawReferralPosterText(canvas, "Join BLINK with", 550f, 32f, 0xFFC8BBD8.toInt(), Typeface.create("sans-serif", Typeface.NORMAL))
        drawReferralPosterText(canvas, "@$username", 625f, 50f, 0xFFFFFFFF.toInt(), Typeface.create("sans-serif-bold", Typeface.BOLD))
        val card = RectF(315f, 700f, 765f, 1150f)
        canvas.drawRoundRect(card, 40f, 40f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE })
        canvas.drawBitmap(qr, null, RectF(345f, 730f, 735f, 1120f), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        drawReferralPosterText(canvas, "SCAN TO JOIN", 1230f, 35f, 0xFFFFFFFF.toInt(), Typeface.create("sans-serif-bold", Typeface.BOLD))
        drawReferralPosterText(canvas, "blink.com.ng", 1292f, 25f, 0xFFC8BBD8.toInt(), Typeface.create("sans-serif", Typeface.NORMAL))
        val directory = File(context.cacheDir, "blink-share").apply { mkdirs() }
        directory.listFiles()?.filter { it.name.startsWith("blink-referral-") }
            ?.sortedByDescending { it.lastModified() }?.drop(7)?.forEach { it.delete() }
        val file = File(directory, "blink-referral-" + System.currentTimeMillis() + ".png")
        FileOutputStream(file).use { stream -> check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) }
        FileProvider.getUriForFile(context, context.packageName + ".chatfiles", file)
    } catch (_: Exception) {
        null
    } finally {
        qr.recycle()
        bitmap.recycle()
    }
}

private fun drawReferralPosterText(canvas: Canvas, text: String, baseline: Float, size: Float, color: Int, typeface: Typeface) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        textSize = size
        this.typeface = typeface
        textAlign = Paint.Align.CENTER
    }
    canvas.drawText(text, 540f, baseline, paint)
}
