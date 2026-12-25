package com.example.ui.screens

import com.example.R
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.Instant
import com.blinkng.shared.broadcast.Broadcast
import com.blinkng.shared.broadcast.BroadcastStatus
import com.blinkng.shared.broadcast.BroadcastType
import com.example.viewmodel.BlinkBroadcastUiState
import com.example.viewmodel.BlinkBroadcastViewModel

/**
 * The home feed should reserve space only for content that is actually rendered
 * there. Inbox history, promos shown in other tabs, drafts and expired broadcasts
 * are not feed content.
 */
internal fun shouldShowBroadcastFeedSection(
    broadcasts: List<Broadcast>,
    now: Instant
): Boolean = broadcasts.any { broadcast ->
    val isLive = broadcast.status == BroadcastStatus.LIVE &&
        !broadcast.startsAt.isAfter(now) &&
        broadcast.endsAt.isAfter(now)
    if (!isLive) return@any false

    when (broadcast.type) {
        BroadcastType.ANNOUNCEMENT -> !broadcast.isDismissed
        BroadcastType.CAMPAIGN -> !broadcast.completed
        BroadcastType.PROMO -> false
    }
}

internal fun orderAnnouncementBanners(broadcasts: List<Broadcast>): List<Broadcast> =
    broadcasts.filter { it.type == BroadcastType.ANNOUNCEMENT && !it.isDismissed }
        .sortedWith(
            compareByDescending<Broadcast> { it.isBlocking }
                .thenByDescending { it.priority }
                .thenByDescending { it.startsAt }
        )

@Composable
fun BlinkFeedBanner(
    broadcasts: List<Broadcast>,
    viewModel: BlinkBroadcastViewModel,
    onOpenDeepLink: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val items = remember(broadcasts) { orderAnnouncementBanners(broadcasts) }
    if (items.isEmpty()) return
    val pager = rememberPagerState(pageCount = { items.size })
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        HorizontalPager(state = pager, key = { items[it].id }) { page ->
            val item = items[page]
            var visible by remember(item.id) { mutableStateOf(true) }
            LaunchedEffect(item.id, item.isPreview) {
                if (!item.isPreview) viewModel.trackImpression(item.id)
            }
            AnimatedVisibility(
                visible = visible,
                exit = slideOutVertically(targetOffsetY = { -it }) + fadeOut(),
            ) {
                BlinkBroadcastSurfaceCard {
                    Row(verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            BlinkBroadcastTypeBadge(item.type, official = true)
                            Text(item.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
                        }
                        if (item.dismissible) {
                            IconButton(
                                onClick = {
                                    visible = false
                                    viewModel.dismiss(item.id)
                                },
                                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                            ) {
                                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.broadcast_close))
                            }
                        }
                    }
                    var expanded by remember(item.id) { mutableStateOf(false) }
                    Text(
                        item.body,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (expanded) Int.MAX_VALUE else 2,
                        overflow = if (expanded) TextOverflow.Clip else TextOverflow.Ellipsis,
                    )
                    Text(
                        "Published " + java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy")
                            .withZone(java.time.ZoneId.systemDefault()).format(item.startsAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(
                        onClick = { expanded = !expanded },
                        modifier = Modifier.heightIn(min = 44.dp),
                    ) { Text(if (expanded) "Show less" else "Read full announcement") }
                    BlinkBroadcastImage(item.imageUrl)
                    if (item.isPreview) BlinkBroadcastPreviewStamp()
                    if (item.ctaLabel.isNotBlank()) {
                        BlinkBroadcastPrimaryButton(item.ctaLabel) {
                            viewModel.trackClick(item.id)
                            onOpenDeepLink(item.deepLink)
                        }
                    }
                }
            }
        }
        if (items.size > 1) {
            Row(Modifier.align(Alignment.CenterHorizontally), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items.indices.forEach { index ->
                    Box(
                        Modifier.size(if (pager.currentPage == index) 8.dp else 6.dp)
                            .background(
                                if (pager.currentPage == index) BlinkBroadcastColors.Blue
                                else MaterialTheme.colorScheme.onSurface.copy(alpha = .24f),
                                CircleShape,
                            )
                    )
                }
            }
        }
    }
}

@Composable
fun BlinkBroadcastFeedHeader(
    state: BlinkBroadcastUiState,
    viewModel: BlinkBroadcastViewModel,
    isAdmin: Boolean,
    onInbox: () -> Unit,
    onAdmin: () -> Unit,
    onDeepLink: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val items = (state as? BlinkBroadcastUiState.Success)?.broadcasts.orEmpty()
    var now by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            now = Instant.now()
        }
    }
    val liveItems = items.filter { it.status == BroadcastStatus.LIVE &&
        !it.startsAt.isAfter(now) && it.endsAt.isAfter(now) }
    val blocking = liveItems.firstOrNull { it.isBlocking }
    val unread = (state as? BlinkBroadcastUiState.Success)?.inbox?.count { !it.read } ?: 0
    val visibleBanners = liveItems.filter {
        it.type == BroadcastType.ANNOUNCEMENT && !it.isDismissed
    }
    val featuredCampaign = liveItems.firstOrNull {
        it.type == BroadcastType.CAMPAIGN && !it.completed
    }
    val showFeedSection = shouldShowBroadcastFeedSection(items, now)
    val context = LocalContext.current

    // Loading, failed and empty states belong to the inbox, not the public feed.
    // Do not leave a header, skeleton or empty card above the user's posts.
    if (showFeedSection) {
        Column(modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.broadcast_inbox), Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                TextButton(onClick = onInbox, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (unread > 0) "$unread" else stringResource(R.string.broadcast_all))
                }
                if (isAdmin) TextButton(onClick = onAdmin, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.broadcast_admin))
                }
            }
            if (visibleBanners.isNotEmpty()) {
                BlinkFeedBanner(visibleBanners, viewModel, onDeepLink)
            }
            featuredCampaign?.let { campaign ->
                BlinkCampaignHeroCard(campaign, onJoin = { viewModel.joinCampaign(campaign.id) },
                    onOpen = { onDeepLink("blink://campaign/${campaign.id}") })
            }
        }
    }
    // Keep required blocking notices independent of the optional feed section.
    blocking?.let { required ->
        BlinkBlockingDialog(
            broadcast = required,
            onUpdate = {
                val marketUri = required.deepLink.takeIf {
                    it.startsWith("market://") || it.startsWith("https://play.google.com")
                }?.let(Uri::parse) ?: Uri.parse("market://details?id=${context.packageName}")
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, marketUri)) }
                    .onFailure {
                        context.startActivity(Intent(Intent.ACTION_VIEW,
                            Uri.parse("https://play.google.com/store/apps/details?id=${context.packageName}")))
                    }
            },
            onRetry = viewModel::refresh,
        )
    }
}
