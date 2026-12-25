package com.blinkng.desktop.ui

import com.blinkng.shared.BlinkDesignTokens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Leaderboard
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blinkng.desktop.DesktopAppState
import com.blinkng.desktop.data.DesktopComment
import com.blinkng.desktop.data.DesktopConnectApplication
import com.blinkng.desktop.data.DesktopConnectInbox
import com.blinkng.desktop.data.DesktopConnectListing
import com.blinkng.desktop.data.DesktopFeedPost
import com.blinkng.desktop.data.DesktopSupabaseClient
import com.blinkng.desktop.data.DesktopFeaturedReel
import com.blinkng.desktop.data.featuredReels12h
import com.blinkng.desktop.data.recordReelEngagement
import com.blinkng.desktop.data.DesktopInventoryItem
import com.blinkng.desktop.data.DesktopLeaderboardEntry
import com.blinkng.desktop.data.DesktopMarketItem
import com.blinkng.desktop.data.DesktopMarketContactStat
import com.blinkng.desktop.data.DesktopProfile
import com.blinkng.desktop.data.DesktopRpcActions
import com.blinkng.desktop.data.DesktopNotification
import com.blinkng.desktop.data.DesktopSearchResults
import com.blinkng.desktop.data.DesktopStoreItem
import com.blinkng.desktop.data.DesktopUserSettings
import com.blinkng.desktop.sharing.DesktopShareLinkManager
import com.blinkng.shared.BlinkSmartTags
import com.blinkng.shared.BlinkPostGrowthTips
import com.blinkng.shared.MarketContactChannel
import com.blinkng.shared.MarketContactPolicy
import com.blinkng.shared.ConnectDiscoveryPolicy
import com.blinkng.shared.ConnectDiscoverySignals
import com.blinkng.shared.BlinkActivityPulseDefaults
import com.blinkng.shared.BlinkActivityPulsePolicy
import com.blinkng.shared.BlinkPulseSessionStore
import com.blinkng.shared.BlinkPulseTrend
import com.blinkng.shared.campusActivityLabel
import com.blinkng.shared.communityActivityRange
import com.blinkng.shared.nextPulseValue
import com.blinkng.shared.pulseTrend
import com.blinkng.shared.rankPulseRange
import com.blinkng.shared.BlinkPostFormat
import com.blinkng.shared.BlinkMentionTokenPolicy
import com.blinkng.shared.BlinkUserSuggestionPolicy
import com.blinkng.shared.BlinkCoinPack
import com.blinkng.shared.BlinkDailyMission
import com.blinkng.shared.BlinkEconomyDefaults
import com.blinkng.shared.BlinkEconomyPolicy
import com.blinkng.shared.BlinkRewardMilestone
import com.blinkng.shared.xpProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import io.github.kdroidfilter.composemediaplayer.InitialPlayerState
import io.github.kdroidfilter.composemediaplayer.VideoPlayerSurface
import io.github.kdroidfilter.composemediaplayer.rememberVideoPlayerState
import kotlin.random.Random
import java.awt.Desktop
import java.net.URI
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import org.json.JSONObject
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage

private sealed interface DesktopHomeFeedRow {
    val key: String
    data class Post(val post: DesktopFeedPost) : DesktopHomeFeedRow {
        override val key: String = "post-${post.id}"
    }
    data class Giveaway(val item: JSONObject, val slot: Int) : DesktopHomeFeedRow {
        override val key: String = "giveaway-${item.optString("drop_id")}-$slot"
    }
}

@Composable
fun HomeScreen(
    state: DesktopAppState,
    onFeedCompactChange: (Boolean) -> Unit = {},
) {
    var posts by remember { mutableStateOf<List<DesktopFeedPost>>(emptyList()) }
    var giveawayDiscovery by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var pendingGiveawayFollowId by remember { mutableStateOf<String?>(null) }
    val giveawayRpc = remember(state.client) { DesktopRpcActions(state.client) }
    var composer by remember { mutableStateOf("") }
    var referenceComposerOpen by remember { mutableStateOf(false) }
    var classicComposerOpen by remember { mutableStateOf(false) }
    var selectedTags by remember { mutableStateOf<List<String>>(emptyList()) }
    var tagInput by remember { mutableStateOf("") }
    var trendingTags by remember { mutableStateOf<List<String>>(emptyList()) }
    var showMoreTags by remember { mutableStateOf(false) }
    var composerAudience by remember { mutableStateOf("Everyone") }
    var composerCategory by remember { mutableStateOf("Campus Life") }
    var composerLocation by remember { mutableStateOf("") }
    var composerLink by remember { mutableStateOf("") }
    var composerAllowComments by remember { mutableStateOf(true) }
    var composerHideLikes by remember { mutableStateOf(false) }
    var composerTemporary by remember { mutableStateOf(false) }
    var composerMoreSettings by remember { mutableStateOf(false) }
    var composerShowTips by remember { mutableStateOf(false) }
    var composerRequestId by remember { mutableStateOf(UUID.randomUUID().toString()) }
    var loading by remember { mutableStateOf(true) }
    var loadingMorePosts by remember { mutableStateOf(false) }
    var hasMorePosts by remember { mutableStateOf(true) }
    var feedFilter by remember { mutableStateOf("All") }
    val visiblePosts = remember(posts, feedFilter) {
        posts.filter { post ->
            val isVideo = post.isReel || !post.videoUrl.isNullOrBlank()
            when (feedFilter) {
                "Photos" -> !isVideo && (
                    post.images.any { it.isNotBlank() && !it.equals("null", ignoreCase = true) } ||
                        !post.imageUrl.isNullOrBlank()
                )
                "Polls" -> !isVideo && post.hasPoll
                else -> true
            }
        }
    }
    val homeFeedRows = remember(visiblePosts, giveawayDiscovery, feedFilter) {
        buildList<DesktopHomeFeedRow> {
            if (feedFilter != "All" || giveawayDiscovery.isEmpty()) {
                visiblePosts.forEach { add(DesktopHomeFeedRow.Post(it)) }
            } else {
                val firstIsLive = giveawayDiscovery.firstOrNull()
                    ?.optString("status")?.equals("ACTIVE", ignoreCase = true) == true
                var giveawaySlot = 0
                if (firstIsLive || visiblePosts.isEmpty()) {
                    add(DesktopHomeFeedRow.Giveaway(giveawayDiscovery[giveawaySlot], giveawaySlot))
                    giveawaySlot++
                }
                visiblePosts.forEachIndexed { index, post ->
                    add(DesktopHomeFeedRow.Post(post))
                    if ((index + 1) % 5 == 0 && giveawaySlot < giveawayDiscovery.size) {
                        add(DesktopHomeFeedRow.Giveaway(giveawayDiscovery[giveawaySlot], giveawaySlot))
                        giveawaySlot++
                    }
                }
            }
        }
    }
    val pollMetadataUnavailable = posts.any { !it.pollMetadataAvailable }
    var error by remember { mutableStateOf<String?>(null) }
    var commentsFor by remember { mutableStateOf<String?>(null) }
    var postDetailsId by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    val mentionToken = remember(composer) { BlinkMentionTokenPolicy.active(composer) }
    var mentionProfiles by remember(mentionToken?.query) {
        mutableStateOf<List<DesktopProfile>>(emptyList())
    }
    var mentionVisible by remember(mentionToken?.query) { mutableIntStateOf(10) }
    var mentionHasMore by remember(mentionToken?.query) { mutableStateOf(false) }
    var mentionLoading by remember(mentionToken?.query) { mutableStateOf(false) }
    LaunchedEffect(mentionToken?.query) {
        val query = mentionToken?.query.orEmpty()
        if (query.isBlank()) return@LaunchedEffect
        delay(220)
        mentionLoading = true
        try {
            val matches = state.client.searchMentionProfiles(query)
            mentionProfiles = matches.distinctBy { it.id }
            mentionHasMore = matches.size >= 60
        } catch (_: Exception) {
            mentionProfiles = emptyList()
            mentionHasMore = false
        } finally { mentionLoading = false }
    }

    LaunchedEffect(listState) {
        snapshotFlow {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 52
        }.collect { compact ->
            onFeedCompactChange(compact)
        }
    }

    suspend fun reload() {
        if (loading && posts.isNotEmpty()) return
        loading = true
        try {
            val page = state.client.fetchFeed(includeReels = true)
            posts = page.distinctBy { it.id }
            hasMorePosts = page.firstOrNull()?.hasMore ?: page.isNotEmpty()
            error = null

            // Giveaway discovery decorates the feed; it must not hold the first post frame.
            scope.launch {
                runCatching { giveawayRpc.getGiveawayFeedDiscovery(20) }.onSuccess { root ->
                    val items = root.optJSONArray("items")
                    giveawayDiscovery = buildList {
                        repeat(items?.length() ?: 0) { index ->
                            items?.optJSONObject(index)?.let(::add)
                        }
                    }
                }
            }
        } catch (cause: Exception) {
            // Keep the previous page and its scroll position on network failures.
            error = cause.message ?: "Could not refresh Home."
        } finally {
            loading = false
        }
    }

    suspend fun loadMorePosts() {
        if (loading || loadingMorePosts || !hasMorePosts || posts.isEmpty()) return
        loadingMorePosts = true
        try {
            val page = state.client.fetchFeed(includeReels = true, resetCursor = false)
            val knownIds = posts.asSequence().map { it.id }.toHashSet()
            val newRows = page.filter { it.id !in knownIds }.distinctBy { it.id }
            posts = posts + newRows
            hasMorePosts = page.firstOrNull()?.hasMore ?: (page.isNotEmpty() && newRows.isNotEmpty())
            error = null
        } catch (cause: Exception) {
            // Keep content/cursor intact, so an explicit retry can continue.
            error = cause.message ?: "Could not load more Home posts."
        } finally {
            loadingMorePosts = false
        }
    }

    LaunchedEffect(feedFilter) {
        listState.scrollToItem(0)
    }
    var autoFilterFetches by remember(feedFilter) { mutableIntStateOf(0) }
    LaunchedEffect(feedFilter, visiblePosts.size, hasMorePosts, loading, loadingMorePosts, error) {
        // Bounded filtered discovery: stop after three pages or any failure.
        if (feedFilter != "All" && !(feedFilter == "Polls" && pollMetadataUnavailable) &&
            visiblePosts.size < 3 && hasMorePosts && !loading && !loadingMorePosts &&
            posts.isNotEmpty() && error == null && autoFilterFetches < 3
        ) {
            autoFilterFetches++
            loadMorePosts()
        }
    }
    LaunchedEffect(listState, posts.size, hasMorePosts, loading, loadingMorePosts) {
        if (hasMorePosts && posts.isNotEmpty() && !loading && !loadingMorePosts) {
            snapshotFlow {
                val layout = listState.layoutInfo
                val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
                lastVisible >= layout.totalItemsCount - 5
            }.collect { nearEnd ->
                // Use the remembered scope: launching directly from this
                // LaunchedEffect is cancelled when loadingMorePosts changes.
                if (nearEnd) scope.launch { loadMorePosts() }
            }
        }
    }

    LaunchedEffect(Unit) {
        reload()
        trendingTags = state.client.trendingTags(
            runCatching { state.client.fetchProfile().university }.getOrNull(), 40
        )
    }

    fun normalizedComposerLink(): String? {
        val raw = composerLink.trim()
        if (raw.isBlank()) return null
        val hasExplicitScheme = raw.contains("://")
        val isHttpScheme = raw.startsWith("https://", true) || raw.startsWith("http://", true)
        if (hasExplicitScheme && !isHttpScheme) return null
        val candidate = if (isHttpScheme) raw else "https://$raw"
        val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
        return candidate.takeIf {
            (uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) &&
                !uri.host.isNullOrBlank()
        }
    }

    val composerLinkValid = composerLink.isBlank() || normalizedComposerLink() != null

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        item {
            Box(Modifier.padding(bottom = 14.dp)) {
                ScreenHeader("Home", "Your live Blinkng feed")
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(onClick = { state.selectedRoute = "leaderboard" }) {
                    Icon(Icons.Rounded.Leaderboard, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Rank")
                }
                OutlinedButton(onClick = { state.selectedRoute = "games" }) {
                    Icon(Icons.Rounded.SportsEsports, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Game")
                }
                OutlinedButton(onClick = { state.selectedRoute = "store" }) {
                    Icon(Icons.Rounded.ShoppingBag, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Store")
                }
                OutlinedButton(onClick = { state.selectedGiveawayId = null; state.selectedRoute = "giveaway" }) {
                    Icon(Icons.Rounded.CardGiftcard, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Giveaway")
                }
            }
        }
        item(key = "reference_create_post") {
            Surface(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("What's on your mind?", Modifier.weight(1f))
                    TextButton(onClick = { classicComposerOpen = !classicComposerOpen }) { Text("Classic composer") }
                    Button(onClick = { referenceComposerOpen = true }) { Text("Create Post") }
                }
            }
        }
        if (classicComposerOpen) item {
            Surface(
                modifier = Modifier.padding(bottom = 20.dp),
                shape = RoundedCornerShape(20.dp),
                tonalElevation = 2.dp
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = composer,
                        onValueChange = { composer = it },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2,
                        maxLines = 6,
                        label = { Text("Create a post") },
                        placeholder = { Text("What's happening on campus?") },
                    )
                    val rankedMentions = if (mentionToken == null) emptyList() else BlinkUserSuggestionPolicy.rank(
                        mentionProfiles, mentionToken.query,
                        username = { it.username }, displayName = { it.fullName }
                    )
                    if (rankedMentions.isNotEmpty()) {
                        Text("Mention a BLINK student", style = MaterialTheme.typography.labelMedium)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(rankedMentions.take(mentionVisible), key = { "mention_" + it.id }) { person ->
                                AssistChip(
                                    onClick = {
                                        val active = BlinkMentionTokenPolicy.active(composer)
                                        if (active != null) composer = BlinkMentionTokenPolicy.replace(
                                            composer, active, person.username
                                        )
                                    },
                                    label = {
                                        Column {
                                            Text(person.fullName.ifBlank { person.username }, maxLines = 1)
                                            Text("@" + person.username, style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                )
                            }
                            if (rankedMentions.size > mentionVisible || mentionHasMore) {
                                item(key = "more_mentions") {
                                    TextButton(
                                        enabled = !mentionLoading,
                                        onClick = {
                                            if (rankedMentions.size > mentionVisible) {
                                                mentionVisible += 10
                                            } else {
                                                val last = mentionProfiles.lastOrNull()
                                                if (last != null && mentionToken != null) {
                                                    scope.launch {
                                                        mentionLoading = true
                                                        try {
                                                            val more = state.client.searchMentionProfiles(
                                                                mentionToken.query, 60,
                                                                last.username, last.id
                                                            )
                                                            mentionProfiles = (mentionProfiles + more).distinctBy { it.id }
                                                            mentionHasMore = more.size >= 60
                                                            mentionVisible += 10
                                                        } catch (_: Exception) {
                                                            mentionHasMore = false
                                                        } finally { mentionLoading = false }
                                                    }
                                                }
                                            }
                                        }
                                    ) { Text("See more") }
                                }
                            }
                        }
                    }
                    val desktopMarketWarning = BlinkPostGrowthTips.marketOnlyReason(
                        composerCategory, composer
                    )
                    if (desktopMarketWarning != null) {
                        Text(desktopMarketWarning, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error)
                        OutlinedButton(onClick = { state.selectedRoute = "market" }) {
                            Text("Create a Market listing")
                        }
                    } else {
                        TextButton(onClick = { composerShowTips = !composerShowTips }) {
                            Text(if (composerShowTips) "Hide posting tips" else "Posting tips & Feed rules")
                        }
                        if (composerShowTips) {
                            Text(BlinkPostGrowthTips.suggestion(
                                hasImages = false, hasVideo = false, hasPoll = false),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Product listings belong in Market. Hashtags are optional.",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Text("Trending hashtags • optional, maximum 5",
                        style = MaterialTheme.typography.labelMedium)
                    val topicalTagSuggestions = remember(composer, trendingTags, selectedTags) {
                        BlinkSmartTags.suggest(
                            text = composer,
                            trending = trendingTags,
                            selected = selectedTags,
                            limit = 3
                        )
                    }
                    if (topicalTagSuggestions.isNotEmpty()) {
                        Text("✨ Suggested for your post", style = MaterialTheme.typography.labelMedium)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            items(topicalTagSuggestions, key = { "suggested:$it" }) { tag ->
                                AssistChip(
                                    onClick = {
                                        if (BlinkSmartTags.allTags(composer, selectedTags).size < BlinkSmartTags.MAX_TAGS)
                                            selectedTags = BlinkSmartTags.add(selectedTags, tag)
                                        else error = "Maximum 5 hashtags per post."
                                    },
                                    label = { Text("#$tag +") }
                                )
                            }
                        }
                    }
                    if (trendingTags.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            items(trendingTags.take(if (showMoreTags) 40 else 7)) { tag ->
                                FilterChip(
                                    selected = tag in BlinkSmartTags.allTags(composer, selectedTags),
                                    onClick = {
                                        if (BlinkSmartTags.allTags(composer, selectedTags).size < 5)
                                            selectedTags = BlinkSmartTags.add(selectedTags, tag)
                                    },
                                    label = { Text("#$tag") }
                                )
                            }
                        }
                        if (trendingTags.size > 7) TextButton(onClick = { showMoreTags = !showMoreTags }) {
                            Text(if (showMoreTags) "Show less" else "See more trending tags")
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = tagInput,
                            onValueChange = { tagInput = it.take(33) },
                            label = { Text("Add hashtag") },
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                        Button(onClick = {
                            val tag = BlinkSmartTags.normalize(tagInput)
                            when {
                                tag == null -> error = "Use 2–32 letters, numbers or underscores."
                                tag !in BlinkSmartTags.allTags(composer, selectedTags) &&
                                    BlinkSmartTags.allTags(composer, selectedTags).size >= BlinkSmartTags.MAX_TAGS ->
                                    error = "Maximum 5 hashtags per post."
                                else -> { selectedTags = BlinkSmartTags.add(selectedTags, tag); tagInput = ""; error = null }
                            }
                        }) { Text("Add") }
                    }
                    if (BlinkSmartTags.merge(composer, selectedTags).isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(BlinkSmartTags.merge(composer, selectedTags)) { tag ->
                                AssistChip(
                                    onClick = {
                                        if (tag in selectedTags) selectedTags = selectedTags - tag
                                        else error = "Remove #$tag from the post text to delete it."
                                    },
                                    label = { Text("#$tag ×") }
                                )
                            }
                        }
                    }
                    Text(
                        "Audience",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Everyone", "Campus", "Followers").forEach { item ->
                            FilterChip(
                                selected = composerAudience == item,
                                onClick = { composerAudience = item },
                                label = { Text(item) },
                            )
                        }
                    }

                    Text(
                        "Category",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        BlinkPostGrowthTips.feedCategories.forEach { item ->
                            FilterChip(
                                selected = composerCategory == item,
                                onClick = { composerCategory = item },
                                label = { Text(item) },
                            )
                        }
                    }

                    OutlinedButton(onClick = { composerMoreSettings = !composerMoreSettings }) {
                        Text(if (composerMoreSettings) "Hide post settings" else "More post settings")
                    }

                    if (composerMoreSettings) {
                        OutlinedTextField(
                            value = composerLocation,
                            onValueChange = { composerLocation = it.take(120) },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Location or campus tag") },
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = composerLink,
                            onValueChange = { composerLink = it.take(500) },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Link") },
                            placeholder = { Text("https://example.com") },
                            isError = !composerLinkValid,
                            supportingText = {
                                if (!composerLinkValid) Text("Enter a valid web address.")
                            },
                            singleLine = true,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Allow comments", modifier = Modifier.weight(1f))
                            Switch(
                                checked = composerAllowComments,
                                onCheckedChange = { composerAllowComments = it },
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Hide like count", modifier = Modifier.weight(1f))
                            Switch(
                                checked = composerHideLikes,
                                onCheckedChange = { composerHideLikes = it },
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Temporary post", modifier = Modifier.weight(1f))
                            Switch(
                                checked = composerTemporary,
                                onCheckedChange = { composerTemporary = it },
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                scope.launch {
                                    val marketOnlyWarning = BlinkPostGrowthTips.marketOnlyReason(
                                        category = composerCategory, text = composer
                                    )
                                    if (marketOnlyWarning != null) {
                                        error = marketOnlyWarning
                                        return@launch
                                    }
                                    val tags = BlinkSmartTags.allTags(composer, selectedTags)
                                    if (tags.size > BlinkSmartTags.MAX_TAGS) {
                                        error = "Use no more than 5 hashtags per post."
                                        return@launch
                                    }
                                    runCatching {
                                        state.client.createPost(
                                            text = composer,
                                            tags = tags,
                                            audience = composerAudience,
                                            category = composerCategory,
                                            location = composerLocation.trim().takeIf(String::isNotBlank),
                                            linkUrl = normalizedComposerLink(),
                                            allowComments = composerAllowComments,
                                            hideLikes = composerHideLikes,
                                            isDisappearing = composerTemporary,
                                            clientRequestId = composerRequestId,
                                        )
                                    }
                                        .onSuccess {
                                            composer = ""
                                            selectedTags = emptyList()
                                            composerLocation = ""
                                            composerLink = ""
                                            composerAllowComments = true
                                            composerHideLikes = false
                                            composerTemporary = false
                                            composerRequestId = UUID.randomUUID().toString()
                                            reload()
                                        }
                                        .onFailure { error = it.message }
                                }
                            },
                            enabled = composer.isNotBlank() && composerLinkValid &&
                                desktopMarketWarning == null &&
                                BlinkSmartTags.allTags(composer, selectedTags).size <= BlinkSmartTags.MAX_TAGS,
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Post")
                        }
                        OutlinedButton(
                            onClick = { scope.launch { reload() } },
                            enabled = !loading
                        ) {
                            if (loading) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Rounded.Refresh, contentDescription = null)
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(if (loading) "Refreshing" else "Refresh")
                        }
                    }
                }
            }
        }
        item(key = "home_feed_filter") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("All", "Photos", "Polls").forEach { option ->
                    FilterChip(
                        selected = feedFilter == option,
                        onClick = { feedFilter = option },
                        label = { Text(if (option == "All") "All posts" else option) }
                    )
                }
            }
        }
        error?.let { item { InlineError(it) } }
        if (feedFilter == "Polls" && pollMetadataUnavailable) {
            item(key = "poll_metadata_warning") {
                Column {
                    Text("Poll filtering is temporarily unavailable. Refresh to retry.",
                        color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { scope.launch { reload() } }) { Text("Retry poll lookup") }
                }
            }
        }
        if (loading && posts.isEmpty()) item { LoadingRow() }
        if (!loading && posts.isEmpty() && giveawayDiscovery.isEmpty()) item { EmptyState("No posts are available yet.") }
        if (!loading && posts.isNotEmpty() && visiblePosts.isEmpty() &&
            !(feedFilter == "Polls" && pollMetadataUnavailable)) {
            item(key = "home_filtered_empty") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("No $feedFilter posts in the pages checked", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { feedFilter = "All" }) { Text("Show all") }
                        if (hasMorePosts && !loadingMorePosts) {
                            TextButton(onClick = { scope.launch { loadMorePosts() } }) { Text("Load more matching posts") }
                        }
                    }
                }
            }
        }
        items(homeFeedRows, key = { it.key }) { row ->
            when (row) {
                is DesktopHomeFeedRow.Post -> {
                    val post = row.post
                    DesktopFeedPostCard(
                post = post,
                viewClient = state.client,
                onLike = {
                    val beforeLiked = post.isLiked
                    val beforeCount = post.likeCount
                    val optimisticLiked = !beforeLiked
                    val optimisticCount = (beforeCount + if (optimisticLiked) 1 else -1).coerceAtLeast(0)
                    posts = posts.map {
                        if (it.id == post.id) {
                            it.copy(isLiked = optimisticLiked, likeCount = optimisticCount)
                        } else {
                            it
                        }
                    }
                    scope.launch {
                        val actual = runCatching { state.client.toggleLike(post.id) }.getOrNull()
                        if (actual == null) {
                            posts = posts.map {
                                if (it.id == post.id) it.copy(isLiked = beforeLiked, likeCount = beforeCount) else it
                            }
                            error = "Couldn't update like. A Like used to claim a Giveaway reward cannot be removed."
                        } else if (actual != optimisticLiked) {
                            posts = posts.map {
                                if (it.id == post.id) {
                                    it.copy(
                                        isLiked = actual,
                                        likeCount = if (actual == beforeLiked) beforeCount else optimisticCount,
                                    )
                                } else {
                                    it
                                }
                            }
                        }
                    }
                },
                onBookmark = {
                    val before = post.isBookmarked
                    val optimistic = !before
                    posts = posts.map {
                        if (it.id == post.id) it.copy(isBookmarked = optimistic) else it
                    }
                    scope.launch {
                        val actual = runCatching { state.client.toggleBookmark(post.id) }.getOrNull()
                        if (actual == null) {
                            posts = posts.map {
                                if (it.id == post.id) it.copy(isBookmarked = before) else it
                            }
                            error = "Couldn't update saved post."
                        } else if (actual != optimistic) {
                            posts = posts.map {
                                if (it.id == post.id) it.copy(isBookmarked = actual) else it
                            }
                        }
                    }
                },
                onRepost = {
                    val beforeReposted = post.isRepostedByMe
                    val beforeCount = post.repostCount
                    val optimisticReposted = !beforeReposted
                    val optimisticCount = (beforeCount + if (optimisticReposted) 1 else -1).coerceAtLeast(0)
                    posts = posts.map {
                        if (it.id == post.id) {
                            it.copy(isRepostedByMe = optimisticReposted, repostCount = optimisticCount)
                        } else {
                            it
                        }
                    }
                    scope.launch {
                        val result = runCatching { state.client.toggleRepost(post.id) }.getOrNull()
                        if (result == null) {
                            posts = posts.map {
                                if (it.id == post.id) {
                                    it.copy(isRepostedByMe = beforeReposted, repostCount = beforeCount)
                                } else {
                                    it
                                }
                            }
                            error = "Couldn't update repost."
                        } else {
                            posts = posts.map {
                                if (it.id == post.id) {
                                    it.copy(isRepostedByMe = result.first, repostCount = result.second)
                                } else {
                                    it
                                }
                            }
                        }
                    }
                },
                onComments = { commentsFor = if (commentsFor == post.id) null else post.id },
                onOpenPost = { postDetailsId = post.id },
                onCopyLink = {
                    DesktopShareLinkManager.copyToClipboard(post.id, post.isReel)
                },
                xFeedStyle = true,
            )
                    if (commentsFor == post.id) DesktopCommentsPanel(state, post.id)
                }
                is DesktopHomeFeedRow.Giveaway -> {
                    val item = row.item
                    val creatorId = item.optString("creator_id")
                    DesktopGiveawayDiscoveryCard(
                        item = item,
                        followBusy = pendingGiveawayFollowId == creatorId,
                        onFollow = {
                            if (creatorId.isNotBlank() && pendingGiveawayFollowId == null) {
                                pendingGiveawayFollowId = creatorId
                                scope.launch {
                                    runCatching { giveawayRpc.followDropCreator(creatorId) }
                                        .onSuccess {
                                            giveawayDiscovery = giveawayDiscovery.map { existing ->
                                                if (existing.optString("creator_id") == creatorId) {
                                                    JSONObject(existing.toString()).put("is_following", true)
                                                } else existing
                                            }
                                        }
                                        .onFailure { error = it.message ?: "Couldn't follow this creator." }
                                    pendingGiveawayFollowId = null
                                }
                            }
                        },
                        onOpen = { state.selectedGiveawayId = item.optString("drop_id"); state.selectedRoute = "giveaway" },
                    )
                }
            }
        }
        if (loadingMorePosts) item(key = "home_more_loading") {
            LoadingRow()
        }
        if (hasMorePosts && !loadingMorePosts && !loading && posts.isNotEmpty()) {
            item(key = "home_more_retry") {
                TextButton(onClick = { scope.launch { loadMorePosts() } }) {
                    Text("Load more posts")
                }
            }
        } else if (!hasMorePosts && posts.isNotEmpty()) {
            item(key = "home_feed_end") {
                Text(
                    "You're all caught up",
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
    if (referenceComposerOpen) key(state.session?.userId) {
        DesktopCreatePostDialog(state,
            onDismiss = { referenceComposerOpen = false },
            onPublished = { scope.launch { reload() } })
    }
    posts.firstOrNull { it.id == postDetailsId }?.let { selected ->
        DesktopPostDetailsDialog(
            state = state,
            post = selected,
            onClose = { postDetailsId = null },
            onLike = { scope.launch { runCatching { state.client.toggleLike(selected.id) }; reload() } },
            onBookmark = { scope.launch { runCatching { state.client.toggleBookmark(selected.id) }; reload() } },
            onRepost = { scope.launch { runCatching { state.client.toggleRepost(selected.id) }; reload() } },
        )
    }
}

/** Desktop equivalent of the full-post destination; Home list scroll remains unchanged. */
@Composable
private fun DesktopPostDetailsDialog(
    state: DesktopAppState,
    post: DesktopFeedPost,
    onClose: () -> Unit,
    onLike: () -> Unit,
    onBookmark: () -> Unit,
    onRepost: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Post", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.width(680.dp).heightIn(max = 720.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                DesktopFeedPostCard(
                    post = post,
                    viewClient = state.client,
                    onLike = onLike,
                    onBookmark = onBookmark,
                    onRepost = onRepost,
                    onComments = {},
                    onCopyLink = { DesktopShareLinkManager.copyToClipboard(post.id, post.isReel) },
                    xFeedStyle = false,
                )
                DesktopCommentsPanel(state, post.id)
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}

@Composable
internal fun DesktopCommentsPanel(state: DesktopAppState, postId: String) {
    var comments by remember(postId) { mutableStateOf<List<DesktopComment>>(emptyList()) }
    var draft by remember(postId) { mutableStateOf("") }
    var loading by remember(postId) { mutableStateOf(true) }
    val scope = rememberCoroutineScope()

    suspend fun reload() {
        loading = true
        comments = runCatching { state.client.fetchComments(postId) }.getOrDefault(emptyList())
        loading = false
    }
    LaunchedEffect(postId) { reload() }

    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Comments", fontWeight = FontWeight.Bold)
            if (loading) LoadingRow()
            comments.forEach { comment ->
                DesktopPremiumCommentSurface(
                    premiumStyleId = comment.premiumStyleId,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = if (comment.parentCommentId == null) 0.dp else 44.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(if (comment.premiumStyleId.isNullOrBlank()) 0.dp else 13.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AvatarInitial(comment.authorName)
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(comment.authorName, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                if (comment.authorVerified) {
                                    Spacer(Modifier.width(4.dp))
                                    Icon(Icons.Rounded.Verified, contentDescription = "Verified", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(15.dp))
                                }
                            }
                            Text(comment.content, fontSize = 13.sp)
                            DesktopRichLinkPreview(comment.content, compact = true)
                        }
                    }
                }
            }
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("Write a comment") },
                trailingIcon = {
                    Button(
                        onClick = {
                            scope.launch {
                                runCatching { state.client.addComment(postId, draft) }
                                    .onSuccess { draft = ""; reload() }
                            }
                        },
                        enabled = draft.isNotBlank(),
                    ) { Text("Send") }
                },
            )
        }
    }
}

@Composable
private fun DesktopReelPlayer(
    postId: String,
    videoUrl: String,
    client: DesktopSupabaseClient?,
    trackReel: Boolean = true,
    modifier: Modifier = Modifier,
    height: androidx.compose.ui.unit.Dp = 320.dp,
) {
    val playerState = rememberVideoPlayerState()
    var watchedMs by remember(postId, videoUrl) { mutableStateOf(0L) }
    var playbackSessionId by remember(postId, videoUrl) { mutableStateOf(UUID.randomUUID()) }

    fun flushWatchSample() {
        val sampleMs = watchedMs
        val durationMs = playerState.metadata.duration?.toLong() ?: 0L
        if (client == null || !trackReel || sampleMs < 250L || durationMs < 1_000L) return
        watchedMs = 0L
        val sessionId = playbackSessionId
        playbackSessionId = UUID.randomUUID()
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                client.recordReelEngagement(
                    postId = postId,
                    watchedMs = sampleMs,
                    durationMs = durationMs,
                    completed = sampleMs >= durationMs * 0.90,
                    rewatched = sampleMs >= durationMs * 1.05,
                )
            }
        }
    }

    LaunchedEffect(videoUrl) {
        runCatching { playerState.openUri(videoUrl, InitialPlayerState.PAUSE) }
    }
    LaunchedEffect(playerState.isPlaying, playerState.isLoading) {
        if (playerState.isPlaying && !playerState.isLoading) {
            var lastTick = System.nanoTime()
            while (playerState.isPlaying && !playerState.isLoading) {
                delay(250L)
                val now = System.nanoTime()
                if (playerState.isPlaying && !playerState.isLoading) {
                    watchedMs += ((now - lastTick) / 1_000_000L).coerceIn(0L, 1_000L)
                }
                lastTick = now
            }
        } else {
            flushWatchSample()
        }
    }
    DisposableEffect(postId, videoUrl) {
        onDispose {
            flushWatchSample()
            playerState.stop()
        }
    }

    Surface(
        modifier = modifier.height(height),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            VideoPlayerSurface(playerState = playerState, modifier = Modifier.fillMaxSize())
            if (playerState.isLoading) CircularProgressIndicator()
            if (playerState.error != null) {
                Text(
                    "Video could not be played",
                    modifier = Modifier.align(Alignment.Center).padding(16.dp),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            TextButton(
                onClick = {
                    if (playerState.isPlaying) playerState.pause() else playerState.play()
                },
                modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp),
            ) {
                Text(if (playerState.isPlaying) "Pause" else "Play")
            }
        }
    }
}

@Composable
fun ReelsScreen(state: DesktopAppState) {
    var reels by remember { mutableStateOf<List<DesktopFeedPost>>(emptyList()) }
    var featured by remember { mutableStateOf<List<DesktopFeaturedReel>>(emptyList()) }
    var featuredIndex by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reelToShare by remember { mutableStateOf<DesktopFeedPost?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun reloadReels() {
        if (loading && reels.isNotEmpty()) return
        loading = true
        try {
            reels = state.client.fetchFeed(reelsOnly = true).distinctBy { it.id }
            error = null
        } catch (cause: Exception) {
            error = cause.message ?: "Could not refresh Reels."
        } finally {
            loading = false
        }
    }

    LaunchedEffect(Unit) {
        reloadReels()
        // The ranked cohort is server controlled and shared with Android.
        while (true) {
            featured = state.client.featuredReels12h()
            if (featuredIndex >= featured.size) featuredIndex = 0
            delay(60_000L)
        }
    }
    LaunchedEffect(featured.size) {
        while (featured.size > 1) {
            delay(4_000L)
            featuredIndex = (featuredIndex + 1) % featured.size
        }
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                ScreenHeader("Reels", "Short videos from the same Blinkng feed")
                OutlinedButton(onClick = { scope.launch { reloadReels() } }, enabled = !loading) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(if (loading) "Refreshing" else "Refresh")
                }
            }
        }
        if (featured.isNotEmpty()) item(key = "top_reels_carousel") {
            val top = featured[featuredIndex.coerceIn(0, featured.lastIndex)]
            val topPost = reels.firstOrNull { it.id == top.id }
            Surface(shape = RoundedCornerShape(18.dp), color = Color(0xFF2C113E)) {
                Box(
                    modifier = Modifier.fillMaxWidth().height(190.dp)
                        .then(if (topPost != null) Modifier.trackDesktopContentExposure(
                            state.client, top.id, desktopDisplayedViewCount(top.id, topPost.viewCount)
                        ) else Modifier)
                        .clickable {
                        runCatching {
                            Desktop.getDesktop().browse(URI(DesktopShareLinkManager.generate(top.id, true)))
                        }
                    }
                ) {
                    AsyncImage(
                        model = top.coverUrl.ifBlank { top.avatarUrl },
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxHeight().fillMaxWidth(.54f).align(Alignment.CenterEnd)
                    )
                    Box(Modifier.fillMaxSize().background(
                        androidx.compose.ui.graphics.Brush.horizontalGradient(
                            listOf(Color(0xFF220C33), Color(0xCC34164A), Color.Transparent)
                        )
                    ))
                    Column(
                        Modifier.fillMaxWidth(.62f).padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AsyncImage(
                                model = top.avatarUrl, contentDescription = null,
                                modifier = Modifier.size(35.dp).clip(CircleShape),
                                contentScale = ContentScale.Crop
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(top.author, color = Color.White, fontWeight = FontWeight.Bold)
                        }
                        Text("🔥 Top Reel · 12h", color = Color.White, fontSize = 12.sp)
                        Text(top.caption.ifBlank { "Featured Reel" }.take(75),
                            color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Black,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("${top.viewsInWindow} views", color = Color.White, fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            featured.forEachIndexed { index, _ ->
                                Box(Modifier.size(if (index == featuredIndex) 8.dp else 6.dp)
                                    .clip(CircleShape).background(if (index == featuredIndex)
                                        Color(0xFFAA72FF) else Color.LightGray))
                            }
                        }
                    }
                }
            }
        }
        error?.let { item { InlineError(it) } }
        if (loading && reels.isEmpty()) item { LoadingRow() }
        if (!loading && reels.isEmpty()) item { EmptyState("No reels are available yet.") }
        items(reels, key = { it.id }) { reel ->
            val displayedViewCount = desktopDisplayedViewCount(reel.id, reel.viewCount)
            Surface(
                modifier = Modifier.trackDesktopContentExposure(state.client, reel.id, displayedViewCount),
                shape = RoundedCornerShape(22.dp), tonalElevation = 2.dp
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    VerifiedName(reel.authorName, reel.authorVerified)
                    reel.caption?.takeIf(String::isNotBlank)?.let {
                        Text(it)
                        DesktopRichLinkPreview(
                            listOfNotNull(it, reel.linkUrl).joinToString(" "), compact = true
                        )
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth().height(320.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        if (!reel.videoUrl.isNullOrBlank()) {
                            DesktopReelPlayer(
                                postId = reel.id,
                                videoUrl = reel.videoUrl.orEmpty(),
                                client = state.client,
                                modifier = Modifier.fillMaxSize(),
                                height = 320.dp,
                            )
                        } else {
                            Box(contentAlignment = Alignment.Center) {
                                Text("Reel video is unavailable", modifier = Modifier.padding(24.dp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    Text("${displayedViewCount} views • ${reel.likeCount} likes • ${reel.commentCount} comments", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(
                        onClick = { reelToShare = reel },
                    ) {
                        Text("Share Reel")
                    }
                }
            }
        }
    }
    reelToShare?.let { reel ->
        DesktopBlinkShareDialog(
            state = state,
            postId = reel.id,
            isReel = true,
            onDismiss = { reelToShare = null }
        )
    }
}

@Composable
fun SearchScreen(state: DesktopAppState) {
    var query by remember { mutableStateOf(state.globalSearch) }
    var results by remember { mutableStateOf(DesktopSearchResults(emptyList(), emptyList())) }
    var trendingTags by remember { mutableStateOf<List<String>>(emptyList()) }
    var showMoreTrending by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var selectedProfile by remember { mutableStateOf<DesktopProfile?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun searchNow() {
        val clean = query.trim()
        state.globalSearch = clean
        if (clean.isBlank()) {
            results = DesktopSearchResults(emptyList(), emptyList())
            return
        }
        loading = true
        results = runCatching { state.client.search(clean) }.getOrDefault(DesktopSearchResults(emptyList(), emptyList()))
        loading = false
    }

    LaunchedEffect(Unit) {
        trendingTags = state.client.trendingTags(
            runCatching { state.client.fetchProfile().university }.getOrNull(), 40
        )
    }
    LaunchedEffect(state.globalSearch) {
        if (state.globalSearch.isNotBlank()) {
            query = state.globalSearch
            searchNow()
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { ScreenHeader("Search", "Find people, posts and hashtags") }
        if (trendingTags.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("🔥 Trending now", fontWeight = FontWeight.Bold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        items(trendingTags.take(if (showMoreTrending) 40 else 7)) { tag ->
                            AssistChip(
                                onClick = { query = "#$tag"; scope.launch { searchNow() } },
                                label = { Text("#$tag") }
                            )
                        }
                    }
                    if (trendingTags.size > 7) TextButton(onClick = { showMoreTrending = !showMoreTrending }) {
                        Text(if (showMoreTrending) "Show less" else "See more")
                    }
                }
            }
        }
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    Button(onClick = { scope.launch { searchNow() } }, enabled = query.isNotBlank()) { Text("Search") }
                },
                placeholder = { Text("Search Blinkng") },
            )
        }
        if (loading) item { LoadingRow() }
        if (results.profiles.isNotEmpty()) {
            item { SectionTitle("People") }
            items(results.profiles, key = { "profile-${it.id}" }) { profile ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    tonalElevation = 1.dp,
                    modifier = Modifier.clickable { selectedProfile = profile },
                ) {
                    Row(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        PresenceAvatar(profile.fullName, profile.isOnline)
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            VerifiedName(profile.fullName, profile.isVerificationActive)
                            Text("@${profile.username} • ${profile.university ?: "Blinkng"}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                desktopPresenceStatus(profile.isOnline, profile.lastSeenAt),
                                fontSize = 10.sp,
                                color = if (profile.isOnline) Color(BlinkDesignTokens.Semantic.Success) else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = { selectedProfile = profile }) { Text("View") }
                    }
                }
            }
        }
        if (results.posts.isNotEmpty()) {
            item { SectionTitle("Posts") }
            items(results.posts, key = { "post-${it.id}" }) { post ->
                DesktopFeedPostCard(
                    post = post,
                    viewClient = state.client,
                    onLike = {
                        val beforeLiked = post.isLiked
                        val beforeCount = post.likeCount
                        val optimisticLiked = !beforeLiked
                        val optimisticCount = (beforeCount + if (optimisticLiked) 1 else -1).coerceAtLeast(0)
                        results = results.copy(
                            posts = results.posts.map {
                                if (it.id == post.id) it.copy(isLiked = optimisticLiked, likeCount = optimisticCount) else it
                            }
                        )
                        scope.launch {
                            val actual = runCatching { state.client.toggleLike(post.id) }.getOrNull()
                            if (actual == null) {
                                results = results.copy(
                                    posts = results.posts.map {
                                        if (it.id == post.id) it.copy(isLiked = beforeLiked, likeCount = beforeCount) else it
                                    }
                                )
                            }
                        }
                    },
                    onBookmark = {
                        val before = post.isBookmarked
                        val optimistic = !before
                        results = results.copy(
                            posts = results.posts.map {
                                if (it.id == post.id) it.copy(isBookmarked = optimistic) else it
                            }
                        )
                        scope.launch {
                            val actual = runCatching { state.client.toggleBookmark(post.id) }.getOrNull()
                            if (actual == null) {
                                results = results.copy(
                                    posts = results.posts.map {
                                        if (it.id == post.id) it.copy(isBookmarked = before) else it
                                    }
                                )
                            }
                        }
                    },
                    onRepost = {
                        val beforeReposted = post.isRepostedByMe
                        val beforeCount = post.repostCount
                        val optimisticReposted = !beforeReposted
                        val optimisticCount = (beforeCount + if (optimisticReposted) 1 else -1).coerceAtLeast(0)
                        results = results.copy(
                            posts = results.posts.map {
                                if (it.id == post.id) {
                                    it.copy(isRepostedByMe = optimisticReposted, repostCount = optimisticCount)
                                } else {
                                    it
                                }
                            }
                        )
                        scope.launch {
                            val actual = runCatching { state.client.toggleRepost(post.id) }.getOrNull()
                            results = results.copy(
                                posts = results.posts.map {
                                    if (it.id != post.id) {
                                        it
                                    } else if (actual == null) {
                                        it.copy(isRepostedByMe = beforeReposted, repostCount = beforeCount)
                                    } else {
                                        it.copy(isRepostedByMe = actual.first, repostCount = actual.second)
                                    }
                                }
                            )
                        }
                    },
                    onComments = {},
                    onCopyLink = {
                        DesktopShareLinkManager.copyToClipboard(post.id, post.isReel)
                    },
                )
            }
        }
        if (!loading && query.isNotBlank() && results.profiles.isEmpty() && results.posts.isEmpty()) {
            item { EmptyState("No results for “$query”.") }
        }
    }

    selectedProfile?.let { profile ->
        DesktopUserProfileDialog(
            state = state,
            initialProfile = profile,
            onDismiss = { selectedProfile = null },
        )
    }
}

@Composable
fun NotificationsScreen(state: DesktopAppState) {
    val accountId = state.session?.userId.orEmpty()
    var notifications by remember(accountId) { mutableStateOf<List<DesktopNotification>>(emptyList()) }
    var savedUpdates by remember(accountId) { mutableStateOf(DesktopOfflineUpdatesCache.read(accountId)) }
    var showSavedUpdates by remember(accountId) { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("All") }
    var unreadOnly by remember { mutableStateOf(false) }
    var newestFirst by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()

    suspend fun reload() {
        loading = true
        runCatching { state.client.fetchNotifications() }
            .onSuccess {
                notifications = it
                loadError = false
                DesktopOfflineUpdatesCache.recordFromServer(accountId, it)
                savedUpdates = DesktopOfflineUpdatesCache.read(accountId)
            }
            .onFailure { loadError = true } // Preserve last known good activity on offline errors.
        loading = false
    }

    // Never reuse another signed-in user's notification cache.
    LaunchedEffect(state.profile?.id) {
        notifications = emptyList()
        query = ""
        category = "All"
        reload()
    }

    val visible = remember(notifications, query, category, unreadOnly, newestFirst) {
        val filtered = notifications.filter { item ->
            val type = item.type.lowercase()
            val target = item.targetType.orEmpty().lowercase()
            val text = item.text.lowercase()
            val matchesCategory = when (category) {
                "Mentions" -> "mention" in type || "mention" in text
                "Comments" -> "comment" in type || "reply" in type || "comment" in text || "replied" in text
                "Follows" -> "follow" in type || "follow" in text
                "Market" -> "market" in type || "market" in target || "order" in type
                "Reels" -> "reel" in type || "reel" in target || "reel" in text
                "Stories" -> "story" in type || "story" in target || "story" in text
                "Rewards" -> "coin" in type || "reward" in type || "coin" in text || "reward" in text
                "BLINK" -> type in setOf("system", "admin", "security") || target == "notification"
                else -> true
            }
            val matchesSearch = query.isBlank() ||
                item.text.contains(query, ignoreCase = true) ||
                item.subText.orEmpty().contains(query, ignoreCase = true)
            matchesCategory && matchesSearch && (!unreadOnly || !item.isRead)
        }
        if (newestFirst) filtered.sortedByDescending { it.createdAt }
        else filtered.sortedBy { it.createdAt }
    }

    if (showSavedUpdates) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                ScreenHeader("Saved Updates", "Official announcements previously received on this computer")
                OutlinedButton(onClick = { showSavedUpdates = false }) { Text("Back to live notifications") }
            }
            if (savedUpdates.isEmpty()) {
                item { Text("No official announcements saved yet.") }
            }
            items(savedUpdates, key = { it.id }) { item ->
                Surface(shape = RoundedCornerShape(16.dp), tonalElevation = 1.dp) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(item.title, fontWeight = FontWeight.Bold)
                        Text(item.message)
                        Text(item.publishedAt.replace('T', ' ').take(16), fontSize = 11.sp)
                    }
                }
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            ScreenHeader("Notifications", "Activity, messages and official updates")
            OutlinedButton(onClick = {
                savedUpdates = DesktopOfflineUpdatesCache.read(accountId)
                showSavedUpdates = true
            }) { Text("Saved Updates") }
        }
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Search notifications") },
                singleLine = true
            )
        }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf("All", "Mentions", "Comments", "Follows", "Market", "Reels", "Stories", "Rewards", "BLINK")) { option ->
                    FilterChip(
                        selected = category == option,
                        onClick = { category = option },
                        label = { Text(option) }
                    )
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { unreadOnly = !unreadOnly }) {
                    Text(if (unreadOnly) "Show all" else "Unread only")
                }
                TextButton(onClick = { newestFirst = !newestFirst }) {
                    Text(if (newestFirst) "Newest first" else "Oldest first")
                }
                TextButton(onClick = {
                    scope.launch {
                        val unread = notifications.filterNot { it.isRead }
                        for (item in unread) {
                            runCatching { state.client.markNotificationRead(item.id) }
                                .onSuccess {
                                    notifications = notifications.map { row ->
                                        if (row.id == item.id) row.copy(isRead = true) else row
                                    }
                                }
                                .onFailure { loadError = true }
                        }
                    }
                }) {
                    Text("Read all")
                }
                TextButton(onClick = { scope.launch { reload() } }) { Text("Refresh") }
            }
        }
        if (loading) item { LoadingRow() }
        if (loadError) item {
            Text(
                "Couldn't refresh notifications. Showing the last available activity.",
                color = MaterialTheme.colorScheme.error
            )
        }
        if (!loading && visible.isEmpty()) item {
            EmptyState(if (query.isNotBlank() || unreadOnly || category != "All") "No matching notifications." else "You're all caught up.")
        }
        items(visible, key = { it.id }) { item ->
            Surface(
                modifier = Modifier.fillMaxWidth().clickable {
                    if (!item.isRead) scope.launch {
                        runCatching { state.client.markNotificationRead(item.id) }
                            .onSuccess {
                                notifications = notifications.map { row ->
                                    if (row.id == item.id) row.copy(isRead = true) else row
                                }
                            }
                    }
                    if (item.targetType.equals("contest", ignoreCase = true)) {
                        state.selectedRoute = "connect"
                    }
                    if (item.targetType.orEmpty().lowercase() in
                        setOf("broadcast", "announcement", "campaign", "promo", "promotion")) {
                        state.selectedBroadcastId = item.targetId
                        state.selectedRoute = "broadcasts"
                    }
                },
                shape = RoundedCornerShape(16.dp),
                tonalElevation = if (item.isRead) 0.dp else 3.dp,
            ) {
                Row(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier.size(10.dp).clip(CircleShape).background(
                            if (item.isRead) MaterialTheme.colorScheme.outlineVariant else MaterialTheme.colorScheme.onSurface,
                        ),
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.text, fontWeight = if (item.isRead) FontWeight.Normal else FontWeight.Bold)
                        item.subText?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Text(formatTime(item.createdAt), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
fun MarketplaceScreen(state: DesktopAppState) {
    var itemsList by remember { mutableStateOf<List<DesktopMarketItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var showCreate by remember { mutableStateOf(false) }
    var showSellerEnrollment by remember { mutableStateOf(false) }
    var sellerReady by remember { mutableStateOf(false) }
    var sellerStore by remember { mutableStateOf("") }
    var sellerPhone by remember { mutableStateOf("") }
    var sellerWhatsapp by remember { mutableStateOf("") }
    var sellerState by remember { mutableStateOf("") }
    var sellerCity by remember { mutableStateOf("") }
    var sellerUniversity by remember { mutableStateOf(state.profile?.university.orEmpty()) }
    var sellerKind by remember { mutableStateOf("individual") }
    var sellerDescription by remember { mutableStateOf("") }
    var sellerCategory by remember { mutableStateOf("Books & Study Materials") }
    var sellerDelivery by remember { mutableStateOf(false) }
    var sellerPickup by remember { mutableStateOf(true) }
    var marketDashboard by remember { mutableStateOf<org.json.JSONObject?>(null) }
    var marketOffers by remember { mutableStateOf<List<org.json.JSONObject>>(emptyList()) }
    var marketOrders by remember(state.profile?.id) { mutableStateOf<List<org.json.JSONObject>>(emptyList()) }
    var marketOrdersLoading by remember(state.profile?.id) { mutableStateOf(true) }
    var marketOrdersError by remember(state.profile?.id) { mutableStateOf<String?>(null) }
    var marketOrdersExpanded by remember(state.profile?.id) { mutableStateOf(false) }
    var disputeTarget by remember(state.profile?.id) { mutableStateOf<String?>(null) }
    var disputeReason by remember(state.profile?.id) { mutableStateOf("") }
    var disputeDetails by remember(state.profile?.id) { mutableStateOf("") }
    var disputeBusy by remember(state.profile?.id) { mutableStateOf(false) }
    var disputeError by remember(state.profile?.id) { mutableStateOf<String?>(null) }
    var disputeFeedback by remember(state.profile?.id) { mutableStateOf<String?>(null) }

    var marketOfferAmounts by remember { mutableStateOf<Map<String,String>>(emptyMap()) }
    var marketOfferError by remember { mutableStateOf<String?>(null) }
    var marketCheckoutEnabled by remember { mutableStateOf(false) }
    var marketCheckoutBusy by remember { mutableStateOf(false) }
    var marketCheckoutNotice by remember { mutableStateOf<String?>(null) }
    var pendingMarketReference by remember { mutableStateOf<String?>(null) }
    var sellerSubmitting by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }
    var marketImagePath by remember { mutableStateOf("") }
    var marketImageToEdit by remember { mutableStateOf<java.io.File?>(null) }
    var marketVideoPath by remember { mutableStateOf("") }
    val listingContactOptions = remember { mutableStateListOf(MarketContactChannel.BLINK_CHAT) }
    var listingContactPhone by remember { mutableStateOf("") }
    var listingContactWhatsapp by remember { mutableStateOf("") }
    var marketContactNotice by remember { mutableStateOf<String?>(null) }
    var showListingPreview by remember { mutableStateOf(false) }
    var description by remember { mutableStateOf("") }
    var price by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("Other") }
    var error by remember { mutableStateOf<String?>(null) }
    var marketError by remember { mutableStateOf<String?>(null) }
    var marketQuery by remember { mutableStateOf("") }
    var marketCategory by remember { mutableStateOf("All Categories") }
    var marketSort by remember { mutableStateOf("recommended") }
    var minPriceText by remember { mutableStateOf("") }
    var maxPriceText by remember { mutableStateOf("") }
    var marketSavedOnly by remember { mutableStateOf(false) }
    var marketMyCampusOnly by remember { mutableStateOf(!state.profile?.university.isNullOrBlank()) }
    var marketVerifiedOnly by remember { mutableStateOf(false) }
    var refreshRevision by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    suspend fun reloadMarketOrders() {
        marketOrdersLoading = true
        runCatching { state.client.fetchMyMarketOrders() }
            .onSuccess {
                marketOrders = it
                marketOrdersError = null
            }
            .onFailure {
                marketOrdersError = "Could not load orders. Check your connection and retry."
            }
        marketOrdersLoading = false
    }
    marketImageToEdit?.let { source ->
        DesktopUniversalPhotoEditor(
            sourceFile = source,
            onEdited = { result ->
                marketImagePath = result.absolutePath
                marketImageToEdit = null
            },
            onDismiss = { marketImageToEdit = null }
        )
    }
    LaunchedEffect(state.client, state.profile?.id) {
        marketCheckoutEnabled = runCatching {
            DesktopRpcActions(state.client).getEconomyStatus().optBoolean("cash_checkout_enabled", false)
        }.getOrDefault(false)
        sellerReady = runCatching { state.client.canPublishMarketItems() }.getOrDefault(false)
        if (sellerReady) marketDashboard = runCatching { state.client.getMyMarketDashboard() }.getOrNull()
        marketOffers = runCatching { state.client.fetchMarketOffers() }.getOrDefault(emptyList())
        if (state.profile != null) reloadMarketOrders() else marketOrdersLoading = false
    }

    LaunchedEffect(state.client, marketQuery, marketCategory, marketSort, minPriceText, maxPriceText, marketSavedOnly, marketVerifiedOnly, marketMyCampusOnly, refreshRevision) {
        val min = minPriceText.toLongOrNull()
        val max = maxPriceText.toLongOrNull()
        if (min != null && max != null && min > max) {
            marketError = "Minimum price cannot exceed maximum price."
            loading = false
            return@LaunchedEffect
        }
        delay(350)
        loading = true
        marketError = null
        runCatching {
            state.client.fetchMarketplace(
                query = marketQuery,
                category = marketCategory,
                sort = marketSort,
                minPrice = min,
                maxPrice = max,
                savedOnly = marketSavedOnly,
                verifiedOnly = marketVerifiedOnly,
                university = state.profile?.university?.takeIf { marketMyCampusOnly && it.isNotBlank() }
            )
        }.onSuccess { itemsList = com.blinkng.shared.MarketTrustPolicy.diversify(it) { listing -> listing.sellerId ?: listing.sellerUsername } }
            .onFailure { marketError = it.message ?: "Unable to load Market listings." }
        loading = false
    }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ScreenHeader("Marketplace", "Real campus listings")
                    Text("Find what your campus is looking for.", fontSize = 24.sp, fontWeight = FontWeight.Black)
                    Text("Browse sellers, compare prices, and message directly on BLINK.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Button(onClick = {
                    if (sellerReady) showCreate = !showCreate else showSellerEnrollment = !showSellerEnrollment
                }) { Text(if (showCreate || showSellerEnrollment) "Close" else "Sell item") }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = marketQuery,
                    onValueChange = { marketQuery = it.take(80) },
                    label = { Text("Search Marketplace") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = minPriceText,
                        onValueChange = { minPriceText = it.filter(Char::isDigit).take(12) },
                        label = { Text("Min ₦") },
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = maxPriceText,
                        onValueChange = { maxPriceText = it.filter(Char::isDigit).take(12) },
                        label = { Text("Max ₦") },
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(listOf("All Categories", "Phones & Tablets", "Laptops & Computers", "Electronics", "Books & Study Materials", "Food & Groceries")) { option ->
                        FilterChip(
                            selected = marketCategory == option,
                            onClick = { marketCategory = option },
                            label = { Text(option) }
                        )
                    }
                }
                if (!state.profile?.university.isNullOrBlank()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = marketMyCampusOnly,
                            onClick = { marketMyCampusOnly = true },
                            label = { Text("My University") }
                        )
                        FilterChip(
                            selected = !marketMyCampusOnly,
                            onClick = { marketMyCampusOnly = false },
                            label = { Text("All Universities") }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = marketSavedOnly, onCheckedChange = { marketSavedOnly = it })
                    Text("Saved only")
                    Checkbox(checked = marketVerifiedOnly, onCheckedChange = { marketVerifiedOnly = it })
                    Text("Verified sellers")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("recommended" to "Recommended", "newest" to "Newest", "price_low" to "Lowest price", "price_high" to "Highest price").forEach { (code, label) ->
                        FilterChip(selected = marketSort == code, onClick = { marketSort = code }, label = { Text(label) })
                    }
                    OutlinedButton(onClick = { refreshRevision++ }) { Text("Refresh") }
                }
            }
        }
        if (pendingMarketReference != null) {
            item {
                Surface(tonalElevation = 2.dp,shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text("Paystack Marketplace payment",
                            fontWeight = FontWeight.Bold)
                        Text("Return from Paystack to BLINK and verify your payment. " +
                            "A checkout redirect alone is not confirmation.")
                        Button(
                            enabled = !marketCheckoutBusy,
                            onClick = {
                                val reference = pendingMarketReference ?: return@Button
                                scope.launch {
                                    marketCheckoutBusy = true
                                    runCatching { state.client.verifyPaystackV2Checkout(reference) }
                                        .onSuccess { response ->
                                            marketCheckoutNotice = if (response.optString("status")=="fulfilled") {
                                                pendingMarketReference = null
                                                "Payment confirmed by BLINK."
                                            } else "Payment is still pending. Please try again after checkout."
                                        }.onFailure { marketCheckoutNotice = "Payment verification is unavailable." }
                                    marketCheckoutBusy = false
                                }
                            }
                        ) { Text("I've paid · Verify with Paystack") }
                        marketCheckoutNotice?.let { Text(it) }
                    }
                }
            }
        }
        if (state.profile != null) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("My Orders & Buyer Protection", fontWeight = FontWeight.Bold)
                        Text("BLINK does not hold payments or guarantee transactions.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (marketOrdersLoading) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text("Loading orders…")
                        }
                        marketOrdersError?.let {
                            Text(it, color = MaterialTheme.colorScheme.error)
                            TextButton(onClick = { scope.launch { reloadMarketOrders() } },
                                enabled = !marketOrdersLoading) { Text("Retry orders") }
                        }
                        disputeFeedback?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                        if (!marketOrdersLoading && marketOrdersError == null && marketOrders.isEmpty()) {
                            Text("No Market orders yet. Your orders will appear here when you buy.")
                        }
                        val visibleOrders = if (marketOrdersExpanded) marketOrders else marketOrders.take(12)
                        visibleOrders.forEach { order ->
                            Text("₦${order.optLong("total_price")} · ${order.optString("status")}",
                                fontWeight = FontWeight.SemiBold)
                            TextButton(onClick = {
                                disputeTarget = order.optString("id")
                                disputeError = null
                            }, enabled = order.optString("id").isNotBlank()) {
                                Text("Open a Dispute")
                            }
                            HorizontalDivider()
                        }
                        if (marketOrders.size > 12) {
                            TextButton(onClick = { marketOrdersExpanded = !marketOrdersExpanded }) {
                                Text(if (marketOrdersExpanded) "Show fewer orders"
                                    else "View all ${marketOrders.size} orders")
                            }
                        }
                    }
                }
            }
        }
        disputeTarget?.let { orderId ->
            item {
                AlertDialog(
                    onDismissRequest = { if (!disputeBusy) disputeTarget = null },
                    title = { Text("Order Dispute") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(disputeReason,
                                { disputeReason = it.take(200) }, label = { Text("Reason") },
                                enabled = !disputeBusy)
                            OutlinedTextField(disputeDetails,
                                { disputeDetails = it.take(2000) },
                                label = { Text("Explain what happened") },
                                enabled = !disputeBusy)
                            Text("BLINK will review your complaint. No refund or escrow is promised.")
                            disputeError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                            if (disputeBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    },
                    confirmButton = {
                        TextButton(
                            enabled = !disputeBusy && disputeReason.trim().length >= 8,
                            onClick = {
                                scope.launch {
                                    disputeBusy = true
                                    disputeError = null
                                    val submitted = runCatching {
                                        state.client.openMarketDispute(orderId, disputeReason.trim(), disputeDetails.trim())
                                    }.getOrDefault(false)
                                    if (submitted) {
                                        disputeTarget = null
                                        disputeReason = ""
                                        disputeDetails = ""
                                        disputeFeedback = "Dispute submitted for review."
                                        reloadMarketOrders()
                                    } else {
                                        disputeError = "Could not submit this dispute. Check the reason and retry."
                                    }
                                    disputeBusy = false
                                }
                            }
                        ) { Text(if (disputeBusy) "Submitting…" else "Submit") }
                    },
                    dismissButton = {
                        TextButton(onClick = { disputeTarget = null }, enabled = !disputeBusy) {
                            Text("Cancel")
                        }
                    }
                )
            }
        }

        if (marketOffers.isNotEmpty()) {
            item {
                Surface(shape=RoundedCornerShape(16.dp),tonalElevation=1.dp) {
                    Column(modifier=Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text("My Private Market Offers",fontWeight=FontWeight.Bold)
                        Text("Accepting an offer does not collect payment or guarantee a sale.")
                        marketOfferError?.let { InlineError(it) }
                        marketOffers.take(15).forEach { offer ->
                            val offerId=offer.optString("id")
                            val seller=offer.optString("seller_id")==state.profile?.id
                            val status=offer.optString("status")
                            Text("Offer ₦${offer.optLong("proposed_price")} · $status",fontWeight=FontWeight.SemiBold)
                            if (status in setOf("offered","countered")) {
                                if (seller) {
                                    OutlinedTextField(
                                        value=marketOfferAmounts[offerId].orEmpty(),
                                        onValueChange={v->marketOfferAmounts=marketOfferAmounts+(offerId to v.filter(Char::isDigit).take(12))},
                                        label={Text("Counter price ₦")},singleLine=true
                                    )
                                }
                                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                    if (seller || status=="countered") {
                                        TextButton(onClick={
                                            scope.launch {
                                                runCatching { state.client.respondMarketOffer(offerId,"accepted") }
                                                    .onFailure { marketOfferError=it.message }
                                                marketOffers=runCatching { state.client.fetchMarketOffers() }.getOrDefault(marketOffers)
                                            }
                                        }) { Text("Accept") }
                                    }
                                    if (seller) {
                                        TextButton(onClick={
                                            scope.launch {
                                                val amount=marketOfferAmounts[offerId]?.toLongOrNull()
                                                if (amount==null || amount<1) marketOfferError="Enter a valid counter price."
                                                else runCatching { state.client.respondMarketOffer(offerId,"countered",amount) }
                                                    .onFailure { marketOfferError=it.message }
                                                marketOffers=runCatching { state.client.fetchMarketOffers() }.getOrDefault(marketOffers)
                                            }
                                        }) { Text("Counter") }
                                    }
                                    TextButton(onClick={
                                        scope.launch {
                                            runCatching { state.client.respondMarketOffer(
                                                offerId,if(seller) "declined" else "cancelled") }
                                                .onFailure { marketOfferError=it.message }
                                            marketOffers=runCatching { state.client.fetchMarketOffers() }.getOrDefault(marketOffers)
                                        }
                                    }) { Text(if(seller) "Decline" else "Cancel") }
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        }

        if (sellerReady) {
            item {
                Surface(shape=RoundedCornerShape(14.dp),tonalElevation=1.dp) {
                    Column(modifier=Modifier.fillMaxWidth().padding(14.dp)) {
                        Text("Seller Dashboard",fontWeight=FontWeight.Bold)
                        if (marketDashboard == null) {
                            Text("Seller analytics unavailable until Market services are connected.")
                        } else {
                            Text("Products: ${marketDashboard?.optInt("products") ?: 0}  •  Views: ${marketDashboard?.optLong("views") ?: 0L}")
                            Text("Saves: ${marketDashboard?.optLong("saves") ?: 0L}  •  Inquiries: ${marketDashboard?.optInt("inquiries") ?: 0}")
                            Text("Completed: ${marketDashboard?.optInt("completed_orders") ?: 0}  •  Boosts: ${marketDashboard?.optInt("boosts") ?: 0}")
                        }
                        Text("Merchant approval is separate from your blue verification badge.",
                            color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (sellerReady &&
            state.profile?.isVerified == true &&
            state.profile?.verificationTier?.equals("GOLD", ignoreCase = true) == true &&
            (state.profile?.verificationExpiresAtMillis == 0L ||
                (state.profile?.verificationExpiresAtMillis ?: 0L) > System.currentTimeMillis())
        ) {
            item(key = "gold_merchant_pro") {
                DesktopMerchantProPanel(
                    sellerId = state.profile?.id.orEmpty(),
                    loadedMarketItems = itemsList
                )
            }
        }
        if (showSellerEnrollment) {
            item {
                Surface(shape = RoundedCornerShape(18.dp), tonalElevation = 2.dp) {
                    Column(modifier = Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Become a BLINK Seller — Free", fontWeight = FontWeight.Bold)
                        Text("Registration is free and requires an active Blue or Gold verification badge. Seller approval is a separate review; you can publish listings after your seller profile is approved.")
                        OutlinedTextField(sellerStore, { sellerStore = it.take(80) }, modifier = Modifier.fillMaxWidth(), label = { Text("Business / Store name") })
                        OutlinedTextField(sellerUniversity, { sellerUniversity = it.take(140) }, modifier = Modifier.fillMaxWidth(), label = { Text("University") })
                        OutlinedTextField(sellerState, { sellerState = it.take(100) }, modifier = Modifier.fillMaxWidth(), label = { Text("State") })
                        OutlinedTextField(sellerCity, { sellerCity = it.take(120) }, modifier = Modifier.fillMaxWidth(), label = { Text("Campus / City") })
                        OutlinedTextField(sellerPhone, { sellerPhone = it.filter(Char::isDigit).take(15) }, modifier = Modifier.fillMaxWidth(), label = { Text("Business phone") })
                        OutlinedTextField(sellerWhatsapp, { sellerWhatsapp = it.filter(Char::isDigit).take(15) }, modifier = Modifier.fillMaxWidth(), label = { Text("Business WhatsApp") })
                        Text("Seller type")
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected=sellerKind=="individual",
                                onClick={sellerKind="individual"},label={Text("Individual")})
                            FilterChip(selected=sellerKind=="business",
                                onClick={sellerKind="business"},label={Text("Business")})
                        }
                        OutlinedTextField(sellerDescription,{sellerDescription=it.take(1000)},
                            modifier=Modifier.fillMaxWidth(),label={Text("Store description • 20+ characters")})
                        OutlinedTextField(sellerCategory,{sellerCategory=it.take(100)},
                            modifier=Modifier.fillMaxWidth(),label={Text("Product category")})
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text("Delivery",modifier=Modifier.weight(1f))
                            Switch(checked=sellerDelivery,onCheckedChange={sellerDelivery=it})
                        }
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text("Campus pickup",modifier=Modifier.weight(1f))
                            Switch(checked=sellerPickup,onCheckedChange={sellerPickup=it})
                        }
                        Text("Use only business contact details you are comfortable sharing with buyers.")
                        error?.let { InlineError(it) }
                        Button(
                            enabled = !sellerSubmitting && sellerStore.trim().length >= 2 &&
                                sellerUniversity.trim().length >= 3 && sellerState.trim().length >= 2 &&
                                sellerCity.trim().length >= 2 &&
                                (sellerPhone.isBlank() || sellerPhone.filter(Char::isDigit).length in 10..15) &&
                                (sellerWhatsapp.isBlank() || sellerWhatsapp.filter(Char::isDigit).length in 10..15) &&
                                sellerDescription.trim().length >= 20 &&
                                sellerCategory.isNotBlank() && (sellerDelivery || sellerPickup),
                            onClick = {
                                sellerSubmitting = true
                                scope.launch {
                                    runCatching {
                                        val submitted = state.client.saveMarketSellerApplication(
                                            sellerStore,sellerKind,sellerDescription,sellerCategory,
                                            sellerPhone,sellerWhatsapp,sellerState,sellerCity,sellerUniversity,
                                            sellerDelivery,sellerPickup
                                        )
                                        check(submitted) { "The seller application was not confirmed. Please retry; an unsuccessful attempt does not create a partial seller account." }
                                    }.onSuccess {
                                        sellerReady = true
                                        showSellerEnrollment = false
                                        showCreate = true
                                        error = null
                                    }.onFailure { failure ->
                                        val serverMessage = failure.message.orEmpty()
                                        error = when {
                                            serverMessage.contains("VERIFICATION_REQUIRED_OR_EXPIRED", ignoreCase = true) ->
                                                "An active Blue or Gold verification badge is required to register as a BLINK seller. Check your verification status and expiry date."
                                            serverMessage.contains("SELLER_REQUIRES_REVIEW", ignoreCase = true) ->
                                                "Your seller account needs a review. Contact BLINK support for assistance."
                                            serverMessage.contains("INVALID_SELLER_DETAILS", ignoreCase = true) || serverMessage.contains("INCOMPLETE_SELLER_APPLICATION", ignoreCase = true) || serverMessage.contains("INVALID_SELLER_APPLICATION", ignoreCase = true) ->
                                                "Some seller details are invalid. Check your phone numbers, location and store information."
                                            serverMessage.contains("AUTHENTICATION_REQUIRED", ignoreCase = true) ->
                                                "Your session has expired. Sign in again and retry."
                                            else -> serverMessage.ifBlank { "Seller registration failed. Please try again." }
                                        }
                                    }
                                    sellerSubmitting = false
                                }
                            }
                        ) { Text(if (sellerSubmitting) "Registering…" else "Register Free") }
                    }
                }
            }
        }
        if (showCreate) {
            item {
                Surface(shape = RoundedCornerShape(18.dp), tonalElevation = 2.dp) {
                    Column(modifier = Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(title, { title = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Title") })
                        OutlinedTextField(description, { description = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Description") })
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(price, { price = it.filter(Char::isDigit) }, label = { Text("Price (NGN)") })
                            OutlinedTextField(category, { category = it }, label = { Text("Category") })
                        }
                        Surface(shape = RoundedCornerShape(14.dp), tonalElevation = 1.dp) {
                            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text("How can buyers contact you?", fontWeight = FontWeight.Bold)
                                Text("Phone and WhatsApp details are shared only when enabled for this listing.",
                                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                listOf(
                                    MarketContactChannel.BLINK_CHAT to "Chat on Blink",
                                    MarketContactChannel.WHATSAPP to "Chat on WhatsApp",
                                    MarketContactChannel.PHONE to "Phone call"
                                ).forEach { (channel, label) ->
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Text(label, modifier = Modifier.weight(1f))
                                        Switch(
                                            checked = channel in listingContactOptions,
                                            onCheckedChange = { enabled ->
                                                if (enabled && channel !in listingContactOptions) listingContactOptions.add(channel)
                                                if (!enabled) listingContactOptions.remove(channel)
                                            }
                                        )
                                    }
                                    AnimatedVisibility(
                                        visible = channel == MarketContactChannel.WHATSAPP && channel in listingContactOptions,
                                        enter = fadeIn() + androidx.compose.animation.expandVertically(),
                                        exit = fadeOut() + androidx.compose.animation.shrinkVertically()
                                    ) {
                                        OutlinedTextField(
                                            value = listingContactWhatsapp,
                                            onValueChange = { listingContactWhatsapp = it.filter { ch -> ch.isDigit() || ch == '+' || ch == ' ' || ch == '-' }.take(20) },
                                            label = { Text("WhatsApp number") },
                                            placeholder = { Text("08012345678") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                    AnimatedVisibility(
                                        visible = channel == MarketContactChannel.PHONE && channel in listingContactOptions,
                                        enter = fadeIn() + androidx.compose.animation.expandVertically(),
                                        exit = fadeOut() + androidx.compose.animation.shrinkVertically()
                                    ) {
                                        OutlinedTextField(
                                            value = listingContactPhone,
                                            onValueChange = { listingContactPhone = it.filter { ch -> ch.isDigit() || ch == '+' || ch == ' ' || ch == '-' }.take(20) },
                                            label = { Text("Phone number · use +country code internationally") },
                                            placeholder = { Text("08012345678") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                }
                                Text("Choose at least one contact option. Numbers are private until you publish this listing.",
                                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        OutlinedButton(onClick = {
                            val chooser = javax.swing.JFileChooser()
                            chooser.dialogTitle = "Choose a product photo"
                            if (chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) {
                                marketImagePath = chooser.selectedFile.absolutePath
                            }
                        }) { Text(if (marketImagePath.isBlank()) "Choose product photo" else "Replace product photo") }
                        if (marketImagePath.isNotBlank()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(java.io.File(marketImagePath).name,
                                    modifier = Modifier.weight(1f))
                                TextButton(onClick = {
                                    marketImageToEdit = java.io.File(marketImagePath)
                                }) { Text("Edit photo") }
                            }
                        }
                        OutlinedButton(onClick = {
                            val chooser = javax.swing.JFileChooser()
                            chooser.dialogTitle = "Choose an optional product video"
                            if (chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) {
                                marketVideoPath = chooser.selectedFile.absolutePath
                            }
                        }) { Text(if (marketVideoPath.isBlank()) "Choose optional video" else "Replace product video") }
                        if (marketVideoPath.isNotBlank()) {
                            Text(java.io.File(marketVideoPath).name)
                            TextButton(onClick = { marketVideoPath = "" }) { Text("Remove video") }
                        }
                        OutlinedButton(onClick = { showListingPreview = true }) { Text("Preview Listing") }
                        if (showListingPreview) {
                            AlertDialog(
                                onDismissRequest = { showListingPreview = false },
                                title = { Text(title.ifBlank { "Listing Preview" }) },
                                text = {
                                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                        Text("₦$price · $category",fontWeight = FontWeight.Bold)
                                        Text(description.take(500))
                                        if (marketImagePath.isNotBlank()) Text("Photo: " + java.io.File(marketImagePath).name)
                                        if (marketVideoPath.isNotBlank()) Text("Video: " + java.io.File(marketVideoPath).name)
                                        Text("Buyer contact: " + listingContactOptions.joinToString { channel ->
                                            when (channel) {
                                                MarketContactChannel.BLINK_CHAT -> "Blink chat"
                                                MarketContactChannel.WHATSAPP -> "WhatsApp"
                                                MarketContactChannel.PHONE -> "Phone"
                                                else -> channel
                                            }
                                        })
                                    }
                                },
                                confirmButton = {
                                    TextButton(onClick = { showListingPreview = false }) { Text("Continue editing") }
                                }
                            )
                        }
                        error?.let { InlineError(it) }
                        Button(onClick = {
                            scope.launch {
                                runCatching {
                                    val digest = state.client.marketPhotoFingerprint(marketImagePath)
                                    val image = state.client.uploadMarketAttachment(marketImagePath,false)
                                    val video = marketVideoPath.takeIf(String::isNotBlank)?.let {
                                        state.client.uploadMarketAttachment(it,true)
                                    }
                                    state.client.createMarketplaceItem(
                                        title, description, price.toLongOrNull() ?: 0L, category,
                                        image, video, digest,
                                        contactOptions = listingContactOptions.toList(),
                                        sellerPhone = listingContactPhone,
                                        sellerWhatsapp = listingContactWhatsapp
                                    )
                                }.onSuccess {
                                    title = ""; description = ""; price = "";
                                    marketImagePath = ""; marketVideoPath = "";
                                    listingContactOptions.clear()
                                    listingContactOptions.add(MarketContactChannel.BLINK_CHAT)
                                    listingContactPhone = ""; listingContactWhatsapp = ""
                                    showCreate = false; refreshRevision++
                                }.onFailure { error = it.message }
                            }
                        }, enabled = title.trim().length >= 3 && description.trim().length >= 10 &&
                            (price.toLongOrNull() ?: 0L) > 0L && marketImagePath.isNotBlank() &&
                            listingContactOptions.isNotEmpty() &&
                            (MarketContactChannel.PHONE !in listingContactOptions ||
                                MarketContactPolicy.normalizePhoneForDial(listingContactPhone).isNotBlank()) &&
                            (MarketContactChannel.WHATSAPP !in listingContactOptions ||
                                MarketContactPolicy.normalizeNigerianWhatsapp(listingContactWhatsapp).isNotBlank())
                        ) { Text("Publish listing • Free") }
                    }
                }
            }
        }
        marketError?.let { message ->
            item { InlineError(message) }
        }
        if (loading) item { LoadingRow() }
        if (!loading && itemsList.isEmpty() && marketError == null) {
            item { Text("No Market listings match your search.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        items(itemsList, key = { it.id }) { market ->
            Surface(
                modifier = Modifier.trackDesktopMarketExposure(market.id) {
                    scope.launch {
                        runCatching { state.client.recordMarketplaceView(market.id) }
                            .onSuccess { count ->
                                itemsList = itemsList.map { current ->
                                    if (current.id == market.id) current.copy(viewCount = count) else current
                                }
                            }
                    }
                },
                shape = RoundedCornerShape(18.dp),
                tonalElevation = if (market.isFeatured) 3.dp else 1.dp,
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(market.title, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        Text("${market.currency} ${market.price}", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Black)
                    }
                    Text(market.description, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    VerifiedName(market.sellerName, market.sellerVerified)
                    Text("${market.university} • ${market.location} • ${market.condition}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("${market.viewCount ?: 0L} views", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    DesktopMarketSellerInsights(state, market)
                    marketContactNotice?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
                    val visibleContactChannels = MarketContactPolicy.visibleChannels(
                        enabled = market.contactOptions,
                        hasUsername = market.sellerUsername.isNotBlank(),
                        hasWhatsapp = market.sellerWhatsapp.isNotBlank(),
                        hasPhone = MarketContactPolicy.normalizePhoneForDial(market.sellerPhone).isNotBlank()
                    )
                    AnimatedVisibility(
                        visible = !market.isSold && market.sellerId != state.profile?.id &&
                            market.sellerId != null && visibleContactChannels.isNotEmpty(),
                        enter = fadeIn() + androidx.compose.animation.expandVertically(),
                        exit = fadeOut() + androidx.compose.animation.shrinkVertically()
                    ) {
                        DesktopMarketContactActions(visibleContactChannels) { channel ->
                            marketContactNotice = null
                            // Never make opening a chat or external contact depend on analytics availability.
                            state.recordMarketContactBestEffort(market.id, channel)
                            when (channel) {
                                MarketContactChannel.BLINK_CHAT -> {
                                    state.pendingMarketChatUsername = market.sellerUsername
                                    state.selectedRoute = "messages"
                                }
                                MarketContactChannel.WHATSAPP -> {
                                    val url = MarketContactPolicy.whatsappUrl(
                                        market.sellerWhatsapp, market.title, market.price,
                                        "https://www.blink.com.ng"
                                    )
                                    runCatching {
                                        require(url.isNotBlank()) { "This seller's WhatsApp number is unavailable." }
                                        Desktop.getDesktop().browse(URI(url))
                                    }.onFailure { marketContactNotice = it.message ?: "Couldn't open WhatsApp." }
                                }
                                MarketContactChannel.PHONE -> {
                                    val number = MarketContactPolicy.normalizePhoneForDial(market.sellerPhone)
                                    runCatching {
                                        require(number.isNotBlank()) { "This seller's phone number is unavailable." }
                                        Desktop.getDesktop().browse(URI("tel:$number"))
                                    }.onFailure { marketContactNotice = it.message ?: "Couldn't open a calling app." }
                                }
                            }
                        }
                    }
                    if (market.isFeatured) Text("Featured", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    if (!market.isSold && market.sellerId != state.profile?.id && market.sellerId != null) {
                        OutlinedTextField(
                            value=marketOfferAmounts[market.id].orEmpty(),
                            onValueChange={v->marketOfferAmounts=marketOfferAmounts+(market.id to v.filter(Char::isDigit).take(12))},
                            label={Text("Offer in naira")},singleLine=true
                        )
                        OutlinedButton(onClick={
                            scope.launch {
                                val amount=marketOfferAmounts[market.id]?.toLongOrNull() ?: 0L
                                runCatching { state.client.makeMarketOffer(market.id,amount,"Private buyer offer") }
                                    .onFailure { marketOfferError=it.message }
                                marketOffers=runCatching { state.client.fetchMarketOffers() }.getOrDefault(marketOffers)
                            }
                        },enabled=(marketOfferAmounts[market.id]?.toLongOrNull() ?: 0L)>0L) {
                            Text("Make Private Offer")
                        }
                        OutlinedButton(
                            enabled = !marketCheckoutBusy && marketCheckoutEnabled,
                            onClick = {
                                scope.launch {
                                    marketCheckoutBusy = true
                                    marketCheckoutNotice = null
                                    runCatching { state.client.initializePaystackMarketCheckout(market.id) }
                                        .onSuccess { response ->
                                            val url = response.optString("checkoutUrl")
                                            val ref = response.optString("reference")
                                            if (!com.blinkng.shared.BlinkCoinCheckoutPolicy.trustedHostedCheckoutUrl(url) ||
                                                !ref.matches(Regex("^blink-ps-[0-9a-f]{32}$"))) {
                                                marketCheckoutNotice = "Invalid Paystack checkout response."
                                            } else {
                                                pendingMarketReference = ref
                                                runCatching {
                                                    if (!java.awt.Desktop.isDesktopSupported()) error("No browser")
                                                    java.awt.Desktop.getDesktop().browse(java.net.URI(url))
                                                }.onFailure { marketCheckoutNotice = "Open a supported browser to pay." }
                                            }
                                        }.onFailure {
                                            marketCheckoutNotice = "Marketplace checkout is not enabled yet."
                                        }
                                    marketCheckoutBusy = false
                                }
                            }
                        ) {
                            Text(if (marketCheckoutEnabled) "Buy securely with Paystack"
                                 else "Paystack checkout coming soon")
                        }
                    }
                    if (!market.videoUrl.isNullOrBlank()) {
                        Text("Product video available",color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}


@Composable
private fun DesktopMarketContactActions(
    channels: List<String>,
    onContact: (String) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        channels.forEach { channel -> DesktopMarketContactActionButton(channel, onContact) }
    }
}

@Composable
private fun DesktopMarketContactActionButton(channel: String, onContact: (String) -> Unit) {
    val interaction = remember(channel) { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = tween(120),
        label = "market-contact-press-$channel"
    )
    var opening by remember(channel) { mutableStateOf(false) }
    LaunchedEffect(opening) {
        if (opening) {
            delay(850L)
            opening = false
        }
    }
    val label = when (channel) {
        MarketContactChannel.BLINK_CHAT -> "Chat seller"
        MarketContactChannel.WHATSAPP -> "WhatsApp"
        MarketContactChannel.PHONE -> "Call"
        else -> return
    }
    OutlinedButton(
        onClick = { opening = true; onContact(channel) },
        interactionSource = interaction,
        modifier = Modifier.graphicsLayer { scaleX = scale; scaleY = scale }
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (channel == MarketContactChannel.BLINK_CHAT) {
                Icon(Icons.Rounded.ChatBubbleOutline, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(5.dp))
            } else if (channel == MarketContactChannel.PHONE) {
                Icon(Icons.Rounded.Call, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(5.dp))
            }
            AnimatedContent(targetState = opening, label = "market-contact-open-$channel") { isOpening ->
                Text(if (isOpening) "Opening…" else label)
            }
        }
    }
}

@Composable
private fun DesktopMarketSellerInsights(
    state: DesktopAppState,
    market: DesktopMarketItem,
) {
    val isOwner = market.sellerId != null && market.sellerId == state.profile?.id
    var stats by remember(market.id, isOwner) { mutableStateOf<List<DesktopMarketContactStat>?>(null) }
    var loading by remember(market.id, isOwner) { mutableStateOf(true) }
    var unavailable by remember(market.id, isOwner) { mutableStateOf(false) }

    LaunchedEffect(state.client, market.id, isOwner) {
        if (!isOwner) return@LaunchedEffect
        loading = true
        unavailable = false
        runCatching { state.client.fetchMarketContactSummary(market.id, 30) }
            .onSuccess { stats = it }
            .onFailure { unavailable = true }
        loading = false
    }

    AnimatedVisibility(
        visible = isOwner,
        enter = fadeIn() + androidx.compose.animation.expandVertically(),
        exit = fadeOut() + androidx.compose.animation.shrinkVertically()
    ) {
        Surface(shape = RoundedCornerShape(12.dp), tonalElevation = 1.dp) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("Seller contact insights · 30 days", fontWeight = FontWeight.Bold)
                when {
                    loading -> {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text("Loading buyer interest…", fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    unavailable -> Text("Contact insights are temporarily unavailable. Refresh the listing later.",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    stats.isNullOrEmpty() -> Text("No buyer contact activity recorded in the last 30 days.",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> stats.orEmpty().forEach { stat ->
                        val label = when (stat.channel) {
                            MarketContactChannel.BLINK_CHAT -> "Blink chats"
                            MarketContactChannel.WHATSAPP -> "WhatsApp contacts"
                            MarketContactChannel.PHONE -> "Phone calls"
                            else -> stat.channel
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(label, Modifier.weight(1f), fontSize = 13.sp)
                            AnimatedContent(targetState = stat.contacts, label = "market-contact-count") { count ->
                                Text(count.toString(), fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary)
                            }
                            Spacer(Modifier.width(6.dp))
                            Text("contacts · ${stat.uniqueBuyers} unique buyers", fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}


/** Windows companion to Android's campus-first Connect reference; all content is live. */
@Composable
private fun DesktopConnectCampusOverview(
    campus: String,
    people: List<DesktopProfile>,
    communities: List<com.blinkng.desktop.data.DesktopCommunity>,
    updates: List<DesktopFeedPost>,
    followingIds: Set<String>,
    onOpenStudents: () -> Unit,
    onOpenPerson: (DesktopProfile) -> Unit,
    onFollowPerson: (DesktopProfile) -> Unit,
    onLikePost: (String) -> Unit,
    onSavePost: (String) -> Unit,
) {
    var showAllCommunities by remember(campus) { mutableStateOf(false) }
    var showAllUpdates by remember(campus) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("BLINK", fontSize = 24.sp, fontWeight = FontWeight.Black,
                letterSpacing = 4.sp, modifier = Modifier.weight(1f))
            Text("Connect    Campus    Trending",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        }
        HorizontalDivider()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (campus.isBlank()) "Students on BLINK" else "People near you",
                fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = onOpenStudents) { Text("See all ›") }
        }
        if (people.isEmpty()) {
            Text("Students from your campus will appear here.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                people.take(10).forEach { student ->
                    Column(
                        Modifier.width(100.dp).clickable { onOpenPerson(student) },
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        AvatarInitial(student.fullName.ifBlank { student.username }, 54.dp)
                        Spacer(Modifier.height(5.dp))
                        Text(student.fullName.ifBlank { student.username }.substringBefore(" "),
                            maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                        Text(student.department.orEmpty().ifBlank { student.faculty.orEmpty() },
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (student.isOnline) Text("● Online", fontSize = 10.sp,
                            color = Color(BlinkDesignTokens.Semantic.Success))
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Campus Channels", fontSize = 17.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f))
            TextButton(onClick = { showAllCommunities = !showAllCommunities }) {
                Text(if (showAllCommunities) "Show less" else "See all ›")
            }
        }
        if (communities.isEmpty()) {
            Text("No public channels on this campus yet. Explore Channels in the sidebar.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                communities.take(if (showAllCommunities) 50 else 5).forEach { group ->
                    Surface(
                        modifier = Modifier.width(133.dp).height(114.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.Bottom) {
                            Text(group.name, fontWeight = FontWeight.Black, maxLines = 2,
                                overflow = TextOverflow.Ellipsis)
                            Text(group.category, fontSize = 11.sp, maxLines = 1,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (campus.isBlank()) "What's happening on BLINK" else "What's happening on campus",
                fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = { showAllUpdates = !showAllUpdates }) {
                Text(if (showAllUpdates) "Show less" else "See all ›")
            }
        }
        if (updates.isEmpty()) {
            Text("No recent campus posts are available.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            (if (showAllUpdates) updates else updates.take(1)).forEach { post ->
                Surface(shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .36f)) {
                    Column(Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(post.authorName.ifBlank { post.authorUsername },
                            fontWeight = FontWeight.Bold)
                        Text(post.text?.ifBlank { post.caption.orEmpty() }
                                ?: post.caption.orEmpty(),
                            maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { onLikePost(post.id) }) {
                                Text("♡ ${post.likeCount}")
                            }
                            Text("${post.commentCount} comments", fontSize = 12.sp)
                            TextButton(onClick = { onSavePost(post.id) }) { Text("Save") }
                        }
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Suggested for you", fontSize = 17.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f))
            TextButton(onClick = onOpenStudents) { Text("See all ›") }
        }
        people.filter { it.id !in followingIds }.take(3).forEach { student ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                AvatarInitial(student.fullName.ifBlank { student.username }, 38.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f).clickable { onOpenPerson(student) }) {
                    Text(student.fullName.ifBlank { student.username }, fontWeight = FontWeight.Bold)
                    Text(student.university.orEmpty(), fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Button(onClick = { onFollowPerson(student) }) { Text("Follow") }
            }
        }
    }
}

@Composable
fun ConnectScreen(state: DesktopAppState) {
    var listings by remember { mutableStateOf<List<DesktopConnectListing>>(emptyList()) }
    var students by remember { mutableStateOf<List<DesktopProfile>>(emptyList()) }
    var campusCommunities by remember(state.profile?.id) {
        mutableStateOf<List<com.blinkng.desktop.data.DesktopCommunity>>(emptyList())
    }
    var campusUpdates by remember(state.profile?.id) {
        mutableStateOf<List<DesktopFeedPost>>(emptyList())
    }
    var followingIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var inbox by remember { mutableStateOf(DesktopConnectInbox()) }
    var directoryApplications by remember { mutableStateOf<List<DesktopConnectApplication>>(emptyList()) }
    var requestTarget by remember { mutableStateOf<DesktopConnectListing?>(null) }
    var requestMessage by remember { mutableStateOf("") }
    var connectError by remember { mutableStateOf<String?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var selectedDirectorySlug by remember { mutableStateOf("all") }
    var loading by remember { mutableStateOf(true) }
    var showCreate by remember { mutableStateOf(false) }
    var selectedPane by remember { mutableStateOf(0) }

    var listingQuery by remember { mutableStateOf("") }
    var listingGroup by remember { mutableStateOf("All") }

    var studentQuery by remember { mutableStateOf("") }
    var studentFilter by remember { mutableStateOf("all") }
    var studentSort by remember { mutableStateOf("recommended") }
    var dismissedStudents by remember(state.profile?.id) { mutableStateOf<Set<String>>(emptySet()) }

    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var pulsePolicy by remember { mutableStateOf(BlinkActivityPulseDefaults.policy) }
    var liveActivityAvailable by remember { mutableStateOf(false) }
    var pulseImpressionRecorded by remember { mutableStateOf(false) }
    var selectedStudentProfile by remember { mutableStateOf<DesktopProfile?>(null) }
    var contactSync by remember(state.profile?.id) { mutableStateOf(false) }
    var contactDiscoverable by remember(state.profile?.id) { mutableStateOf(false) }
    var contactAlerts by remember(state.profile?.id) { mutableStateOf(false) }
    var contactMatches by remember(state.profile?.id) { mutableStateOf<List<Pair<String,String>>>(emptyList()) }
    var contactBusy by remember(state.profile?.id) { mutableStateOf(false) }
    var contactError by remember(state.profile?.id) { mutableStateOf<String?>(null) }
    var contactReady by remember(state.profile?.id) { mutableStateOf(false) }
    var contactMutualReady by remember(state.profile?.id) { mutableStateOf(false) }
    var contactLastSynced by remember(state.profile?.id) { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    fun loadContactSnapshot(reply: JSONObject, replaceMatches: Boolean = true) {
        val settings = reply.optJSONObject("settings")
        contactSync = settings?.optBoolean("sync_enabled") == true
        contactDiscoverable = settings?.optBoolean("discoverable") == true
        contactAlerts = settings?.optBoolean("join_alerts") == true
        contactLastSynced = settings?.optString("last_synced_at").orEmpty().takeUnless { it == "null" }.orEmpty()
        if (reply.has("match_policy")) {
            contactMutualReady = reply.optString("match_policy") == "reciprocal_opt_in_v1"
        }
        val matches = reply.optJSONArray("matches")
        if (replaceMatches) contactMatches = if (matches == null) emptyList() else (0 until matches.length()).mapNotNull { n ->
            matches.optJSONObject(n)?.let { item ->
                item.optString("username").takeIf(String::isNotBlank)?.let { username ->
                    username to item.optString("full_name").ifBlank { username }
                }
            }
        }
    }

    fun changeContacts(syncEnabled: Boolean, discoverable: Boolean, alerts: Boolean) {
        scope.launch {
            contactBusy = true
            runCatching { state.client.setContactDiscovery(syncEnabled, discoverable, alerts) }
                .onSuccess { reply ->
                    loadContactSnapshot(JSONObject().put("settings", reply.optJSONObject("settings")), replaceMatches = false)
                    if (!syncEnabled) contactMatches = emptyList()
                    contactError = null
                }
                .onFailure { contactError = it.message ?: "Contact preferences could not be updated." }
            contactBusy = false
        }
    }

    suspend fun refreshContacts() {
        contactBusy = true
        runCatching { state.client.contactDiscovery() }
            .onSuccess {
                loadContactSnapshot(it)
                contactReady = true
                contactError = null
            }
            .onFailure {
                contactReady = false
                contactMutualReady = false
                contactError = it.message ?: "Contact discovery is unavailable."
            }
        contactBusy = false
    }
    LaunchedEffect(state.profile?.id) {
        if (state.profile == null) return@LaunchedEffect
        refreshContacts()
    }

    val directoryOptions = remember { listOf(
        "all" to "All", "roommates" to "Roommates", "mentors" to "Mentors",
        "reading_mates" to "Reading Mates", "housing_agents" to "Housing Agents",
        "accommodation_requests" to "Housing Requests", "study_partners" to "Study Partners",
        "project_teammates" to "Project Teammates", "skill_exchange" to "Skill Exchange",
        "career_guidance" to "Career Guidance", "internship_network" to "Internships",
        "research_partners" to "Research Partners", "founders_builders" to "Founders & Builders",
        "freelance_collaborators" to "Freelancers", "campus_communities" to "Channels",
        "event_partners" to "Event Partners", "accountability_partners" to "Accountability",
        "alumni_network" to "Alumni & Seniors", "course_tutors" to "Course Tutors",
        "relocation_support" to "Relocation Support", "game_challenges" to "Game Challenges"
    ) }

    fun connectGroup(listing: DesktopConnectListing): String {
        val text = buildString {
            append(listing.listingType)
            append(' ')
            append(listing.title)
            append(' ')
            append(listing.tags.joinToString(" "))
        }.lowercase()

        return when {
            listOf("room", "housing", "accommodation", "agent", "relocation").any { text.contains(it) } -> "Housing"
            listOf("study", "reading", "course", "research", "project", "accountability").any { text.contains(it) } -> "Study"
            listOf("career", "mentor", "intern", "skill", "founder", "freelance", "alumni").any { text.contains(it) } -> "Career & Skills"
            listOf("game", "challenge", "quiz").any { text.contains(it) } -> "Games"
            else -> "People & Community"
        }
    }

    suspend fun reload() {
        loading = true
        val listingsResult = runCatching { state.client.fetchConnectListings() }
        val studentsResult = runCatching { state.client.fetchOnboardingSuggestions(100) }
        val followingResult = runCatching { state.client.fetchFollowingIds() }
        val inboxResult = runCatching { state.client.fetchConnectInbox() }
        val communityResult = runCatching { state.client.fetchCommunities() }
        val postsResult = runCatching { state.client.fetchFeed(limit = 25) }
        val policyResult = runCatching { state.client.fetchActivityPulsePolicy() }

        listings = listingsResult.getOrDefault(listings).distinctBy { it.id }
        val applicationsResult = runCatching {
            state.client.fetchConnectApplications(listings.filter { it.userId == state.profile?.id }.map { it.id })
        }
        directoryApplications = applicationsResult.getOrDefault(directoryApplications)
        students = studentsResult.getOrDefault(students).filterNot { it.id == state.profile?.id }
        val campus = state.profile?.university.orEmpty()
        campusCommunities = communityResult.getOrDefault(campusCommunities)
            .filter { it.visibility.equals("public", true) &&
                (campus.isBlank() || it.university.equals(campus, true)) }
        campusUpdates = postsResult.getOrDefault(campusUpdates)
            .filter { post -> !post.isReel && post.videoUrl.isNullOrBlank() &&
                (campus.isBlank() || students.any { student ->
                    student.id == post.userId && student.university.orEmpty().equals(campus, true)
                }) }.take(8)
        followingIds = followingResult.getOrDefault(followingIds)
        inbox = inboxResult.getOrDefault(inbox)
        pulsePolicy = policyResult.getOrDefault(pulsePolicy).normalized()
        liveActivityAvailable = studentsResult.isSuccess
        loadError = listOfNotNull(
            listingsResult.exceptionOrNull()?.let { "Listings" },
            applicationsResult.exceptionOrNull()?.let { "Applications" },
            studentsResult.exceptionOrNull()?.let { "Student discovery" },
            followingResult.exceptionOrNull()?.let { "Following" },
            inboxResult.exceptionOrNull()?.let { "Connect inbox" },
            communityResult.exceptionOrNull()?.let { "Campus channels" },
            postsResult.exceptionOrNull()?.let { "Campus posts" },
        ).takeIf { it.isNotEmpty() }?.joinToString(", ")
        loading = false
    }

    LaunchedEffect(Unit) { reload() }

    val myCampus = state.profile?.university.orEmpty()
    val myDepartment = state.profile?.department.orEmpty()

    val visibleListings = remember(listings, listingQuery, listingGroup, selectedDirectorySlug) {
        val query = listingQuery.trim()
        listings.filter { listing ->
            val groupMatches = listingGroup == "All" || connectGroup(listing) == listingGroup
            val queryMatches = query.isBlank() ||
                listing.title.contains(query, ignoreCase = true) ||
                listing.description.contains(query, ignoreCase = true) ||
                listing.listingType.contains(query, ignoreCase = true) ||
                listing.university.orEmpty().contains(query, ignoreCase = true) ||
                listing.department.orEmpty().contains(query, ignoreCase = true) ||
                listing.location.orEmpty().contains(query, ignoreCase = true) ||
                listing.tags.any { it.contains(query, ignoreCase = true) }

            val categoryMatches = selectedDirectorySlug == "all" || listing.categorySlug == selectedDirectorySlug
            groupMatches && categoryMatches && queryMatches
        }
    }

    val visibleStudents = remember(
        students,
        studentQuery,
        studentFilter,
        studentSort,
        myCampus,
        myDepartment,
        followingIds,
        dismissedStudents,
        state.profile?.interests,
        liveActivityAvailable
    ) {
        val query = studentQuery.trim()
        val filtered = students.filter { profile ->
            if (profile.id.lowercase() in dismissedStudents) return@filter false
            val matchesQuery = query.isBlank() ||
                profile.fullName.contains(query, ignoreCase = true) ||
                profile.username.contains(query, ignoreCase = true) ||
                profile.university.orEmpty().contains(query, ignoreCase = true) ||
                profile.faculty.orEmpty().contains(query, ignoreCase = true) ||
                profile.department.orEmpty().contains(query, ignoreCase = true) ||
                profile.academicLevel.orEmpty().contains(query, ignoreCase = true)

            val matchesFilter = when (studentFilter) {
                "campus" -> myCampus.isNotBlank() &&
                    profile.university.orEmpty().equals(myCampus, ignoreCase = true)
                "department" -> myDepartment.isNotBlank() &&
                    profile.department.orEmpty().equals(myDepartment, ignoreCase = true)
                "online" -> liveActivityAvailable && profile.isOnline
                "verified" -> profile.isVerificationActive
                else -> true
            }

            matchesQuery && matchesFilter
        }

        when (studentSort) {
            "active" -> filtered.sortedWith(
                compareByDescending<DesktopProfile> { it.isOnline }
                    .thenByDescending { it.lastSeenAt.orEmpty() }
                    .thenBy { it.fullName.lowercase() }
            )
            "campus" -> filtered.sortedWith(
                compareByDescending<DesktopProfile> {
                    myCampus.isNotBlank() &&
                        it.university.orEmpty().equals(myCampus, ignoreCase = true)
                }.thenByDescending { it.isOnline }
                    .thenBy { it.fullName.lowercase() }
            )
            "name" -> filtered.sortedBy { it.fullName.ifBlank { it.username }.lowercase() }
            else -> ConnectDiscoveryPolicy.rank(
                candidates = filtered,
                campus = myCampus,
                department = myDepartment,
                myInterests = state.profile?.interests.orEmpty()
            ) { profile ->
                ConnectDiscoverySignals(
                    id = profile.id.ifBlank { profile.username },
                    displayName = profile.fullName.ifBlank { profile.username },
                    university = profile.university.orEmpty(),
                    department = profile.department.orEmpty(),
                    interests = profile.interests,
                    online = liveActivityAvailable && profile.isOnline,
                    following = profile.id in followingIds
                )
            }
        }
    }

    val policy = remember(pulsePolicy) { pulsePolicy.normalized() }
    val realOnlineCount = remember(students) { students.count { it.isOnline } }
    var previousRealOnline by remember { mutableIntStateOf(realOnlineCount) }
    var activityTrend by remember { mutableStateOf(BlinkPulseTrend.STABLE) }
    LaunchedEffect(realOnlineCount) {
        activityTrend = pulseTrend(previousRealOnline, realOnlineCount)
        previousRealOnline = realOnlineCount
    }

    val realCampusOnline = remember(students, myCampus) {
        students.count {
            it.isOnline && myCampus.isNotBlank() && it.university.orEmpty().equals(myCampus, ignoreCase = true)
        }
    }
    val campusLabel = remember(realCampusOnline, policy) {
        campusActivityLabel(realCampusOnline, policy)
    }
    val onlinePreview = remember(students, policy.onlinePreviewLimit) {
        students.filter { it.isOnline }.take(policy.onlinePreviewLimit)
    }

    LaunchedEffect(realOnlineCount, liveActivityAvailable, pulseImpressionRecorded) {
        if (liveActivityAvailable && !pulseImpressionRecorded) {
            state.client.recordActivityPulseEvent(
                surface = "connect",
                eventType = "impression",
                realCount = realOnlineCount,
                displayedValue = if (liveActivityAvailable) realOnlineCount else null,
                metadata = mapOf("trend" to activityTrend.label),
            )
            pulseImpressionRecorded = true
        }
    }

    val sameDepartmentCount = remember(students, myDepartment) {
        students.count {
            myDepartment.isNotBlank() &&
                it.department.orEmpty().equals(myDepartment, ignoreCase = true)
        }
    }
    val pendingInboxCount = remember(inbox, state.profile?.id) {
        val currentId = state.profile?.id.orEmpty()
        inbox.requests.count {
            it.direction.equals("incoming", true) && it.status.equals("pending", true)
        } + inbox.challenges.count {
            it.opponentId == currentId && it.status.equals("pending", true)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ScreenHeader("Connect", "Find students, study partners, housing and challenges")
                    if (selectedPane == 0) {
                        Button(onClick = { showCreate = true }) { Text("Create") }
                    }
                }
            }

            item(key = "connect_contact_discovery") {
                Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("People from your contacts", fontWeight = FontWeight.Bold)
                        Text("Sync your phone contacts on Android, then discover the same matches here. Contact access is optional.",
                            fontSize = 12.sp)
                        Text("No SMS verification. Phone numbers on profiles are self-declared; matches are only possible contacts.", fontSize = 12.sp)
                        Text(if (contactLastSynced.isBlank()) "Not synced from Android yet"
                             else "Last contact sync: " + contactLastSynced.take(10), fontSize = 12.sp)
                        Text("Contacts can be synced from the Android app when the secure matching service is available.", fontSize = 12.sp)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(checked = contactSync, enabled = contactReady && !contactBusy,
                                onCheckedChange = { changeContacts(it, contactDiscoverable, contactAlerts && it) })
                            Text("Contact sync", modifier = Modifier.padding(start = 9.dp))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(checked = contactDiscoverable, enabled = contactMutualReady && contactReady && !contactBusy && contactSync,
                                onCheckedChange = { changeContacts(contactSync, it, contactAlerts) })
                            Text(if (contactMutualReady) "Let mutual contacts find me"
                                 else "Contact discovery backend pending", modifier = Modifier.padding(start = 9.dp))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(checked = contactAlerts, enabled = contactReady && !contactBusy && contactSync,
                                onCheckedChange = { changeContacts(contactSync, contactDiscoverable, it) })
                            Text("Notify me when contacts join", modifier = Modifier.padding(start = 9.dp))
                        }
                        contactMatches.take(8).forEach { (username, name) ->
                            TextButton(onClick = { scope.launch {
                                selectedStudentProfile = runCatching { state.client.fetchProfileDetail(username) }.getOrNull()
                            } }) { Text(name + "  @" + username) }
                        }
                        Row {
                            TextButton(onClick = { scope.launch { refreshContacts() } },
                                enabled = !contactBusy) { Text(if (contactReady) "Refresh matches" else "Retry matching") }
                            TextButton(onClick = { scope.launch {
                                contactBusy = true
                                runCatching { state.client.deleteContactDiscovery() }
                                    .onSuccess { contactSync = false; contactDiscoverable = false
                                        contactAlerts = false; contactMatches = emptyList(); contactError = null }
                                    .onFailure { contactError = it.message }
                                contactBusy = false
                            } }, enabled = contactReady && !contactBusy) { Text("Delete synced contacts") }
                        }
                        contactError?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
                    }
                }
            }

            item(key = "connect_reference_overview") {
                DesktopConnectCampusOverview(
                    campus = myCampus,
                    people = if (myCampus.isBlank()) visibleStudents
                        else visibleStudents.filter { it.university.orEmpty().equals(myCampus, true) },
                    communities = campusCommunities,
                    updates = campusUpdates,
                    followingIds = followingIds,
                    onOpenStudents = { selectedPane = 1 },
                    onOpenPerson = { selectedStudentProfile = it },
                    onFollowPerson = { profile ->
                        scope.launch {
                            followingIds = runCatching {
                                state.client.setFollowing(profile.id, profile.id !in followingIds)
                            }.getOrDefault(followingIds)
                        }
                    },
                    onLikePost = { id -> scope.launch {
                        runCatching { state.client.toggleLike(id) }
                        reload()
                    } },
                    onSavePost = { id -> scope.launch {
                        runCatching { state.client.toggleBookmark(id) }
                        reload()
                    } }
                )
            }

            if (loadError != null) {
                item(key = "connect_partial_load_error") {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Some Connect features could not load", fontWeight = FontWeight.Bold)
                                Text(loadError.orEmpty(), fontSize = 12.sp)
                            }
                            OutlinedButton(onClick = { scope.launch { reload() } }, enabled = !loading) {
                                Text("Retry")
                            }
                        }
                    }
                }
            }

            if (policy.enabled) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        tonalElevation = 1.dp,
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(9.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Online students", fontWeight = FontWeight.Black, fontSize = 15.sp)
                                    Text(
                                        if (liveActivityAvailable) "Live presence • ${activityTrend.label}"
                                        else "Last known activity • offline",
                                        fontSize = 10.5.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(100.dp),
                                    color = Color(BlinkDesignTokens.Semantic.Success).copy(alpha = 0.13f),
                                ) {
                                    Text(
                                        if (liveActivityAvailable) realOnlineCount.toString() else "—",
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                        color = Color(BlinkDesignTokens.Semantic.Success),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Black,
                                    )
                                }
                            }

                            Text(
                                if (liveActivityAvailable) "Confirmed online now: $realOnlineCount" else "Online count unavailable",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (myCampus.isNotBlank()) {
                                Text(
                                    if (liveActivityAvailable) "$myCampus activity: $campusLabel • $realCampusOnline confirmed online" else "$myCampus activity is temporarily unavailable",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }

                            if (onlinePreview.isNotEmpty()) {
                                HorizontalDivider()
                                Text(
                                    "Actually online",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    onlinePreview.forEach { profile ->
                                        Column(
                                            modifier = Modifier
                                                .width(76.dp)
                                                .clickable {
                                                    scope.launch {
                                                        state.client.recordActivityPulseEvent(
                                                            surface = "connect",
                                                            eventType = "online_preview_open",
                                                            realCount = realOnlineCount,
                                                            displayedValue = if (liveActivityAvailable) realOnlineCount else null,
                                                            metadata = mapOf("username" to profile.username),
                                                        )
                                                    }
                                                },
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                        ) {
                                            AvatarInitial(profile.fullName.ifBlank { profile.username }, 34.dp)
                                            Text(
                                                "@${profile.username}",
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                fontSize = 9.5.sp,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FilterChip(
                        selected = selectedPane == 0,
                        onClick = { selectedPane = 0 },
                        label = { Text("Connect Hub") },
                        modifier = Modifier.weight(1f),
                    )
                    FilterChip(
                        selected = selectedPane == 1,
                        onClick = { selectedPane = 1 },
                        label = { Text("Students") },
                        modifier = Modifier.weight(1f),
                    )
                    FilterChip(
                        selected = selectedPane == 2,
                        onClick = { selectedPane = 2 },
                        label = {
                            Text(if (pendingInboxCount > 0) "Inbox · $pendingInboxCount" else "Inbox")
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            if (loading) {
                item { LoadingRow() }
            } else if (selectedPane == 0) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            listOf(
                                Triple("People for you", "$sameDepartmentCount same department", 1),
                                Triple("Housing", "${listings.count { connectGroup(it) == "Housing" }} active", 0),
                                Triple("Study", "${listings.count { connectGroup(it) == "Study" }} active", 0),
                                Triple("Career & Skills", "${listings.count { connectGroup(it) == "Career & Skills" }} active", 0),
                            ).forEach { (label, detail, destination) ->
                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable {
                                            if (destination == 1) selectedPane = 1
                                            else listingGroup = label
                                        },
                                    shape = RoundedCornerShape(16.dp),
                                    tonalElevation = 1.dp,
                                ) {
                                    Column(Modifier.padding(12.dp)) {
                                        Text(label, fontWeight = FontWeight.Black, fontSize = 12.sp)
                                        Text(
                                            detail,
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }

                        Text("Find by category", fontWeight = FontWeight.Bold)
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            directoryOptions.forEach { (slug, label) ->
                                FilterChip(
                                    selected = selectedDirectorySlug == slug,
                                    onClick = {
                                        selectedDirectorySlug = slug
                                        listingGroup = "All"
                                    },
                                    label = { Text(label) }
                                )
                            }
                        }

                        OutlinedTextField(
                            value = listingQuery,
                            onValueChange = { listingQuery = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("Search Connect Hub") },
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                "All",
                                "Housing",
                                "Study",
                                "Career & Skills",
                                "People & Community",
                                "Games",
                            ).forEach { group ->
                                FilterChip(
                                    selected = listingGroup == group,
                                    onClick = { listingGroup = group },
                                    label = { Text(group) },
                                )
                            }
                        }
                    }
                }

                if (visibleListings.isEmpty()) {
                    item {
                        Surface(shape = RoundedCornerShape(18.dp), tonalElevation = 1.dp) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text("No Connect listings in this category yet. Create one to get started.", fontWeight = FontWeight.Bold)
                                Text(
                                    "Clear the search or switch category to see more.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 12.sp,
                                )
                                OutlinedButton(
                                    onClick = {
                                        listingQuery = ""
                                        listingGroup = "All"
                                    },
                                ) { Text("Clear filters") }
                            }
                        }
                    }
                } else {
                    items(visibleListings, key = { it.id }) { listing ->
                        Surface(shape = RoundedCornerShape(18.dp), tonalElevation = 1.dp) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(listing.title, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                                    Text(
                                        connectGroup(listing),
                                        color = MaterialTheme.colorScheme.primary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                Text(listing.description)
                                Text(
                                    listOfNotNull(
                                        listing.listingType,
                                        listing.university,
                                        listing.department,
                                        listing.academicLevel,
                                        listing.location,
                                    ).filter { it.isNotBlank() }.joinToString(" • "),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 12.sp,
                                )
                                if (listing.tags.isNotEmpty()) {
                                    Text(
                                        listing.tags.joinToString("  ") { "#$it" },
                                        color = MaterialTheme.colorScheme.primary,
                                        fontSize = 12.sp,
                                    )
                                }
                                if (listing.userId == state.profile?.id) {
                                    Text("Your listing", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                } else if (listing.categorySlug != null) {
                                    Button(onClick = {
                                        requestTarget = listing
                                        requestMessage = "Hi, I'm interested in ${listing.title}."
                                    }) { Text("Request to connect") }
                                }
                            }
                        }
                    }
                }
            } else if (selectedPane == 1) {
                item {
                    Text(if (liveActivityAvailable) "Active now · $realOnlineCount" else "Presence temporarily unavailable", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = studentQuery,
                        onValueChange = { studentQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Search name, username, campus, department or level") },
                    )
                }

                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                "all" to "All",
                                "campus" to "Same campus",
                                "department" to "Same department",
                                "online" to "Online",
                                "verified" to "Verified",
                            ).forEach { (key, label) ->
                                FilterChip(
                                    selected = studentFilter == key,
                                    onClick = { studentFilter = key },
                                    label = { Text(label) },
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                "recommended" to "Recommended",
                                "active" to "Recently active",
                                "campus" to "Campus first",
                                "name" to "A–Z",
                            ).forEach { (key, label) ->
                                FilterChip(
                                    selected = studentSort == key,
                                    onClick = { studentSort = key },
                                    label = { Text(label) },
                                )
                            }
                        }
                    }
                }

                if (dismissedStudents.isNotEmpty()) {
                    item(key = "restore_hidden_suggestions") {
                        TextButton(onClick = { dismissedStudents = emptySet() }) {
                            Text("Restore hidden suggestions (${dismissedStudents.size})")
                        }
                    }
                }

                if (visibleStudents.isEmpty()) {
                    item {
                        Surface(shape = RoundedCornerShape(18.dp), tonalElevation = 1.dp) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text("No students match these filters.", fontWeight = FontWeight.Bold)
                                OutlinedButton(
                                    onClick = {
                                        studentQuery = ""
                                        studentFilter = "all"
                                        studentSort = "recommended"
                                    },
                                ) { Text("Clear filters") }
                            }
                        }
                    }
                } else {
                    items(visibleStudents, key = { it.id }) { profile ->
                        val isFollowing = profile.id in followingIds
                        Surface(shape = RoundedCornerShape(18.dp), tonalElevation = 1.dp) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    VerifiedName(profile.fullName.ifBlank { profile.username }, profile.isVerificationActive)
                                    Text(
                                        "@" + profile.username,
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        listOfNotNull(
                                            profile.university,
                                            profile.faculty,
                                            profile.department,
                                            profile.academicLevel,
                                        ).filter { it.isNotBlank() }.joinToString(" • "),
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        if (!liveActivityAvailable) "Presence not current" else if (profile.isOnline) "Online" else "Offline",
                                        fontSize = 11.sp,
                                        color = if (liveActivityAvailable && profile.isOnline) Color(BlinkDesignTokens.Semantic.Success)
                                        else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                    if (studentSort == "recommended") {
                                        val reasons = ConnectDiscoveryPolicy.reasons(
                                            ConnectDiscoverySignals(
                                                id = profile.id,
                                                displayName = profile.fullName,
                                                university = profile.university.orEmpty(),
                                                department = profile.department.orEmpty(),
                                                interests = profile.interests,
                                                online = liveActivityAvailable && profile.isOnline
                                            ),
                                            myCampus,
                                            myDepartment,
                                            state.profile?.interests.orEmpty()
                                        )
                                        if (reasons.isNotEmpty()) {
                                            Text(
                                                "Why suggested: " + reasons.take(2).joinToString(" • "),
                                                fontSize = 11.sp,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                OutlinedButton(onClick = { selectedStudentProfile = profile }) {
                                    Text("View")
                                }
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            followingIds = runCatching {
                                                state.client.setFollowing(profile.id, !isFollowing)
                                            }.getOrDefault(followingIds)
                                        }
                                    },
                                ) {
                                    Text(if (isFollowing) "Following" else "Follow")
                                }
                                TextButton(onClick = {
                                    dismissedStudents = dismissedStudents + profile.id.lowercase()
                                }) { Text("Not interested") }
                            }
                        }
                    }
                }
            } else {
                val currentId = state.profile?.id.orEmpty()
                // The RPC inbox already contains game rows; the challenge stream renders them separately.
                val requestItems = inbox.requests
                    .filterNot { it.kind.equals("game", ignoreCase = true) }
                    .sortedByDescending { it.createdAt }
                val challengeItems = inbox.challenges.sortedByDescending { it.createdAt }
                val pendingDirectoryApplications = directoryApplications.filter { it.status == "pending" }

                if (requestItems.isEmpty() && challengeItems.isEmpty() && pendingDirectoryApplications.isEmpty()) {
                    item {
                        Surface(shape = RoundedCornerShape(18.dp), tonalElevation = 1.dp) {
                            Column(Modifier.fillMaxWidth().padding(24.dp)) {
                                Text("Connect Inbox is clear", fontWeight = FontWeight.Black)
                                Text(
                                    "Incoming and outgoing Connect requests and challenges will appear here.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 12.sp,
                                )
                            }
                        }
                    }
                } else {
                    items(requestItems, key = { "request-${it.kind}-${it.requestId}" }) { request ->
                        val person = students.firstOrNull { it.id == request.otherUserId }
                        val canRespond = request.direction.equals("incoming", true) &&
                            request.status.equals("pending", true)

                        Surface(shape = RoundedCornerShape(18.dp), tonalElevation = 1.dp) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        request.title.ifBlank { request.kind.replace('_', ' ') },
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        (person?.fullName?.ifBlank { person.username } ?: "Blink user") +
                                            " • " + request.direction + " • " + request.status,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 11.sp,
                                    )
                                }
                                if (canRespond) {
                                    Button(
                                        onClick = {
                                            scope.launch {
                                                runCatching {
                                                    state.client.respondConnectRequest(
                                                        request.kind,
                                                        request.requestId,
                                                        true,
                                                    )
                                                }
                                                reload()
                                            }
                                        },
                                    ) { Text("Accept") }
                                    OutlinedButton(
                                        onClick = {
                                            scope.launch {
                                                runCatching {
                                                    state.client.respondConnectRequest(
                                                        request.kind,
                                                        request.requestId,
                                                        false,
                                                    )
                                                }
                                                reload()
                                            }
                                        },
                                    ) { Text("Decline") }
                                }
                            }
                        }
                    }

                    items(pendingDirectoryApplications, key = { "directory-app-${it.id}" }) { application ->
                        val applicant = students.firstOrNull { it.id == application.applicantId }
                        Surface(shape = RoundedCornerShape(18.dp), tonalElevation = 1.dp) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("New Connect category request", fontWeight = FontWeight.Bold)
                                    Text(applicant?.fullName ?: "Student", fontSize = 11.sp)
                                    Text(application.message, fontSize = 11.sp)
                                }
                                Button(onClick = {
                                    scope.launch {
                                        runCatching { state.client.respondConnectApplication(application.id, true) }
                                            .onFailure { connectError = it.message }
                                        reload()
                                    }
                                }) { Text("Accept") }
                                OutlinedButton(onClick = {
                                    scope.launch {
                                        runCatching { state.client.respondConnectApplication(application.id, false) }
                                            .onFailure { connectError = it.message }
                                        reload()
                                    }
                                }) { Text("Decline") }
                            }
                        }
                    }

                    items(challengeItems, key = { "challenge-${it.id}" }) { challenge ->
                        val otherId = if (challenge.challengerId == currentId) {
                            challenge.opponentId
                        } else {
                            challenge.challengerId
                        }
                        val person = students.firstOrNull { it.id == otherId }
                        val canRespond = challenge.opponentId == currentId &&
                            challenge.status.equals("pending", true)

                        Surface(shape = RoundedCornerShape(18.dp), tonalElevation = 1.dp) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("Game challenge • ${challenge.gameType.replace('_', ' ')}", fontWeight = FontWeight.Bold)
                                    Text(
                                        (person?.fullName?.ifBlank { person.username } ?: "Blink user") +
                                            " • " + challenge.status,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 11.sp,
                                    )
                                }
                                if (canRespond) {
                                    Button(
                                        onClick = {
                                            scope.launch {
                                                runCatching {
                                                    state.client.respondGameChallenge(challenge.id, true)
                                                }
                                                reload()
                                            }
                                        },
                                    ) { Text("Accept") }
                                    OutlinedButton(
                                        onClick = {
                                            scope.launch {
                                                runCatching {
                                                    state.client.respondGameChallenge(challenge.id, false)
                                                }
                                                reload()
                                            }
                                        },
                                    ) { Text("Decline") }
                                }
                            }
                        }
                    }
                }
            }
        }

        selectedStudentProfile?.let { profile ->
            DesktopUserProfileDialog(
                state = state,
                initialProfile = profile,
                onDismiss = {
                    selectedStudentProfile = null
                    scope.launch {
                        followingIds = runCatching { state.client.fetchFollowingIds() }.getOrDefault(followingIds)
                    }
                },
            )
        }

        if (requestTarget != null) {
            val target = requestTarget!!
            AlertDialog(
                onDismissRequest = { requestTarget = null },
                title = { Text("Request to connect") },
                text = {
                    Column {
                        Text("Request ${target.title}")
                        OutlinedTextField(
                            value = requestMessage,
                            onValueChange = { requestMessage = it.take(500) },
                            label = { Text("Message") },
                        )
                        if (connectError != null) {
                            Text(connectError.orEmpty(), color = MaterialTheme.colorScheme.error)
                        }
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        scope.launch {
                            connectError = null
                            runCatching { state.client.applyConnectListing(target.id, requestMessage) }
                                .onSuccess {
                                    requestTarget = null
                                    reload()
                                }
                                .onFailure { connectError = it.message ?: "Unable to send request." }
                        }
                    }) { Text("Send") }
                },
                dismissButton = {
                    TextButton(onClick = { requestTarget = null }) { Text("Cancel") }
                },
            )
        }

        if (showCreate) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = .24f)),
            )
        }

        AnimatedVisibility(
            visible = showCreate,
            modifier = Modifier.align(Alignment.CenterStart),
            enter = slideInHorizontally(initialOffsetX = { -it }, animationSpec = tween(290)) + fadeIn(tween(180)),
            exit = slideOutHorizontally(targetOffsetX = { -it }, animationSpec = tween(220)) + fadeOut(tween(160)),
            label = "desktopConnectSlidePanel",
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(.95f).fillMaxHeight(),
                shape = RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp),
                color = MaterialTheme.colorScheme.background,
                shadowElevation = 16.dp,
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Create Connect listing", fontWeight = FontWeight.Black, fontSize = 24.sp)
                            Text(
                                "Create a focused listing without leaving the Connect workspace.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { showCreate = false }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close Connect create panel")
                        }
                    }
                    HorizontalDivider()
                    Text("Directory: " + directoryOptions.firstOrNull { it.first == selectedDirectorySlug }?.second.orEmpty())
                    OutlinedTextField(title, { title = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Title") })
                    OutlinedTextField(description, { description = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Description") }, minLines = 4)
                    if (connectError != null) Text(connectError.orEmpty(), color = MaterialTheme.colorScheme.error)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                scope.launch {
                                    connectError = null
                                    val slug = selectedDirectorySlug.takeUnless { it == "all" } ?: "campus_communities"
                                    val listingType = when (slug) {
                                        "study_partners", "research_partners", "accountability_partners" -> "study_mate"
                                        "project_teammates", "founders_builders", "freelance_collaborators", "event_partners" -> "project_partner"
                                        "skill_exchange" -> "skill_swap"
                                        "relocation_support" -> "housing_need"
                                        "campus_communities" -> "campus_guide"
                                        else -> "mentor_available"
                                    }
                                    runCatching { state.client.createConnectListing(listingType, title, description, slug) }
                                        .onFailure { connectError = it.message ?: "Could not create listing." }
                                        .onSuccess {
                                            title = ""
                                            description = ""
                                            showCreate = false
                                            reload()
                                        }
                                }
                            },
                            enabled = title.isNotBlank(),
                        ) { Text("Publish") }
                        OutlinedButton(onClick = { showCreate = false }) { Text("Cancel") }
                    }
                }
            }
        }
    }
}

@Composable
fun StoreScreen(state: DesktopAppState) {
    var catalog by remember { mutableStateOf<List<DesktopStoreItem>>(emptyList()) }
    var inventory by remember { mutableStateOf<List<DesktopInventoryItem>>(emptyList()) }
    var balance by remember { mutableStateOf(0L) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        val store = runCatching { state.client.fetchStore() }.getOrDefault(emptyList<DesktopStoreItem>() to emptyList())
        catalog = store.first
        inventory = store.second
        balance = runCatching { state.client.fetchCoinBalance() }.getOrDefault(0L)
        loading = false
    }
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { ScreenHeader("Blink Store", "$balance Blink Coins available") }
        if (loading) item { LoadingRow() }
        item { SectionTitle("Store") }
        items(catalog, key = { "catalog-${it.id}" }) { item ->
            Surface(shape = RoundedCornerShape(18.dp), tonalElevation = 1.dp) {
                Row(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Inventory2, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.name, fontWeight = FontWeight.Bold)
                        Text(item.description, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        item.durationSeconds?.let { Text("Duration: ${it / 86400} days", fontSize = 11.sp) }
                    }
                    Text("${item.price} coins", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
        item { SectionTitle("My purchases") }
        if (inventory.isEmpty()) item { EmptyState("You haven't purchased store items yet.") }
        items(inventory, key = { "inventory-${it.id}" }) { item ->
            Surface(shape = RoundedCornerShape(16.dp)) {
                Row(modifier = Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column {
                        Text(item.catalogId, fontWeight = FontWeight.SemiBold)
                        Text("${item.status} • quantity ${item.quantity}", fontSize = 12.sp)
                    }
                    Text(item.expiresAt?.let { "Expires ${formatTime(it)}" } ?: "No expiry", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}


internal fun canSendDesktopLeaderboardGift(senderId: String, receiverId: String, amount: Int): Boolean =
    senderId.isNotBlank() && receiverId.isNotBlank() &&
        !senderId.trim().equals(receiverId.trim(), ignoreCase = true) &&
        amount in setOf(20, 50, 100)

/** Match punctuation variants and existing FUTA aliases without merging unknown campuses. */
private fun sameRankCampus(first: String?, second: String?): Boolean {
    fun key(value: String?): String {
        val normalized = value.orEmpty().trim().lowercase().replace(Regex("[^a-z0-9]"), "")
        return when (normalized) {
            "futa", "futakure" -> "federaluniversityoftechnologyakure"
            else -> normalized
        }
    }
    val a = key(first)
    return a.isNotBlank() && a == key(second)
}

@Composable
fun LeaderboardScreen(state: DesktopAppState) {
    var entries by remember { mutableStateOf<List<DesktopLeaderboardEntry>>(emptyList()) }
    var giftRecipient by remember(state.session?.userId) { mutableStateOf<DesktopLeaderboardEntry?>(null) }
    var giftAmount by remember(state.session?.userId) { mutableIntStateOf(20) }
    var giftSending by remember(state.session?.userId) { mutableStateOf(false) }
    var giftConfirmed by remember(state.session?.userId) { mutableStateOf(false) }
    var giftFeedback by remember(state.session?.userId) { mutableStateOf<String?>(null) }
    val pendingGiftRequests = remember(state.session?.userId) { mutableStateMapOf<String, String>() }
    var loading by remember { mutableStateOf(true) }
    var previousRanks by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var worldRankMovement by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var rankUpsInWindow by remember { mutableIntStateOf(0) }
    var pulsePolicy by remember { mutableStateOf(BlinkActivityPulseDefaults.policy) }
    var liveActivityAvailable by remember { mutableStateOf(false) }
    var pulseImpressionRecorded by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        pulsePolicy = runCatching { state.client.fetchActivityPulsePolicy() }
            .getOrDefault(pulsePolicy)
            .normalized()

        while (true) {
            val result = runCatching { state.client.fetchLeaderboard() }
            val loaded = result.getOrDefault(entries)
            val currentRanks = loaded.mapNotNull { entry ->
                entry.worldRank?.let { rank -> entry.userId to rank }
            }.toMap()

            val movement = if (previousRanks.isEmpty()) {
                emptyMap()
            } else {
                currentRanks.mapValues { (userId, rank) ->
                    val previous = previousRanks[userId]
                    if (previous == null) 0 else previous - rank
                }
            }
            worldRankMovement = movement
            rankUpsInWindow = movement.values.count { it > 0 }
            entries = loaded
            if (result.isSuccess) previousRanks = currentRanks
            liveActivityAvailable = result.isSuccess
            loading = false
            delay(pulsePolicy.rankWindowMillis)
        }
    }

    val policy = remember(pulsePolicy) { pulsePolicy.normalized() }
    val reduceMotion = state.settings?.reduceMotion == true
    val rankPulse = rememberDesktopManagedPulse(
        key = "desktop-leaderboard:" + state.profile?.username.orEmpty().lowercase(),
        range = rankPulseRange(rankUpsInWindow, policy),
        tickMillis = policy.rankTickMillis,
        policy = policy,
        liveDataAvailable = liveActivityAvailable,
        reduceMotion = reduceMotion,
    )
    val rankStatus = remember(rankUpsInWindow, policy.hotRankUpsThreshold) {
        when {
            rankUpsInWindow >= policy.hotRankUpsThreshold -> "Heating up"
            rankUpsInWindow > 0 -> "Active"
            else -> "Stable"
        }
    }
    val recentMovers = remember(worldRankMovement, entries) {
        worldRankMovement
            .filterValues { it > 0 }
            .entries
            .sortedByDescending { it.value }
            .take(3)
            .mapNotNull { movement ->
                entries.firstOrNull { it.userId == movement.key }?.let { it to movement.value }
            }
    }

    LaunchedEffect(rankPulse, liveActivityAvailable, pulseImpressionRecorded) {
        if (rankPulse != null && liveActivityAvailable && !pulseImpressionRecorded) {
            state.client.recordActivityPulseEvent(
                surface = "leaderboard",
                eventType = "impression",
                realCount = rankUpsInWindow,
                displayedValue = rankPulse,
                metadata = mapOf("status" to rankStatus),
            )
            pulseImpressionRecorded = true
        }
    }

    var error by remember { mutableStateOf<String?>(null) }
    var selectedScope by remember { mutableStateOf("Global") }
    val scope = rememberCoroutineScope()
    val campus = state.profile?.university?.trim().orEmpty()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val accent = Color(0xFF7548E8)

    val ranked = remember(entries, selectedScope, campus) {
        val sorted = if (selectedScope == "Campus") {
            entries.filter { sameRankCampus(it.university, campus) }
                .sortedWith(compareBy<DesktopLeaderboardEntry> {
                    it.campusRank ?: Int.MAX_VALUE
                }.thenByDescending { it.campusScore })
        } else {
            entries.sortedWith(compareBy<DesktopLeaderboardEntry> {
                it.worldRank ?: Int.MAX_VALUE
            }.thenByDescending { it.worldScore })
        }
        sorted.take(20)
    }
    val current = entries.firstOrNull { it.userId == state.profile?.id }
    val featuredCampus = selectedScope == "Global" && campus.isNotBlank() && entries.any {
        sameRankCampus(it.university, campus)
    }
    val campusChampions = entries.filter { sameRankCampus(it.university, campus) }
        .sortedWith(compareBy<DesktopLeaderboardEntry> { it.campusRank ?: Int.MAX_VALUE }
            .thenByDescending { it.campusScore }).take(3)
    val topThree = if (featuredCampus) campusChampions else ranked.take(3)
    val otherStudents = if (featuredCampus) ranked else ranked.drop(3)

    giftRecipient?.let { recipient ->
        AlertDialog(
            onDismissRequest = { if (!giftSending) giftRecipient = null },
            icon = { Icon(Icons.Rounded.CardGiftcard, contentDescription = null, tint = Color(0xFFF2B93B)) },
            title = { Text("Send BLINK Coins", fontWeight = FontWeight.Black) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Send a Coin gift to " + recipient.name.ifBlank { "@" + recipient.handle } + ".")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(20, 50, 100).forEach { amount ->
                            FilterChip(
                                selected = giftAmount == amount,
                                onClick = { giftAmount = amount; giftFeedback = null; giftConfirmed = false },
                                enabled = !giftSending && !giftConfirmed,
                                label = { Text(amount.toString()) }
                            )
                        }
                    }
                    Text(
                        giftFeedback ?: "Your available balance is checked securely by BLINK. Gifts cannot be reversed.",
                        color = if (giftConfirmed) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (giftSending) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !giftSending,
                    onClick = {
                        if (giftConfirmed) {
                            giftRecipient = null
                        } else {
                            val senderId = state.session?.userId.orEmpty()
                            if (!canSendDesktopLeaderboardGift(senderId, recipient.userId, giftAmount)) {
                                giftFeedback = "This Coin gift is not available for this account."
                            } else {
                                val amount = giftAmount
                                val requestKey = recipient.userId + ":" + amount
                                val requestId = pendingGiftRequests.getOrPut(requestKey) {
                                    java.util.UUID.randomUUID().toString()
                                }
                                giftSending = true
                                giftFeedback = null
                                scope.launch {
                                    val balance = state.client.giftCoinsOnceWithBalance(
                                        recipient.userId, amount, requestId
                                    )
                                    if (balance != null) {
                                        pendingGiftRequests.remove(requestKey)
                                        runCatching { state.refreshProfile() }
                                        giftConfirmed = true
                                        giftFeedback = "Successfully sent $amount BLINK Coins. Your updated balance is available in Wallet."
                                    } else {
                                        giftFeedback = "Gift not confirmed. You can retry safely without a duplicate transfer."
                                    }
                                    giftSending = false
                                }
                            }
                        }
                    }
                ) { Text(if (giftSending) "Sending…" else if (giftConfirmed) "Done" else "Send $giftAmount Coins") }
            },
            dismissButton = {
                TextButton(enabled = !giftSending, onClick = { giftRecipient = null }) { Text("Cancel") }
            }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("🏆", fontSize = 31.sp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Leaderboard", fontSize = 28.sp, fontWeight = FontWeight.Black)
                    Text("See top students and climb your rank", fontSize = 12.sp, color = muted)
                }
                OutlinedButton(onClick = {
                    scope.launch {
                        runCatching { state.client.fetchLeaderboard() }
                            .onSuccess { entries = it; liveActivityAvailable = true; error = null }
                            .onFailure { error = it.message ?: "Unable to refresh rankings"; liveActivityAvailable = false }
                    }
                }, enabled = !loading) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null)
                    Spacer(Modifier.width(5.dp))
                    Text("Refresh")
                }
            }
        }
        item {
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(50.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("Global", "Campus", "Friends").forEach { tab ->
                        val available = tab == "Global" || (tab == "Campus" && campus.isNotBlank())
                        val active = selectedScope == tab
                        Surface(
                            modifier = Modifier.weight(1f).then(
                                if (available) Modifier.clickable { selectedScope = tab } else Modifier
                            ),
                            shape = RoundedCornerShape(50.dp),
                            color = if (active) MaterialTheme.colorScheme.onSurface else Color.Transparent
                        ) {
                            Box(
                                Modifier.height(39.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    tab,
                                    color = if (active) MaterialTheme.colorScheme.surface
                                        else muted.copy(alpha = if (available) 1f else .45f),
                                    fontWeight = if (active) FontWeight.Black else FontWeight.Normal
                                )
                            }
                        }
                    }
                }
            }
        }
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .6f)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(color = accent.copy(alpha = .14f), shape = CircleShape) {
                            Text(
                                state.profile?.fullName?.firstOrNull()?.uppercaseChar()?.toString() ?: "B",
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                fontWeight = FontWeight.Black, fontSize = 26.sp,
                                color = accent
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                state.profile?.fullName?.ifBlank { state.profile?.username ?: "" }
                                    ?: "Your profile",
                                fontWeight = FontWeight.Black, fontSize = 18.sp
                            )
                            Text(
                                campus.ifBlank { "BLINK community" },
                                color = muted, fontSize = 12.sp
                            )
                            val profile = state.profile
                            if (profile != null) {
                                Text(
                                    "Level " + xpProgress(profile.totalXp, profile.xpLevel).level,
                                    color = accent, fontWeight = FontWeight.Bold, fontSize = 12.sp
                                )
                            }
                        }
                        Text("♛", color = accent, fontSize = 32.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        listOf(
                            ("🌐 World Rank" to current?.worldRank),
                            ("🏛 Campus Rank" to current?.campusRank)
                        ).forEach { (label, rank) ->
                            Surface(
                                modifier = Modifier.weight(1f),
                                color = MaterialTheme.colorScheme.surface,
                                shape = RoundedCornerShape(15.dp)
                            ) {
                                Column(Modifier.padding(12.dp)) {
                                    Text(rank?.let { "#" + it } ?: "—", fontWeight = FontWeight.Black, fontSize = 19.sp)
                                    Text(label, color = muted, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (loading) item { LoadingRow() }
        error?.let { item { InlineError(it) } }
        if (!loading && ranked.isEmpty()) {
            item {
                EmptyState(
                    if (selectedScope == "Campus") "No campus rankings are available yet."
                    else "No live leaderboard results are available yet."
                )
            }
        }
        if (topThree.isNotEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .6f)
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            if (selectedScope == "Campus" || featuredCampus) "Top 3 on Campus" else "Top 3 on BLINK",
                            fontSize = 16.sp, fontWeight = FontWeight.Black
                        )
                        Spacer(Modifier.height(14.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.Bottom
                        ) {
                            listOf(1, 0, 2).forEach { position ->
                                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                    topThree.getOrNull(position)?.let { student ->
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            if (position == 0) Text("♛", fontSize = 29.sp, color = Color(0xFFF2B93B))
                                            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface) {
                                                Text(
                                                    student.name.firstOrNull()?.uppercaseChar()?.toString() ?: "?",
                                                    modifier = Modifier.padding(18.dp),
                                                    fontSize = if (position == 0) 26.sp else 21.sp,
                                                    fontWeight = FontWeight.Black
                                                )
                                            }
                                            Text(
                                                (if (selectedScope == "Campus" || featuredCampus) student.campusRank else student.worldRank)?.let { "#" + it } ?: "—",
                                                color = accent, fontWeight = FontWeight.Bold
                                            )
                                            Text(student.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                                            Text(
                                                (if (selectedScope == "Campus" || featuredCampus) student.campusScore else student.worldScore).toString() + " points",
                                                fontSize = 12.sp, color = muted
                                            )
                                            if (canSendDesktopLeaderboardGift(
                                                    state.session?.userId.orEmpty(), student.userId, 20
                                                )) {
                                                TextButton(
                                                    onClick = {
                                                        giftRecipient = student
                                                        giftAmount = 20
                                                        giftConfirmed = false
                                                        giftFeedback = null
                                                    },
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 1.dp)
                                                ) {
                                                    Icon(Icons.Rounded.CardGiftcard, contentDescription = null, modifier = Modifier.size(14.dp))
                                                    Spacer(Modifier.width(4.dp))
                                                    Text("Gift", fontSize = 11.sp)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (otherStudents.isNotEmpty()) {
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
                    Text("#", modifier = Modifier.width(55.dp), color = muted)
                    Text("Student", modifier = Modifier.weight(1f), color = muted)
                    Text("Points", modifier = Modifier.width(110.dp), color = muted)
                    Text("Change", color = muted)
                }
            }
        }
        items(otherStudents, key = { it.userId }) { student ->
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface) {
                Row(
                    Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        (if (selectedScope == "Campus") student.campusRank else student.worldRank)?.toString() ?: "—",
                        modifier = Modifier.width(55.dp), fontWeight = FontWeight.Bold
                    )
                    Column(Modifier.weight(1f)) {
                        VerifiedName(student.name, student.isVerificationActive)
                        Text("@" + student.handle, color = muted, fontSize = 12.sp)
                    }
                    Text(
                        (if (selectedScope == "Campus") student.campusScore else student.worldScore).toString(),
                        modifier = Modifier.width(110.dp), color = muted
                    )
                    Text("—", color = muted) // No rank-change snapshots supplied by desktop API.
                    if (canSendDesktopLeaderboardGift(
                            state.session?.userId.orEmpty(), student.userId, 20
                        )) {
                        TextButton(
                            onClick = {
                                giftRecipient = student
                                giftAmount = 20
                                giftConfirmed = false
                                giftFeedback = null
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Icon(Icons.Rounded.CardGiftcard, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Gift", fontSize = 11.sp)
                        }
                    }
                }
            }
        }
        if (policy.enabled) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    tonalElevation = 1.dp,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Rank Pulse", fontWeight = FontWeight.Black, fontSize = 15.sp)
                                Text(
                                    if (liveActivityAvailable) (policy.rankWindowMillis / 1000).toString() + "-second activity window • " + rankStatus
                                    else "Last known rank activity • offline",
                                    fontSize = 10.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(100.dp),
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                            ) {
                                Text(
                                    rankPulse?.toString() ?: "—",
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                    color = MaterialTheme.colorScheme.primary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Black,
                                )
                            }
                        }
                        Text(
                            "Confirmed rank-ups in this window: $rankUpsInWindow",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (recentMovers.isNotEmpty()) {
                            HorizontalDivider()
                            recentMovers.forEach { (entry, places) ->
                                Text(
                                    "@${entry.handle} moved up $places place" + if (places == 1) "" else "s",
                                    fontSize = 10.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }


        item {
            Text(
                "BLINK ranks are server-generated activity scores, not fabricated XP. " +
                    "Friends rankings are unavailable until a connection-backed feed exists.",
                fontSize = 11.sp, color = muted
            )
        }
    }
}

@Composable
fun ProfileScreen(state: DesktopAppState) {
    val profile = state.profile
    val scope = rememberCoroutineScope()
    val actions = remember(state.client) { DesktopRpcActions(state.client) }
    var economyPayload by remember { mutableStateOf<JSONObject?>(null) }
    var missionsPayload by remember { mutableStateOf<JSONObject?>(null) }
    var economyMessage by remember { mutableStateOf<String?>(null) }
    var economyBusy by remember { mutableStateOf(false) }
    var cashCheckoutBusy by remember { mutableStateOf(false) }
    var pendingPaystackOrderId by remember { mutableStateOf<String?>(null) }
    var missionBusyKey by remember { mutableStateOf<String?>(null) }
    var premiumCatalogIds by remember(profile?.username) { mutableStateOf<List<String>>(emptyList()) }
    var premiumIsVip by remember(profile?.username) { mutableStateOf(profile?.isBlinkVip == true) }

    suspend fun reloadRewards() {
        economyPayload = runCatching { actions.getEconomyStatus() }.getOrNull()
        missionsPayload = runCatching { actions.getDailyMissions() }.getOrNull()
    }

    fun openHostedPaystackCheckout(payload: JSONObject) {
        val orderId = payload.optString("order_id").trim()
        val authorizationUrl = payload.optString("authorization_url").trim()
        if (orderId.isBlank() || authorizationUrl.isBlank()) error("Paystack did not return a complete checkout session.")
        require(Desktop.isDesktopSupported()) { "The default browser is unavailable." }
        Desktop.getDesktop().browse(URI(authorizationUrl))
        pendingPaystackOrderId = orderId
        economyMessage = "Complete the secure Paystack checkout in your browser, then check the payment here."
    }

    LaunchedEffect(profile?.id) {
        if (profile != null) reloadRewards()
    }

    val policy = remember(economyPayload?.toString()) { parseDesktopEconomyPolicy(economyPayload) }
    val missions = remember(missionsPayload?.toString()) { parseDesktopDailyMissions(missionsPayload) }
    val balance = economyPayload?.optLong("balance", profile?.coinBalance ?: 0L) ?: profile?.coinBalance ?: 0L
    val remaining = policy.verificationCoinsRemaining(balance)

    LaunchedEffect(profile?.username) {
        val username = profile?.username.orEmpty()
        if (username.isNotBlank()) {
            runCatching { actions.getPublicPremiumStyle(username) }.onSuccess { style ->
                premiumIsVip = style.optBoolean("is_vip", profile?.isBlinkVip == true)
                val items = style.optJSONArray("items")
                premiumCatalogIds = buildList {
                    if (items != null) for (index in 0 until items.length()) {
                        val catalogId = items.optJSONObject(index)?.optString("catalog_id").orEmpty()
                        if (catalogId.isNotBlank()) add(catalogId)
                    }
                }
            }
        }
    }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { ScreenHeader("Profile", "Your Blink identity") }
        if (profile == null) {
            item { LoadingRow() }
        } else {
            val xp = xpProgress(profile.totalXp, profile.xpLevel)

            item {
                DesktopPremiumProfileSurface(
                    catalogIds = premiumCatalogIds,
                    isVip = premiumIsVip,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        profile.coverPhotoUrl?.takeIf(String::isNotBlank)?.let { cover ->
                            AsyncImage(
                                model = cover,
                                contentDescription = "Profile cover photo",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxWidth().height(112.dp)
                                    .clip(RoundedCornerShape(16.dp))
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            DesktopPremiumAvatarFrame(
                                catalogIds = premiumCatalogIds,
                                isVip = premiumIsVip,
                                size = 72.dp,
                            ) {
                                PresenceAvatar(profile.fullName, profile.isOnline, 64.dp)
                            }
                            Spacer(Modifier.width(14.dp))
                            Column {
                                VerifiedName(profile.fullName, profile.isVerificationActive, 21.sp)
                                Text("@${profile.username}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                profile.professionalHeadline?.takeIf(String::isNotBlank)?.let {
                                    Text(it, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                Text(
                                    desktopPresenceStatus(profile.isOnline, profile.lastSeenAt),
                                    fontSize = 11.sp,
                                    color = if (profile.isOnline) Color(BlinkDesignTokens.Semantic.Success) else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(listOfNotNull(profile.university, profile.academicLevel, profile.faculty, profile.department).joinToString(" • "), fontSize = 12.sp)
                                if (profile.dailyStreak > 0) {
                                    Text("🔥 ${profile.dailyStreak} day streak", fontSize = 11.sp)
                                }
                            }
                        }
                        profile.bio?.takeIf(String::isNotBlank)?.let {
                            Text(it)
                            DesktopRichLinkPreview(it, compact = true)
                        }
                        HorizontalDivider()
                        Row(horizontalArrangement = Arrangement.spacedBy(30.dp)) {
                            Stat("Posts", profile.postsCount.toString())
                            Stat("Followers", profile.followerCount.toString())
                            Stat("Following", profile.followingCount.toString())
                            Stat("Coins", balance.toString())
                        }
                    }
                }
            }

            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text("Level ${xp.level} • ${xp.tierLabel}", fontWeight = FontWeight.Black, fontSize = 16.sp)
                                Text("${xp.totalXp} XP", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(
                                if (xp.level >= 100) "MAX LEVEL" else "${xp.xpToNextLevel} XP to Lv. ${xp.level + 1}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        LinearProgressIndicator(
                            progress = { xp.progressFraction },
                            modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(100.dp)),
                        )
                        Text(
                            if (xp.level >= 100) "Long-term BLINK progression complete."
                            else "${xp.xpIntoLevel} / ${xp.xpForLevel} XP in this level",
                            fontSize = 10.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // Profile reference parity: these are category previews only.
            // This desktop response does not yet expose verified award ownership.
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("Your Badges", fontWeight = FontWeight.Black, fontSize = 18.sp)
                        Text(
                            "Achievement categories • locked until the server confirms an award",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        listOf(
                            "Verified Student",
                            "Social Connector",
                            "Campus Explorer",
                            "Event Attendee",
                            "Top Creator"
                        ).chunked(3).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { title ->
                                    Surface(
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.surface,
                                    ) {
                                        Text(
                                            title, modifier = Modifier.padding(10.dp),
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }

            item {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.07f),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text("BLINK Verified", fontWeight = FontWeight.Black, fontSize = 18.sp)
                                Text(
                                    if (profile.isVerificationActive) "Premium BLINK status active"
                                    else "$balance / ${policy.blueVerificationCoinCost} coins",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Icon(
                                Icons.Rounded.Verified,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp),
                            )
                        }

                        LinearProgressIndicator(
                            progress = { if (profile.isVerificationActive) 1f else policy.verificationProgress(balance) },
                            modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(100.dp)),
                        )

                        Text(
                            if (profile.isVerificationActive) {
                                "Your BLINK Verified status is active across supported identity surfaces."
                            } else {
                                "Use ${policy.blueVerificationCoinCost} Blink Coins, or ₦${policy.blueVerificationCashNgn} for ${policy.blueVerificationValidDays} days through secure Paystack checkout."
                            },
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        if (!profile.isVerificationActive) {
                            Button(
                                onClick = {
                                    economyBusy = true
                                    economyMessage = null
                                    scope.launch {
                                        runCatching { actions.purchaseBlueVerificationWithCoins() }
                                            .onSuccess {
                                                reloadRewards()
                                                state.refreshProfile()
                                                economyMessage = "BLINK Verified activated."
                                            }
                                            .onFailure { economyMessage = it.message ?: "Verification could not be completed." }
                                        economyBusy = false
                                    }
                                },
                                enabled = !economyBusy && remaining == 0L,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    if (economyBusy) "Activating…"
                                    else if (remaining == 0L) "Use ${policy.blueVerificationCoinCost} coins"
                                    else "Need $remaining more coins",
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }

                        if (!profile.isVerificationActive) {
                            OutlinedButton(
                                onClick = {
                                    cashCheckoutBusy = true
                                    economyMessage = null
                                    scope.launch {
                                        runCatching { state.client.initializePaystackVerificationCheckout() }
                                            .onSuccess { payload -> runCatching { openHostedPaystackCheckout(payload) }.onFailure { economyMessage = it.message } }
                                            .onFailure { economyMessage = it.message }
                                        cashCheckoutBusy = false
                                    }
                                },
                                enabled = !cashCheckoutBusy && policy.cashCheckoutEnabled,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(if (policy.cashCheckoutEnabled) "Pay ₦${policy.blueVerificationCashNgn} securely • ${policy.blueVerificationValidDays} days" else "Paystack cash checkout is not live yet")
                            }
                        }

                        Text(
                            "Blink Coin purchases are temporarily unavailable while a secure billing flow is implemented.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        pendingPaystackOrderId?.let { orderId ->
                            OutlinedButton(
                                onClick = {
                                    cashCheckoutBusy = true
                                    economyMessage = null
                                    scope.launch {
                                        runCatching { state.client.verifyPaystackCashOrder(orderId) }
                                            .onSuccess { payload ->
                                                if (payload.optString("status").equals("fulfilled", true)) {
                                                    pendingPaystackOrderId = null
                                                    reloadRewards()
                                                    state.refreshProfile()
                                                    economyMessage = "Payment confirmed. Your BLINK purchase is ready."
                                                } else economyMessage = "Paystack has not confirmed this payment yet."
                                            }.onFailure { economyMessage = it.message }
                                        cashCheckoutBusy = false
                                    }
                                }, enabled = !cashCheckoutBusy, modifier = Modifier.fillMaxWidth()
                            ) { Text(if (cashCheckoutBusy) "Checking…" else "Check Paystack payment") }
                        }

                        Text(
                            "Rewarded ads are Android-only. Daily missions, XP, wallet balance and verification are shared across Android and Windows.",
                            fontSize = 10.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        economyMessage?.let { message ->
                            Text(
                                message,
                                fontSize = 11.sp,
                                color = if (message.contains("activated", ignoreCase = true)) Color(BlinkDesignTokens.Semantic.Success) else MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }

            item {
                DesktopProgressHubPanel(state = state, actions = actions)
            }

            item {
                Surface(shape = RoundedCornerShape(22.dp), tonalElevation = 1.dp) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("Daily Missions", fontWeight = FontWeight.Black, fontSize = 18.sp)
                        Text(
                            "Complete meaningful activity for up to 20 Blink Coins + 80 XP per day.",
                            fontSize = 11.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (missions.isEmpty()) {
                            Text("Missions are syncing…", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        missions.forEach { mission ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (mission.claimed) Color(BlinkDesignTokens.Semantic.Success).copy(alpha = 0.08f)
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(mission.title, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                            Text(mission.description, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Text(
                                            "${mission.progress.coerceAtMost(mission.target)}/${mission.target}",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Black,
                                            color = if (mission.completed) Color(BlinkDesignTokens.Semantic.Success) else MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    LinearProgressIndicator(
                                        progress = { mission.progressFraction },
                                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(100.dp)),
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text("+${mission.coinReward} coins • +${mission.xpReward} XP", fontSize = 10.sp)
                                        OutlinedButton(
                                            onClick = {
                                                missionBusyKey = mission.key
                                                economyMessage = null
                                                scope.launch {
                                                    runCatching { actions.claimDailyMission(mission.key) }
                                                        .onSuccess {
                                                            reloadRewards()
                                                            state.refreshProfile()
                                                            economyMessage = "${mission.title} claimed."
                                                        }
                                                        .onFailure { economyMessage = it.message ?: "Mission claim failed." }
                                                    missionBusyKey = null
                                                }
                                            },
                                            enabled = mission.claimable && missionBusyKey == null,
                                        ) {
                                            Text(
                                                when {
                                                    mission.claimed -> "Claimed"
                                                    missionBusyKey == mission.key -> "Claiming…"
                                                    mission.claimable -> "Claim"
                                                    else -> "In progress"
                                                },
                                                fontSize = 10.sp,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun GamesScreen(state: DesktopAppState) {
    var nativeUnavailable by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text("BLINK LIFE 3D · Preview", fontWeight = FontWeight.Bold)
                Text("Optional native 3D world. Only starts after Play; online servers are not live.")
            }
            Button(onClick = {
                nativeUnavailable = !BlinkLifeNativeLauncher.launch()
            }) { Text("Play BLINK LIFE 3D") }
        }
        if (nativeUnavailable) {
            Text("Native 3D runtime unavailable in this installation. BLINK games are still accessible.",
                modifier = Modifier.padding(horizontal = 16.dp))
        }
        Box(Modifier.weight(1f)) { DesktopGeneralStudyGame() }
    }
}

@Composable
fun SettingsScreen(state: DesktopAppState) {
    var local by remember(state.settings) {
        mutableStateOf(
            state.settings ?: DesktopUserSettings(
                theme = "system",
                language = "en",
                pushNotificationsEnabled = true,
                emailNotificationsEnabled = true,
                dmPrivacy = "everyone",
                privateAccount = false,
                showOnlineStatus = true,
                readReceipts = true,
                autoplayVideos = true,
                dataSaver = false,
                reduceMotion = false,
            ),
        )
    }
    var saved by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { ScreenHeader("Settings", "Account, privacy and desktop preferences") }
        item { DesktopBugReportPanel(state) }
        item { SettingToggle("Private account", local.privateAccount) { local = local.copy(privateAccount = it); saved = false } }
        item { SettingToggle("Show online status", local.showOnlineStatus) { local = local.copy(showOnlineStatus = it); saved = false } }
        item { SettingToggle("Read receipts", local.readReceipts) { local = local.copy(readReceipts = it); saved = false } }
        item { SettingToggle("Push notifications", local.pushNotificationsEnabled) { local = local.copy(pushNotificationsEnabled = it); saved = false } }
        item { SettingToggle("Email notifications", local.emailNotificationsEnabled) { local = local.copy(emailNotificationsEnabled = it); saved = false } }
        item { SettingToggle("Autoplay videos", local.autoplayVideos) { local = local.copy(autoplayVideos = it); saved = false } }
        item { SettingToggle("Data saver", local.dataSaver) { local = local.copy(dataSaver = it); saved = false } }
        item { SettingToggle("Reduce motion", local.reduceMotion) { local = local.copy(reduceMotion = it); saved = false } }
        item {
            OutlinedTextField(local.theme, { local = local.copy(theme = it.lowercase()); saved = false }, label = { Text("Theme: system / light / dark") })
        }
        item {
            Button(onClick = {
                scope.launch {
                    runCatching { state.updateSettings(local) }.onSuccess { saved = true }
                }
            }) { Text(if (saved) "Saved" else "Save settings") }
        }
        item {
            OutlinedButton(onClick = state::signOut) { Text("Sign out") }
        }
    }
}

@Composable
fun AdminScreen(state: DesktopAppState) {
    val capability = state.adminCapability
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { ScreenHeader("Admin", "Protected Blinkng administration") }
        if (!capability.allowed) {
            item { EmptyState("Your account does not have server-authorized admin access.") }
        } else {
            item {
                Surface(shape = RoundedCornerShape(20.dp), tonalElevation = 2.dp) {
                    Column(modifier = Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Admin access verified by Supabase", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        Text("Role: ${capability.role ?: "admin"}")
                        if (capability.isOwner) Text("Owner account", fontWeight = FontWeight.Black)
                        Text("Sensitive admin operations remain routed through the existing server-side admin RPCs, not client metadata.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
internal fun DesktopFeedPostCard(
    post: DesktopFeedPost,
    viewClient: DesktopSupabaseClient? = null,
    onLike: () -> Unit,
    onBookmark: () -> Unit,
    onRepost: () -> Unit,
    onComments: () -> Unit,
    onCopyLink: () -> Unit,
    onOpenPost: (() -> Unit)? = null,
    xFeedStyle: Boolean = false,
) {
    val displayedViewCount = desktopDisplayedViewCount(post.id, post.viewCount)
    var expandedText by remember(post.id) { mutableStateOf(false) }
    var textCanExpand by remember(post.id) { mutableStateOf(false) }
    val mediaUrls = remember(post.id, post.imageUrl, post.images) {
        buildList {
            post.imageUrl?.trim()?.takeIf { it.isNotBlank() && !it.equals("null", true) }?.let(::add)
            post.images.map(String::trim)
                .filter { it.isNotBlank() && !it.equals("null", true) }
                .forEach(::add)
        }.distinct()
    }

    Surface(
        modifier = if (viewClient != null) Modifier.trackDesktopContentExposure(viewClient, post.id, displayedViewCount) else Modifier,
        shape = RoundedCornerShape(if (xFeedStyle) 0.dp else 20.dp),
        tonalElevation = if (xFeedStyle) 0.dp else 1.dp,
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(
                horizontal = if (xFeedStyle) 14.dp else 18.dp,
                vertical = if (xFeedStyle) 10.dp else 18.dp
            ),
            verticalArrangement = Arrangement.spacedBy(if (xFeedStyle) 8.dp else 10.dp)
        ) {
            if (xFeedStyle) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PresenceAvatar(post.authorName, post.authorOnline, showStatus = false)
                    Spacer(Modifier.width(7.dp))
                    Row(
                        modifier = Modifier.weight(1f)
                            .clickable(enabled = onOpenPost != null) { onOpenPost?.invoke() },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            post.authorName,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (post.authorVerified) {
                            Spacer(Modifier.width(3.dp))
                            Icon(
                                Icons.Rounded.Verified,
                                contentDescription = "Verified account",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "@${post.authorUsername}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Text(
                            " · ${compactDesktopFeedAge(post.createdAt)}",
                            fontSize = 11.sp,
                            maxLines = 1,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PresenceAvatar(post.authorName, post.authorOnline, showStatus = false)
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            VerifiedName(post.authorName, post.authorVerified)
                        }
                        Text(
                            formatTime(post.createdAt),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        "@${post.authorUsername}",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (!xFeedStyle) {
                    IconButton(onClick = onBookmark) {
                        Icon(
                            if (post.isBookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                            contentDescription = if (post.isBookmarked) "Remove saved post" else "Save post",
                            tint = if (post.isBookmarked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            }

            val body = post.text?.takeIf(String::isNotBlank) ?: post.caption.orEmpty()
            if (body.isNotBlank() && post.textStyle != null) {
                DesktopPostText(body, post.textStyle)
            } else if (body.isNotBlank()) {
                Text(
                    text = body,
                    modifier = Modifier.padding(start = if (xFeedStyle) 58.dp else 0.dp)
                        .clickable(enabled = onOpenPost != null) { onOpenPost?.invoke() },
                    fontSize = 15.sp,
                    maxLines = if (expandedText) Int.MAX_VALUE else 4,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { result ->
                        if (!expandedText && result.hasVisualOverflow) textCanExpand = true
                    },
                )
                if (textCanExpand || expandedText) {
                    Text(
                        text = if (expandedText) "Show less" else "See more",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .padding(start = if (xFeedStyle) 58.dp else 0.dp)
                            .clickable { expandedText = !expandedText },
                    )
                }
            }

            DesktopRichLinkPreview(
                text = listOfNotNull(body.takeIf(String::isNotBlank), post.linkUrl).joinToString(" "),
                modifier = Modifier.padding(start = if (xFeedStyle) 58.dp else 0.dp)
            )

            if (post.hasPoll && viewClient != null) DesktopFeedPollCard(post.id, viewClient)

            if ((post.isReel || !post.videoUrl.isNullOrBlank()) && !post.videoUrl.isNullOrBlank()) {
                DesktopReelPlayer(
                    postId = post.id,
                    videoUrl = post.videoUrl.orEmpty(),
                    client = viewClient,
                    trackReel = post.isReel,
                    modifier = Modifier.fillMaxWidth().padding(start = if (xFeedStyle) 58.dp else 0.dp),
                    height = if (xFeedStyle) 360.dp else 320.dp,
                )
            }

            if (mediaUrls.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = if (xFeedStyle) 58.dp else 0.dp)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    mediaUrls.forEachIndexed { index, url ->
                        var loadingMedia by remember(url) { mutableStateOf(true) }
                        var failedMedia by remember(url) { mutableStateOf(false) }
                        Surface(
                            modifier = Modifier.width(if (xFeedStyle) 440.dp else 520.dp)
                                .height(if (xFeedStyle) 360.dp else 320.dp),
                            shape = RoundedCornerShape(if (xFeedStyle) 14.dp else 16.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                AsyncImage(
                                    model = url,
                                    contentDescription = "Post image ${index + 1} of ${mediaUrls.size}",
                                    contentScale = if (xFeedStyle) ContentScale.Crop else ContentScale.Fit,
                                    onLoading = {
                                        loadingMedia = true
                                        failedMedia = false
                                    },
                                    onSuccess = {
                                        loadingMedia = false
                                        failedMedia = false
                                    },
                                    onError = {
                                        loadingMedia = false
                                        failedMedia = true
                                    },
                                    modifier = Modifier.fillMaxSize(),
                                )
                                if (loadingMedia) {
                                    CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
                                }
                                if (failedMedia) {
                                    Text(
                                        "Image unavailable",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 12.sp,
                                    )
                                }
                                if (mediaUrls.size > 1) {
                                    Surface(
                                        modifier = Modifier.align(Alignment.TopEnd).padding(10.dp),
                                        shape = RoundedCornerShape(100.dp),
                                        color = Color.Black.copy(alpha = 0.62f),
                                    ) {
                                        Text(
                                            "${index + 1}/${mediaUrls.size}",
                                            color = Color.White,
                                            fontSize = 10.sp,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (xFeedStyle) {
                // Five social actions first; views remain a subtle read-only
                // metric beneath them, matching Android's feed hierarchy.
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 58.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onLike) {
                            Icon(
                                if (post.isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                contentDescription = if (post.isLiked) "Unlike" else "Like",
                                tint = if (post.isLiked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(BlinkPostFormat.count(post.likeCount), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onComments) {
                            Icon(Icons.Rounded.ChatBubbleOutline, contentDescription = "Comments")
                        }
                        Text(BlinkPostFormat.count(post.commentCount), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onRepost) {
                            Icon(
                                Icons.Rounded.Repeat,
                                contentDescription = if (post.isRepostedByMe) "Undo repost" else "Repost",
                                tint = if (post.isRepostedByMe) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(BlinkPostFormat.count(post.repostCount), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = onBookmark) {
                        Icon(
                            if (post.isBookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                            contentDescription = if (post.isBookmarked) "Remove saved post" else "Save post"
                        )
                    }
                    TextButton(onClick = onCopyLink) { Text("Share", fontSize = 11.sp) }
                }
                Text(
                    text = "${BlinkPostFormat.count(displayedViewCount)} views",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Normal,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f),
                    modifier = Modifier.padding(start = 58.dp)
                        .clickable(enabled = onOpenPost != null) { onOpenPost?.invoke() }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
            } else {
                val primaryMetrics = buildList {
                    add("${displayedViewCount} views")
                    if (post.likeCount > 0) add("${post.likeCount} likes")
                }
                val secondaryMetrics = buildList {
                    if (post.commentCount > 0) add("${post.commentCount} comments")
                    if (post.shareCount > 0) add("${post.shareCount} shares")
                    if (post.repostCount > 0) add("${post.repostCount} reposts")
                }
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        primaryMetrics.joinToString("  ·  "),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.weight(1f))
                    if (secondaryMetrics.isNotEmpty()) {
                        Text(
                            secondaryMetrics.joinToString("  ·  "),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
    
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IconButton(onClick = onLike) {
                        Icon(
                            if (post.isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = if (post.isLiked) "Unlike" else "Like",
                            tint = if (post.isLiked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onComments) {
                        Icon(Icons.Rounded.ChatBubbleOutline, contentDescription = "Comments")
                    }
                    IconButton(onClick = onRepost) {
                        Icon(
                            Icons.Rounded.Repeat,
                            contentDescription = if (post.isRepostedByMe) "Undo repost" else "Repost",
                            tint = if (post.isRepostedByMe) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(onClick = onCopyLink) {
                        Text("Copy link", fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@Composable
fun ScreenHeader(title: String, subtitle: String) {
    Column {
        Text(title, fontWeight = FontWeight.Black, fontSize = 28.sp)
        Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, fontWeight = FontWeight.Bold, fontSize = 18.sp)
}

@Composable
private fun SettingToggle(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Surface(shape = RoundedCornerShape(14.dp)) {
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, modifier = Modifier.weight(1f))
            Switch(checked = checked, onCheckedChange = onChange)
        }
    }
}

@Composable
private fun Stat(label: String, value: String) {
    Column {
        Text(value, fontWeight = FontWeight.Black, fontSize = 19.sp)
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun VerifiedName(name: String, verified: Boolean, size: androidx.compose.ui.unit.TextUnit = 14.sp) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(name, fontWeight = FontWeight.Bold, fontSize = size)
        if (verified) {
            Spacer(Modifier.width(4.dp))
            Icon(Icons.Rounded.Verified, contentDescription = "Verified", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun AvatarInitial(name: String, size: androidx.compose.ui.unit.Dp = 38.dp) {
    Box(
        modifier = Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(name.trim().firstOrNull()?.uppercase() ?: "B", fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun LoadingRow() {
    Row(modifier = Modifier.fillMaxWidth().padding(20.dp), horizontalArrangement = Arrangement.Center) {
        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
    }
}

@Composable
private fun EmptyState(message: String) {
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)) {
        Text(message, modifier = Modifier.fillMaxWidth().padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun InlineError(message: String) {
    Text(message, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
}

private fun parseDesktopDailyMissions(payload: JSONObject?): List<BlinkDailyMission> {
    val array = payload?.optJSONArray("missions") ?: return emptyList()
    return buildList {
        for (index in 0 until array.length()) {
            val row = array.optJSONObject(index) ?: continue
            val key = row.optString("key").trim()
            val title = row.optString("title").trim()
            val target = row.optInt("target", 0)
            if (key.isBlank() || title.isBlank() || target <= 0) continue
            add(
                BlinkDailyMission(
                    key = key,
                    title = title,
                    description = row.optString("description").trim(),
                    progress = row.optInt("progress", 0).coerceAtLeast(0),
                    target = target,
                    coinReward = row.optInt("coin_reward", 0).coerceAtLeast(0),
                    xpReward = row.optInt("xp_reward", 0).coerceAtLeast(0),
                    claimed = row.optBoolean("claimed", false),
                )
            )
        }
    }
}

private fun parseDesktopEconomyPolicy(payload: JSONObject?): BlinkEconomyPolicy {
    val fallback = BlinkEconomyDefaults.policy
    if (payload == null) return fallback

    val milestones = payload.optJSONArray("rewarded_milestones")?.let { array ->
        buildList {
            for (index in 0 until array.length()) {
                val row = array.optJSONObject(index) ?: continue
                val ads = row.optInt("ads", 0)
                val total = row.optInt("total_coins", 0)
                if (ads > 0 && total > 0) add(BlinkRewardMilestone(ads, total))
            }
        }.sortedBy { it.ads }
    }.orEmpty().ifEmpty { fallback.rewardedMilestones }

    val packs = payload.optJSONArray("coin_packs")?.let { array ->
        buildList {
            for (index in 0 until array.length()) {
                val row = array.optJSONObject(index) ?: continue
                val id = row.optString("id").trim()
                val price = row.optInt("price_ngn", 0)
                val coins = row.optInt("coins", 0)
                if (id.isNotBlank() && price > 0 && coins > 0) add(BlinkCoinPack(id, price, coins))
            }
        }
    }.orEmpty().ifEmpty { fallback.coinPacks }

    return BlinkEconomyPolicy(
        rewardedAdBaseCoins = payload.optInt("rewarded_ad_base_coins", fallback.rewardedAdBaseCoins).coerceAtLeast(1),
        rewardedAdDailyLimit = payload.optInt("rewarded_ad_daily_limit", fallback.rewardedAdDailyLimit).coerceIn(1, 100),
        rewardedMilestones = milestones,
        blueVerificationCashNgn = payload.optInt("blue_verification_cash_ngn", fallback.blueVerificationCashNgn).coerceAtLeast(1),
        blueVerificationCoinCost = payload.optInt("blue_verification_coin_cost", fallback.blueVerificationCoinCost).coerceAtLeast(1),
        blueVerificationValidDays = payload.optInt("blue_verification_valid_days", fallback.blueVerificationValidDays).coerceIn(1, 366),
        coinPacks = packs,
        cashCheckoutEnabled = payload.optBoolean("cash_checkout_enabled", fallback.cashCheckoutEnabled),
    )
}

@Composable
private fun rememberDesktopManagedPulse(
    key: String,
    range: IntRange,
    tickMillis: Long,
    policy: BlinkActivityPulsePolicy,
    liveDataAvailable: Boolean,
    reduceMotion: Boolean,
): Int? {
    val normalized = policy.normalized()
    val minValue = minOf(range.first, range.last)
    val maxValue = maxOf(range.first, range.last)
    var value by remember(key) {
        mutableStateOf(BlinkPulseSessionStore.get(key))
    }

    LaunchedEffect(
        key,
        minValue,
        maxValue,
        tickMillis,
        normalized.minHoldMillis,
        normalized.maxStep,
        normalized.transitionStepMultiplier,
        liveDataAvailable,
        reduceMotion,
    ) {
        if (!liveDataAvailable || !normalized.enabled) return@LaunchedEffect

        if (value == null) {
            val seeded = if (minValue == maxValue) minValue else Random.nextInt(minValue, maxValue + 1)
            value = seeded
            BlinkPulseSessionStore.put(key, seeded)
        }

        val hold = maxOf(tickMillis, normalized.minHoldMillis) * if (reduceMotion) 2L else 1L
        while (true) {
            delay(hold)
            val current = value ?: continue
            val magnitude = Random.nextInt(1, normalized.maxStep + 1)
            val direction = if (Random.nextBoolean()) 1 else -1
            var next = nextPulseValue(
                current = current,
                range = minValue..maxValue,
                requestedStep = magnitude * direction,
                maxStep = normalized.maxStep,
                transitionStepMultiplier = normalized.transitionStepMultiplier,
            )
            if (next == current && current in minValue..maxValue && minValue < maxValue) {
                next = nextPulseValue(
                    current = current,
                    range = minValue..maxValue,
                    requestedStep = if (current <= minValue) 1 else -1,
                    maxStep = normalized.maxStep,
                    transitionStepMultiplier = normalized.transitionStepMultiplier,
                )
            }
            value = next
            BlinkPulseSessionStore.put(key, next)
        }
    }

    return value
}

private fun compactDesktopFeedAge(timestamp: String): String = runCatching {
    val seconds = (Instant.now().epochSecond - Instant.parse(timestamp).epochSecond).coerceAtLeast(0L)
    when {
        seconds < 60L -> "now"
        seconds < 3_600L -> "${seconds / 60L}m"
        seconds < 86_400L -> "${seconds / 3_600L}h"
        seconds < 604_800L -> "${seconds / 86_400L}d"
        seconds < 2_592_000L -> "${seconds / 604_800L}w"
        seconds < 31_536_000L -> "${seconds / 2_592_000L}mo"
        else -> "${seconds / 31_536_000L}y"
    }
}.getOrElse { BlinkPostFormat.age(timestamp) }

private fun formatTime(value: String): String = runCatching {
    val instant = Instant.parse(value)
    DateTimeFormatter.ofPattern("dd MMM, HH:mm").withZone(ZoneId.systemDefault()).format(instant)
}.getOrDefault(value.take(16))
