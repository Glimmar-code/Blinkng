package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Poll
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import com.example.BuildConfig
import com.example.data.models.ConnectHubSnapshot
import com.example.data.models.FeedPost
import com.example.data.models.LeaderboardUser
import com.example.data.models.Story
import com.example.data.models.UserProfile
import com.example.data.models.VerificationBadge
import com.blinkng.shared.broadcast.Broadcast
import com.blinkng.shared.broadcast.BroadcastType
import com.example.viewmodel.BlinkBroadcastUiState
import com.example.viewmodel.BlinkBroadcastViewModel
import com.example.data.network.NetworkMonitor
import com.blinkng.shared.BlinkFeedScrollMotion
import com.example.data.repository.FollowStateStore
import com.example.data.repository.UserInteractionRepository
import com.example.performance.FeedScrollPerformanceMonitor
import com.example.performance.rememberBlinkReduceMotion
import com.example.data.supabase.BlinkEconomyService
import com.example.data.supabase.BlinkDropDiscovery
import com.example.data.supabase.BlinkDropsService
import com.example.ui.components.BlinkDropDiscoveryCard
import com.example.ui.components.BlinkNativeAdPlacement
import com.example.ui.components.BlinkSponsoredNativeAd
import com.example.ui.components.CreatePostFab
import com.example.ui.components.FeedTabs
import com.example.ui.components.FeedUtilityRow
import com.example.ui.components.FeedTopBar
import com.example.ui.components.FeedReferenceStatsRow
import com.example.ui.components.PostCard
import com.example.ui.components.PremiumPullRefreshIndicator
import com.example.ui.components.shimmerBackground
import com.example.ui.theme.FeedBackground
import com.example.ui.theme.FeedCardSurface
import com.example.util.safeInt
import com.example.util.safeString
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt
import kotlin.random.Random

private enum class PremiumFeedFilter { ALL, PHOTOS, POLLS }

private const val FEED_SPONSORED_INTERVAL = 10

private sealed interface PremiumHomeRow {
    data class PostRow(val post: FeedPost, val sourceIndex: Int) : PremiumHomeRow
    data class BoostedPostRow(val placement: BlinkPromotedFeedPlacement, val slot: Int) : PremiumHomeRow
    data class MarketSponsoredRow(val placement: BlinkPromotedDiscoveryPlacement, val slot: Int) : PremiumHomeRow
    data class ReelPreviewRow(val reel: FeedPost, val slot: Int) : PremiumHomeRow
    data class SponsoredRow(val slot: Int) : PremiumHomeRow
    data class DropDiscoveryRow(val item: BlinkDropDiscovery, val slot: Int) : PremiumHomeRow
    data class InlineCampaignRow(val campaign: Broadcast) : PremiumHomeRow
}

private fun premiumHomeRowKey(row: PremiumHomeRow): String =
    when (row) {
        is PremiumHomeRow.PostRow -> "post:${row.post.id}"
        is PremiumHomeRow.BoostedPostRow -> "boosted:${row.placement.campaignId}:${row.slot}"
        is PremiumHomeRow.MarketSponsoredRow -> "market_sponsored:${row.placement.campaignId}:${row.slot}"
        is PremiumHomeRow.ReelPreviewRow -> "reel_preview:${row.slot}:${row.reel.id}"
        is PremiumHomeRow.SponsoredRow -> "sponsored:${row.slot}"
        is PremiumHomeRow.DropDiscoveryRow -> "drop_discovery:${row.item.dropId}:${row.slot}"
        is PremiumHomeRow.InlineCampaignRow -> "inline_campaign:${row.campaign.id}"
    }

private fun buildPremiumHomeRows(
    posts: List<FeedPost>,
    reels: List<FeedPost>,
    promotedPosts: List<BlinkPromotedFeedPlacement>,
    marketPromotions: List<BlinkPromotedDiscoveryPlacement>,
    dropDiscovery: List<BlinkDropDiscovery>,
    seed: Int
): List<PremiumHomeRow> {
    if (posts.isEmpty()) {
        return dropDiscovery.take(1).mapIndexed { slot, item ->
            PremiumHomeRow.DropDiscoveryRow(item, slot)
        }
    }

    val random = Random(seed)
    val rows = ArrayList<PremiumHomeRow>(
        posts.size + (posts.size / 5) + promotedPosts.size + dropDiscovery.size + 2
    )
    var postsSincePreview = 0
    var nextGap = random.nextInt(10, 21)
    var reelSlot = 0
    var sponsoredSlot = 0
    var promotedSlot = 0
    var marketSponsoredSlot = 0
    var dropSlot = 0
    var postsSinceDrop = 0
    var nextDropGap = 5

    // Only a live Giveaway gets the first slot. Missed/ended Giveaways follow
    // the same five-organic-post spacing instead of displacing a live feed post.
    if (dropDiscovery.firstOrNull()?.status?.equals("ACTIVE", ignoreCase = true) == true) {
        rows += PremiumHomeRow.DropDiscoveryRow(dropDiscovery.first(), dropSlot++)
    }

    posts.forEachIndexed { index, post ->
        rows += PremiumHomeRow.PostRow(post, index)
        postsSincePreview += 1
        postsSinceDrop += 1

        val organicPosition = index + 1

        if (
            dropSlot < dropDiscovery.size &&
            postsSinceDrop >= nextDropGap &&
            index < posts.lastIndex
        ) {
            rows += PremiumHomeRow.DropDiscoveryRow(
                item = dropDiscovery[dropSlot],
                slot = dropSlot
            )
            dropSlot += 1
            postsSinceDrop = 0
            nextDropGap = 5
        }
        val shouldInsertBoosted =
            promotedSlot < promotedPosts.size &&
                organicPosition >= 5 &&
                (organicPosition - 5) % 10 == 0 &&
                index < posts.lastIndex
        val shouldInsertSponsored =
            shouldInsertSponsoredAfter(organicPosition, FEED_SPONSORED_INTERVAL)

        if (shouldInsertBoosted) {
            rows += PremiumHomeRow.BoostedPostRow(
                placement = promotedPosts[promotedSlot],
                slot = promotedSlot
            )
            promotedSlot += 1
            postsSincePreview = 0
            nextGap = random.nextInt(10, 21)
        } else if (shouldInsertSponsored) {
            if (marketSponsoredSlot < marketPromotions.size) {
                rows += PremiumHomeRow.MarketSponsoredRow(marketPromotions[marketSponsoredSlot], marketSponsoredSlot)
                marketSponsoredSlot += 1
            } else rows += PremiumHomeRow.SponsoredRow(slot = sponsoredSlot++)
            postsSincePreview = 0
            nextGap = random.nextInt(10, 21)
        } else if (reels.isNotEmpty() && postsSincePreview >= nextGap) {
            rows += PremiumHomeRow.ReelPreviewRow(
                reel = reels[reelSlot % reels.size],
                slot = reelSlot
            )
            reelSlot += 1
            postsSincePreview = 0
            nextGap = random.nextInt(10, 21)
        }
    }
    return rows
}

/**
 * Keeps the ranked feed order stable for the current browsing session.
 *
 * The server ranking algorithm still decides the ranked payload. Background/realtime
 * updates refresh the data of rows already in-session. Newly arrived rows are
 * appended after currently visible posts, never inserted ahead of the reader.
 * An explicit refresh can replace the entire ranked snapshot.
 */
private fun mergeStablePremiumFeed(
    current: List<FeedPost>,
    latest: List<FeedPost>,
    appendNew: Boolean
): List<FeedPost> {
    val currentUnique = current.distinctBy { it.id }
    val latestUnique = latest.distinctBy { it.id }
    if (currentUnique.isEmpty()) return latestUnique
    if (latestUnique.isEmpty()) return currentUnique

    val latestById = latestUnique.associateBy { it.id }
    val updatedInPlace = currentUnique.map { existing ->
        latestById[existing.id] ?: existing
    }
    if (!appendNew) return updatedInPlace

    val existingIds = currentUnique.asSequence().map { it.id }.toHashSet()
    return updatedInPlace + latestUnique.filter { it.id !in existingIds }
}

/**
 * Premium feed shell.
 *
 * For You and Following stay inside Home. Reels and Connect use the persistent
 * bottom navigation, while Rank, Game, Store, Boost and BLINK Giveaway remain visible Home shortcuts.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PremiumFeedScreen(
    contestTarget: com.example.sharing.ContestVoteTarget? = null,
    onContestTargetOpened: () -> Unit = {},
    posts: List<FeedPost>,
    followingPosts: List<FeedPost> = emptyList(),
    reels: List<FeedPost>,
    stories: List<Story>,
    profiles: List<UserProfile>,
    currentUserProfile: UserProfile? = null,
    blinkCoinBalance: Long = 0L,
    leaderboardUsers: List<LeaderboardUser>,
    connectHub: ConnectHubSnapshot = ConnectHubSnapshot(),
    connectHubActions: ConnectHubActions = ConnectHubActions(),
    isConnectHubLoading: Boolean = false,
    isProfilesLoading: Boolean = false,
    currentUsername: String,
    userAvatar: String,
    currentSubTab: Int,
    onSubTabChanged: (Int) -> Unit,
    isDark: Boolean,
    onLikePost: (String) -> Unit,
    onCommentPost: (String) -> Unit,
    onBookmarkPost: (String) -> Unit,
    onRepostPost: (String) -> Unit,
    onSharePost: (String) -> Unit,
    onOptionsClick: (FeedPost) -> Unit,
    onDeletePost: (String) -> Unit = {},
    onProfileClick: (String) -> Unit,
    onAddStoryClick: () -> Unit,
    onStoryClick: (Story) -> Unit,
    onOpenCreatePost: () -> Unit,
    onOpenCreateReel: () -> Unit = onOpenCreatePost,
    onOpenActivity: () -> Unit,
    onOpenMenu: () -> Unit,
    onToggleTheme: () -> Unit,
    isServerConnected: Boolean = true,
    activityPulsePolicy: com.blinkng.shared.BlinkActivityPulsePolicy = com.blinkng.shared.BlinkActivityPulseDefaults.policy,
    onActivityPulseEvent: (surface: String, eventType: String, realCount: Int, displayedValue: Int?, metadata: Map<String, String>) -> Unit = { _, _, _, _, _ -> },
    isLoading: Boolean = false,
    isRefreshing: Boolean = false,
    isRefreshingFollowing: Boolean = isRefreshing,
    isRefreshingReels: Boolean = isRefreshing,
    postsRefreshRevision: Int = 0,
    followingRefreshRevision: Int = 0,
    errorMessage: String? = null,
    followingErrorMessage: String? = null,
    paginationErrorMessage: String? = null,
    followingPaginationErrorMessage: String? = null,
    onRefresh: () -> Unit = {},
    onRefreshFollowing: () -> Unit = onRefresh,
    onFollowingVisible: () -> Unit = {},
    onRefreshReels: () -> Unit = onRefresh,
    onRetry: () -> Unit = {},
    onViewedPost: (String) -> Unit = {},
    onVotePoll: (postId: String, optionId: String) -> Unit = { _, _ -> },
    onDirectMessage: (partner: String, partnerName: String?, partnerAvatar: String?) -> Unit = { _, _, _ -> },
    onSearchClick: () -> Unit = {},
    isAdmin: Boolean = false,
    onAdminClick: () -> Unit = {},
    onItemsClick: () -> Unit = {},
    onGetCoinsClick: () -> Unit = {},
    onLeaderboardClick: () -> Unit = {},
    onStoreClick: () -> Unit = {},
    onBoostClick: () -> Unit = {},
    onDropsClick: () -> Unit = {},
    onOpenGiveaway: (String) -> Unit = { onDropsClick() },
    onGameClick: () -> Unit = {},
    onMarketClick: () -> Unit = {},
    onOpenMarketListing: (com.example.data.models.MarketItem) -> Unit = {},
    onMessageClick: () -> Unit = {},
    hasMorePosts: Boolean = false,
    hasMoreFollowingPosts: Boolean = false,
    hasMoreReels: Boolean = false,
    isLoadingMorePosts: Boolean = false,
    isLoadingMoreFollowingPosts: Boolean = false,
    isLoadingMoreReels: Boolean = false,
    onLoadMorePosts: () -> Unit = {},
    onLoadMoreFollowingPosts: () -> Unit = {},
    onLoadMoreReels: () -> Unit = {},
    homeReselectSignal: Int = 0,
    onOpenFeedPost: (FeedPost) -> Unit = {},
    onBottomBarVisibilityChange: (Boolean) -> Unit = {},
    onReelFullscreenChange: (Boolean) -> Unit = {},
    isBottomNavigationVisible: Boolean = true,
    onBottomBarTravelChange: (Float) -> Unit = {},
    isMainPageActive: Boolean = true,
    hasUnreadNotifications: Boolean = false,
    unreadNotificationCount: Int = 0,
    routedReelId: String? = null,
    isInteractionOverlayOpen: Boolean = false,
    hiddenFeedPostIds: Set<String> = emptySet(),
    mutedFeedAuthors: Set<String> = emptySet(),
    broadcastState: BlinkBroadcastUiState? = null,
    broadcastViewModel: BlinkBroadcastViewModel? = null,
    isBroadcastAdmin: Boolean = false,
    onOpenBroadcastRoute: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val resumePrefs = remember(context) {
        context.getSharedPreferences("blink_resume_positions", android.content.Context.MODE_PRIVATE)
    }
    val resumeUserKey = remember(currentUsername) {
        currentUsername.trim().removePrefix("@").lowercase().ifBlank { "anonymous" }
    }
    // A new app process always lands on For You; rememberSaveable still retains
    // Following during activity recreation and normal in-app navigation.
    var feedLane by rememberSaveable(resumeUserKey) { mutableIntStateOf(0) }
    var showContestPeople by rememberSaveable(resumeUserKey) { mutableStateOf(false) }
    // An explicit Following visit fetches only that lane. The ViewModel's
    // per-account cooldown handles repeat composition or quick tab changes.
    LaunchedEffect(feedLane, currentSubTab, isMainPageActive, resumeUserKey) {
        if (feedLane == 1 && currentSubTab == 0 && isMainPageActive) {
            onFollowingVisible()
        }
    }
    val followingIds by FollowStateStore.followingIds.collectAsState()
    var launchReelId by rememberSaveable(resumeUserKey) { mutableStateOf<String?>(null) }
    var launchReelPositionMs by rememberSaveable(resumeUserKey) { mutableStateOf(0L) }

    LaunchedEffect(currentSubTab) {
        if (currentSubTab != 1 && launchReelId != null) {
            launchReelId = null
            launchReelPositionMs = 0L
        }
    }

    fun openReelsAt(reelId: String? = null, positionMs: Long = 0L) {
        launchReelId = reelId
        launchReelPositionMs = positionMs.coerceAtLeast(0L)
        onSubTabChanged(1)
    }

    LaunchedEffect(currentUsername) {
        if (currentUsername.isNotBlank()) FollowStateStore.refresh()
    }

    val followedAuthorKeys = remember(profiles, followingIds) {
        profiles.asSequence()
            .filter { it.id in followingIds }
            .flatMap { sequenceOf(it.username, it.fullName) }
            .map { it.trim().removePrefix("@").lowercase() }
            .filter { it.isNotBlank() }
            .toSet()
    }

    // The five-page HorizontalPager in MainActivity already draws the outgoing
    // and incoming full-sized pages under the user's finger. Duplicating its
    // transition here caused two independently moving copies of Reels/Connect,
    // player remounts and dark seams on quick tab changes.
    AnimatedContent(
        targetState = currentSubTab,
        transitionSpec = {
            androidx.compose.animation.EnterTransition.None togetherWith
                androidx.compose.animation.ExitTransition.None
        },
        label = "feedReelsConnectTransition",
    ) { page ->
    when (page) {
        0 -> PremiumHomeFeed(
            isScreenActive = isMainPageActive,
            posts = if (feedLane == 1) followingPosts else posts,
            reels = reels,
            profiles = profiles,
            currentUsername = currentUsername,
            userAvatar = userAvatar,
            worldRank = currentUserProfile?.worldRank ?: 0,
            userIsOnline = currentUserProfile?.onlineNow == true,
            blinkCoinBalance = blinkCoinBalance,
            resumeUserKey = resumeUserKey,
            isDark = isDark,
            laneIndex = feedLane,
            followedAuthorKeys = followedAuthorKeys,
            hiddenFeedPostIds = hiddenFeedPostIds,
            mutedFeedAuthors = mutedFeedAuthors,
            currentSubTab = currentSubTab,
            broadcastState = broadcastState,
            broadcastViewModel = broadcastViewModel,
            isBroadcastAdmin = isBroadcastAdmin,
            isLoading = if (feedLane == 1) (isRefreshingFollowing || isLoading) && followingPosts.isEmpty() else isLoading,
            isRefreshing = if (feedLane == 1) isRefreshingFollowing else isRefreshing,
            refreshRevision = if (feedLane == 1) followingRefreshRevision else postsRefreshRevision,
            isServerConnected = isServerConnected,
            errorMessage = if (feedLane == 1) followingErrorMessage else errorMessage,
            paginationErrorMessage = if (feedLane == 1) followingPaginationErrorMessage else paginationErrorMessage,
            hasMorePosts = if (feedLane == 1) hasMoreFollowingPosts else hasMorePosts,
            hasMoreReels = hasMoreReels,
            isLoadingMorePosts = if (feedLane == 1) isLoadingMoreFollowingPosts else isLoadingMorePosts,
            isLoadingMoreReels = isLoadingMoreReels,
            homeReselectSignal = homeReselectSignal,
            hasUnreadNotifications = hasUnreadNotifications,
            unreadNotificationCount = unreadNotificationCount,
            onLaneChanged = { feedLane = it.coerceIn(0, 1) },
            onLikePost = onLikePost,
            onCommentPost = onCommentPost,
            onBookmarkPost = onBookmarkPost,
            onRepostPost = onRepostPost,
            onSharePost = onSharePost,
            onOptionsClick = onOptionsClick,
            onDeletePost = onDeletePost,
            onProfileClick = onProfileClick,
            onDirectMessage = onDirectMessage,
            onOpenCreatePost = onOpenCreatePost,
            onOpenActivity = onOpenActivity,
            onOpenMenu = onOpenMenu,
            onSearchClick = onSearchClick,
            isAdmin = isAdmin,
            onAdminClick = onAdminClick,
            onItemsClick = onItemsClick,
            onGetCoinsClick = onGetCoinsClick,
            onLeaderboardClick = onLeaderboardClick,
            onStoreClick = onStoreClick,
            onBoostClick = onBoostClick,
            onDropsClick = onDropsClick,
            onOpenGiveaway = onOpenGiveaway,
            onOpenMarketListing = onOpenMarketListing,
            onRefresh = if (feedLane == 1) onRefreshFollowing else onRefresh,
            onRetry = if (feedLane == 1) onRefreshFollowing else onRetry,
            onViewedPost = onViewedPost,
            onVotePoll = onVotePoll,
            onLoadMorePosts = if (feedLane == 1) onLoadMoreFollowingPosts else onLoadMorePosts,
            onLoadMoreReels = onLoadMoreReels,
            onBottomBarVisibilityChange = onBottomBarVisibilityChange,
            isBottomNavigationVisible = isBottomNavigationVisible,
            onOpenFeedPost = onOpenFeedPost,
            onBottomBarTravelChange = onBottomBarTravelChange,
            onGameClick = onGameClick,
            onReelClick = { openReelsAt() },
            onOpenInlineReel = { reelId, positionMs -> openReelsAt(reelId, positionMs) },
            onOpenBroadcastRoute = onOpenBroadcastRoute
        )

        1 -> FeedScreen(
            isScreenActive = isMainPageActive,
            posts = posts,
            reels = reels,
            followingReels = followingPosts.filter { it.isReel || !it.videoUrl.isNullOrBlank() },
            stories = stories,
            profiles = profiles,
            leaderboardUsers = leaderboardUsers,
            connectHub = connectHub,
            connectHubActions = connectHubActions,
            isConnectHubLoading = isConnectHubLoading,
            currentUsername = currentUsername,
            userAvatar = userAvatar,
            currentSubTab = 1,
            onSubTabChanged = onSubTabChanged,
            hasUnreadNotifications = hasUnreadNotifications,
            isDark = isDark,
            onLikePost = onLikePost,
            onCommentPost = onCommentPost,
            onBookmarkPost = onBookmarkPost,
            onRepostPost = onRepostPost,
            onSharePost = onSharePost,
            onOptionsClick = onOptionsClick,
            onDeletePost = onDeletePost,
            onProfileClick = onProfileClick,
            onAddStoryClick = onAddStoryClick,
            onStoryClick = onStoryClick,
            onOpenCreatePost = onOpenCreatePost,
            onOpenCreateReel = onOpenCreateReel,
            onOpenActivity = onOpenActivity,
            onOpenMenu = onOpenMenu,
            onToggleTheme = onToggleTheme,
            isServerConnected = isServerConnected,
            isLoading = isLoading,
            isRefreshing = isRefreshingReels,
            isRefreshingFollowing = isRefreshingFollowing,
            errorMessage = errorMessage,
            onRefresh = onRefreshReels,
            onRefreshFollowing = onRefreshFollowing,
            onRetry = onRetry,
            onViewedPost = onViewedPost,
            onVotePoll = onVotePoll,
            onDirectMessage = onDirectMessage,
            onSearchClick = onSearchClick,
            onLeaderboardClick = onLeaderboardClick,
            onMarketClick = onMarketClick,
            onMessageClick = onMessageClick,
            hasMorePosts = hasMorePosts,
            hasMoreReels = hasMoreReels,
            hasMoreFollowingReels = hasMoreFollowingPosts,
            isLoadingMorePosts = isLoadingMorePosts,
            isLoadingMoreReels = isLoadingMoreReels,
            isLoadingMoreFollowingReels = isLoadingMoreFollowingPosts,
            onLoadMorePosts = onLoadMorePosts,
            onLoadMoreReels = onLoadMoreReels,
            onLoadMoreFollowingReels = onLoadMoreFollowingPosts,
            isInteractionOverlayOpen = isInteractionOverlayOpen,
            homeReselectSignal = homeReselectSignal,
            onBottomBarVisibilityChange = onBottomBarVisibilityChange,
            onReelFullscreenChange = onReelFullscreenChange,
            initialReelId = routedReelId ?: launchReelId,
            initialReelPositionMs = if (routedReelId != null) 0L else launchReelPositionMs
        )

        2 -> if (showContestPeople) {
            Box(Modifier.fillMaxSize()) {
                PremiumConnectHost(
            posts = posts,
            profiles = profiles,
            currentUserProfile = currentUserProfile,
            currentUsername = currentUsername,
            userAvatar = userAvatar,
            isDark = isDark,
            onOpenMenu = onOpenMenu,
            onOpenActivity = onOpenActivity,
            onProfileClick = onProfileClick,
            onDirectMessage = onDirectMessage,
            connectHub = connectHub,
            connectHubActions = connectHubActions,
            isConnectHubLoading = isConnectHubLoading,
            isProfilesLoading = isProfilesLoading,
            isLiveDataAvailable = isServerConnected,
            activityPulsePolicy = activityPulsePolicy,
            onActivityPulseEvent = onActivityPulseEvent,
            onHomeClick = {
                feedLane = 0
                onSubTabChanged(0)
            },
            onReelClick = { openReelsAt() },
            onGameClick = { onSubTabChanged(3) },
            onSearchClick = onSearchClick,
            onOpenPost = onOpenFeedPost,
            onLikePost = onLikePost,
            onCommentPost = onCommentPost,
            onBookmarkPost = onBookmarkPost,
            onRepostPost = onRepostPost,
            onOptionsClick = onOptionsClick,
            hasUnreadNotifications = hasUnreadNotifications
                )
                androidx.compose.material3.TextButton(
                    onClick = { showContestPeople = false },
                    modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding()
                ) { androidx.compose.material3.Text("Back to Contest") }
            }
        } else {
            Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
                    .statusBarsPadding()
            ) {
                BlinkContestScreen(
                    onDiscoverPeople = { showContestPeople = true },
                    target = contestTarget,
                    onTargetHandled = onContestTargetOpened
                )
            }
        }

        3 -> PremiumGameHost(
            userAvatar = userAvatar,
            currentUsername = currentUsername,
            leaderboardUsers = leaderboardUsers,
            connectHub = connectHub,
            connectHubActions = connectHubActions,
            isDark = isDark,
            hasUnreadNotifications = hasUnreadNotifications,
            onOpenMenu = onOpenMenu,
            onOpenActivity = onOpenActivity,
            onProfileClick = onProfileClick,
            onSearchClick = onSearchClick,
            onForYou = {
                feedLane = 0
                onSubTabChanged(0)
            },
            onFollowing = {
                feedLane = 1
                onSubTabChanged(0)
            },
            onReel = { openReelsAt() }
        )

        else -> onSubTabChanged(0)
    }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PremiumHomeFeed(
    isScreenActive: Boolean,
    posts: List<FeedPost>,
    reels: List<FeedPost>,
    profiles: List<UserProfile>,
    currentUsername: String,
    userAvatar: String,
    worldRank: Int,
    userIsOnline: Boolean,
    blinkCoinBalance: Long,
    resumeUserKey: String,
    isDark: Boolean,
    laneIndex: Int,
    followedAuthorKeys: Set<String>,
    hiddenFeedPostIds: Set<String>,
    mutedFeedAuthors: Set<String>,
    currentSubTab: Int,
    broadcastState: BlinkBroadcastUiState?,
    broadcastViewModel: BlinkBroadcastViewModel?,
    isBroadcastAdmin: Boolean,
    isLoading: Boolean,
    isRefreshing: Boolean,
    refreshRevision: Int,
    isServerConnected: Boolean,
    errorMessage: String?,
    paginationErrorMessage: String?,
    hasMorePosts: Boolean,
    hasMoreReels: Boolean,
    isLoadingMorePosts: Boolean,
    isLoadingMoreReels: Boolean,
    homeReselectSignal: Int,
    hasUnreadNotifications: Boolean,
    unreadNotificationCount: Int,
    onLaneChanged: (Int) -> Unit,
    onLikePost: (String) -> Unit,
    onCommentPost: (String) -> Unit,
    onBookmarkPost: (String) -> Unit,
    onRepostPost: (String) -> Unit,
    onSharePost: (String) -> Unit,
    onOptionsClick: (FeedPost) -> Unit,
    onDeletePost: (String) -> Unit,
    onProfileClick: (String) -> Unit,
    onDirectMessage: (partner: String, partnerName: String?, partnerAvatar: String?) -> Unit,
    onOpenCreatePost: () -> Unit,
    onOpenActivity: () -> Unit,
    onOpenMenu: () -> Unit,
    onSearchClick: () -> Unit,
    isAdmin: Boolean,
    onAdminClick: () -> Unit,
    onItemsClick: () -> Unit,
    onGetCoinsClick: () -> Unit,
    onLeaderboardClick: () -> Unit,
    onStoreClick: () -> Unit,
    onBoostClick: () -> Unit,
    onDropsClick: () -> Unit,
    onOpenGiveaway: (String) -> Unit,
    onOpenMarketListing: (com.example.data.models.MarketItem) -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onViewedPost: (String) -> Unit,
    onVotePoll: (postId: String, optionId: String) -> Unit,
    onLoadMorePosts: () -> Unit,
    onLoadMoreReels: () -> Unit,
    onBottomBarVisibilityChange: (Boolean) -> Unit,
    isBottomNavigationVisible: Boolean,
    onOpenFeedPost: (FeedPost) -> Unit,
    onBottomBarTravelChange: (Float) -> Unit,
    onGameClick: () -> Unit,
    onReelClick: () -> Unit,
    onOpenInlineReel: (reelId: String, positionMs: Long) -> Unit,
    onOpenBroadcastRoute: (String) -> Unit
) {
    val homeBackground = if (isDark) MaterialTheme.colorScheme.background else Color.White
    val context = LocalContext.current
    val imageLoader = context.imageLoader
    val uiScope = rememberCoroutineScope()
    val interactionRepository = remember { UserInteractionRepository() }
    val pendingCoinGiftRequests = remember { mutableStateMapOf<String, String>() }
    val feedFollowedIds by FollowStateStore.followingIds.collectAsState()
    // The Home feed must hydrate follows independently. Previously only Reels
    // called refresh(), leaving Home to show '+ Follow' for existing follows.
    LaunchedEffect(resumeUserKey) { FollowStateStore.refresh() }
    val authorProfilesById = remember(profiles) {
        profiles.filter { it.id.isNotBlank() }.associateBy { it.id.trim() }
    }
    val authorProfilesByHandle = remember(profiles) {
        profiles.filter { it.username.isNotBlank() }.associateBy {
            it.username.trim().removePrefix("@").lowercase()
        }
    }
    fun authorProfileFor(post: FeedPost): UserProfile? =
        findFeedAuthorProfile(post, authorProfilesById, authorProfilesByHandle)

    // All cards for the same creator observe one in-flight follow request.
    // This prevents double taps from submitting Follow then Unfollow before
    // the optimistic server mutation has finished reconciling.
    var pendingAuthorFollowIds by remember(resumeUserKey) { mutableStateOf<Set<String>>(emptySet()) }
    // Immediately remove explicitly unfollowed creators from cached Following rows.
    // Missing posts in a limited server page alone are NOT evidence of deletion.
    var locallyUnfollowedAuthorIds by remember(resumeUserKey) { mutableStateOf<Set<String>>(emptySet()) }
    fun requestAuthorFollow(id: String, shouldFollow: Boolean) {
        if (id.isBlank() || id in pendingAuthorFollowIds) return
        pendingAuthorFollowIds = pendingAuthorFollowIds + id
        uiScope.launch {
            try {
                if (FollowStateStore.setFollowing(id, shouldFollow)) {
                    // Failed RPCs roll back in FollowStateStore; do not hide a
                    // creator permanently when their Unfollow did not succeed.
                    locallyUnfollowedAuthorIds = if (shouldFollow) locallyUnfollowedAuthorIds - id
                        else locallyUnfollowedAuthorIds + id
                }
            } finally {
                pendingAuthorFollowIds = pendingAuthorFollowIds - id
            }
        }
    }
    val resumePrefs = remember(context) {
        context.getSharedPreferences("blink_resume_positions", android.content.Context.MODE_PRIVATE)
    }
    val laneResumeKey = "$resumeUserKey:$laneIndex"
    val navScrollTravelPx = remember(laneResumeKey) { mutableStateOf(0f) }
    // The first visit in a fresh process opens at the top with the full feed.
    // Returning from another in-app screen may recover the saved scroll/filter.
    val restoreWithinProcess = remember(laneResumeKey) {
        FeedLaneProcessVisit.shouldRestore(laneResumeKey)
    }
    val listState = rememberLazyListState()
    var restoredLaneResumeKey by remember { mutableStateOf<String?>(null) }
    var restoringScroll by remember { mutableStateOf(false) }
    val pullState = rememberPullToRefreshState()
    val density = LocalDensity.current
    // Bottom navigation includes the system gesture bar inset.
    val bottomNavigationInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // The bottom rail contains a single-line label. At large accessibility font
    // scales, the old fixed 64dp reservation allowed that label to be clipped and
    // let the feed content slide under the expanded rail.
    val bottomRailHeight = maxOf(64.dp, (38f + 14f * density.fontScale).dp)
    val reduceMotion = rememberBlinkReduceMotion()
    // The bottom bar lives in MainActivity's overlay. Reserving its 64dp
    // while hidden creates an invisible viewport gap on narrow phones.
    val bottomRailClearance by androidx.compose.animation.core.animateDpAsState(
        targetValue = if (isBottomNavigationVisible) bottomRailHeight + bottomNavigationInset else bottomNavigationInset,
        animationSpec = tween(if (reduceMotion) 0 else 180),
        label = "feedBottomRailClearance"
    )
    // Keep Create 16dp above the actual navigation rail. The rail height
    // already follows accessibility font scaling, so the action cannot drift
    // into the navigation controls or float unnecessarily high above them.
    val createFabClearance by androidx.compose.animation.core.animateDpAsState(
        targetValue = if (isBottomNavigationVisible) bottomRailHeight + 16.dp + bottomNavigationInset else 24.dp + bottomNavigationInset,
        animationSpec = tween(if (reduceMotion) 0 else 180),
        label = "feedCreateFabClearance"
    )
    // The list needs a small tail so the last post can clear the floating Create
    // action, but it must not keep reserving the full navigation rail after that
    // rail has been dismissed. A fixed 64dp tail made the feed look like it had
    // stopped scrolling on compact phones.
    val feedContentBottomClearance by androidx.compose.animation.core.animateDpAsState(
        targetValue = if (isBottomNavigationVisible) 64.dp else 24.dp,
        animationSpec = tween(if (reduceMotion) 0 else 180),
        label = "feedContentBottomClearance"
    )
    // Organic Home post views belong exclusively to PostCard's content-view pipeline.
    // The older list observer also called record_post_view and could double count.
    val latestRefresh by rememberUpdatedState(onRefresh)
    val refreshingNow by rememberUpdatedState(isRefreshing)
    val lastRefreshTapMs = remember(laneResumeKey) { longArrayOf(0L) }
    val requestSafeRefresh = {
        val now = android.os.SystemClock.elapsedRealtime()
        if (!refreshingNow && canRequestFeedRefresh(now, lastRefreshTapMs[0])) {
            lastRefreshTapMs[0] = now
            latestRefresh()
        }
    }
    val deliveredBoostImpressions = remember(laneResumeKey) { mutableSetOf<String>() }
    val performanceMonitor = remember(context, laneResumeKey) {
        FeedScrollPerformanceMonitor(context.applicationContext)
    }
    DisposableEffect(performanceMonitor) {
        onDispose { performanceMonitor.stop() }
    }
    var filter by remember(laneResumeKey) {
        mutableStateOf(
            if (!restoreWithinProcess) PremiumFeedFilter.ALL else runCatching {
                PremiumFeedFilter.valueOf(
                    resumePrefs.safeString(
                        "home_filter:$laneResumeKey",
                        PremiumFeedFilter.ALL.name
                    ) ?: PremiumFeedFilter.ALL.name
                )
            }.getOrDefault(PremiumFeedFilter.ALL)
        )
    }
    LaunchedEffect(filter, laneResumeKey) {
        resumePrefs.edit()
            .putString("home_filter:$laneResumeKey", filter.name)
            .apply()
    }
    var filterMenuVisible by remember { mutableStateOf(false) }
    var previousFilter by remember(laneResumeKey) { mutableStateOf(filter) }
    LaunchedEffect(filter, laneResumeKey) {
        if (previousFilter != filter) {
            previousFilter = filter
            // A new filter must never inherit an off-screen LazyColumn anchor.
            listState.scrollToItem(0)
        }
    }
    var screenVisible by remember { mutableStateOf(false) }
    // For You / Following remain available via their explicit tabs.
    // Horizontal page navigation is owned by the parent destination observer,
    // so image galleries can handle their own swipes.

    // The upper feed chrome slides and fades together with the actual scroll offset.
    // Layout/layer updates avoid recomposing post cards on every scroll frame and the
    // For You/Following tabs remain pinned below the collapsing region.
    val headerDirectionDeadZone = with(density) { 12.dp.toPx() }
    val headerHeightPx = remember(laneResumeKey) { mutableStateOf(0f) }
    val headerOffsetPx = remember(laneResumeKey) { mutableStateOf(0f) }
    val headerScrollDirection = remember(laneResumeKey) { intArrayOf(0) }
    val pendingDirectionDistancePx = remember(laneResumeKey) { floatArrayOf(0f) }
    val lastFlingVelocityY = remember(laneResumeKey) { floatArrayOf(0f) }
    val pendingRestoredHeaderFraction = remember(laneResumeKey) { floatArrayOf(0f) }
    var fabExpanded by remember(laneResumeKey) { mutableStateOf(false) }
    var idleSignal by remember(laneResumeKey) { mutableIntStateOf(0) }
    var fingerDown by remember(laneResumeKey) { mutableStateOf(false) }

    // Only show the label after six uninterrupted seconds with no active gesture.
    LaunchedEffect(laneResumeKey, idleSignal, fingerDown, listState.isScrollInProgress, isScreenActive) {
        fabExpanded = false
        if (isScreenActive && !fingerDown && !listState.isScrollInProgress) {
            delay(6_000L)
            if (!fingerDown && !listState.isScrollInProgress) fabExpanded = true
        }
    }

    val networkMonitor = remember(context) { NetworkMonitor(context) }
    val isOnline by networkMonitor.isOnline.collectAsState(
        initial = networkMonitor.isCurrentlyOnline()
    )
    var offlineEmptyConfirmed by remember { mutableStateOf(false) }

    // Freeze positional order for this lane while keeping each existing post's live data
    // fresh. This prevents realtime/background re-ranking from inserting a post ahead of
    // the user's current scroll position. The ranking algorithm itself is untouched.
    var stableRankedPosts by remember(laneResumeKey) { mutableStateOf(posts) }
    var stableRankedReels by remember(laneResumeKey) { mutableStateOf(reels) }
    var postRefreshWasRunning by remember(laneResumeKey) { mutableStateOf(isRefreshing) }
    var seenRefreshRevision by remember(laneResumeKey) { mutableIntStateOf(refreshRevision) }
    var reelRefreshWasRunning by remember(laneResumeKey) { mutableStateOf(isRefreshing) }
    var postPaginationWasRunning by remember(laneResumeKey) { mutableStateOf(isLoadingMorePosts) }
    // Realtime rows are merged into the existing list to keep scroll stable.
    // Track new IDs *before* that merge so the New Posts affordance still works.
    var pendingNewPostIds by remember(laneResumeKey) { mutableStateOf<Set<String>>(emptySet()) }
    // Only the freshly revealed posts receive a short draw-only fade; no
    // LazyColumn row measurement or scroll restoration is changed.
    var justRevealedIds by remember(laneResumeKey) { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(justRevealedIds) {
        if (justRevealedIds.isNotEmpty()) {
            kotlinx.coroutines.delay(440)
            justRevealedIds = emptySet()
        }
    }

    LaunchedEffect(posts, isRefreshing, isLoadingMorePosts, laneResumeKey, refreshRevision) {
        val explicitRefreshCompleted = refreshRevision != seenRefreshRevision || (postRefreshWasRunning && !isRefreshing)

        if (explicitRefreshCompleted) {
            pendingNewPostIds = emptySet()
        } else if (!isRefreshing && !isLoadingMorePosts && !postPaginationWasRunning) {
            val knownIds = stableRankedPosts.asSequence().map { it.id }.toHashSet()
            val frontIds = posts.asSequence()
                .filterNot { it.isReel || !it.videoUrl.isNullOrBlank() }
                .map { it.id }
                .toList()
            val arrivals = newlyPrependedFeedIds(knownIds, frontIds)
            if (arrivals.isNotEmpty()) pendingNewPostIds = pendingNewPostIds + arrivals
        }

        stableRankedPosts = if (explicitRefreshCompleted) {
            posts.distinctBy { it.id }
        } else {
            // The first online page can arrive AFTER the cache is rendered.
            // Append genuinely new IDs at the end (never above the user), even
            // when there was no preceding loadingMore transition.
            mergeStablePremiumFeed(
                current = stableRankedPosts,
                latest = posts,
                appendNew = true
            )
        }

        postRefreshWasRunning = isRefreshing
        seenRefreshRevision = refreshRevision
        postPaginationWasRunning = isLoadingMorePosts
    }

    LaunchedEffect(reels, isRefreshing, isLoadingMoreReels, laneResumeKey) {
        val explicitRefreshCompleted = reelRefreshWasRunning && !isRefreshing
        stableRankedReels = if (explicitRefreshCompleted) {
            reels
        } else {
            // A realtime Reel can arrive without a pagination state transition.
            // Append unseen IDs after existing teasers, rather than silently
            // dropping them until a much later deep scroll. Keep all existing
            // teaser positions stable while the reader is browsing.
            mergeStablePremiumFeed(
                current = stableRankedReels,
                latest = reels,
                appendNew = true
            )
        }

        reelRefreshWasRunning = isRefreshing
    }

    val normalizedMutedFeedAuthors = remember(mutedFeedAuthors) {
        mutedFeedAuthors.map { it.trim().removePrefix("@").lowercase() }.toHashSet()
    }
    val filteredPosts = remember(
        stableRankedPosts, filter, laneIndex, followedAuthorKeys, hiddenFeedPostIds,
        normalizedMutedFeedAuthors, locallyUnfollowedAuthorIds, authorProfilesByHandle
    ) {
        val rankedNormalPosts = stableRankedPosts.filterNot { post ->
            post.isReel || !post.videoUrl.isNullOrBlank() ||
                shouldHideFrozenFeedPost(
                    postId = post.id,
                    author = post.author,
                    authorUsername = post.authorUsername,
                    hiddenPostIds = hiddenFeedPostIds,
                    mutedAuthorKeys = normalizedMutedFeedAuthors
                )
        }
        // The parent supplies an independent server-backed list for Following.
        // Do not filter the For You page locally; that was the old behavior that made
        // Following look like the same feed with a few rows removed.
        val lanePosts = if (laneIndex == 1 && locallyUnfollowedAuthorIds.isNotEmpty()) {
            rankedNormalPosts.filterNot { post ->
                val authorId = post.authorProfileId.ifBlank {
                    authorProfilesByHandle[post.authorUsername.trim().removePrefix("@").lowercase()]?.id.orEmpty()
                }
                authorId in locallyUnfollowedAuthorIds
            }
        } else rankedNormalPosts
        lanePosts.filter { post ->
            when (filter) {
                PremiumFeedFilter.ALL -> true
                PremiumFeedFilter.PHOTOS -> post.images.any { it.isNotBlank() && !it.equals("null", true) }
                PremiumFeedFilter.POLLS -> post.poll != null
            }
        }
    }

    val rankedInlineReels = remember(stableRankedReels, laneIndex, followedAuthorKeys, hiddenFeedPostIds, normalizedMutedFeedAuthors) {
        stableRankedReels.filter { reel ->
            val hasPlayableVideo = reel.isReel && !reel.videoUrl.isNullOrBlank() &&
                !shouldHideFrozenFeedPost(
                    postId = reel.id,
                    author = reel.author,
                    authorUsername = reel.authorUsername,
                    hiddenPostIds = hiddenFeedPostIds,
                    mutedAuthorKeys = normalizedMutedFeedAuthors
                )
            val authorKey = reel.authorUsername
                .ifBlank { reel.author }
                .trim()
                .removePrefix("@")
                .lowercase()
            hasPlayableVideo && (laneIndex == 0 || authorKey in followedAuthorKeys)
        }
    }
    // Keep Reel / Sponsored / Giveaway insertion gaps consistent when realtime
    // receives a newly ranked first post or after an explicit hide/delete.
    val reelMixSeed = remember(laneResumeKey, filter) {
        "$laneResumeKey:${filter.name}".hashCode()
    }
    val boostGrowthService = remember { BlinkEconomyService() }
    var promotedFeed by remember(laneResumeKey) {
        mutableStateOf<List<BlinkPromotedFeedPlacement>>(emptyList())
    }

    val dropsService = remember { BlinkDropsService() }
    var dropDiscovery by remember(laneResumeKey) {
        mutableStateOf<List<BlinkDropDiscovery>>(emptyList())
    }

    LaunchedEffect(laneIndex, isOnline, laneResumeKey, refreshRevision) {
        if (laneIndex != 0 || !isOnline) {
            dropDiscovery = emptyList()
            return@LaunchedEffect
        }
        dropsService.discovery(20)
            .onSuccess { dropDiscovery = it }
            .onFailure { dropDiscovery = emptyList() }
    }

    LaunchedEffect(laneIndex, isOnline, laneResumeKey) {
        if (laneIndex != 0 || !isOnline) {
            promotedFeed = emptyList()
            return@LaunchedEffect
        }
        boostGrowthService.promotedBoostSlots("HOME", 3)
            .onSuccess { promotedFeed = parseBlinkPromotedFeedPlacements(it) }
            .onFailure { promotedFeed = emptyList() }
    }

    var marketSponsoredFeed by remember(laneResumeKey) {
        mutableStateOf<List<BlinkPromotedDiscoveryPlacement>>(emptyList())
    }
    LaunchedEffect(laneIndex, isOnline, laneResumeKey) {
        if (laneIndex != 0 || !isOnline) {
            marketSponsoredFeed = emptyList()
            return@LaunchedEffect
        }
        boostGrowthService.marketPromotedSlots("HOME",3)
            .onSuccess { payload ->
                marketSponsoredFeed = parseBlinkPromotedPlacements(payload)
                    .filter { it.targetType == "LISTING" && it.listing != null }
            }
            .onFailure { marketSponsoredFeed = emptyList() }
    }

    val visiblePromotedFeed = remember(promotedFeed, hiddenFeedPostIds, normalizedMutedFeedAuthors) {
        promotedFeed.filterNot { placement ->
            shouldHideFrozenFeedPost(
                postId = placement.post.id,
                author = placement.post.author,
                authorUsername = placement.post.authorUsername,
                hiddenPostIds = hiddenFeedPostIds,
                mutedAuthorKeys = normalizedMutedFeedAuthors
            )
        }
    }
    val liveCampaign = (broadcastState as? BlinkBroadcastUiState.Success)?.broadcasts
        ?.firstOrNull { it.type == BroadcastType.CAMPAIGN && it.status == com.blinkng.shared.broadcast.BroadcastStatus.LIVE &&
            !it.completed && !it.startsAt.isAfter(java.time.Instant.now()) && it.endsAt.isAfter(java.time.Instant.now()) }
    val homeRows = remember(filteredPosts, rankedInlineReels, visiblePromotedFeed, marketSponsoredFeed,
        dropDiscovery, reelMixSeed, filter, liveCampaign, laneIndex, currentSubTab) {
        val original = if (filter != PremiumFeedFilter.ALL) {
            // Filters show only matching organic posts: no native ads or paid modules
            // should be mixed into a Photos/Polls-only result.
            filteredPosts.mapIndexed { index, post -> PremiumHomeRow.PostRow(post, index) }
        } else {
            buildPremiumHomeRows(
                filteredPosts, rankedInlineReels, visiblePromotedFeed,
                marketSponsoredFeed, dropDiscovery, reelMixSeed
            )
        }
        if (filter != PremiumFeedFilter.ALL || currentSubTab != 0 || laneIndex != 0 || liveCampaign == null) {
            original
        } else {
            buildList {
                original.forEach { row ->
                    add(row)
                    if (row is PremiumHomeRow.PostRow && (row.sourceIndex + 1) % 6 == 0) {
                        add(PremiumHomeRow.InlineCampaignRow(liveCampaign))
                    }
                }
            }
        }
    }
    val homeRowKeys = remember(homeRows) { homeRows.map(::premiumHomeRowKey) }
    // Avoid scanning every loaded row on each debounced scroll-position save.
    val homeRowKeySet = remember(homeRowKeys) { homeRowKeys.toHashSet() }
    val currentUserKey = remember(currentUsername) {
        currentUsername.trim().removePrefix("@").lowercase()
    }
    val pendingNewPostCount = remember(pendingNewPostIds, posts, filter, hiddenFeedPostIds, normalizedMutedFeedAuthors) {
        posts.count { post ->
            post.id in pendingNewPostIds &&
                !shouldHideFrozenFeedPost(
                    postId = post.id,
                    author = post.author,
                    authorUsername = post.authorUsername,
                    hiddenPostIds = hiddenFeedPostIds,
                    mutedAuthorKeys = normalizedMutedFeedAuthors
                ) &&
                !post.isReel && post.videoUrl.isNullOrBlank() &&
                when (filter) {
                    PremiumFeedFilter.ALL -> true
                    PremiumFeedFilter.PHOTOS -> post.images.any { it.isNotBlank() && !it.equals("null", true) }
                    PremiumFeedFilter.POLLS -> post.poll != null
                }
        }
    }
    var activeInlineReelKey by remember(laneResumeKey) { mutableStateOf<String?>(null) }
    var preloadedInlineReelKey by remember(laneResumeKey) { mutableStateOf<String?>(null) }
    val prefetchedMediaUrls = remember(laneResumeKey) { linkedSetOf<String>() }

    LaunchedEffect(isOnline, isLoading, stableRankedPosts.isEmpty(), filteredPosts.isEmpty(), filter, laneIndex) {
        offlineEmptyConfirmed = false
        if (
            !isOnline &&
            !isLoading &&
            stableRankedPosts.isEmpty() &&
            filteredPosts.isEmpty() &&
            filter == PremiumFeedFilter.ALL &&
            laneIndex == 0
        ) {
            // Give the durable local cache a moment to hydrate before declaring it empty.
            // If cached posts arrive, this effect is cancelled and the empty card never flashes.
            delay(500)
            offlineEmptyConfirmed = true
        }
    }

    val nearEnd by remember(homeRows) {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            homeRows.isNotEmpty() && last >= homeRows.lastIndex - 3
        }
    }
    // The same last visible item can survive an unsuccessful pagination request.
    // Do not hammer Supabase with duplicates every time isLoadingMore becomes false.
    // A successful page advances the cursor; refresh or restored connectivity
    // explicitly opens a new attempt.
    var lastRequestedPostCursor by remember(laneResumeKey) { mutableStateOf<String?>(null) }
    var filteredAutoPageAttempts by remember(laneResumeKey, filter) { mutableIntStateOf(0) }
    var lastRequestedReelCursor by remember(laneResumeKey) { mutableStateOf<String?>(null) }
    LaunchedEffect(refreshRevision, isOnline) {
        lastRequestedPostCursor = null
        lastRequestedReelCursor = null
    }

    val scrollConnection = remember(
        onBottomBarTravelChange,
        headerDirectionDeadZone
    ) {
        object : NestedScrollConnection {
            override fun onPreScroll(
                available: androidx.compose.ui.geometry.Offset,
                source: NestedScrollSource
            ): androidx.compose.ui.geometry.Offset {
                if (refreshingNow) return androidx.compose.ui.geometry.Offset.Zero
                val headerHeight = headerHeightPx.value
                if (headerHeight <= 0f) return androidx.compose.ui.geometry.Offset.Zero

                val deltaY = available.y
                val absoluteDelta = if (deltaY < 0f) -deltaY else deltaY
                if (absoluteDelta < 0.5f) return androidx.compose.ui.geometry.Offset.Zero

                val direction = if (deltaY < 0f) -1 else 1
                var effectiveDeltaY = deltaY
                if (headerScrollDirection[0] == 0) {
                    headerScrollDirection[0] = direction
                    pendingDirectionDistancePx[0] = 0f
                } else if (direction != headerScrollDirection[0]) {
                    pendingDirectionDistancePx[0] += absoluteDelta
                    if (pendingDirectionDistancePx[0] < headerDirectionDeadZone) {
                        return androidx.compose.ui.geometry.Offset.Zero
                    }
                    val overflow =
                        (pendingDirectionDistancePx[0] - headerDirectionDeadZone).coerceAtLeast(0f)
                    headerScrollDirection[0] = direction
                    pendingDirectionDistancePx[0] = 0f
                    effectiveDeltaY = if (direction < 0) -overflow else overflow
                } else {
                    pendingDirectionDistancePx[0] = 0f
                }

                // Let posts consume the full gesture: moving the header at
                // one-quarter speed must not steal scroll pixels from the list.
                val previousOffset = headerOffsetPx.value
                val nextTravel = BlinkFeedScrollMotion.advance(
                    previous = -previousOffset,
                    scrollUpPx = -effectiveDeltaY,
                    ratio = BlinkFeedScrollMotion.TOP_PER_POST,
                    maxTravelPx = headerHeight
                )
                val nextOffset = -nextTravel
                if (nextOffset != previousOffset) {
                    headerOffsetPx.value = nextOffset
                    fabExpanded = false
                }
                // Hide the complete rail on downward movement; restore on upward movement.
                onBottomBarVisibilityChange(direction > 0)
                val nextNavPx = BlinkFeedScrollMotion.advance(
                    previous = navScrollTravelPx.value,
                    scrollUpPx = -deltaY,
                    ratio = BlinkFeedScrollMotion.NAV_PER_POST,
                    maxTravelPx = 50f
                )
                if (nextNavPx != navScrollTravelPx.value) {
                    navScrollTravelPx.value = nextNavPx
                    onBottomBarTravelChange(nextNavPx)
                }
                return androidx.compose.ui.geometry.Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                lastFlingVelocityY[0] = available.y
                return Velocity.Zero
            }
        }
    }

    LaunchedEffect(listState, laneResumeKey, reduceMotion) {
        var hadScroll = false
        snapshotFlow { listState.isScrollInProgress }
            .collectLatest { isScrolling ->
                if (isScrolling) {
                    hadScroll = true
                    return@collectLatest
                }
                if (!hadScroll) return@collectLatest
                delay(32)

                val headerHeight = headerHeightPx.value
                val currentOffset = headerOffsetPx.value
                if (
                    headerHeight > 0f &&
                    currentOffset < -0.5f &&
                    currentOffset > (-headerHeight + 0.5f)
                ) {
                    // A collapsing header can consume the first pixels while the list is
                    // still at index 0. Only force it open when the user is returning to
                    // the top, never during an intentional downward scroll at the top.
                    val atFeedTop =
                        headerScrollDirection[0] > 0 &&
                            listState.firstVisibleItemIndex == 0 &&
                            listState.firstVisibleItemScrollOffset <= 1
                    val target = feedHeaderSettleTarget(
                        currentOffsetPx = currentOffset,
                        headerHeightPx = headerHeight,
                        direction = headerScrollDirection[0],
                        atFeedTop = atFeedTop,
                        velocityYPxPerSecond = lastFlingVelocityY[0]
                    )
                    if (reduceMotion) {
                        headerOffsetPx.value = target
                    } else {
                        animate(
                            initialValue = currentOffset,
                            targetValue = target,
                            animationSpec = tween(
                                durationMillis = 230,
                                easing = FastOutSlowInEasing
                            )
                        ) { value, _ ->
                            headerOffsetPx.value = value.coerceIn(-headerHeight, 0f)
                        }
                    }
                }

                delay(if (reduceMotion) 0 else 120)
                fabExpanded = false
                pendingDirectionDistancePx[0] = 0f
                lastFlingVelocityY[0] = 0f
                hadScroll = false
            }
    }

    LaunchedEffect(listState, laneResumeKey) {
        snapshotFlow { listState.isScrollInProgress }
            .collectLatest { scrolling ->
                if (scrolling) performanceMonitor.start() else performanceMonitor.stop()
            }
    }

    LaunchedEffect(isRefreshing) {
        if (isRefreshing) {
            headerOffsetPx.value = 0f
            headerScrollDirection[0] = 0
            pendingDirectionDistancePx[0] = 0f
            lastFlingVelocityY[0] = 0f
            fabExpanded = false
            onBottomBarVisibilityChange(true)
            navScrollTravelPx.value = 0f
            onBottomBarTravelChange(0f)
        }
    }

    DisposableEffect(laneResumeKey) {
        onDispose { onBottomBarTravelChange(0f) }
    }

    LaunchedEffect(Unit) { screenVisible = true }

    LaunchedEffect(laneResumeKey, homeRowKeys.isEmpty()) {
        if (restoredLaneResumeKey != laneResumeKey) {
            val savedIndex = if (restoreWithinProcess) {
                resumePrefs.safeInt("home_scroll_index:$laneResumeKey", 0).coerceAtLeast(0)
            } else 0
            val savedOffset = if (restoreWithinProcess) {
                resumePrefs.safeInt("home_scroll_offset:$laneResumeKey", 0).coerceAtLeast(0)
            } else 0
            val savedKey = if (restoreWithinProcess) {
                resumePrefs.safeString("home_scroll_key:$laneResumeKey", null)
            } else null
            val savedHeaderFraction = if (restoreWithinProcess) {
                runCatching {
                    resumePrefs.getFloat("home_header_fraction:$laneResumeKey", 0f)
                }.getOrDefault(0f).coerceIn(0f, 1f)
            } else 0f

            val canRestoreNow =
                homeRowKeys.isNotEmpty() ||
                    (savedIndex == 0 && savedOffset <= 1 && savedKey.isNullOrBlank())
            if (canRestoreNow) {
                restoringScroll = true
                pendingRestoredHeaderFraction[0] = savedHeaderFraction
                delay(16)
                val maxIndex = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                val restoredIndex = if (homeRowKeys.isNotEmpty()) {
                    val rowStartIndex =
                        if (!errorMessage.isNullOrBlank() && stableRankedPosts.isNotEmpty()) 1 else 0
                    val resolvedRowIndex =
                        resolveFeedRestoreIndex(savedKey, homeRowKeys, savedIndex - rowStartIndex)
                    (resolvedRowIndex + rowStartIndex).coerceAtMost(maxIndex)
                } else savedIndex.coerceAtMost(maxIndex)
                runCatching { listState.scrollToItem(restoredIndex.coerceAtMost(maxIndex), savedOffset) }
                if (headerHeightPx.value > 0f) {
                    headerOffsetPx.value =
                        -headerHeightPx.value * pendingRestoredHeaderFraction[0]
                }
                restoredLaneResumeKey = laneResumeKey
                restoringScroll = false
            }
        }

        headerScrollDirection[0] = 0
        pendingDirectionDistancePx[0] = 0f
        lastFlingVelocityY[0] = 0f
        val atFeedTop =
            listState.firstVisibleItemIndex == 0 &&
                listState.firstVisibleItemScrollOffset <= 1
        if (atFeedTop) {
            pendingRestoredHeaderFraction[0] = 0f
            headerOffsetPx.value = 0f
        }
        fabExpanded = atFeedTop
        onBottomBarVisibilityChange(true)
    }

    LaunchedEffect(listState, laneResumeKey) {
        snapshotFlow {
            Triple(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
                headerOffsetPx.value
            )
        }.collectLatest { (index, offset, _) ->
            // Do not snap the header open just because the list remains at item 0.
            // The header itself consumes scroll distance before the list advances.
            if (!restoringScroll && restoredLaneResumeKey == laneResumeKey) {
                delay(300)
                val anchorItem = listState.layoutInfo.visibleItemsInfo
                    .firstOrNull { item ->
                        (item.key as? String)?.let(homeRowKeySet::contains) == true
                    }
                val visibleKey = anchorItem?.key as? String
                val savedIndex = anchorItem?.index ?: index
                // LazyListItemInfo.offset is often negative for a partially
                // scrolled card; scrollToItem needs a positive scrolled-into
                // offset. Never lose the reader's place within a long post.
                val savedOffset = anchorItem?.let { item ->
                    feedRestoreItemScrollOffset(
                        itemOffsetPx = item.offset,
                        viewportStartPx = listState.layoutInfo.viewportStartOffset
                    )
                } ?: offset
                val headerHeight = headerHeightPx.value
                val collapseFraction =
                    if (headerHeight > 0f) (-headerOffsetPx.value / headerHeight).coerceIn(0f, 1f)
                    else 0f
                resumePrefs.edit()
                    .putInt("home_scroll_index:$laneResumeKey", savedIndex)
                    .putInt("home_scroll_offset:$laneResumeKey", savedOffset)
                    .putFloat("home_header_fraction:$laneResumeKey", collapseFraction)
                    .apply {
                        if (visibleKey.isNullOrBlank()) remove("home_scroll_key:$laneResumeKey")
                        else putString("home_scroll_key:$laneResumeKey", visibleKey)
                    }
                    .apply()
            }
        }
    }

    LaunchedEffect(homeReselectSignal) {
        if (homeReselectSignal > 0) {
            // Home-on-Home keeps ranking untouched: nearby positions glide to the top,
            // deep positions jump instantly to avoid a long expensive animation.
            if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset > 1) {
                if (listState.firstVisibleItemIndex <= 10) {
                    listState.animateScrollToItem(0)
                } else {
                    listState.scrollToItem(0)
                }
            }
            // Home reselect is not an implicit network refresh; pull refresh explicitly.
            headerOffsetPx.value = 0f
            headerScrollDirection[0] = 0
            pendingDirectionDistancePx[0] = 0f
            lastFlingVelocityY[0] = 0f
            fabExpanded = false
            onBottomBarVisibilityChange(true)
        }
    }

    // Requests are deduplicated by the last real organic item, not by the
    // sponsored/boosted slot count (those can change independently).
    val postPageCursor = remember(stableRankedPosts) {
        feedPaginationCursor(stableRankedPosts.map { it.id })
    }
    val reelPageCursor = remember(stableRankedReels) {
        feedPaginationCursor(stableRankedReels.map { it.id })
    }
    LaunchedEffect(
        nearEnd, hasMorePosts, hasMoreReels, isLoadingMorePosts,
        isLoadingMoreReels, laneIndex, isOnline, postPageCursor, reelPageCursor,
        filter, filteredPosts.size, filteredAutoPageAttempts, paginationErrorMessage, isLoading
    ) {
        // Find matching photo/poll posts in a bounded number of additional server
        // pages. Do not hammer the backend on failure or run endless empty-page loops.
        val needsFilteredDiscovery = filter != PremiumFeedFilter.ALL &&
            filteredPosts.size < 3 && filteredAutoPageAttempts < 3 &&
            paginationErrorMessage.isNullOrBlank()
        if ((!nearEnd && !needsFilteredDiscovery) || !isOnline || isLoading) return@LaunchedEffect
        if (hasMorePosts && !isLoadingMorePosts &&
            shouldRequestFeedPage(postPageCursor, lastRequestedPostCursor)) {
            if (needsFilteredDiscovery) filteredAutoPageAttempts++
            lastRequestedPostCursor = postPageCursor
            onLoadMorePosts()
        }
        if (nearEnd && filter == PremiumFeedFilter.ALL &&
            laneIndex == 0 && hasMoreReels && !isLoadingMoreReels &&
            shouldRequestFeedPage(reelPageCursor, lastRequestedReelCursor)) {
            lastRequestedReelCursor = reelPageCursor
            onLoadMoreReels()
        }
    }

    // Organic cards record content views directly; this list observes only
    // promoted-delivery visibility (which is a separate paid metric).

    // A precomposed card is not necessarily visible. Count a promoted delivery
    // only when its actual on-screen extent meets the post exposure threshold.
    LaunchedEffect(listState, homeRows) {
        val campaignsByKey = homeRows.filterIsInstance<PremiumHomeRow.BoostedPostRow>()
            .associate { premiumHomeRowKey(it) to it.placement.campaignId }
        snapshotFlow {
            val layout = listState.layoutInfo
            layout.visibleItemsInfo.mapNotNull { item ->
                val campaign = campaignsByKey[item.key as? String] ?: return@mapNotNull null
                if (qualifiesForPostImpression(item.offset, item.size, layout.viewportStartOffset, layout.viewportEndOffset)) {
                    campaign
                } else null
            }.toSet()
        }.collectLatest { visibleCampaigns ->
            visibleCampaigns.forEach { campaignId ->
                if (deliveredBoostImpressions.add(campaignId)) {
                    uiScope.launch {
                        runCatching {
                            boostGrowthService.recordBoostDelivery(campaignId, "IMPRESSION", "HOME")
                        }
                    }
                }
            }
        }
    }

    // Prefetch depth grows only when scrolling quickly. Keep the retained URL set bounded.
    LaunchedEffect(listState, homeRows, laneResumeKey) {
        var previousLastVisible = -1
        var previousSampleMs = 0L
        snapshotFlow {
            Pair(
                listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1,
                listState.isScrollInProgress
            )
        }.collectLatest { (lastVisibleIndex, isScrolling) ->
            // Never enqueue new image decodes during a fling. Visible media loads
            // normally; a short idle prefetch reduces work on budget devices.
            if (lastVisibleIndex < 0 || isScrolling) return@collectLatest
            delay(120)
            if (listState.isScrollInProgress) return@collectLatest
            val nowMs = android.os.SystemClock.elapsedRealtime()
            val elapsedMs =
                if (previousSampleMs > 0L) (nowMs - previousSampleMs).coerceAtLeast(1L) else 0L
            val itemDelta =
                if (previousLastVisible >= 0) lastVisibleIndex - previousLastVisible else 0
            val lookahead = feedPrefetchLookahead(itemDelta, elapsedMs).coerceAtMost(2)
            previousLastVisible = lastVisibleIndex
            previousSampleMs = nowMs

            homeRows.asSequence()
                .drop(lastVisibleIndex + 1)
                .filterIsInstance<PremiumHomeRow.PostRow>()
                .take(lookahead)
                .flatMap { row -> sequenceOf(row.post.authorAvatar) + row.post.images.asSequence().take(1) }
                .map(String::trim)
                .filter { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
                .distinct()
                .take(3)
                .forEach { mediaUrl ->
                    if (prefetchedMediaUrls.add(mediaUrl)) {
                        while (prefetchedMediaUrls.size > 128) {
                            prefetchedMediaUrls.remove(prefetchedMediaUrls.first())
                        }
                        imageLoader.enqueue(
                            ImageRequest.Builder(context)
                                .data(mediaUrl)
                                .size(384, 384)
                                .crossfade(false)
                                .build()
                        )
                    }
                }

            preloadedInlineReelKey = homeRows.asSequence()
                .drop(lastVisibleIndex + 1)
                .take(12)
                .filterIsInstance<PremiumHomeRow.ReelPreviewRow>()
                .firstOrNull()
                ?.let(::premiumHomeRowKey)
        }
    }

    // This list-level visibility state only controls two-second muted autoplay. The
    // preview card itself uses the same qualified exposure tracker as full reels, so genuine
    // feed encounters follow the existing repeat-view and delayed-reflection algorithm.
    LaunchedEffect(listState, homeRows) {
        snapshotFlow {
            val layout = listState.layoutInfo
            if (listState.isScrollInProgress) return@snapshotFlow null
            layout.visibleItemsInfo.firstOrNull { item ->
                val key = item.key as? String ?: return@firstOrNull false
                key.startsWith("reel_preview:") && feedAutoplayEligible(
                    itemOffset = item.offset,
                    itemSize = item.size,
                    viewportStart = layout.viewportStartOffset,
                    viewportEnd = layout.viewportEndOffset
                )
            }?.key as? String
        }.collectLatest { previewKey ->
            // snapshotFlow suppresses equal values, so normal pixel-by-pixel scrolling
            // no longer writes Compose state unless the active preview actually changes.
            activeInlineReelKey = previewKey
        }
    }

    AnimatedVisibility(
        visible = screenVisible,
        enter = fadeIn(tween(if (reduceMotion) 0 else 140)),
        exit = fadeOut(tween(if (reduceMotion) 0 else 100)),
        modifier = Modifier.fillMaxSize()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(homeBackground)
                .nestedScroll(scrollConnection)
                .pointerInput(laneResumeKey) {
                    var lastActivitySignalMs = 0L
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val pressed = event.changes.any { it.pressed }
                            fingerDown = pressed
                            if (event.type == PointerEventType.Press ||
                                event.type == PointerEventType.Release ||
                                (event.type == PointerEventType.Move && pressed)
                            ) {
                                fabExpanded = false
                                val now = android.os.SystemClock.elapsedRealtime()
                                if (event.type == PointerEventType.Release || now - lastActivitySignalMs >= 300L) {
                                    idleSignal++
                                    lastActivitySignalMs = now
                                }
                            }
                        }
                    }
                }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = bottomRailClearance)
            ) {
                // The system status inset never scrolls out from under the clock
                // or camera cutout. Only Home actions and utility controls collapse.
                Spacer(Modifier.fillMaxWidth().background(homeBackground).statusBarsPadding())
                ScrollLinkedFeedHeader(
                    offsetPx = headerOffsetPx,
                    onMeasuredHeight = { measuredHeight ->
                        if (measuredHeight > 0f && headerHeightPx.value != measuredHeight) {
                            val previousHeight = headerHeightPx.value
                            val previousOffset = headerOffsetPx.value
                            val atFeedTop =
                                listState.firstVisibleItemIndex == 0 &&
                                    listState.firstVisibleItemScrollOffset <= 1
                            headerHeightPx.value = measuredHeight
                            headerOffsetPx.value = when {
                                previousHeight > 0f -> {
                                    val collapseFraction =
                                        (-previousOffset / previousHeight).coerceIn(0f, 1f)
                                    -measuredHeight * collapseFraction
                                }
                                atFeedTop -> 0f
                                else -> -measuredHeight * pendingRestoredHeaderFraction[0]
                            }
                        }
                    }
                ) {
                    FeedTopBar(
                        reserveStatusBar = false,
                        userAvatar = userAvatar,
                        userIsOnline = userIsOnline,
                        hasUnreadNotifications = hasUnreadNotifications,
                        unreadNotificationCount = unreadNotificationCount,
                        onSearchClick = onSearchClick,
                        isAdmin = isAdmin,
                        onAdminClick = onAdminClick,
                        onItemsClick = onItemsClick,
                        onNotificationClick = onOpenActivity,
                        onMenuClick = onOpenMenu,
                        onProfileClick = { onProfileClick(currentUsername) }
                    )
                    // The reference places real rank and coin totals directly below BLINK.
                    // Legacy game/boost/drops/store actions remain in their existing
                    // destinations; Game is available INSIDE the Items menu.
                    FeedReferenceStatsRow(
                        worldRank = worldRank,
                        coins = blinkCoinBalance,
                        onRankClick = onLeaderboardClick,
                        onCoinsClick = onGetCoinsClick
                    )
                }

                // Reference-style underlined tabs stay pinned while the upper chrome collapses.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(homeBackground)
                ) {
                    FeedTabs(
                        selectedIndex = laneIndex,
                        onForYouClick = { onLaneChanged(0) },
                        onFollowingClick = { onLaneChanged(1) },
                        onFilterClick = { filterMenuVisible = true },
                        onRefreshClick = { if (!isRefreshing) requestSafeRefresh() },
                        isRefreshing = isRefreshing,
                        filterActive = filter != PremiumFeedFilter.ALL
                    )
                    Box(modifier = Modifier.align(Alignment.TopEnd)) {
                        DropdownMenu(
                            expanded = filterMenuVisible,
                            onDismissRequest = { filterMenuVisible = false },
                            modifier = Modifier.background(MaterialTheme.colorScheme.surface)
                        ) {
                            PremiumFilterItem("All posts", Icons.Default.Tune, filter == PremiumFeedFilter.ALL) {
                                filter = PremiumFeedFilter.ALL
                                filterMenuVisible = false
                            }
                            PremiumFilterItem("Photos", Icons.Default.Image, filter == PremiumFeedFilter.PHOTOS) {
                                filter = PremiumFeedFilter.PHOTOS
                                filterMenuVisible = false
                            }
                            PremiumFilterItem("Polls", Icons.Default.Poll, filter == PremiumFeedFilter.POLLS) {
                                filter = PremiumFeedFilter.POLLS
                                filterMenuVisible = false
                            }
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .pullToRefresh(
                            isRefreshing = isRefreshing,
                            onRefresh = {
                                if (!isRefreshing) {
                                    headerOffsetPx.value = 0f
                                    headerScrollDirection[0] = 0
                                    pendingDirectionDistancePx[0] = 0f
                                    lastFlingVelocityY[0] = 0f
                                    fabExpanded = false
                                    onBottomBarVisibilityChange(true)
                                    requestSafeRefresh()
                                }
                            },
                            state = pullState,
                            enabled = !isRefreshing,
                            threshold = 96.dp
                        )
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        // Keep the final post's actions scrollable above the floating
                        // create control, without reserving a permanent empty rail.
                        contentPadding = PaddingValues(
                            top = 0.dp,
                            bottom = feedContentBottomClearance
                        )
                    ) {
                        if (currentSubTab == 0 && laneIndex == 0 &&
                            broadcastState != null && broadcastViewModel != null) {
                            item(key = "blink_broadcast_feed_header") {
                                BlinkBroadcastFeedHeader(
                                    state = broadcastState,
                                    viewModel = broadcastViewModel,
                                    isAdmin = isBroadcastAdmin,
                                    onInbox = { onOpenBroadcastRoute("broadcasts/inbox") },
                                    onAdmin = { onOpenBroadcastRoute("broadcasts/admin") },
                                    onDeepLink = { onOpenBroadcastRoute(com.blinkng.shared.broadcast.BlinkBroadcastRoutes.resolveDeepLink(it)) },
                                )
                            }
                        }
                        if (currentSubTab == 3 && laneIndex == 0 && broadcastViewModel != null) {
                            val spinPromos = (broadcastState as? BlinkBroadcastUiState.Success)
                                ?.broadcasts.orEmpty()
                            if (spinPromos.isNotEmpty()) item(key = "broadcast_promo_spin") {
                                BlinkPromoStrip(
                                    promos = spinPromos,
                                    placement = "spin",
                                    viewModel = broadcastViewModel,
                                    onOpenPromo = { onOpenBroadcastRoute("broadcasts/promo/$it") },
                                    modifier = Modifier.padding(horizontal = 10.dp),
                                )
                            }
                        }
                        if (!errorMessage.isNullOrBlank() && stableRankedPosts.isNotEmpty()) {
                            item(key = "refresh_error") {
                                PremiumFeedRefreshNotice(errorMessage, onRetry)
                            }
                        }

                        when {
                            isLoading && stableRankedPosts.isEmpty() -> {
                                items(4, key = { "skeleton:$it" }) {
                                    PremiumFeedSkeleton()
                                }
                            }

                            // A failed first load is not an empty feed. Keep the
                            // user on a recoverable state instead of inviting a new post.
                            !errorMessage.isNullOrBlank() && stableRankedPosts.isEmpty() && isOnline -> {
                                item(key = "first_load_error") {
                                    PremiumFeedRefreshNotice(errorMessage, onRetry)
                                }
                            }

                            filteredPosts.isEmpty() -> {
                                when {
                                    filter != PremiumFeedFilter.ALL || laneIndex == 1 -> {
                                        item(key = "empty_feed") {
                                            PremiumEmptyFeed(
                                                isFiltered = filter != PremiumFeedFilter.ALL,
                                                isFollowingLane = laneIndex == 1,
                                                offlineNoCache = false,
                                                onCreatePost = onOpenCreatePost,
                                                onClearFilter = { filter = PremiumFeedFilter.ALL },
                                                onRetry = onRetry,
                                                onDiscover = onSearchClick,
                                                hasMorePosts = hasMorePosts,
                                                isLoadingMorePosts = isLoadingMorePosts,
                                                paginationErrorMessage = paginationErrorMessage,
                                                onLoadMore = {
                                                    // Manually request the next unseen backend page even
                                                    // when the current filter hasn't produced a match.
                                                    lastRequestedPostCursor = postPageCursor
                                                    onLoadMorePosts()
                                                }
                                            )
                                        }
                                    }

                                    !isOnline && stableRankedPosts.isEmpty() && !offlineEmptyConfirmed -> {
                                        // Never flash an empty-feed message while disk cache may still hydrate.
                                        items(2, key = { "cache_wait:$it" }) {
                                            PremiumFeedSkeleton()
                                        }
                                    }

                                    else -> {
                                        item(key = "empty_feed") {
                                            PremiumEmptyFeed(
                                                isFiltered = false,
                                                isFollowingLane = false,
                                                offlineNoCache = !isOnline && stableRankedPosts.isEmpty() && offlineEmptyConfirmed,
                                                onCreatePost = onOpenCreatePost,
                                                onClearFilter = { filter = PremiumFeedFilter.ALL },
                                                onRetry = onRetry,
                                                onDiscover = onSearchClick,
                                                hasMorePosts = hasMorePosts,
                                                isLoadingMorePosts = isLoadingMorePosts,
                                                paginationErrorMessage = paginationErrorMessage,
                                                onLoadMore = {
                                                    // Manually request the next unseen backend page even
                                                    // when the current filter hasn't produced a match.
                                                    lastRequestedPostCursor = postPageCursor
                                                    onLoadMorePosts()
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            else -> {
                                items(
                                    count = homeRows.size,
                                    key = { index -> homeRowKeys[index] },
                                    contentType = { index ->
                                        when (val row = homeRows[index]) {
                                            is PremiumHomeRow.PostRow -> premiumPostContentType(row.post)
                                            is PremiumHomeRow.BoostedPostRow -> 18
                                            is PremiumHomeRow.MarketSponsoredRow -> 20
                                            is PremiumHomeRow.ReelPreviewRow -> 16
                                            is PremiumHomeRow.SponsoredRow -> 17
                                            is PremiumHomeRow.DropDiscoveryRow -> 19
                                            is PremiumHomeRow.InlineCampaignRow -> 23
                                        }
                                    }
                                ) { index ->
                                    when (val row = homeRows[index]) {
                                        is PremiumHomeRow.InlineCampaignRow -> BlinkInlineCampaignCard(
                                            campaign = row.campaign,
                                            onClick = { onOpenBroadcastRoute("broadcasts/campaign/${row.campaign.id}") },
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        )
                                        is PremiumHomeRow.PostRow -> {
                                            val post = row.post
                                            val profile = authorProfileFor(post)
                                            PremiumPostEntrance(
                                                index = row.sourceIndex,
                                                reduceMotion = reduceMotion,
                                                animateIn = post.id in justRevealedIds
                                            ) {
                                                PostCard(
                                                    post = post,
                                                    isDark = isDark,
                                                    onLike = { onLikePost(post.id) },
                                                    onComment = { onCommentPost(post.id) },
                                                    onOpenPost = { onOpenFeedPost(post) },
                                                    onBookmark = { onBookmarkPost(post.id) },
                                                    onRepost = { onRepostPost(post.id) },
                                                    onShare = { onSharePost(post.id) },
                                                    onOptionsClick = { onOptionsClick(post) },
                                                    onProfileClick = onProfileClick,
                                                    onVotePoll = onVotePoll,
                                                    isAuthor =
                                                        currentUserKey.isNotBlank() &&
                                                            (
                                                                post.author.trim().removePrefix("@").lowercase() == currentUserKey ||
                                                                    post.authorUsername.trim().removePrefix("@").lowercase() == currentUserKey
                                                            ),
                                                    onDelete = { onDeletePost(post.id) },
                                                    authorName = profile?.fullName?.takeIf { it.isNotBlank() } ?: post.author,
                                                    authorUsername = profile?.username?.takeIf { it.isNotBlank() } ?: post.authorUsername,
                                                    authorVerificationBadge = resolvedFeedAuthorBadge(post, profile),
                                                    authorAvatar = resolvedFeedAuthorAvatar(post, profile),
                                                     authorUniversity = profile?.university.orEmpty(),
                                                    authorProfileId = resolvedFeedAuthorId(post, profile),
                                                    isFollowingAuthor = resolvedFeedAuthorId(post, profile) in feedFollowedIds,
                                                    isFollowMutationPending = resolvedFeedAuthorId(post, profile) in pendingAuthorFollowIds,
                                                    onFollowAuthor = { id -> requestAuthorFollow(id, true) },
                                                    onUnfollowAuthor = { id -> requestAuthorFollow(id, false) },
                                                    onMessageAuthor = {
                                                        onDirectMessage(
                                                            post.authorUsername.trim().removePrefix("@")
                                                                .ifBlank { post.author.trim().removePrefix("@") },
                                                            post.author,
                                                            post.authorAvatar
                                                        )
                                                    },
                                                    onGiftCoinsAuthor = { recipientId, amount ->
                                                        val key = "$recipientId:$amount"
                                                        val requestId = pendingCoinGiftRequests.getOrPut(key) {
                                                            java.util.UUID.randomUUID().toString()
                                                        }
                                                        uiScope.launch {
                                                            val sent = interactionRepository.giftCoinsOnce(recipientId, amount, requestId)
                                                            if (sent) pendingCoinGiftRequests.remove(key)
                                                            android.widget.Toast.makeText(
                                                                context,
                                                                if (sent) "Sent $amount BLINK Coins"
                                                                else "Coin gift not confirmed. No transfer shown.",
                                                                android.widget.Toast.LENGTH_SHORT
                                                            ).show()
                                                        }
                                                    },
                                                    coinGiftingEnabled = true,
                                                    xFeedStyle = true,
                                                    trackExposure = isScreenActive,
                                                    isFeedScrolling = listState.isScrollInProgress
                                                )
                                            }
                                        }

                                        is PremiumHomeRow.BoostedPostRow -> {
                                            val placement = row.placement
                                            val post = placement.post
                                            val profile = authorProfileFor(post)
                                            PostCard(
                                                post = post,
                                                isDark = isDark,
                                                onLike = { onLikePost(post.id) },
                                                onComment = { onCommentPost(post.id) },
                                                onOpenPost = { onOpenFeedPost(post) },
                                                onBookmark = { onBookmarkPost(post.id) },
                                                onRepost = { onRepostPost(post.id) },
                                                onShare = { onSharePost(post.id) },
                                                onOptionsClick = { onOptionsClick(post) },
                                                onProfileClick = onProfileClick,
                                                onVotePoll = onVotePoll,
                                                isAuthor = currentUserKey.isNotBlank() &&
                                                    post.authorUsername.trim().removePrefix("@").equals(currentUserKey, ignoreCase = true),
                                                authorName = profile?.fullName?.takeIf { it.isNotBlank() } ?: post.author,
                                                authorUsername = profile?.username?.takeIf { it.isNotBlank() } ?: post.authorUsername,
                                                authorVerificationBadge = resolvedFeedAuthorBadge(post, profile),
                                                authorAvatar = resolvedFeedAuthorAvatar(post, profile),
                                                     authorUniversity = profile?.university.orEmpty(),
                                                authorProfileId = resolvedFeedAuthorId(post, profile),
                                                isFollowingAuthor = resolvedFeedAuthorId(post, profile) in feedFollowedIds,
                                                    isFollowMutationPending = resolvedFeedAuthorId(post, profile) in pendingAuthorFollowIds,
                                                onFollowAuthor = { id -> requestAuthorFollow(id, true) },
                                                onUnfollowAuthor = { id -> requestAuthorFollow(id, false) },
                                                onMessageAuthor = {
                                                    onDirectMessage(
                                                        post.authorUsername.trim().removePrefix("@")
                                                            .ifBlank { post.author.trim().removePrefix("@") },
                                                        post.author,
                                                        post.authorAvatar
                                                    )
                                                },
                                                onGiftCoinsAuthor = { recipientId, amount ->
                                                    val key = "$recipientId:$amount"
                                                    val requestId = pendingCoinGiftRequests.getOrPut(key) {
                                                        java.util.UUID.randomUUID().toString()
                                                    }
                                                    uiScope.launch {
                                                        val sent = interactionRepository.giftCoinsOnce(recipientId, amount, requestId)
                                                        if (sent) pendingCoinGiftRequests.remove(key)
                                                        android.widget.Toast.makeText(
                                                            context,
                                                            if (sent) "Sent $amount BLINK Coins"
                                                            else "Coin gift not confirmed. No transfer shown.",
                                                            android.widget.Toast.LENGTH_SHORT
                                                        ).show()
                                                    }
                                                },
                                                coinGiftingEnabled = true,
                                                // Paid delivery accounting remains separate from the
                                                // ordinary per-post content-view exposure coordinator.
                                                trackExposure = isScreenActive,
                                                xFeedStyle = true,
                                                isFeedScrolling = listState.isScrollInProgress
                                            )
                                        }

                                        is PremiumHomeRow.MarketSponsoredRow -> {
                                            val placement = row.placement
                                            val product = placement.listing
                                            if (product != null) {
                                                val key = premiumHomeRowKey(row)
                                                LaunchedEffect(key) {
                                                    // The view must be at least half visible continuously
                                                    // for two seconds; the database independently enforces
                                                    // session timing, uniqueness and paid-budget constraints.
                                                    suspend fun visibleEnough(): Boolean {
                                                        val info = listState.layoutInfo
                                                        val entry = info.visibleItemsInfo.firstOrNull { it.key == key }
                                                            ?: return false
                                                        val visible = (
                                                            minOf(entry.offset + entry.size, info.viewportEndOffset) -
                                                            maxOf(entry.offset, info.viewportStartOffset)
                                                        ).coerceAtLeast(0)
                                                        return entry.size > 0 && visible * 2 >= entry.size
                                                    }
                                                    snapshotFlow {
                                                        val info = listState.layoutInfo
                                                        val entry = info.visibleItemsInfo.firstOrNull { it.key == key }
                                                        entry != null && entry.size > 0 && (
                                                            minOf(entry.offset + entry.size, info.viewportEndOffset) -
                                                            maxOf(entry.offset, info.viewportStartOffset)
                                                        ).coerceAtLeast(0) * 2 >= entry.size
                                                    }.first { it }
                                                    boostGrowthService.recordMarketQualifiedView(
                                                        placement.campaignId,"START"
                                                    ).getOrElse { return@LaunchedEffect }
                                                    delay(2200)
                                                    if (visibleEnough()) {
                                                        boostGrowthService.recordMarketQualifiedView(
                                                            placement.campaignId,"QUALIFIED"
                                                        )
                                                    }
                                                }
                                                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp)) {
                                                    Text(
                                                        "Sponsored · BLINK Market",
                                                        fontWeight = FontWeight.Bold,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        modifier = Modifier.padding(bottom = 5.dp)
                                                    )
                                                    ProductCard(
                                                        item = product,
                                                        onClick = { onOpenMarketListing(product) },
                                                        isDark = isDark
                                                    )
                                                }
                                            }
                                        }

                                        is PremiumHomeRow.ReelPreviewRow -> {
                                            val previewKey = "reel_preview:${row.slot}:${row.reel.id}"
                                            InlineReelPreviewCard(
                                                reel = row.reel,
                                                isActive = isScreenActive && activeInlineReelKey == previewKey,
                                                shouldPreload = isScreenActive && preloadedInlineReelKey == previewKey,
                                                onContinue = { positionMs ->
                                                    onOpenInlineReel(row.reel.id, positionMs)
                                                },
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                            )
                                        }

                                        is PremiumHomeRow.SponsoredRow -> {
                                            BlinkSponsoredNativeAd(
                                                adUnitId = BuildConfig.ADMOB_FEED_NATIVE_AD_UNIT_ID,
                                                placement = BlinkNativeAdPlacement.FEED,
                                                requestKey = refreshRevision,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }

                                        is PremiumHomeRow.DropDiscoveryRow -> {
                                            BlinkDropDiscoveryCard(
                                                item = row.item,
                                                onFollow = {
                                                    uiScope.launch {
                                                        dropsService.followCreator(row.item.creatorId)
                                                            .onSuccess {
                                                                // Following is for next-time notifications; keep the current Giveaway visible.
                                                                FollowStateStore.refresh()
                                                            }
                                                    }
                                                },
                                                onOpenDrops = { onOpenGiveaway(row.item.dropId) },
                                                following = row.item.creatorId in feedFollowedIds,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                            )
                                        }
                                    }
                                }
                                if (isLoadingMorePosts) {
                                    item(key = "loading_more") {
                                        Box(
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(24.dp),
                                                color = MaterialTheme.colorScheme.primary,
                                                strokeWidth = 2.dp
                                            )
                                        }
                                    }
                                } else if (!paginationErrorMessage.isNullOrBlank()) {
                                    item(key = "load_more_error") {
                                        Column(
                                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            Text(paginationErrorMessage, style = MaterialTheme.typography.bodySmall)
                                            TextButton(onClick = {
                                                lastRequestedPostCursor = postPageCursor
                                                onLoadMorePosts()
                                            }) { Text("Retry loading posts") }
                                        }
                                    }
                                } else if (!hasMorePosts && homeRows.isNotEmpty()) {
                                    item(key = "feed_end") {
                                        Text(
                                            "You're all caught up",
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }
                    }

                        androidx.compose.animation.AnimatedVisibility(
                            visible = pendingNewPostCount > 0 && !isRefreshing,
                            enter =
                                fadeIn(tween(if (reduceMotion) 0 else 140)) +
                                    slideInVertically(tween(if (reduceMotion) 0 else 160)) { -it / 2 },
                            exit =
                                fadeOut(tween(if (reduceMotion) 0 else 110)) +
                                    slideOutVertically(tween(if (reduceMotion) 0 else 130)) { -it / 2 },
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 12.dp)
                        ) {
                            PremiumNewPostsPill(
                                count = pendingNewPostCount,
                                onClick = {
                                    uiScope.launch {
                                        // Reveal only the ranking already supplied by the existing
                                        // feed pipeline, and only after explicit user intent.
                                        justRevealedIds = pendingNewPostIds.take(3).toSet()
                                        pendingNewPostIds = emptySet()
                                        stableRankedPosts = posts
                                        stableRankedReels = reels
                                        if (listState.firstVisibleItemIndex <= 10) {
                                            listState.animateScrollToItem(0)
                                        } else {
                                            listState.scrollToItem(0)
                                        }
                                        headerOffsetPx.value = 0f
                                        headerScrollDirection[0] = 0
                                        pendingDirectionDistancePx[0] = 0f
                                        lastFlingVelocityY[0] = 0f
                                        fabExpanded = false
                                        onBottomBarVisibilityChange(true)
                                    }
                                }
                            )
                        }
                    }
                    PremiumPullRefreshIndicator(
                        state = pullState,
                        isRefreshing = isRefreshing,
                        darkSurface = isDark,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                }

            }

            // The old Create rail was a full-width 56dp row beneath the
            // timeline, leaving a large empty strip except for its button.
            // Float the same speed-dial above navigation instead, allowing
            // the feed to use all of the space between the tabs and nav bar.
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 14.dp, bottom = createFabClearance),
                contentAlignment = Alignment.BottomEnd
            ) {
                CreatePostFab(
                    expanded = fabExpanded,
                    onClick = onOpenCreatePost
                )
            }
        }
    }
}

@Composable
private fun PremiumNewPostsPill(
    count: Int,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.85f)),
        shadowElevation = 8.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = if (count == 1) "1 new post" else "$count new posts",
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun PremiumGameHost(
    userAvatar: String,
    currentUsername: String,
    leaderboardUsers: List<LeaderboardUser>,
    connectHub: ConnectHubSnapshot,
    connectHubActions: ConnectHubActions,
    isDark: Boolean,
    hasUnreadNotifications: Boolean,
    onOpenMenu: () -> Unit,
    onOpenActivity: () -> Unit,
    onProfileClick: (String) -> Unit,
    onSearchClick: () -> Unit,
    onForYou: () -> Unit,
    onFollowing: () -> Unit,
    onReel: () -> Unit
) {
    val density = LocalDensity.current
    val threshold = with(density) { 64.dp.toPx() }
    var horizontalDrag by remember { mutableStateOf(0f) }

    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onHorizontalDrag = { change, amount ->
                        change.consume()
                        horizontalDrag += amount
                    },
                    onDragEnd = {
                        if (horizontalDrag >= threshold) onFollowing()
                        horizontalDrag = 0f
                    },
                    onDragCancel = { horizontalDrag = 0f }
                )
            }
    ) {
        GameSection(
            userAvatar = userAvatar,
            leaderboardUsers = leaderboardUsers,
            connectHub = connectHub,
            connectHubActions = connectHubActions,
            isDark = isDark,
            onOpenMenu = onOpenMenu,
            onOpenActivity = onOpenActivity,
            onProfileClick = onProfileClick,
            selectedTopTab = 3,
            onHomeClick = onForYou,
            onReelClick = onReel,
            onConnectClick = {},
            onGameClick = {},
            modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
private fun PremiumConnectHost(
    posts: List<FeedPost>,
    profiles: List<UserProfile>,
    currentUserProfile: UserProfile?,
    currentUsername: String,
    userAvatar: String,
    isDark: Boolean,
    onOpenMenu: () -> Unit,
    onOpenActivity: () -> Unit,
    onProfileClick: (String) -> Unit,
    onDirectMessage: (partner: String, partnerName: String?, partnerAvatar: String?) -> Unit,
    connectHub: ConnectHubSnapshot,
    connectHubActions: ConnectHubActions,
    isConnectHubLoading: Boolean,
    isProfilesLoading: Boolean,
    isLiveDataAvailable: Boolean,
    activityPulsePolicy: com.blinkng.shared.BlinkActivityPulsePolicy,
    onActivityPulseEvent: (surface: String, eventType: String, realCount: Int, displayedValue: Int?, metadata: Map<String, String>) -> Unit,
    onHomeClick: () -> Unit,
    onReelClick: () -> Unit,
    onGameClick: () -> Unit,
    onSearchClick: () -> Unit,
    onOpenPost: (FeedPost) -> Unit,
    onLikePost: (String) -> Unit,
    onCommentPost: (String) -> Unit,
    onBookmarkPost: (String) -> Unit,
    onRepostPost: (String) -> Unit,
    onOptionsClick: (FeedPost) -> Unit,
    hasUnreadNotifications: Boolean
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        ConnectSection(
            posts = posts,
            onSearchClick = onSearchClick,
            onOpenPost = onOpenPost,
            onLikePost = onLikePost,
            onCommentPost = onCommentPost,
            onBookmarkPost = onBookmarkPost,
            onRepostPost = onRepostPost,
            onOptionsClick = onOptionsClick,
            hasUnreadNotifications = hasUnreadNotifications,
            profiles = profiles,
            currentProfile = currentUserProfile,
            currentUsername = currentUsername,
            userAvatar = userAvatar,
            isDark = isDark,
            onOpenMenu = onOpenMenu,
            onOpenActivity = onOpenActivity,
            onProfileClick = onProfileClick,
            onDirectMessage = onDirectMessage,
            connectHub = connectHub,
            connectHubActions = connectHubActions,
            isConnectHubLoading = isConnectHubLoading,
            isProfilesLoading = isProfilesLoading,
            isLiveDataAvailable = isLiveDataAvailable,
            activityPulsePolicy = activityPulsePolicy,
            onActivityPulseEvent = onActivityPulseEvent,
            selectedTopTab = 2,
            onHomeClick = onHomeClick,
            onReelClick = onReelClick,
            onConnectClick = {},
            onGameClick = onGameClick,
            modifier = Modifier.fillMaxSize()
        )
    }
}

/**
 * Lays the legacy section slightly taller than the viewport and places its old
 * header above the visible bounds. This keeps all existing Game/Connect logic
 * intact while removing duplicate navigation chrome.
 */
@Composable
private fun ScrollLinkedFeedHeader(
    offsetPx: androidx.compose.runtime.State<Float>,
    onMeasuredHeight: (Float) -> Unit,
    content: @Composable () -> Unit
) {
    Layout(
        modifier = Modifier
            .fillMaxWidth()
            .clipToBounds(),
        content = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged { size -> onMeasuredHeight(size.height.toFloat()) }
            ) {
                content()
            }
        }
    ) { measurables, constraints ->
        val placeable = measurables.single().measure(
            constraints.copy(minHeight = 0)
        )
        val clampedOffset =
            offsetPx.value.coerceIn(-placeable.height.toFloat(), 0f)
        val headerOpacity = feedHeaderOpacity(clampedOffset, placeable.height.toFloat())
        val visibleHeight =
            (placeable.height + clampedOffset)
                .roundToInt()
                .coerceIn(0, placeable.height)

        layout(constraints.maxWidth, visibleHeight) {
            placeable.placeRelativeWithLayer(
                x = 0,
                y = clampedOffset.roundToInt()
            ) {
                alpha = headerOpacity
            }
        }
    }
}

@Composable
private fun LegacyChromeCrop(
    topCrop: Dp,
    content: @Composable (Modifier) -> Unit
) {
    val cropPx = with(LocalDensity.current) { topCrop.roundToPx() }
    Layout(
        modifier = Modifier.fillMaxSize(),
        content = { content(Modifier.fillMaxSize()) }
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val childHeight = (height + cropPx).coerceAtLeast(height)
        val child = measurables.first().measure(
            constraints.copy(minHeight = childHeight, maxHeight = childHeight)
        )
        layout(width, height) {
            child.placeRelative(0, -cropPx)
        }
    }
}

@Composable
private fun PremiumPostEntrance(
    index: Int,
    reduceMotion: Boolean,
    animateIn: Boolean,
    content: @Composable () -> Unit
) {
    // Do not animate row height in a recycled LazyColumn; it jumps at 60Hz.
    // Only three newly revealed items fade when the user explicitly taps
    // "new posts". Old feed items and scroll restoration remain untouched.
    var revealed by remember(animateIn) { mutableStateOf(!animateIn || reduceMotion) }
    LaunchedEffect(animateIn) { revealed = true }
    val alpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (revealed) 1f else 0f,
        animationSpec = tween(if (reduceMotion) 0 else 200, delayMillis = if (animateIn) index.coerceIn(0, 2) * 35 else 0),
        label = "newPostDrawOnlyReveal"
    )
    Box(Modifier.fillMaxWidth().graphicsLayer { this.alpha = alpha }) {
        content()
    }
}

private fun premiumPostContentType(post: FeedPost): Int {
    var type = 0
    if (post.text.isNotBlank()) type = type or 1
    if (post.images.any { it.isNotBlank() && !it.equals("null", true) }) type = type or 2
    if (post.poll != null) type = type or 4
    if (post.isSponsored) type = type or 8
    return type
}

@Composable
private fun PremiumFilterItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit
) {
    DropdownMenuItem(
        text = {
            Text(
                text = label,
                color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium
            )
        },
        leadingIcon = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        onClick = onClick
    )
}

@Composable
private fun PremiumFeedSkeleton() {
    val base = MaterialTheme.colorScheme.surfaceVariant
    val highlight = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp).shimmerBackground(CircleShape, base, highlight))
                Spacer(Modifier.width(11.dp))
                Column {
                    Box(
                        Modifier
                            .width(132.dp)
                            .height(13.dp)
                            .shimmerBackground(RoundedCornerShape(8.dp), base, highlight)
                    )
                    Spacer(Modifier.height(7.dp))
                    Box(
                        Modifier
                            .width(86.dp)
                            .height(10.dp)
                            .shimmerBackground(RoundedCornerShape(8.dp), base, highlight)
                    )
                }
            }
            Spacer(Modifier.height(17.dp))
            Box(
                Modifier
                    .fillMaxWidth(.92f)
                    .height(13.dp)
                    .shimmerBackground(RoundedCornerShape(8.dp), base, highlight)
            )
            Spacer(Modifier.height(8.dp))
            Box(
                Modifier
                    .fillMaxWidth(.66f)
                    .height(13.dp)
                    .shimmerBackground(RoundedCornerShape(8.dp), base, highlight)
            )
            Spacer(Modifier.height(16.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 60.dp)
                    .height(210.dp)
                    .shimmerBackground(RoundedCornerShape(14.dp), base, highlight)
            )
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
        }
    }
}

@Composable
private fun PremiumFeedRefreshNotice(message: String, onRetry: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = message,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.weight(1f),
            maxLines = 2
        )
        TextButton(onClick = onRetry) {
            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Refresh")
        }
    }
}

@Composable
private fun PremiumEmptyFeed(
    isFiltered: Boolean,
    isFollowingLane: Boolean,
    offlineNoCache: Boolean = false,
    onCreatePost: () -> Unit,
    onClearFilter: () -> Unit,
    onRetry: () -> Unit,
    onDiscover: () -> Unit,
    hasMorePosts: Boolean = false,
    isLoadingMorePosts: Boolean = false,
    paginationErrorMessage: String? = null,
    onLoadMore: () -> Unit = {}
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 30.dp, vertical = 58.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.13f)) {
            Icon(
                imageVector = if (isFiltered) Icons.Default.Tune else Icons.Default.Image,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(16.dp).size(30.dp)
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            text = when {
                isFiltered -> "No posts match this filter"
                isFollowingLane -> "No posts from people you follow yet"
                else -> if (offlineNoCache) "No saved posts available offline" else "No posts to show right now"
            },
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(Modifier.height(5.dp))
        Text(
            text = when {
                isFiltered -> "Choose another feed filter to keep browsing."
                isFollowingLane -> "Follow people from Discover or profiles; their ranked posts will appear here."
                else -> if (offlineNoCache) "Connect to the internet and refresh to load posts." else "Pull to refresh for the latest posts."
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium
        )
        Spacer(Modifier.height(14.dp))
        TextButton(onClick = when {
            isFiltered -> onClearFilter
            isFollowingLane -> onDiscover
            offlineNoCache -> onRetry
            else -> onCreatePost
        }) {
            Text(when {
                isFiltered -> "Show all posts"
                isFollowingLane -> "Discover people"
                offlineNoCache -> "Try again"
                else -> "Create post"
            }, color = MaterialTheme.colorScheme.primary)
        }
        if (isFiltered && hasMorePosts) {
            if (!paginationErrorMessage.isNullOrBlank()) {
                Text(
                    paginationErrorMessage,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            TextButton(onClick = onLoadMore, enabled = !isLoadingMorePosts) {
                Text(
                    if (isLoadingMorePosts) "Loading…"
                    else if (!paginationErrorMessage.isNullOrBlank()) "Retry loading matching posts"
                    else "Load more matching posts"
                )
            }
        }
    }
}
