package com.example.viewmodel

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.blinkng.shared.BlinkChatPhotoAlbum
import com.blinkng.shared.BlinkChatImageQuality
import com.blinkng.shared.BlinkChatAttachmentKind
import com.example.data.supabase.BoundedMessageAttachment
import com.example.data.supabase.BlinkChatImageUploadWorker
import com.example.data.supabase.BlinkChatAttachmentUploadWorker
import androidx.lifecycle.Observer
import androidx.work.WorkInfo
import androidx.work.NetworkType
import androidx.work.Constraints
import androidx.work.BackoffPolicy
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.example.auth.AccountSessionStore
import com.example.auth.AuthErrorMapper
import com.example.auth.PasswordRecoveryLinkParser
import com.example.call.CallRepository
import com.example.call.CallType
import com.example.call.IncomingCallNotification
import com.example.data.local.CachedAppSnapshot
import com.example.data.local.OfflineContentStore
import com.example.data.local.BlinkTextOutboxWorker
import com.example.data.local.BlinkPostOutbox
import com.example.data.local.PersistentTextDraftStore
import com.example.data.models.*
import com.example.data.network.NetworkMonitor
import com.example.data.repository.*
import com.example.data.supabase.BlinkEconomyService
import com.example.data.supabase.ReelRecommendationService
import com.example.data.supabase.BlinkWalletStore
import com.example.data.supabase.RealtimeEvent
import com.example.data.supabase.SupabaseRealtimeManager
import com.example.data.supabase.SupabaseService
import com.example.data.supabase.MessageMediaService
import com.example.notification.BlinkNotificationHelper
import com.example.notification.BlinkInAppNotification
import com.example.notification.BlinkInAppNotificationCenter
import com.example.notification.BlinkInAppNotificationDestination
import com.example.notification.BlinkNotificationType
import com.example.notification.NotificationPreferenceStore
import com.example.notification.ChatNotificationPreviewPolicy
import com.example.notification.ConversationMuteExpiryWorker
import com.example.notification.ConversationNotificationMuteStore
import com.example.sharing.AppDeepLink
import com.example.sharing.ShareContentType
import com.blinkng.shared.BlinkRefreshPolicy
import com.blinkng.shared.BlinkActivityPulseDefaults
import com.blinkng.shared.BlinkActivityPulsePolicy
import com.example.util.safeBoolean
import com.example.util.safeInt
import com.example.util.safeString
import com.blinkng.shared.BlinkCoinPack
import com.blinkng.shared.BlinkDailyMission
import com.blinkng.shared.BlinkDeliveryReceipt
import com.blinkng.shared.BlinkEconomyDefaults
import com.blinkng.shared.BlinkEconomyPolicy
import com.blinkng.shared.BlinkRewardMilestone
import com.blinkng.shared.BlinkOnboardingPolicy
import com.blinkng.shared.MarketContactChannel
import com.blinkng.shared.MarketContactPolicy
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** PostgREST can relay the raw database code or the friendly error mapped by BlinkEconomyService. */
internal fun isPendingRewardClaimError(message: String): Boolean =
    message.contains("REWARDED_AD_VERIFICATION_PENDING", ignoreCase = true) ||
    message.contains("REWARDED_AD_TOO_SOON", ignoreCase = true) ||
    message.contains("ad reward is not ready yet", ignoreCase = true)

/**
 * Following is chronological. Only append a previously paginated suffix when
 * the last fetched row overlaps the old timeline: otherwise there may be a gap
 * between a new first page and stale cached rows. Never fabricate continuity.
 */
internal fun <T> reconcileFollowingChronologicalPage(
    previous: List<T>, firstPage: List<T>, pageSize: Int, idOf: (T) -> String
): List<T> {
    val fetched = firstPage.distinctBy(idOf)
    if (fetched.size < pageSize || previous.isEmpty()) return fetched
    val lastIndex = previous.indexOfFirst { idOf(it) == idOf(fetched.last()) }
    if (lastIndex < 0) return fetched
    val fetchedIds = fetched.map(idOf).toHashSet()
    return fetched + previous.drop(lastIndex + 1).filter { idOf(it) !in fetchedIds }
}

enum class AppDestination { SPLASH, ONBOARDING, SIGN_IN, SIGN_UP, RESET_PASSWORD, PROFILE_SETUP, MAIN }

enum class MainTab(val index: Int, val title: String) { HOME(0, "Home"), SEARCH(1, "Search"), LEADERBOARD(2, "Leaderboard"), MARKET(3, "Market"), MESSAGES(4, "Messages") }

/** Snapshot only the active navigation surface; never the entire feed or chat history. */
data class BlinkNavigationEntry(
    val accountId: String,
    val selectedTab: MainTab,
    val feedSubTab: Int,
    val viewingProfile: UserProfile?,
    val viewingProduct: MarketItem?,
    val activeConversationPartner: String?,
    val isConversationFullScreen: Boolean
)

data class BlinkUiState(
    val destination: AppDestination = AppDestination.SPLASH,
    val selectedTab: MainTab = MainTab.HOME,
    val isDarkMode: Boolean = true,
    val myProfile: UserProfile = UserProfile(),
    val profiles: List<UserProfile> = emptyList(),
    val viewingProfile: UserProfile? = null,
    val viewingProduct: MarketItem? = null,
    val navigationHistory: List<BlinkNavigationEntry> = emptyList(),
    val isPostItemOpen: Boolean = false,
    val isBecomeSellerOpen: Boolean = false,
    val showSellerCongratulationsDialog: Boolean = false,
    val isEditProfileOpen: Boolean = false,
    val isActivityOpen: Boolean = false,
    val isMenuOpen: Boolean = false,
    val isGetVerifiedOpen: Boolean = false,
    val isCreatePostOpen: Boolean = false,
    val isCreateStoryOpen: Boolean = false,
    val isCreatingStory: Boolean = false,
    val activeCommentsPostId: String? = null,
    val activePostOptionsPost: FeedPost? = null,
    val deepLinkedPost: FeedPost? = null,
    val activeConversationPartner: String? = null,
    val activeViewingStory: Story? = null,
    val isConversationFullScreen: Boolean = false,
    val stories: List<Story> = listOf(Story(id = "story_me", username = "Your Story", avatar = "", hasUnseen = false, isUser = true)),
    val posts: List<FeedPost> = emptyList(),
    val followingPosts: List<FeedPost> = emptyList(),
    val reels: List<FeedPost> = emptyList(),
    val savedDrafts: List<PostDraft> = emptyList(),
    val scheduledPosts: List<ScheduledPost> = emptyList(),
    val marketItems: List<MarketItem> = emptyList(),
    val isMarketLoading: Boolean = true,
    val isLoadingMoreMarket: Boolean = false,
    val marketHasMore: Boolean = true,
    val marketErrorMessage: String? = null,
    val isRequestingMarketOrder: Boolean = false,
    val isPublishingMarketItem: Boolean = false,
    val isSellerActivationLoading: Boolean = false,
    val sellerApplicationStatus: String = "not_started",
    val sellerApplicationReviewReason: String = "",
    val sellerApplicationDraft: SellerApplicationDraft? = null,
    val leaderboardUsers: List<LeaderboardUser> = emptyList(),
    val gameLeaderboardUsers: List<LeaderboardUser> = emptyList(),
    val conversations: List<ChatConversation> = emptyList(),
    val chatPrivacySettings: ChatPrivacySettings = ChatPrivacySettings(),
    val isConversationsLoading: Boolean = false,
    val activities: List<ActivityItem> = emptyList(),
    val activitiesLoading: Boolean = false,
    val activitiesError: String? = null,
    val activitiesHasMore: Boolean = true,
    val activitiesLoadingMore: Boolean = false,
    val connectHub: ConnectHubSnapshot = ConnectHubSnapshot(),
    val isConnectHubLoading: Boolean = false,
    val comments: List<Comment> = emptyList(),
    val isCommentsLoading: Boolean = false,
    val isPostingComment: Boolean = false,
    val mutedUsers: Set<String> = emptySet(),
    // Explicit local/realtime removals must also hide frozen Compose Feed rows.
    // This is session-only and cleared by logout to prevent account crossover.
    val hiddenFeedPostIds: Set<String> = emptySet(),
    val feedSubTab: Int = 0,
    val routedReelId: String? = null,
    val isOnline: Boolean = true,
    val isLiveSupabaseConnected: Boolean = false,
    val isMessagingRealtimeConnected: Boolean = false,
    val isFeedLoading: Boolean = true,
    val isLoadingReels: Boolean = false,
    val isLoadingFollowing: Boolean = false,
    val isRefreshingContent: Boolean = false,
    val isRefreshingHome: Boolean = false,
    val isRefreshingFollowing: Boolean = false,
    val isRefreshingReels: Boolean = false,
    val postsRefreshRevision: Int = 0,
    val followingRefreshRevision: Int = 0,
    val isSyncingContent: Boolean = false,
    val feedErrorMessage: String? = null,
    val followingFeedErrorMessage: String? = null,
    val feedPaginationErrorMessage: String? = null,
    val followingPaginationErrorMessage: String? = null,
    val reelsPaginationErrorMessage: String? = null,
    val isCreatingPost: Boolean = false,
    val postUploadProgress: Int? = null,
    val pendingMessageCount: Int = 0,
    val blinkCoinBalance: Long = 0L,
    val economyPolicy: BlinkEconomyPolicy = BlinkEconomyDefaults.policy,
    val activityPulsePolicy: BlinkActivityPulsePolicy = BlinkActivityPulseDefaults.policy,
    val rewardedAdsToday: Int = 0,
    val rewardedCoinsToday: Int = 0,
    val dailyMissions: List<BlinkDailyMission> = emptyList(),
    val isDailyMissionsLoading: Boolean = false,
    val isCoinPackPickerOpen: Boolean = false,
    val discoverProfiles: List<UserProfile> = emptyList(),
    val discoverPosts: List<FeedPost> = emptyList(),
    val isDiscoverSearching: Boolean = false,
    val hasMorePosts: Boolean = true,
    val hasMoreFollowingPosts: Boolean = true,
    val hasMoreReels: Boolean = true,
    val isLoadingMorePosts: Boolean = false,
    val isLoadingMoreFollowingPosts: Boolean = false,
    val isLoadingMoreReels: Boolean = false,
    val messageHistoryHasMore: Map<String, Boolean> = emptyMap(),
    val loadingOlderConversationId: String? = null,
    val loadingInitialConversationId: String? = null,
    val profilePostsByUserId: Map<String, List<FeedPost>> = emptyMap(),
    val profileMarketItemsByUserId: Map<String, List<MarketItem>> = emptyMap(),
    val profileMarketLoadingIds: Set<String> = emptySet(),
    val profileMarketLoadedIds: Set<String> = emptySet(),
    val profileMarketFailedIds: Set<String> = emptySet(),
    val myLikedPosts: List<FeedPost> = emptyList(),
    val mySavedPosts: List<FeedPost> = emptyList(),
    val profileSurfaceLoadingIds: Set<String> = emptySet(),
    val profileSurfaceLoadedIds: Set<String> = emptySet(),
    val profileSurfaceFailedIds: Set<String> = emptySet(),
    val privateProfileCollectionsLoadingIds: Set<String> = emptySet(),
    val privateProfileCollectionsFailedIds: Set<String> = emptySet()
)

class BlinkViewModel(application: Application) : AndroidViewModel(application) {
    private val signupInFlight = java.util.concurrent.atomic.AtomicBoolean(false)
    // Realtime can replay INSERTs after reconnect. Keep a bounded process-local
    // idempotency set in addition to checking the persisted conversation cache.
    private val seenRealtimeMessageIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    companion object {
        private const val TAG = "BlinkViewModel"
        private const val PREFS = "blink_user_session"
        private const val AUTH_PREFS = "blink_auth_prefs"
        private const val KEY_IS_LOGGED_IN = "is_logged_in"
        private const val KEY_USER_ID = "user_id"
        private const val KEY_EMAIL = "email"
        private const val KEY_FULL_NAME = "full_name"
        private const val KEY_USERNAME = "username"
        private const val KEY_FACULTY = "faculty"
        private const val KEY_UNIVERSITY = "university"
        private const val KEY_ACCOUNT_TYPE = "account_type"
        private const val KEY_DEPARTMENT = "department"
        private const val KEY_ACADEMIC_LEVEL = "academic_level"
        private const val KEY_GENDER = "gender"
        private const val KEY_BIRTH_DATE = "birth_date"
        private const val KEY_INTERESTS = "interests"
        private const val KEY_ONBOARDING_COMPLETED = "onboarding_completed"
        private const val KEY_ONBOARDING_STEP = "onboarding_step"
        private const val KEY_AVATAR = "avatar_url"
        private const val KEY_COVER = "cover_url"
        private const val KEY_VERIFICATION = "verification_badge"
        private const val KEY_VERIFICATION_TIER = "verification_tier"
        private const val KEY_VERIFICATION_EXPIRY = "verification_expires_at_millis"
        private const val KEY_SELLER_ACTIVE = "is_seller_active"
        private const val KEY_DARK_MODE = "ui_dark_mode"
        private const val KEY_SELECTED_TAB = "ui_selected_tab"
        private const val KEY_FEED_SUB_TAB = "ui_feed_sub_tab"
        private const val KEY_PENDING_PAYSTACK_ORDER = "pending_paystack_order_id"
        private const val KEY_RESUME_PROFILE_USERNAME = "ui_resume_profile_username"
        private const val KEY_RESUME_PRODUCT_ID = "ui_resume_product_id"
        private const val KEY_RESUME_COMMENTS_POST_ID = "ui_resume_comments_post_id"
        private const val KEY_RESUME_POST_OPTIONS_ID = "ui_resume_post_options_id"
        private const val KEY_RESUME_DEEP_LINK_POST_ID = "ui_resume_deep_link_post_id"
        private const val KEY_RESUME_CONVERSATION = "ui_resume_conversation"
        private const val KEY_RESUME_STORY_ID = "ui_resume_story_id"
        private const val KEY_RESUME_POST_ITEM = "ui_resume_post_item"
        private const val KEY_RESUME_BECOME_SELLER = "ui_resume_become_seller"
        private const val KEY_RESUME_SELLER_CONGRATS = "ui_resume_seller_congrats"
        private const val KEY_RESUME_EDIT_PROFILE = "ui_resume_edit_profile"
        private const val KEY_RESUME_ACTIVITY = "ui_resume_activity"
        private const val KEY_RESUME_MENU = "ui_resume_menu"
        private const val KEY_RESUME_VERIFIED = "ui_resume_verified"
        private const val KEY_RESUME_CREATE_POST = "ui_resume_create_post"
        private const val KEY_RESUME_CREATE_STORY = "ui_resume_create_story"
        private const val KEY_RESUME_CONVERSATION_FULLSCREEN = "ui_resume_conversation_fullscreen"
    }

    private val application = application
    private val appContext: Context = application.applicationContext
    private var marketQuery: String = ""
    private var marketCategory: String? = null
    private var marketUniversity: String? = null
    private var marketSort: String = "recommended"
    private var marketMinPrice: Long? = null
    private var marketMaxPrice: Long? = null
    private var marketSavedOnly: Boolean = false
    private var marketVerifiedOnly: Boolean = false
    // Reject late network responses after the user changes search, sort or price.
    private var marketRequestVersion = 0L
    private var lastMarketQueryCompletedAt = 0L
    private var marketNextOffset = 0
    private val marketplaceSaveInFlight = mutableSetOf<String>()
    private val prefs = application.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val authPrefs = application.getSharedPreferences(AUTH_PREFS, Context.MODE_PRIVATE)
    // A Google SSV callback can arrive after the ad closes or the app is backgrounded.
    // Store only the claim ID, scoped to the signed-in user, never a synthetic reward.
    private val rewardedAdPrefs = application.getSharedPreferences("blink_rewarded_claim_pending", Context.MODE_PRIVATE)
    private var rewardedCompletionJob: Job? = null
    private val supabaseService = SupabaseService()
    val authRepository = AuthRepository(application, supabaseService)
    val profileRepository = ProfileRepository(supabaseService)
    val postRepository = PostRepository(supabaseService)
    val marketRepository = MarketRepository(supabaseService)
    val chatRepository = ChatRepository(supabaseService)
    private val connectHubRepository = ConnectHubRepository(supabaseService)
    private val scheduledPostRepository = ScheduledPostRepository()
    private val blinkEconomyService = BlinkEconomyService()
    val realtimeManager = SupabaseRealtimeManager.getInstance()
    private val offlineContentStore = OfflineContentStore(appContext)
    private val networkMonitor = NetworkMonitor(appContext)
    private val syncMutex = Mutex()
    // Collapse bursts of feed_posts realtime events into one bounded refresh request.
    private val realtimeFeedRefreshRequests = Channel<Unit>(Channel.CONFLATED)
    private val cacheWriteMutex = Mutex()
    private val chatPrivacySaveMutex = Mutex()
    // CHAT_CACHE_RECONCILIATION_V1: stale async snapshots must never write after newer ones.
    private val conversationCacheRevision = java.util.concurrent.atomic.AtomicLong(0L)
    private val messageOutboxMutex = Mutex()
    // Prevent repeated taps from racing optimistic updates with old server responses.
    // Locks are per post so interactions on unrelated posts remain responsive.
    private val pendingLikePostIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val pendingBookmarkPostIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val pendingRepostPostIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val activeOutboxIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val pendingReplyTargets = java.util.concurrent.ConcurrentHashMap<String, String>()
    private data class PendingAttachment(
        val uri: Uri, val kind: BlinkChatAttachmentKind, val durationMs: Long,
        val ownerId: String, val caption: String, val imageQuality: BlinkChatImageQuality,
        val album: BlinkChatPhotoAlbum = BlinkChatPhotoAlbum.single()
    )
    private val pendingAttachments =
        java.util.concurrent.ConcurrentHashMap<String, PendingAttachment>()
    private val cancelledImageUploads = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val chatImageObservers = mutableListOf<
        Pair<androidx.lifecycle.LiveData<WorkInfo?>, Observer<WorkInfo?>>
    >()

    private var chatUiForeground = false
    private val inboxReceiptFetchedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val inboxReceiptInFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private var syncJob: Job? = null
    private val startupPreparedUserIds = mutableSetOf<String>()
    // An inbox visit must never refetch the entire feed, Market and Connect payload.
    private var inboxEntryJob: Job? = null
    private var lastSuccessfulSyncAt = 0L
    private val visibleRefreshAt = mutableMapOf<String, Long>()
    private var visibleFeedRefreshJob: Job? = null
    private var visibleConversationsRefreshJob: Job? = null
    private var chatSummaryRefreshJob: Job? = null
    // Ignore pagination results started before a user-initiated lane refresh.
    private var postPageEpoch = 0
    private var reelPageEpoch = 0
    private var followingPageEpoch = 0
    private var discoverSearchJob: Job? = null
    private var addAccountMode = AccountSessionStore.consumeAddAccountRequest(appContext)
    private var recoveryPreviousSession: SupabaseService.SessionSnapshot? = null
    private var recoveryHadExistingLogin: Boolean = false
    private var pendingDeepLink: AppDeepLink? = null
    private val _uiState = MutableStateFlow(BlinkUiState())
    val uiState: StateFlow<BlinkUiState> = _uiState.asStateFlow()
    private val _snackBarMessages = MutableSharedFlow<String>(extraBufferCapacity = 10)
    val snackBarMessages: SharedFlow<String> = _snackBarMessages.asSharedFlow()

    init {
        SupabaseService.initialize(appContext)
        restoreUiPreferences()
        _uiState.value = _uiState.value.copy(isOnline = networkMonitor.isCurrentlyOnline())

        // Local-first startup: a previously authenticated account remains usable with
        // airplane mode / mobile data off. Cloud session verification happens afterwards.
        val explicitSignInRequired = AccountSessionStore.isSignInRequired(appContext)
        val hasLocalSession = !explicitSignInRequired && !addAccountMode && hasLocalAuthenticatedProfile()
        if (addAccountMode) {
            // "Add account" is an auth surface only. Keep the previous account/token/cache
            // untouched until a replacement login has fully succeeded.
            _uiState.value = _uiState.value.copy(destination = AppDestination.SIGN_IN)
        } else if (hasLocalSession) {
            restoreLocalSession()
        }

        observeCachedContent()
        restoreDurablePictureDrafts()
        viewModelScope.launch {
            restoreCachedAppSnapshot()
            // A new process starts on Home / For You. Backgrounding keeps this ViewModel
            // and its current page alive; draft text is restored independently above.
            // Do not resurrect stale sheets, chats or pages after the task was dismissed.
            if (hasLocalSession && !_uiState.value.isOnline) {
                _uiState.value = _uiState.value.copy(
                    destination = AppDestination.MAIN,
                    isFeedLoading = false,
                    isLoadingReels = false,
                    isLoadingFollowing = false,
                    isRefreshingContent = false,
                    isSyncingContent = false,
                    isLiveSupabaseConnected = false
                )
            }
        }
        observeNetworkStatus()
        observeAuthState()
        viewModelScope.launch {
            // A queued message must recover after app restart even if connectivity
            // was already restored before this ViewModel was initialized.
            while (true) {
                val state = _uiState.value
                if (state.destination == AppDestination.MAIN && state.isOnline &&
                    state.pendingMessageCount > 0) {
                    val ownerId = supabaseService.getCurrentUserId()
                    val ownerName = offlineContentStore.cachedOwnerUsername()
                    if (!ownerId.isNullOrBlank() && ownerName.isNotBlank()) {
                        scheduleTextOutboxWorker(ownerId, ownerName)
                    }
                }
                delay(60_000L)
            }
        }
        if (!addAccountMode) {
            viewModelScope.launch { restoreSupabaseSession() }
        }
        loadDraftsFromPrefs()
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { offlineContentStore.pruneOldCaches() }
                .onFailure { Log.w(TAG, "Offline cache pruning failed", it) }
        }
        viewModelScope.launch { realtimeManager.events.collect { handleRealtimeEvent(it) } }
        viewModelScope.launch {
            var lastRefreshStartedAt = 0L
            for (ignored in realtimeFeedRefreshRequests) {
                // Coalesce a burst of INSERT/UPDATE events before issuing REST reads.
                delay(650L)
                while (realtimeFeedRefreshRequests.tryReceive().isSuccess) Unit

                val elapsed = SystemClock.elapsedRealtime()
                val remainingCooldown = (1_800L - (elapsed - lastRefreshStartedAt)).coerceAtLeast(0L)
                if (remainingCooldown > 0L) delay(remainingCooldown)
                // A second burst may have arrived during the cooldown.
                while (realtimeFeedRefreshRequests.tryReceive().isSuccess) Unit

                lastRefreshStartedAt = SystemClock.elapsedRealtime()
                refreshFeedsFromRealtime()
            }
        }
        viewModelScope.launch {
            BlinkWalletStore.balance.collectLatest { balance ->
                if (balance != null && _uiState.value.blinkCoinBalance != balance) {
                    _uiState.value = _uiState.value.copy(blinkCoinBalance = balance)
                    persistExtendedCache()
                }
            }
        }
        // MESSAGING_RELIABILITY_AUDIT_V3: expose real messages-channel readiness, not feed REST health.
        viewModelScope.launch {
            realtimeManager.messagesSubscribed.collectLatest { subscribed ->
                _uiState.value = _uiState.value.copy(isMessagingRealtimeConnected = subscribed)
                if (subscribed) {
                    viewModelScope.launch(Dispatchers.IO) {
                        runCatching { chatRepository.ackPendingDeliveries() }
                        runCatching { reconcileChatAfterRealtimeReconnect() }
                            .onFailure { Log.w(TAG, "Chat reconnect reconciliation failed", it) }
                    }
                }
            }
        }
        viewModelScope.launch {
            _uiState.collectLatest { state ->
                val link = pendingDeepLink
                if (link != null && state.destination == AppDestination.MAIN && state.myProfile.id.isNotBlank()) {
                    pendingDeepLink = null
                    routeDeepLink(link)
                }
            }
        }
    }

    fun completeSplash() {
        if (_uiState.value.destination != AppDestination.SPLASH) return

        when {
            AccountSessionStore.isSignInRequired(appContext) -> {
                _uiState.value = _uiState.value.copy(destination = AppDestination.ONBOARDING)
            }
            hasLocalAuthenticatedProfile() -> {
                restoreLocalSession()
                viewModelScope.launch {
                    restoreCachedAppSnapshot()
                    restoreResumableRouteFromCurrentState()
                }
            }
            !SupabaseService.accessToken().isNullOrBlank() ||
                !SupabaseService.refreshToken().isNullOrBlank() -> {
                // A recoverable cloud session is already restoring. Keep the short splash
                // instead of flashing SIGN_IN and making a valid session look logged out.
                Unit
            }
            else -> _uiState.value = _uiState.value.copy(destination = AppDestination.ONBOARDING)
        }
    }

    fun persistResumePoint() {
        if (_uiState.value.destination != AppDestination.MAIN) return
        persistUiPreferences()
        persistResumableRoute(_uiState.value)
    }

    fun handleDeepLink(link: AppDeepLink) {
        pendingDeepLink = link
        val state = _uiState.value
        if (state.destination == AppDestination.MAIN && state.myProfile.id.isNotBlank()) {
            pendingDeepLink = null
            routeDeepLink(link)
        }
    }

    /** Returns true when the incoming URI is an authentication/recovery route. */
    fun handleAuthDeepLink(uri: Uri?): Boolean {
        val recovery = PasswordRecoveryLinkParser.parse(uri?.toString()) ?: return false
        if (!recovery.error.isNullOrBlank() || recovery.accessToken.isBlank()) {
            // An old/broken recovery link is not an instruction to sign the current user out.
            if (!AccountSessionStore.isSignInRequired(appContext) && hasLocalAuthenticatedProfile()) {
                restoreLocalSession()
                _uiState.value = _uiState.value.copy(destination = AppDestination.MAIN)
            } else {
                _uiState.value = _uiState.value.copy(destination = AppDestination.SIGN_IN)
            }
            showToast(
                if (!recovery.error.isNullOrBlank()) {
                    "That password reset link is invalid or expired. Request a new one."
                } else {
                    "That password reset link is incomplete or expired. Request a new one."
                }
            )
            return true
        }

        recoveryPreviousSession = SupabaseService.sessionSnapshot()
        recoveryHadExistingLogin =
            !AccountSessionStore.isSignInRequired(appContext) &&
                (hasLocalAuthenticatedProfile() ||
                    !recoveryPreviousSession?.accessToken.isNullOrBlank() ||
                    !recoveryPreviousSession?.refreshToken.isNullOrBlank())

        // Recovery credentials are temporary. Preserve the pre-recovery session so cancel
        // or completion can restore it instead of turning recovery into a logout.
        SupabaseService.replaceSession(
            accessToken = recovery.accessToken,
            refreshToken = recovery.refreshToken.ifBlank { null }
        )
        _uiState.value = _uiState.value.copy(destination = AppDestination.RESET_PASSWORD)
        return true
    }

    fun updateRecoveredPassword(newPassword: String, onResult: (Boolean, String) -> Unit) {
        viewModelScope.launch {
            val result = supabaseService.updatePassword(newPassword)
            if (result.isSuccess) {
                finishPasswordRecovery()
                val message = if (_uiState.value.destination == AppDestination.MAIN) {
                    "Password updated."
                } else {
                    "Password updated. Sign in with your new password."
                }
                showToast(message)
                onResult(true, message)
            } else {
                val message = AuthErrorMapper.friendly(
                    result.exceptionOrNull()?.message,
                    "Unable to update password. Request a new reset link and try again."
                )
                onResult(false, message)
            }
        }
    }

    fun cancelPasswordRecovery() {
        finishPasswordRecovery()
    }

    private fun finishPasswordRecovery() {
        val previous = recoveryPreviousSession
        recoveryPreviousSession = null

        if (recoveryHadExistingLogin && previous != null) {
            SupabaseService.restoreSessionSnapshot(previous)
            AccountSessionStore.setSignInRequired(appContext, false)
            if (hasLocalAuthenticatedProfile()) {
                restoreLocalSession()
                _uiState.value = _uiState.value.copy(destination = AppDestination.MAIN)
            } else {
                _uiState.value = _uiState.value.copy(destination = AppDestination.SIGN_IN)
            }
        } else {
            // Never persist a password-recovery token as the normal application session.
            SupabaseService.clearSession()
            AccountSessionStore.setSignInRequired(appContext, true)
            prefs.edit().putBoolean(KEY_IS_LOGGED_IN, false).apply()
            authPrefs.edit().putBoolean(KEY_IS_LOGGED_IN, false).apply()
            _uiState.value = _uiState.value.copy(destination = AppDestination.SIGN_IN)
        }

        recoveryHadExistingLogin = false
    }

    private fun routeDeepLink(link: AppDeepLink) {
        viewModelScope.launch {
            when (link.type) {
                ShareContentType.PROFILE -> {
                    val profile = runCatching { supabaseService.fetchProfileById(link.id) }.getOrNull()
                    if (profile == null) {
                        showToast("This profile is unavailable.")
                    } else {
                        val state = _uiState.value
                        _uiState.value = state.copy(
                            selectedTab = MainTab.HOME,
                            routedReelId = null,
                            viewingProfile = profile,
                            deepLinkedPost = null,
                            activePostOptionsPost = null,
                            activeCommentsPostId = null
                        )
                        persistProfile(profile)
                    }
                }

                ShareContentType.MARKET -> {
                    val listing = runCatching { supabaseService.fetchMarketItemById(link.id) }.getOrNull()
                    if (listing == null) {
                        showToast("This Market listing is unavailable.")
                        return@launch
                    }
                    val state = _uiState.value
                    _uiState.value = state.copy(
                        selectedTab = MainTab.MARKET,
                        marketItems = listOf(listing) + state.marketItems.filterNot { it.id == listing.id },
                        viewingProduct = listing,
                        viewingProfile = null,
                        deepLinkedPost = null,
                        activePostOptionsPost = null,
                        activeCommentsPostId = null
                    )
                    persistExtendedCache()
                    runCatching { supabaseService.recordMarketView(listing.id) }
                }

                ShareContentType.POST, ShareContentType.REEL -> {
                    val post = runCatching { postRepository.fetchPostById(link.id) }.getOrNull()
                    val expectsReel = link.type == ShareContentType.REEL
                    if (post == null || post.isReel != expectsReel) {
                        showToast(if (expectsReel) "This reel is unavailable." else "This post is unavailable.")
                        return@launch
                    }

                    val state = _uiState.value
                    if (expectsReel) {
                        _uiState.value = state.copy(
                            selectedTab = MainTab.HOME,
                            feedSubTab = 1,
                            routedReelId = post.id,
                            reels = listOf(post) + state.reels.filterNot { it.id == post.id },
                            viewingProfile = null,
                            deepLinkedPost = null,
                            activePostOptionsPost = null,
                            activeCommentsPostId = null
                        )
                    } else {
                        _uiState.value = state.copy(
                            selectedTab = MainTab.HOME,
                            feedSubTab = 0,
                            routedReelId = null,
                            posts = listOf(post) + state.posts.filterNot { it.id == post.id },
                            viewingProfile = null,
                            deepLinkedPost = post,
                            activePostOptionsPost = null,
                            activeCommentsPostId = null
                        )
                    }
                    persistCurrentFeed()
                }
            }
        }
    }

    /** Open an authenticated Search result in the normal full post or reel viewer. */
    fun openSearchPost(post: FeedPost) {
        val state = _uiState.value
        if (post.isReel) {
            _uiState.value = state.copy(
                selectedTab = MainTab.HOME,
                feedSubTab = 1,
                routedReelId = post.id,
                reels = listOf(post) + state.reels.filterNot { it.id == post.id },
                deepLinkedPost = null,
                activeCommentsPostId = null,
                activePostOptionsPost = null
            )
        } else {
            // Search opens a detail overlay in place. Do not force Home, inject a
            // search result into the ranked Feed, or discard Search scroll state.
            openFeedPostDetails(post)
        }
        persistCurrentFeed()
    }

    /**
     * Profile card navigation must not leave the full-screen profile overlay above
     * a routed Reel. Use the normal primary navigation transition so Back can
     * restore the same profile route without losing its content scroll state.
     */
    fun openProfilePost(post: FeedPost) {
        if (post.isReel) {
            navigateToPrimaryTab(MainTab.HOME, homeSubTab = 1)
            openSearchPost(post)
        } else {
            openFeedPostDetails(post)
        }
    }

    /** Open a Feed card without switching tabs, re-ranking posts or losing scroll position. */
    fun openFeedPostDetails(post: FeedPost) {
        if (post.isReel) {
            openSearchPost(post)
            return
        }
        _uiState.value = _uiState.value.copy(
            deepLinkedPost = post,
            activeCommentsPostId = null,
            activePostOptionsPost = null
        )
    }

    fun closeDeepLinkedPost() {
        _uiState.value = _uiState.value.copy(
            deepLinkedPost = null,
            activeCommentsPostId = null,
            comments = emptyList(),
            isCommentsLoading = false,
            isPostingComment = false
        )
    }

    private fun observeAuthState() {
        viewModelScope.launch {
            authRepository.authState.collect { authState ->
                when (authState) {
                    is AuthState.Authenticated -> {
                        addAccountMode = false
                        val profile = authState.userProfile
                        _uiState.value = _uiState.value.copy(
                            myProfile = profile,
                            destination = when (_uiState.value.destination) {
                                AppDestination.SIGN_IN,
                                AppDestination.SIGN_UP,
                                AppDestination.ONBOARDING,
                                AppDestination.SPLASH -> authenticatedDestination(profile)
                                else -> _uiState.value.destination
                            }
                        )
                        saveLocalProfile(profile)
                        loadDraftsFromPrefs()
                        refreshMyProfileFromSupabase(showErrorToast = false)
                        prepareAuthenticatedStartup()
                    }
                    is AuthState.Unauthenticated -> {
                        startupPreparedUserIds.clear()
                        val recoverable = !AccountSessionStore.isSignInRequired(appContext) &&
                            (!SupabaseService.refreshToken().isNullOrBlank() || AccountSessionStore.list(appContext).isNotEmpty())
                        if (
                            (_uiState.value.destination == AppDestination.MAIN ||
                                _uiState.value.destination == AppDestination.PROFILE_SETUP) &&
                            !recoverable
                        ) {
                            _uiState.value = _uiState.value.copy(destination = AppDestination.ONBOARDING)
                        }
                    }
                    else -> Unit
                }
            }
        }
    }

    /**
     * A restored session should not trigger a cold full-app sync. The durable
     * snapshot remains the immediate UI; only the currently visible surface is
     * quietly revalidated, while other sections refresh when the user opens them.
     */
    private fun prepareAuthenticatedStartup() {
        val state = _uiState.value
        val profile = state.myProfile
        if ((state.destination != AppDestination.MAIN &&
                state.destination != AppDestination.PROFILE_SETUP) ||
            !state.isOnline || profile.id.isBlank() || profile.username.isBlank()
        ) return

        if (!startupPreparedUserIds.add(profile.id)) {
            refreshIfStale()
            return
        }
        viewModelScope.launch {
            runCatching { chatRepository.ackPendingDeliveries() }
                .onFailure { Log.w(TAG, "Startup delivery acknowledgement failed", it) }
            val latest = _uiState.value
            if (latest.myProfile.id != profile.id) return@launch
            runCatching { supabaseService.setMyPresence(true) }
                .onFailure { Log.w(TAG, "Startup presence update failed", it) }
            realtimeManager.connect(profile.username, profile.id)
            AccountSessionStore.recordCurrentSession(
                appContext,
                profile.id,
                profile.username,
                profile.fullName,
                profile.email.value,
                profile.avatarUrl
            )
            refreshIfStale()
        }
    }

private suspend fun restoreSupabaseSession() {
        try {
            if (addAccountMode) {
                _uiState.value = _uiState.value.copy(destination = AppDestination.SIGN_IN)
                return
            }
            if (AccountSessionStore.isSignInRequired(appContext)) {
                SupabaseService.clearSession()
                _uiState.value = _uiState.value.copy(destination = AppDestination.ONBOARDING)
                return
            }
            // Never make an offline cold start wait on Supabase. The last signed-in account
            // and its durable cache are the source of truth until connectivity returns.
            if (!_uiState.value.isOnline && hasLocalAuthenticatedProfile()) {
                restoreLocalSession()
                restoreCachedAppSnapshot()
                _uiState.value = _uiState.value.copy(
                    destination = authenticatedDestination(),
                    isFeedLoading = false,
                    isRefreshingContent = false,
                    isSyncingContent = false,
                    isLiveSupabaseConnected = false
                )
                return
            }

            // Local state is already usable when available; this call only validates and
            // refreshes the cloud session. Never blank the cached UI while it runs.
            if (_uiState.value.destination != AppDestination.MAIN && hasLocalAuthenticatedProfile()) {
                val recoverable = !SupabaseService.accessToken().isNullOrBlank() ||
                    !SupabaseService.refreshToken().isNullOrBlank() ||
                    AccountSessionStore.list(appContext).isNotEmpty()
                if (recoverable) restoreLocalSession()
            }
            var restored = supabaseService.restoreSession()

            // Recover the encrypted refresh token saved by AccountSessionStore if the
            // primary session preference was lost or was not written by an older build.
            if (!restored) {
                val recentAccount = AccountSessionStore.list(appContext).firstOrNull()
                if (recentAccount != null && recentAccount.refreshToken.isNotBlank()) {
                    SupabaseService.saveSession(recentAccount.accessToken, recentAccount.refreshToken)
                    restored = supabaseService.restoreSession()
                }
            }

            if (restored) {
                val uid = supabaseService.getCurrentUserId()
                if (!uid.isNullOrBlank()) {
                    val profile = profileRepository.fetchById(uid)
                    if (profile != null) {
                        _uiState.value = _uiState.value.copy(myProfile = profile, destination = authenticatedDestination(profile))
                        saveLocalProfile(profile)
                        persistProfile(profile)
                        authRepository.markAuthenticated(profile)
                        prepareAuthenticatedStartup()
                        return
                    }
                }

                // A temporary profile/API failure must not turn a valid login into a logout.
                if (hasLocalAuthenticatedProfile()) {
                    restoreLocalSession()
                    authRepository.markAuthenticated(_uiState.value.myProfile)
                    _uiState.value = _uiState.value.copy(destination = authenticatedDestination())
                    prepareAuthenticatedStartup()
                    return
                }
            }

            if (hasLocalAuthenticatedProfile() &&
                (SupabaseService.accessToken() != null || AccountSessionStore.list(appContext).isNotEmpty())) {
                restoreLocalSession()
                _uiState.value = _uiState.value.copy(destination = authenticatedDestination())
                prepareAuthenticatedStartup()
            } else {
                _uiState.value = _uiState.value.copy(destination = AppDestination.ONBOARDING)
            }
        } catch (e: Exception) {
            Log.w(TAG, "restoreSupabaseSession notice: ${e.message}")
            if (hasLocalAuthenticatedProfile()) {
                restoreLocalSession()
                restoreCachedAppSnapshot()
                _uiState.value = _uiState.value.copy(
                    destination = authenticatedDestination(),
                    isFeedLoading = false,
                    isRefreshingContent = false,
                    isSyncingContent = false,
                    isLiveSupabaseConnected = false
                )
                // A temporary network/Supabase failure must not erase the offline app.
                // Reconnect handling will retry the cloud sync automatically.
            } else {
                _uiState.value = _uiState.value.copy(destination = AppDestination.ONBOARDING)
            }
        }
    }

    private fun hasLocalAuthenticatedProfile(): Boolean =
        prefs.safeBoolean(KEY_IS_LOGGED_IN, false) || authPrefs.safeBoolean(KEY_IS_LOGGED_IN, false)

    private fun authenticatedDestination(profile: UserProfile = _uiState.value.myProfile): AppDestination =
        if (profile.onboardingCompleted) AppDestination.MAIN else AppDestination.PROFILE_SETUP

    private fun restoreLocalSession() {
        if (!hasLocalAuthenticatedProfile()) return
        val savedId = prefs.safeString(KEY_USER_ID, "").orEmpty()
        val savedEmail = prefs.safeString(KEY_EMAIL, authPrefs.safeString(KEY_EMAIL, "")).orEmpty()
        val savedName = prefs.safeString(KEY_FULL_NAME, authPrefs.safeString(KEY_FULL_NAME, "")).orEmpty()
        val savedUsername = prefs.safeString(KEY_USERNAME, authPrefs.safeString(KEY_USERNAME, "")).orEmpty()
        if (savedName.isBlank() || savedUsername.isBlank()) return
        val savedFaculty = prefs.safeString(KEY_FACULTY, authPrefs.safeString(KEY_FACULTY, "")).orEmpty()
        val savedUniversity = prefs.safeString(KEY_UNIVERSITY, authPrefs.safeString(KEY_UNIVERSITY, "")).orEmpty()
        val savedAccountType = prefs.safeString(KEY_ACCOUNT_TYPE, "").orEmpty()
        val savedDepartment = prefs.safeString(KEY_DEPARTMENT, "").orEmpty()
        val savedAcademicLevel = prefs.safeString(KEY_ACADEMIC_LEVEL, "").orEmpty()
        val savedGender = prefs.safeString(KEY_GENDER, "").orEmpty()
        val savedBirthDate = prefs.safeString(KEY_BIRTH_DATE, "").orEmpty()
        val savedInterests = runCatching {
            val raw = prefs.safeString(KEY_INTERESTS, "[]").orEmpty()
            val array = JSONArray(if (raw.isBlank()) "[]" else raw)
            buildList {
                for (index in 0 until array.length()) {
                    array.optString(index).takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }.getOrDefault(emptyList())
        val savedOnboardingCompleted = prefs.safeBoolean(KEY_ONBOARDING_COMPLETED, true)
        val savedOnboardingStep = prefs.safeInt(
            KEY_ONBOARDING_STEP,
            if (savedOnboardingCompleted) 4 else 0
        ).coerceIn(0, 4)
        val savedAvatar = prefs.safeString(KEY_AVATAR, authPrefs.safeString(KEY_AVATAR, "")).orEmpty()
        val savedCover = prefs.safeString(KEY_COVER, authPrefs.safeString(KEY_COVER, "")).orEmpty()
        val badge = when (prefs.safeString(KEY_VERIFICATION, "")?.uppercase()) {
            "GOLD" -> VerificationBadge.GOLD
            "BLUE" -> VerificationBadge.BLUE
            else -> VerificationBadge.NONE
        }
        val verificationTier = prefs.safeString(KEY_VERIFICATION_TIER, "").orEmpty()
        val verificationExpiryMillis = prefs.getLong(KEY_VERIFICATION_EXPIRY, 0L)
        val previousUsername = _uiState.value.myProfile.username
        val accountChanged = previousUsername.isNotBlank() && !previousUsername.equals(savedUsername, true)
        offlineContentStore.setActiveOwner(savedUsername)
        _uiState.value = _uiState.value.copy(
            myProfile = UserProfile(
                id = savedId,
                fullName = savedName,
                username = savedUsername,
                email = ContactField(savedEmail, true),
                faculty = savedFaculty,
                university = savedUniversity,
                accountType = savedAccountType,
                department = savedDepartment,
                academicLevel = savedAcademicLevel,
                gender = savedGender,
                birthDate = savedBirthDate,
                interests = savedInterests,
                onboardingCompleted = savedOnboardingCompleted,
                onboardingStep = savedOnboardingStep,
                avatarUrl = savedAvatar,
                coverPhotoUrl = savedCover,
                verificationBadge = badge,
                verificationTier = verificationTier,
                verificationExpiresAtMillis = verificationExpiryMillis,
                isSellerActive = prefs.safeBoolean(KEY_SELLER_ACTIVE, false)
            ),
            // Never carry account A's in-memory chats into account B. The account-scoped
            // Room/snapshot cache below restores B's own conversations immediately.
            conversations = if (accountChanged) emptyList() else _uiState.value.conversations,
            viewingProfile = if (accountChanged) null else _uiState.value.viewingProfile,
            profilePostsByUserId = if (accountChanged) emptyMap() else _uiState.value.profilePostsByUserId,
            myLikedPosts = if (accountChanged) emptyList() else _uiState.value.myLikedPosts,
            mySavedPosts = if (accountChanged) emptyList() else _uiState.value.mySavedPosts,
            profileSurfaceLoadingIds = if (accountChanged) emptySet() else _uiState.value.profileSurfaceLoadingIds,
            profileSurfaceLoadedIds = if (accountChanged) emptySet() else _uiState.value.profileSurfaceLoadedIds,
            profileSurfaceFailedIds = if (accountChanged) emptySet() else _uiState.value.profileSurfaceFailedIds,
            privateProfileCollectionsLoadingIds = if (accountChanged) emptySet() else _uiState.value.privateProfileCollectionsLoadingIds,
            privateProfileCollectionsFailedIds = if (accountChanged) emptySet() else _uiState.value.privateProfileCollectionsFailedIds,
            profileMarketItemsByUserId = if (accountChanged) emptyMap() else _uiState.value.profileMarketItemsByUserId,
            profileMarketLoadingIds = if (accountChanged) emptySet() else _uiState.value.profileMarketLoadingIds,
            profileMarketLoadedIds = if (accountChanged) emptySet() else _uiState.value.profileMarketLoadedIds,
            profileMarketFailedIds = if (accountChanged) emptySet() else _uiState.value.profileMarketFailedIds,
            destination = authenticatedDestination(UserProfile(onboardingCompleted = savedOnboardingCompleted))
        )
    }

    private fun saveLocalProfile(profile: UserProfile) {
        offlineContentStore.setActiveOwner(profile.username)
        prefs.edit()
            .putBoolean(KEY_IS_LOGGED_IN, true)
            .putString(KEY_USER_ID, profile.id)
            .putString(KEY_EMAIL, profile.email.value)
            .putString(KEY_FULL_NAME, profile.fullName)
            .putString(KEY_USERNAME, profile.username)
            .putString(KEY_FACULTY, profile.faculty)
            .putString(KEY_UNIVERSITY, profile.university)
            .putString(KEY_ACCOUNT_TYPE, profile.accountType)
            .putString(KEY_DEPARTMENT, profile.department)
            .putString(KEY_ACADEMIC_LEVEL, profile.academicLevel)
            .putString(KEY_GENDER, profile.gender)
            .putString(KEY_BIRTH_DATE, profile.birthDate)
            .putString(KEY_INTERESTS, JSONArray(profile.interests).toString())
            .putBoolean(KEY_ONBOARDING_COMPLETED, profile.onboardingCompleted)
            .putInt(KEY_ONBOARDING_STEP, profile.onboardingStep.coerceIn(0, 4))
            .putString(KEY_AVATAR, profile.avatarUrl)
            .putString(KEY_COVER, profile.coverPhotoUrl)
            .putString(KEY_VERIFICATION, profile.verificationBadge.name)
            .putString(KEY_VERIFICATION_TIER, profile.verificationTier)
            .putLong(KEY_VERIFICATION_EXPIRY, profile.verificationExpiresAtMillis.coerceAtLeast(0L))
            .putBoolean(KEY_SELLER_ACTIVE, profile.isSellerActive)
            .apply()
    }

    private fun saveSession(profile: UserProfile) = saveLocalProfile(profile)

    private fun restoreUiPreferences() {
        // A cold process start is different from briefly backgrounding the app.
        // Keep the account and theme, but always reopen at Home / For You.
        _uiState.value = _uiState.value.copy(
            isDarkMode = prefs.safeBoolean(KEY_DARK_MODE, true),
            selectedTab = MainTab.HOME,
            feedSubTab = 0
        )
    }

    private fun persistUiPreferences() {
        val state = _uiState.value
        prefs.edit()
            .putBoolean(KEY_DARK_MODE, state.isDarkMode)
            .putString(KEY_SELECTED_TAB, state.selectedTab.name)
            .putInt(KEY_FEED_SUB_TAB, state.feedSubTab)
            .apply()
    }

    private fun persistResumableRoute(state: BlinkUiState) {
        val editor = prefs.edit()

        fun putOrRemove(key: String, value: String?) {
            if (value.isNullOrBlank()) editor.remove(key) else editor.putString(key, value)
        }

        putOrRemove(KEY_RESUME_PROFILE_USERNAME, state.viewingProfile?.username)
        putOrRemove(KEY_RESUME_PRODUCT_ID, state.viewingProduct?.id)
        putOrRemove(KEY_RESUME_COMMENTS_POST_ID, state.activeCommentsPostId)
        putOrRemove(KEY_RESUME_POST_OPTIONS_ID, state.activePostOptionsPost?.id)
        putOrRemove(KEY_RESUME_DEEP_LINK_POST_ID, state.deepLinkedPost?.id)
        putOrRemove(KEY_RESUME_CONVERSATION, state.activeConversationPartner)
        putOrRemove(KEY_RESUME_STORY_ID, state.activeViewingStory?.id)

        editor
            .putBoolean(KEY_RESUME_POST_ITEM, state.isPostItemOpen)
            .putBoolean(KEY_RESUME_BECOME_SELLER, state.isBecomeSellerOpen)
            .putBoolean(KEY_RESUME_SELLER_CONGRATS, state.showSellerCongratulationsDialog)
            .putBoolean(KEY_RESUME_EDIT_PROFILE, state.isEditProfileOpen)
            .putBoolean(KEY_RESUME_ACTIVITY, state.isActivityOpen)
            .putBoolean(KEY_RESUME_MENU, state.isMenuOpen)
            .putBoolean(KEY_RESUME_VERIFIED, state.isGetVerifiedOpen)
            .putBoolean(KEY_RESUME_CREATE_POST, state.isCreatePostOpen)
            .putBoolean(KEY_RESUME_CREATE_STORY, state.isCreateStoryOpen)
            .putBoolean(KEY_RESUME_CONVERSATION_FULLSCREEN, state.isConversationFullScreen)
            .apply()
    }

    private fun restoreResumableRouteFromCurrentState() {
        if (!hasLocalAuthenticatedProfile() || _uiState.value.destination != AppDestination.MAIN) return

        val state = _uiState.value
        val profileUsername = prefs.safeString(KEY_RESUME_PROFILE_USERNAME, null)
            ?.trim()?.removePrefix("@")?.takeIf { it.isNotBlank() }
        val productId = prefs.safeString(KEY_RESUME_PRODUCT_ID, null)?.takeIf { it.isNotBlank() }
        val commentsPostId = prefs.safeString(KEY_RESUME_COMMENTS_POST_ID, null)?.takeIf { it.isNotBlank() }
        val postOptionsId = prefs.safeString(KEY_RESUME_POST_OPTIONS_ID, null)?.takeIf { it.isNotBlank() }
        val deepLinkPostId = prefs.safeString(KEY_RESUME_DEEP_LINK_POST_ID, null)?.takeIf { it.isNotBlank() }
        val conversation = prefs.safeString(KEY_RESUME_CONVERSATION, null)
            ?.trim()?.removePrefix("@")?.takeIf { it.isNotBlank() }
        val storyId = prefs.safeString(KEY_RESUME_STORY_ID, null)?.takeIf { it.isNotBlank() }

        val knownProfiles = listOf(state.myProfile) + state.profiles
        val knownPosts = state.posts + state.reels

        val restoredProfile = profileUsername?.let { username ->
            knownProfiles.firstOrNull { it.username.equals(username, ignoreCase = true) }
        }
        val restoredProduct = productId?.let { id -> state.marketItems.firstOrNull { it.id == id } }
        val restoredPostOptions = postOptionsId?.let { id -> knownPosts.firstOrNull { it.id == id } }
        val restoredDeepLink = deepLinkPostId?.let { id -> knownPosts.firstOrNull { it.id == id } }
        val restoredStory = storyId?.let { id -> state.stories.firstOrNull { it.id == id } }

        _uiState.value = state.copy(
            viewingProfile = restoredProfile,
            viewingProduct = restoredProduct,
            activePostOptionsPost = restoredPostOptions,
            deepLinkedPost = restoredDeepLink,
            activeConversationPartner = conversation,
            activeViewingStory = restoredStory,
            isConversationFullScreen = conversation != null &&
                prefs.safeBoolean(KEY_RESUME_CONVERSATION_FULLSCREEN, false),
            isPostItemOpen = prefs.safeBoolean(KEY_RESUME_POST_ITEM, false),
            isBecomeSellerOpen = prefs.safeBoolean(KEY_RESUME_BECOME_SELLER, false),
            showSellerCongratulationsDialog = prefs.safeBoolean(KEY_RESUME_SELLER_CONGRATS, false),
            isEditProfileOpen = prefs.safeBoolean(KEY_RESUME_EDIT_PROFILE, false),
            isActivityOpen = prefs.safeBoolean(KEY_RESUME_ACTIVITY, false),
            isMenuOpen = prefs.safeBoolean(KEY_RESUME_MENU, false),
            isGetVerifiedOpen = prefs.safeBoolean(KEY_RESUME_VERIFIED, false),
            isCreatePostOpen = prefs.safeBoolean(KEY_RESUME_CREATE_POST, false),
            isCreateStoryOpen = prefs.safeBoolean(KEY_RESUME_CREATE_STORY, false),
            activeCommentsPostId = commentsPostId,
            isCommentsLoading = commentsPostId != null
        )

        if (commentsPostId != null) {
            viewModelScope.launch {
                val result = runCatching { postRepository.fetchComments(commentsPostId) }
                if (_uiState.value.activeCommentsPostId != commentsPostId) return@launch
                _uiState.value = _uiState.value.copy(
                    comments = result.getOrDefault(emptyList()),
                    isCommentsLoading = false
                )
                result.exceptionOrNull()?.let { Log.w(TAG, "Resume comment hydration failed", it) }
            }
        }
    }

    private suspend fun restoreCachedAppSnapshot() {
        val cached = offlineContentStore.loadAppSnapshot() ?: return
        val current = _uiState.value
        val activeUsername = current.myProfile.username.ifBlank { offlineContentStore.cachedOwnerUsername() }
        if (activeUsername.isBlank() || !cached.ownerUsername.equals(activeUsername, true)) return

        val cachedProfile = cached.myProfile.takeIf { it.username.equals(activeUsername, true) }
        val restoredPosts = current.posts.ifEmpty { cached.posts }
        val restoredReels = current.reels.ifEmpty { cached.reels }
        val hasCachedFeed = restoredPosts.isNotEmpty() || restoredReels.isNotEmpty()

        _uiState.value = current.copy(
            myProfile = cachedProfile ?: current.myProfile,
            posts = restoredPosts,
            reels = restoredReels,
            profiles = current.profiles.ifEmpty { cached.profiles },
            conversations = current.conversations.ifEmpty { cached.conversations },
            stories = cached.stories.ifEmpty { current.stories },
            marketItems = current.marketItems.ifEmpty { cached.marketItems },
            leaderboardUsers = current.leaderboardUsers.ifEmpty { cached.leaderboardUsers },
            gameLeaderboardUsers = current.gameLeaderboardUsers.ifEmpty { cached.gameLeaderboardUsers },
            activities = current.activities.ifEmpty { cached.activities },
            connectHub = if (current.connectHub == ConnectHubSnapshot()) cached.connectHub else current.connectHub,
            mutedUsers = if (current.mutedUsers.isEmpty()) cached.mutedUsers else current.mutedUsers,
            blinkCoinBalance = if (current.blinkCoinBalance == 0L) cached.blinkCoinBalance else current.blinkCoinBalance,
            isConnectHubLoading = false,
            activitiesLoading = false,
            isFeedLoading = if (!current.isOnline || hasCachedFeed) false else current.isFeedLoading
        )
    }

    private fun persistExtendedCache() {
        val snapshot = _uiState.value
        if (snapshot.myProfile.username.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            cacheWriteMutex.withLock {
                runCatching {
                    offlineContentStore.saveAppSnapshot(
                        CachedAppSnapshot(
                            ownerUsername = snapshot.myProfile.username,
                            myProfile = snapshot.myProfile,
                            posts = snapshot.posts,
                            reels = snapshot.reels,
                            profiles = snapshot.profiles,
                            conversations = snapshot.conversations,
                            stories = snapshot.stories,
                            marketItems = snapshot.marketItems,
                            leaderboardUsers = snapshot.leaderboardUsers,
                            gameLeaderboardUsers = snapshot.gameLeaderboardUsers,
                            activities = snapshot.activities,
                            connectHub = snapshot.connectHub,
                            mutedUsers = snapshot.mutedUsers,
                            blinkCoinBalance = snapshot.blinkCoinBalance
                        )
                    )
                }.onFailure { Log.w(TAG, "Unable to persist extended app cache", it) }
            }
        }
    }

    private fun observeCachedContent() {
        viewModelScope.launch {
            offlineContentStore.posts.collectLatest { cachedPosts ->
                if (cachedPosts.isNotEmpty()) {
                    _uiState.value = _uiState.value.copy(
                        posts = cachedPosts,
                        isFeedLoading = false
                    )
                }
            }
        }
        viewModelScope.launch {
            offlineContentStore.reels.collectLatest { cachedReels ->
                if (cachedReels.isNotEmpty()) {
                    _uiState.value = _uiState.value.copy(
                        reels = cachedReels,
                        isFeedLoading = false
                    )
                }
            }
        }
        viewModelScope.launch {
            offlineContentStore.profiles.collectLatest { cachedProfiles ->
                if (cachedProfiles.isNotEmpty()) {
                    _uiState.value = _uiState.value.copy(profiles = cachedProfiles)
                }
            }
        }
        viewModelScope.launch {
            offlineContentStore.conversations.collectLatest { cachedConversations ->
                val owner = offlineContentStore.cachedOwnerUsername()
                val activeUsername = _uiState.value.myProfile.username
                if (
                    owner.isNotBlank() && owner.equals(activeUsername, true) &&
                    cachedConversations.isNotEmpty() && _uiState.value.conversations.isEmpty()
                ) {
                    _uiState.value = _uiState.value.copy(conversations = cachedConversations)
                }
            }
        }
        viewModelScope.launch {
            offlineContentStore.pendingOutboxCount.collectLatest { count ->
                _uiState.value = _uiState.value.copy(pendingMessageCount = count)
            }
        }
    }

    private fun observeNetworkStatus() {
        viewModelScope.launch {
            var previousStatus: Boolean? = null
            networkMonitor.isOnline.collectLatest { online ->
                val connectionRestored = previousStatus == false && online
                previousStatus = online
                if (!online) startupPreparedUserIds.clear()
                _uiState.value = _uiState.value.copy(
                    isOnline = online,
                    isLiveSupabaseConnected = if (online) {
                        _uiState.value.isLiveSupabaseConnected
                    } else {
                        false
                    },
                    isFeedLoading = if (online) {
                        _uiState.value.isFeedLoading
                    } else {
                        false
                    }
                )

                if (connectionRestored && _uiState.value.destination == AppDestination.MAIN) {
                    drainMessageOutbox()
                    prepareAuthenticatedStartup()
                    if (_uiState.value.isActivityOpen) refreshNotifications()
                }
            }
        }
    }

    private fun persistCurrentFeed() {
        val snapshot = _uiState.value
        viewModelScope.launch(Dispatchers.IO) {
            cacheWriteMutex.withLock {
                runCatching {
                    offlineContentStore.replaceFeed(snapshot.posts, snapshot.reels, snapshot.myProfile.username)
                }.onFailure { Log.w(TAG, "Unable to persist the current feed snapshot", it) }
            }
        }
    }

    private fun persistProfile(profile: UserProfile) {
        viewModelScope.launch(Dispatchers.IO) {
            cacheWriteMutex.withLock {
                runCatching { offlineContentStore.upsertProfile(profile) }
                    .onFailure { Log.w(TAG, "Unable to persist profile ${profile.username}", it) }
            }
        }
    }

    private suspend fun persistConversationsNow(
        snapshot: List<ChatConversation> = _uiState.value.conversations
    ) {
        val owner = _uiState.value.myProfile.username
        val revision = conversationCacheRevision.incrementAndGet()
        cacheWriteMutex.withLock {
            // A newer chat-state write may have been scheduled while this critical write waited.
            // Persist the newest in-memory state in that case, never an older snapshot.
            val currentSnapshot = if (revision == conversationCacheRevision.get()) {
                snapshot
            } else {
                _uiState.value.conversations
            }
            offlineContentStore.replaceConversations(currentSnapshot, _uiState.value.myProfile.username.ifBlank { owner })
        }
    }

    private fun persistConversations() {
        val snapshot = _uiState.value.conversations
        val owner = _uiState.value.myProfile.username
        val revision = conversationCacheRevision.incrementAndGet()
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                cacheWriteMutex.withLock {
                    // Skip a snapshot that became stale before it reached disk.
                    if (revision != conversationCacheRevision.get()) return@withLock
                    offlineContentStore.replaceConversations(snapshot, owner)
                }
            }.onFailure { Log.w(TAG, "Unable to persist conversations", it) }
        }
    }

    /**
     * Server conversation summaries intentionally do not contain message pages.
     * Never replace the local list outright: doing so erases visible chat history
     * and optimistic/offline messages whenever a realtime summary event arrives.
     */
    private fun strongestReceipt(existing: MessageStatus, incoming: MessageStatus): MessageStatus =
        MessageStatus.valueOf(BlinkDeliveryReceipt.strongest(existing.name, incoming.name))

    private fun sameMessageTime(a: String, b: String): Boolean {
        if (a.isBlank() || b.isBlank()) return false
        if (a == b) return true
        return runCatching {
            java.time.OffsetDateTime.parse(a).toInstant() ==
                java.time.OffsetDateTime.parse(b).toInstant()
        }.getOrDefault(false)
    }

    /**
     * Fetch only a visible inbox row's latest receipt with the membership-scoped
     * Supabase RPC. This does not load the chat or mark anything as read.
     * Cache briefly so Compose recomposition/scrolling cannot flood the backend.
     */
    fun refreshVisibleInboxReceipt(conversationId: String, expectedTimestamp: String) {
        if (conversationId.isBlank() || conversationId.startsWith("local_")) return
        val snapshot = _uiState.value
        val owner = snapshot.myProfile.id
        if (owner.isBlank() || !snapshot.isOnline) return
        val key = "$owner:$conversationId:$expectedTimestamp"
        val now = SystemClock.elapsedRealtime()
        val previous = inboxReceiptFetchedAt[key]
        if (previous != null && now - previous in 0 until 45_000L) return
        if (!inboxReceiptInFlight.add(key)) return
        inboxReceiptFetchedAt[key] = now
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val receipt = chatRepository.fetchLatestConversationReceipt(conversationId)
                withContext(Dispatchers.Main) {
                    val latest = _uiState.value
                    if (latest.myProfile.id != owner) return@withContext
                    val updated = latest.conversations.map { conversation ->
                        if (conversation.id != conversationId ||
                            !sameMessageTime(conversation.lastMessageRawTime, expectedTimestamp)
                        ) return@map conversation
                        if (receipt == null ||
                            !sameMessageTime(conversation.lastMessageRawTime, receipt.createdAt)
                        ) return@map conversation
                        val incoming = receipt.outgoingStatus
                        val status = if (incoming != null &&
                            conversation.lastReceiptMessageId == receipt.messageId &&
                            conversation.lastOutgoingStatus != null
                        ) strongestReceipt(conversation.lastOutgoingStatus, incoming) else incoming
                        conversation.copy(
                            lastOutgoingStatus = status,
                            lastReceiptMessageId = receipt.messageId
                        )
                    }
                    if (updated != latest.conversations) {
                        _uiState.value = latest.copy(conversations = updated)
                        persistConversations()
                    }
                }
            } catch (e: Exception) {
                // An offline/error state is not evidence of delivery or reading.
                Log.w(TAG, "Inbox receipt could not be refreshed", e)
            } finally {
                inboxReceiptInFlight.remove(key)
            }
        }
    }

    private fun mergeConversationSummaries(
        summaries: List<ChatConversation>,
        local: List<ChatConversation>
    ): List<ChatConversation> {
        val server = summaries
            .distinctBy { it.id.ifBlank { it.partnerUsername.lowercase() } }
            .map { summary ->
                val cached = local.firstOrNull {
                    it.id == summary.id || it.partnerUsername.equals(summary.partnerUsername, true)
                }
                summary.copy(
                    messages = cached?.messages?.toMutableList() ?: mutableListOf(),
                    lastOutgoingStatus = cached?.lastOutgoingStatus
                        ?.takeIf { sameMessageTime(cached.lastMessageRawTime, summary.lastMessageRawTime) },
                    lastReceiptMessageId = cached?.lastReceiptMessageId
                        ?.takeIf { sameMessageTime(cached.lastMessageRawTime, summary.lastMessageRawTime) }
                        .orEmpty()
                )
            }

        val localOnly = local.filter { cached ->
            server.none {
                it.id == cached.id || it.partnerUsername.equals(cached.partnerUsername, true)
            }
        }

        // Local-only entries are pending/new chats and should stay visible at the top
        // until Supabase returns their real conversation id.
        return localOnly + server
    }


    /** Refresh only the authenticated wallet after a verified checkout, not the feed. */
    fun refreshCoinBalanceAfterPayment() {
        val accountId = _uiState.value.myProfile.id
        if (accountId.isBlank() || !_uiState.value.isOnline) return
        viewModelScope.launch(Dispatchers.IO) {
            val balance = runCatching { supabaseService.fetchMyBlinkCoinBalance() }
                .onFailure { Log.w(TAG, "Payment wallet refresh failed", it) }
                .getOrNull() ?: return@launch
            withContext(Dispatchers.Main) {
                if (_uiState.value.myProfile.id != accountId) return@withContext
                _uiState.value = _uiState.value.copy(blinkCoinBalance = balance)
                BlinkWalletStore.publish(balance)
            }
        }
    }

    fun refreshProfileRewards() {
        val before = _uiState.value
        if (!before.isOnline || before.myProfile.id.isBlank()) return

        _uiState.value = before.copy(isDailyMissionsLoading = true)
        viewModelScope.launch(Dispatchers.IO) {
            val streak = runCatching { supabaseService.touchDailyStreak() }
                .onFailure { Log.w(TAG, "Daily streak refresh failed", it) }
                .getOrNull()
            val economy = blinkEconomyService.economyStatus()
                .onFailure { Log.w(TAG, "Blink economy refresh failed", it) }
                .getOrNull()
            val balance = economy?.optLong("balance", before.blinkCoinBalance)
                ?: runCatching { supabaseService.fetchMyBlinkCoinBalance() }
                    .onFailure { Log.w(TAG, "Blink Coin balance refresh failed", it) }
                    .getOrDefault(before.blinkCoinBalance)
            val policy = economy?.let(::parseEconomyPolicy) ?: before.economyPolicy
            val adsToday = economy?.optInt("ads_today", before.rewardedAdsToday) ?: before.rewardedAdsToday
            val coinsToday = economy?.optInt("coins_earned_from_ads_today", before.rewardedCoinsToday)
                ?: before.rewardedCoinsToday
            val missionsPayload = blinkEconomyService.dailyMissions()
                .onFailure { Log.w(TAG, "Daily missions refresh failed", it) }
                .getOrNull()
            val missions = missionsPayload?.let(::parseDailyMissions) ?: before.dailyMissions

            BlinkWalletStore.publish(balance)
            withContext(Dispatchers.Main) {
                val latest = _uiState.value
                val currentMe = latest.myProfile
                if (currentMe.id.isBlank()) return@withContext

                val updatedMe = streak?.let { currentMe.copy(dailyStreak = it) } ?: currentMe
                val updatedProfiles = latest.profiles.map { candidate ->
                    if (
                        candidate.id == updatedMe.id ||
                        candidate.username.equals(updatedMe.username, ignoreCase = true)
                    ) updatedMe else candidate
                }
                val updatedViewing = latest.viewingProfile?.let { candidate ->
                    if (
                        candidate.id == updatedMe.id ||
                        candidate.username.equals(updatedMe.username, ignoreCase = true)
                    ) updatedMe else candidate
                }

                _uiState.value = latest.copy(
                    myProfile = updatedMe,
                    profiles = updatedProfiles,
                    viewingProfile = updatedViewing,
                    blinkCoinBalance = balance,
                    economyPolicy = policy,
                    rewardedAdsToday = adsToday.coerceIn(0, policy.rewardedAdDailyLimit),
                    rewardedCoinsToday = coinsToday.coerceAtLeast(0),
                    dailyMissions = missions,
                    isDailyMissionsLoading = false
                )
                saveLocalProfile(updatedMe)
                persistProfile(updatedMe)
                persistExtendedCache()
            }
        }
    }

    private fun parseDailyMissions(payload: JSONObject): List<BlinkDailyMission> {
        val array = payload.optJSONArray("missions") ?: return emptyList()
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
                        claimed = row.optBoolean("claimed", false)
                    )
                )
            }
        }
    }

    private fun parseEconomyPolicy(payload: JSONObject): BlinkEconomyPolicy {
        val fallback = BlinkEconomyDefaults.policy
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
            cashCheckoutEnabled = payload.optBoolean("cash_checkout_enabled", fallback.cashCheckoutEnabled)
        )
    }

    suspend fun beginRewardedAdClaim(): String? {
        val state = _uiState.value
        if (!state.economyPolicy.canWatchRewardedAd(state.rewardedAdsToday, state.myProfile.hasActiveMarketVerification())) {
            showToast(if (state.myProfile.hasActiveMarketVerification())
                "You've reached today's rewarded-ad limit." else "Verify to unlock rewarded ads 11–15.")
            return null
        }
        if (!state.isOnline || state.myProfile.id.isBlank()) {
            showToast("Connect to the internet and sign in before watching a rewarded ad.")
            return null
        }

        val result = blinkEconomyService.beginRewardedAdClaim()
        return result.fold(
            onSuccess = { payload ->
                payload.optString("claim_id").takeIf { it.isNotBlank() }
                    ?: run {
                        showToast("Unable to prepare the ad reward. Please try again.")
                        null
                    }
            },
            onFailure = { error ->
                Log.w(TAG, "Rewarded ad claim start failed", error)
                showToast("Unable to prepare the ad reward. Please try again.")
                null
            }
        )
    }

    fun retryPendingRewardedAdClaim() {
        val userId = _uiState.value.myProfile.id.takeIf { it.isNotBlank() } ?: return
        if (rewardedCompletionJob?.isActive == true || !_uiState.value.isOnline) return
        val claimId = rewardedAdPrefs.getString("claim:$userId", null)
            ?.takeIf { it.isNotBlank() } ?: return
        val timestamp = rewardedAdPrefs.getLong("started:$userId", 0L)
        val age = System.currentTimeMillis() - timestamp
        if (timestamp == 0L || age !in 0..(7 * 24 * 60 * 60_000L)) {
            clearPendingRewardedAdClaim(userId)
            return
        }
        completeRewardedAdClaim(claimId)
    }

    private fun clearPendingRewardedAdClaim(userId: String) {
        rewardedAdPrefs.edit()
            .remove("claim:$userId")
            .remove("started:$userId")
            .apply()
    }

    fun completeRewardedAdClaim(claimId: String) {
        if (claimId.isBlank() || rewardedCompletionJob?.isActive == true) return
        val userId = _uiState.value.myProfile.id.takeIf { it.isNotBlank() } ?: return
        if (rewardedAdPrefs.getString("claim:$userId", null) != claimId) {
            rewardedAdPrefs.edit()
                .putString("claim:$userId", claimId)
                .putLong("started:$userId", System.currentTimeMillis())
                .apply()
        }
        rewardedCompletionJob = viewModelScope.launch {
            // Google server-side verification often arrives shortly after the client reward
            // callback. Recheck without minting any coins locally; the RPC stays authoritative.
            repeat(8) { attempt ->
                val result = blinkEconomyService.completeRewardedAdClaim(claimId)
                result.fold(
                    onSuccess = { payload ->
                        clearPendingRewardedAdClaim(userId)
                        val latest = _uiState.value
                        if (latest.myProfile.id != userId) return@launch
                        val reward = payload.optInt("reward_amount", latest.economyPolicy.rewardedAdBaseCoins)
                        val bonus = payload.optInt("milestone_bonus", 0)
                        val adsToday = payload.optInt("ads_today", latest.rewardedAdsToday + 1)
                        val balance = payload.optLong("balance", latest.blinkCoinBalance + reward)
                        BlinkWalletStore.publish(balance)
                        _uiState.value = latest.copy(
                            blinkCoinBalance = balance,
                            rewardedAdsToday = adsToday.coerceIn(0, latest.economyPolicy.rewardedAdDailyLimit),
                            rewardedCoinsToday = latest.rewardedCoinsToday + reward
                        )
                        persistExtendedCache()
                        showToast(
                            if (bonus > 0) "+$reward Blink Coins • +$bonus milestone bonus"
                            else "+$reward Blink Coins"
                        )
                        return@launch
                    },
                    onFailure = { error ->
                        val detail = error.message.orEmpty()
                        if (isPendingRewardClaimError(detail)) {
                            if (attempt < 7) {
                                delay(2_500L)
                            } else {
                                showToast("Ad completed. Your coin reward is awaiting Google verification; BLINK will check again.")
                            }
                        } else {
                            Log.w(TAG, "Rewarded ad coin credit failed", error)
                            if (detail.contains("REWARDED_AD_CLAIM_EXPIRED", ignoreCase = true) ||
                                detail.contains("REWARDED_AD_DAILY_LIMIT", ignoreCase = true)
                            ) clearPendingRewardedAdClaim(userId)
                            showToast("Coin credit could not be confirmed. BLINK will check again.")
                            refreshProfileRewards()
                            return@launch
                        }
                    }
                )
            }
        }
    }

    fun rewardedAdUnavailable(message: String) {
        showToast(message)
    }

    fun claimDailyMission(missionKey: String) {
        if (missionKey.isBlank()) return
        viewModelScope.launch {
            blinkEconomyService.claimDailyMission(missionKey).fold(
                onSuccess = { payload ->
                    val latest = _uiState.value
                    val balance = payload.optLong("balance", latest.blinkCoinBalance)
                    val totalXp = payload.optLong("total_xp", latest.myProfile.totalXp).coerceAtLeast(0L)
                    val xpLevel = payload.optInt("xp_level", latest.myProfile.xpLevel).coerceIn(1, 100)
                    val updatedMe = latest.myProfile.copy(totalXp = totalXp, xpLevel = xpLevel)
                    val coinReward = payload.optInt("coin_reward", 0)
                    val xpReward = payload.optInt("xp_reward", 0)
                    BlinkWalletStore.publish(balance)
                    _uiState.value = latest.copy(
                        myProfile = updatedMe,
                        profiles = latest.profiles.map {
                            if (it.id == updatedMe.id || it.username.equals(updatedMe.username, true)) updatedMe else it
                        },
                        viewingProfile = latest.viewingProfile?.let {
                            if (it.id == updatedMe.id || it.username.equals(updatedMe.username, true)) updatedMe else it
                        },
                        blinkCoinBalance = balance
                    )
                    saveLocalProfile(updatedMe)
                    persistProfile(updatedMe)
                    persistExtendedCache()
                    showToast(
                        when {
                            coinReward > 0 && xpReward > 0 -> "+$coinReward Blink Coins • +$xpReward XP"
                            coinReward > 0 -> "+$coinReward Blink Coins"
                            xpReward > 0 -> "+$xpReward XP"
                            else -> "Mission already claimed."
                        }
                    )
                    refreshProfileRewards()
                },
                onFailure = { error ->
                    Log.w(TAG, "Daily mission claim failed", error)
                    showToast("Couldn't claim this mission. Please try again.")
                    refreshProfileRewards()
                }
            )
        }
    }

    fun buyBlinkCoins() {
        // The secured Edge Function authorises the owner-only pilot and kill switches.
        // Client-side economy cache cannot disable access to the pack picker.
        _uiState.value = _uiState.value.copy(isCoinPackPickerOpen = true)
    }

    fun closeCoinPackPicker() {
        _uiState.value = _uiState.value.copy(isCoinPackPickerOpen = false)
    }

    fun startPaystackCoinCheckout(packId: String) {
        if (packId.isBlank()) return
        _uiState.value = _uiState.value.copy(isCoinPackPickerOpen = false)
        viewModelScope.launch {
            blinkEconomyService.initializePaystackCoinCheckout(packId).fold(
                onSuccess = ::openPaystackCheckout,
                onFailure = { error ->
                    Log.w(TAG, "Paystack coin checkout failed to initialize", error)
                    showToast("Couldn't start secure checkout. Please try again.")
                }
            )
        }
    }

    fun startPaystackVerificationCheckout() {
        val current = _uiState.value
        if (!current.economyPolicy.cashCheckoutEnabled) {
            showToast("Secure cash checkout is not enabled yet.")
            return
        }
        if (current.myProfile.activeVerificationBadge() == VerificationBadge.GOLD) {
            showToast("Gold verification is already active on this account.")
            return
        }
        viewModelScope.launch {
            blinkEconomyService.initializePaystackVerificationCheckout().fold(
                onSuccess = ::openPaystackCheckout,
                onFailure = { error ->
                    Log.w(TAG, "Paystack verification checkout failed to initialize", error)
                    showToast("Couldn't start secure checkout. Please try again.")
                }
            )
        }
    }

    private fun openPaystackCheckout(payload: JSONObject) {
        val orderId = payload.optString("order_id").trim()
        val url = payload.optString("authorization_url").trim()
        if (orderId.isBlank() || url.isBlank()) {
            showToast("Paystack did not return a complete checkout session.")
            return
        }

        prefs.edit().putString(KEY_PENDING_PAYSTACK_ORDER, orderId).apply()
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { getApplication<Application>().startActivity(intent) }
            .onFailure {
                Log.w(TAG, "Unable to open Paystack hosted checkout", it)
                showToast("Couldn't open the secure payment page.")
            }
    }

    fun verifyPendingPaystackCheckout() {
        val orderId = prefs.safeString(KEY_PENDING_PAYSTACK_ORDER, null)?.trim().orEmpty()
        if (orderId.isBlank() || !_uiState.value.isOnline) return

        viewModelScope.launch {
            blinkEconomyService.verifyPaystackCashOrder(orderId).fold(
                onSuccess = { payload ->
                    if (payload.optString("status").equals("fulfilled", ignoreCase = true)) {
                        prefs.edit().remove(KEY_PENDING_PAYSTACK_ORDER).apply()
                        val kind = payload.optString("kind").uppercase()
                        if (kind == "MARKET_SELLER_ACTIVATION") {
                            val refreshed = runCatching {
                                profileRepository.fetchById(_uiState.value.myProfile.id)
                            }.getOrNull()
                            val activeProfile = refreshed ?: _uiState.value.myProfile.copy(isSellerActive = true)
                            _uiState.value = _uiState.value.copy(
                                myProfile = activeProfile,
                                isBecomeSellerOpen = false,
                                isSellerActivationLoading = false,
                                showSellerCongratulationsDialog = true
                            )
                            saveLocalProfile(activeProfile)
                            persistProfile(activeProfile)
                            persistExtendedCache()
                            showToast("Payment confirmed. Your Market seller account is active.")
                        } else {
                            refreshProfileRewards()
                            showToast("Payment confirmed. Your BLINK purchase is ready.")
                        }
                        fetchSupabaseData()
                    }
                },
                onFailure = { error ->
                    Log.d(TAG, "Pending Paystack order is not fulfilled yet: ${error.message}")
                }
            )
        }
    }

    fun verifyBlueWithCoins() {
        val current = _uiState.value
        if (current.myProfile.activeVerificationBadge() != VerificationBadge.NONE) {
            showToast("BLINK Verified is already active on your account.")
            return
        }
        val remaining = current.economyPolicy.verificationCoinsRemaining(current.blinkCoinBalance)
        if (remaining > 0) {
            showToast("You need $remaining more Blink Coins for BLINK Verified.")
            return
        }

        viewModelScope.launch {
            blinkEconomyService.verifyBlueWithCoins().fold(
                onSuccess = { payload ->
                    val balance = payload.optLong("balance", _uiState.value.blinkCoinBalance)
                    val refreshed = runCatching { profileRepository.fetchById(_uiState.value.myProfile.id) }.getOrNull()
                    val latest = _uiState.value
                    val updatedMe = refreshed ?: latest.myProfile.copy(verificationBadge = VerificationBadge.BLUE)
                    BlinkWalletStore.publish(balance)
                    _uiState.value = latest.copy(
                        myProfile = updatedMe,
                        profiles = latest.profiles.map {
                            if (it.id == updatedMe.id || it.username.equals(updatedMe.username, true)) updatedMe else it
                        },
                        viewingProfile = latest.viewingProfile?.let {
                            if (it.id == updatedMe.id || it.username.equals(updatedMe.username, true)) updatedMe else it
                        },
                        blinkCoinBalance = balance,
                        isGetVerifiedOpen = false
                    )
                    saveLocalProfile(updatedMe)
                    persistProfile(updatedMe)
                    persistExtendedCache()
                    showToast("BLINK Verified activated for ${payload.optInt("cost", current.economyPolicy.blueVerificationCoinCost)} coins.")
                },
                onFailure = { error ->
                    Log.w(TAG, "Blink Coin verification purchase failed", error)
                    showToast("Couldn't activate BLINK Verified. Please try again.")
                    refreshProfileRewards()
                }
            )
        }
    }

    fun refreshOnboardingSuggestions() {
        fetchSupabaseData()
        viewModelScope.launch {
            val featured = runCatching {
                supabaseService.fetchProfileByUsername(BlinkOnboardingPolicy.PINNED_CREATOR_USERNAME)
            }.getOrNull() ?: return@launch

            if (featured.id == _uiState.value.myProfile.id) return@launch
            val current = _uiState.value
            _uiState.value = current.copy(
                profiles = (listOf(featured) + current.profiles)
                    .distinctBy { it.id.ifBlank { it.username.lowercase() } }
            )
        }
    }

    /**
     * Resuming BLINK must not reload the whole app. Only the visible surface
     * may quietly revalidate its data, retaining the current rows and scroll.
     */
    fun refreshIfStale(maxAgeMillis: Long = BlinkRefreshPolicy.FOREGROUND_REFRESH_INTERVAL_MS) {
        val state = _uiState.value
        if (state.destination != AppDestination.MAIN || !state.isOnline ||
            state.myProfile.username.isBlank() || syncJob?.isActive == true
        ) return

        val scope = when (state.selectedTab) {
            MainTab.HOME -> when (state.feedSubTab) {
                0 -> "feed"
                1 -> "reels"
                2 -> "connect"
                else -> return // The optional game has its own data lifecycle.
            }
            MainTab.MARKET -> "market"
            MainTab.MESSAGES -> "messages"
            MainTab.LEADERBOARD -> "leaderboard"
            MainTab.SEARCH -> return // Preserve the current search without new requests.
        }
        val ownerKey = state.myProfile.id.ifBlank { state.myProfile.username.lowercase() }
        val key = "$ownerKey:$scope"
        val now = SystemClock.elapsedRealtime()
        val lastRefresh = maxOf(lastSuccessfulSyncAt, visibleRefreshAt[key] ?: 0L)
        val requestedAge = if (scope == "feed" || scope == "reels") {
            minOf(maxAgeMillis, BlinkRefreshPolicy.SOCIAL_FEED_REFRESH_INTERVAL_MS)
        } else maxAgeMillis
        if (!BlinkRefreshPolicy.isStale(lastRefresh, now, requestedAge)) return
        // Reserve this scope immediately to coalesce repeated onResume callbacks.
        visibleRefreshAt[key] = now

        when (scope) {
            "feed" -> refreshVisibleFeedQuietly(isReel = false)
            "reels" -> refreshVisibleFeedQuietly(isReel = true)
            "connect" -> {
                refreshConnectStudents()
                refreshConnectHub()
            }
            "market" -> refreshMarketItems()
            "messages" -> refreshVisibleConversationsQuietly()
            "leaderboard" -> refreshLeaderboardQuietly()
        }
    }

    private fun refreshVisibleFeedQuietly(isReel: Boolean) {
        if (visibleFeedRefreshJob?.isActive == true) return
        val before = _uiState.value
        val accountId = before.myProfile.id
        val hasCachedVisibleFeed = if (isReel) before.reels.isNotEmpty() else before.posts.isNotEmpty()
        if (!hasCachedVisibleFeed) {
            _uiState.value = before.copy(isFeedLoading = true)
        }
        visibleFeedRefreshJob = viewModelScope.launch {
            try {
                syncMutex.withLock {
                    val fresh = postRepository.fetchFeed(isReel = isReel)
                    if (fresh.isEmpty() || _uiState.value.myProfile.id != accountId) return@withLock
                    val current = _uiState.value
                    _uiState.value = if (isReel) {
                        current.copy(reels = reconcileRefreshedFeed(current.reels, fresh))
                    } else {
                        current.copy(posts = reconcileRefreshedFeed(current.posts, fresh))
                    }
                    persistCurrentFeed()
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Quiet visible Feed refresh failed", error)
                // Existing cached content remains untouched. An empty cache must
                // expose a retry state instead of silently becoming a blank feed.
                if (!hasCachedVisibleFeed && _uiState.value.myProfile.id == accountId) {
                    _uiState.value = _uiState.value.copy(
                        feedErrorMessage = "Posts couldn't load right now. Pull to retry."
                    )
                }
            } finally {
                if (_uiState.value.myProfile.id == accountId) {
                    _uiState.value = _uiState.value.copy(isFeedLoading = false)
                }
            }
        }
    }

    /**
     * Following is a separate Home lane, not the global For You feed. Refresh it
     * quietly when opened, without a full app sync, losing cached rows or
     * changing the reader's current scroll position.
     */
    fun refreshFollowingIfStale() {
        val state = _uiState.value
        if (state.destination != AppDestination.MAIN || state.selectedTab != MainTab.HOME ||
            state.feedSubTab != 0 || !state.isOnline || state.myProfile.id.isBlank() ||
            syncJob?.isActive == true || state.isRefreshingFollowing
        ) return
        val key = "${state.myProfile.id}:following"
        val now = SystemClock.elapsedRealtime()
        val last = maxOf(lastSuccessfulSyncAt, visibleRefreshAt[key] ?: 0L)
        if (!BlinkRefreshPolicy.isStale(last, now, BlinkRefreshPolicy.SOCIAL_FEED_REFRESH_INTERVAL_MS)) return
        visibleRefreshAt[key] = now
        val accountId = state.myProfile.id
        followingPageEpoch++ // Invalidate a pending old-page cursor before quiet refresh.
        // The invalidated load-more job will not clear its own flag in finally.
        _uiState.value = state.copy(
            isRefreshingFollowing = true,
            isLoadingMoreFollowingPosts = false,
            followingPaginationErrorMessage = null,
            followingFeedErrorMessage = null
        )
        viewModelScope.launch {
            try {
                syncMutex.withLock {
                    val fresh = postRepository.fetchFollowingFeed(limit = 30)
                    if (_uiState.value.myProfile.id != accountId) return@withLock
                    val current = _uiState.value
                    // A successful empty response means the Following lane has
                    // no eligible posts (e.g. after unfollowing everyone). Do
                    // not indefinitely retain obsolete recommendations. Failed
                    // requests still leave cached posts untouched in catch.
                    val reconciled = reconcileFollowingChronologicalPage(
                        current.followingPosts, fresh, 30, FeedPost::id
                    )
                    val remainingIds = reconciled.map { it.id }.toHashSet()
                    val evictedStaleRows = current.followingPosts.any { it.id !in remainingIds }
                    _uiState.value = current.copy(
                        followingPosts = reconciled,
                        hasMoreFollowingPosts = fresh.size >= 30,
                        followingFeedErrorMessage = null,
                        followingRefreshRevision = if (evictedStaleRows)
                            current.followingRefreshRevision + 1 else current.followingRefreshRevision
                    )
                    persistCurrentFeed()
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Quiet Following feed refresh failed", error)
                if (_uiState.value.myProfile.id == accountId) {
                    _uiState.value = _uiState.value.copy(
                        followingFeedErrorMessage = "Couldn't load Following. Tap refresh to retry."
                    )
                }
            } finally {
                if (_uiState.value.myProfile.id == accountId) {
                    _uiState.value = _uiState.value.copy(isRefreshingFollowing = false)
                }
            }
        }
    }

    fun refreshMessagePresence() {
        refreshVisibleConversationsQuietly()
    }

    private fun refreshVisibleConversationsQuietly() {
        if (visibleConversationsRefreshJob?.isActive == true || inboxEntryJob?.isActive == true || !_uiState.value.isOnline) return
        val accountId = _uiState.value.myProfile.id
        if (_uiState.value.conversations.isEmpty()) {
            _uiState.value = _uiState.value.copy(isConversationsLoading = true)
        }
        visibleConversationsRefreshJob = viewModelScope.launch {
            try {
                val fresh = chatRepository.fetchConversations()
                if (_uiState.value.myProfile.id != accountId) return@launch
                val current = _uiState.value
                _uiState.value = current.copy(
                    conversations = mergeConversationSummaries(fresh, current.conversations),
                    isConversationsLoading = false
                )
                persistConversations()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Quiet visible Messages refresh failed", error)
            } finally {
                if (_uiState.value.myProfile.id == accountId) {
                    _uiState.value = _uiState.value.copy(isConversationsLoading = false)
                }
            }
        }
    }

    private fun refreshLeaderboardQuietly() {
        viewModelScope.launch {
            runCatching { supabaseService.fetchLeaderboard() }
                .onSuccess { live ->
                    _uiState.value = _uiState.value.copy(leaderboardUsers = live)
                    persistExtendedCache()
                }
                .onFailure { Log.w(TAG, "Quiet leaderboard refresh failed", it) }
        }
    }

    private fun reconcileRefreshedFeed(
        previous: List<FeedPost>,
        refreshed: List<FeedPost>
    ): List<FeedPost> {
        if (refreshed.isEmpty()) return previous
        val fresh = refreshed.distinctBy { it.id }
        val freshIds = fresh.asSequence().map { it.id }.toHashSet()
        return fresh + previous.filter { it.id !in freshIds }
    }

    fun fetchSupabaseData(showRefreshIndicator: Boolean = false) {
        // Auth restore, onResume, reconnect and realtime can all request a refresh at once.
        // Coalesce those requests instead of queueing several full Supabase syncs back-to-back.
        if (syncJob?.isActive == true) return

        syncJob = viewModelScope.launch {
            if (!_uiState.value.isOnline) {
                _uiState.value = _uiState.value.copy(
                    isFeedLoading = false,
                    isLoadingReels = false,
                    isLoadingFollowing = false,
                    isRefreshingContent = false,
                    isSyncingContent = false,
                    isLiveSupabaseConnected = false
                )
                if (showRefreshIndicator) {
                    showToast("You're offline. Showing saved content.")
                }
                return@launch
            }

            // Message delivery acknowledgement is useful background work, but it
            // must not serialize the first feed request behind another RPC.
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { chatRepository.ackPendingDeliveries() }
                    .onFailure { Log.w(TAG, "Pending delivery acknowledgement failed", it) }
            }

            syncMutex.withLock {
                val before = _uiState.value
                val marketVersionAtSyncStart = marketRequestVersion
                val marketWasUnfilteredAtSyncStart =
                    marketQuery.isBlank() && marketCategory == null && marketSort == "newest" &&
                        marketMinPrice == null && marketMaxPrice == null &&
                        !marketSavedOnly && !marketVerifiedOnly
                // The first visible lane is For You. Secondary lanes must not hold its first paint.
                val hadFeed = before.posts.isNotEmpty()

                _uiState.value = before.copy(
                    isFeedLoading = !hadFeed,
                    isLoadingReels = before.reels.isEmpty(),
                    isLoadingFollowing = before.followingPosts.isEmpty(),
                    isRefreshingContent = showRefreshIndicator,
                    isSyncingContent = true,
                    isConversationsLoading = before.conversations.isEmpty(),
                    feedErrorMessage = null,
                    followingFeedErrorMessage = null
                )

                try {
                    // Presence is independent of feed content and should never
                    // sit in front of the first ranked-post request.
                    viewModelScope.launch(Dispatchers.IO) {
                        runCatching { supabaseService.setMyPresence(true) }
                            .onFailure { Log.w(TAG, "Presence update failed", it) }
                    }
                    val activityPulsePolicyRequest = async {
                        runCatching { supabaseService.fetchActivityPulsePolicy() }
                            .onFailure { Log.w(TAG, "Activity pulse policy fetch failed", it) }
                    }
                    val postsRequest = async {
                        runCatching { postRepository.fetchFeed(isReel = false) }
                            .onFailure { Log.e(TAG, "Post page fetch failed", it) }
                    }
                    val reelsRequest = async {
                        runCatching { postRepository.fetchFeed(isReel = true) }
                            .onFailure { Log.e(TAG, "Reel page fetch failed", it) }
                    }
                    val followingRequest = async {
                        runCatching { postRepository.fetchFollowingFeed(limit = 30) }
                            .onFailure { Log.e(TAG, "Following feed fetch failed", it) }
                    }
                    // Paint the primary For You lane as soon as its own request finishes.
                    // Reels and Following continue loading in parallel without holding the first feed frame.
                    val postsResult = postsRequest.await()
                    val afterPosts = _uiState.value
                    val normalPosts = postsResult.getOrNull()
                        ?.let { reconcileRefreshedFeed(afterPosts.posts, it) }
                        ?: afterPosts.posts
                    if (postsResult.isSuccess) lastSuccessfulSyncAt = SystemClock.elapsedRealtime()
                    _uiState.value = afterPosts.copy(
                        posts = normalPosts,
                        hasMorePosts = postsResult.getOrNull()?.size?.let { it >= 30 } ?: afterPosts.hasMorePosts,
                        isFeedLoading = false,
                        isLiveSupabaseConnected = postsResult.isSuccess || afterPosts.isLiveSupabaseConnected,
                        feedErrorMessage = if (postsResult.isFailure && normalPosts.isEmpty()) {
                            "Posts couldn't load right now. Pull to retry."
                        } else null
                    )

                    val reelsResult = reelsRequest.await()
                    val followingResult = followingRequest.await()
                    val activityPulsePolicy = activityPulsePolicyRequest.await()
                        .getOrDefault(before.activityPulsePolicy)
                    val afterSecondaryLanes = _uiState.value
                    val fetchedReels = reelsResult.getOrNull()
                        ?.let { reconcileRefreshedFeed(afterSecondaryLanes.reels, it) }
                        ?: afterSecondaryLanes.reels
                    val fetchedFollowing = followingResult.getOrNull()
                        ?.let {
                            reconcileFollowingChronologicalPage(
                                afterSecondaryLanes.followingPosts, it, 30, FeedPost::id
                            )
                        }
                        ?: afterSecondaryLanes.followingPosts
                    val feedSucceeded = postsResult.isSuccess || reelsResult.isSuccess
                    if (feedSucceeded) lastSuccessfulSyncAt = SystemClock.elapsedRealtime()

                    _uiState.value = afterSecondaryLanes.copy(
                        // Keep the live primary-lane state: interactions may have happened
                        // while secondary lanes were still loading.
                        posts = afterSecondaryLanes.posts,
                        followingPosts = fetchedFollowing,
                        followingRefreshRevision = if (
                            followingResult.isSuccess &&
                            afterSecondaryLanes.followingPosts.any { older ->
                                fetchedFollowing.none { it.id == older.id }
                            }
                        ) afterSecondaryLanes.followingRefreshRevision + 1
                        else afterSecondaryLanes.followingRefreshRevision,
                        reels = fetchedReels,
                        hasMorePosts = postsResult.getOrNull()?.size?.let { it >= 30 }
                            ?: afterSecondaryLanes.hasMorePosts,
                        hasMoreFollowingPosts = followingResult.getOrNull()?.size?.let { it >= 30 }
                            ?: afterSecondaryLanes.hasMoreFollowingPosts,
                        hasMoreReels = reelsResult.getOrNull()?.size?.let { it >= 30 }
                            ?: afterSecondaryLanes.hasMoreReels,
                        isFeedLoading = false,
                        isLoadingFollowing = false,
                        isLoadingReels = false,
                        isLiveSupabaseConnected = feedSucceeded,
                        activityPulsePolicy = activityPulsePolicy,
                        feedErrorMessage = if (postsResult.isFailure && afterSecondaryLanes.posts.isEmpty()) {
                            "Posts couldn't load right now. Pull to retry."
                        } else if (!feedSucceeded) {
                            "Couldn't update your feed. Check your connection and try again."
                        } else null,
                        followingFeedErrorMessage = if (followingResult.isFailure && fetchedFollowing.isEmpty()) {
                            "Following posts couldn't load right now. Pull to retry."
                        } else null
                    )

                    if (feedSucceeded) {
                        cacheWriteMutex.withLock {
                            runCatching {
                                offlineContentStore.replaceFeed(
                                    _uiState.value.posts,
                                    fetchedReels,
                                    _uiState.value.myProfile.username
                                )
                            }.onFailure { Log.w(TAG, "Feed cache update failed", it) }
                        }
                    }

                    // These sections are independent. Fetching them together makes startup
                    // wait for the slowest request instead of the sum of every request.
                    val profilesRequest = async {
                        runCatching { supabaseService.fetchProfiles() }
                            .onFailure { Log.e(TAG, "Profiles fetch failed", it) }
                    }
                    val marketRequest = async {
                        runCatching { supabaseService.fetchMarketItems() }
                            .onFailure { Log.e(TAG, "Market fetch failed", it) }
                    }
                    val inboxOwner = supabaseService.getCurrentUserId()
                    val conversationsRequest = async {
                        runCatching {
                            val all = chatRepository.fetchConversations(onFirstPage = { first ->
                                if (inboxOwner != null && supabaseService.getCurrentUserId() == inboxOwner) {
                                    withContext(Dispatchers.Main) {
                                        val current = _uiState.value
                                        _uiState.value = current.copy(
                                            conversations = mergeConversationSummaries(
                                                summaries = first,
                                                local = current.conversations
                                            ),
                                            isConversationsLoading = false
                                        )
                                    }
                                }
                            })
                            MessageMediaService.hydrateVideos(all)
                        }.onFailure { Log.e(TAG, "Message fetch failed", it) }
                    }
                    val chatPrivacyRequest = async {
                        runCatching { chatRepository.fetchChatPrivacySettings() }
                            .onFailure { Log.e(TAG, "Chat privacy fetch failed", it) }
                    }
                    val leaderboardRequest = async {
                        runCatching { supabaseService.fetchLeaderboard() }
                            .onFailure { Log.e(TAG, "Leaderboard fetch failed", it) }
                    }
                    val gameLeaderboardRequest = async {
                        runCatching { supabaseService.fetchGameLeaderboard() }
                            .onFailure { Log.e(TAG, "Game ranking fetch failed", it) }
                    }
                    val connectHubRequest = async {
                        runCatching { connectHubRepository.fetchSnapshot() }
                            .onFailure { Log.e(TAG, "Connect Hub fetch failed", it) }
                    }
                    val storiesRequest = async {
                        runCatching { supabaseService.fetchStories() }
                            .onFailure { Log.e(TAG, "Stories fetch failed", it) }
                    }
                    val scheduledPostsRequest = async {
                        runCatching { scheduledPostRepository.fetchMine() }
                            .onFailure { Log.e(TAG, "Scheduled posts fetch failed", it) }
                    }
                    val activitiesRequest = async {
                        runCatching { supabaseService.fetchActivitiesPage() }
                            .onFailure { Log.e(TAG, "Activities fetch failed", it) }
                    }

                    val profilesResult = profilesRequest.await()
                    val liveProfiles = profilesResult
                        .getOrDefault(before.profiles)
                        .filter { it.username.isNotBlank() }
                        .distinctBy { it.id.ifBlank { it.username.lowercase() } }

                    if (profilesResult.isSuccess) {
                        cacheWriteMutex.withLock {
                            runCatching { offlineContentStore.replaceProfiles(liveProfiles, _uiState.value.myProfile.username) }
                                .onFailure { Log.w(TAG, "Profile cache update failed", it) }
                        }
                    }

                    val marketResult = marketRequest.await()
                    // Do not overwrite a newer filtered Market query with a default sync.
                    val marketSyncIsRelevant =
                        marketWasUnfilteredAtSyncStart && marketVersionAtSyncStart == marketRequestVersion
                    if (marketSyncIsRelevant && marketResult.isSuccess) {
                        lastMarketQueryCompletedAt = SystemClock.elapsedRealtime()
                    }
                    val market = if (marketSyncIsRelevant) {
                        marketResult.getOrDefault(before.marketItems)
                    } else {
                        _uiState.value.marketItems
                    }

                    val conversationsResult = conversationsRequest.await()
                    val conversationSummaries = conversationsResult.getOrDefault(before.conversations)
                    val conversations = mergeConversationSummaries(
                        summaries = conversationSummaries,
                        local = _uiState.value.conversations
                    )
                    val chatPrivacyResult = chatPrivacyRequest.await()
                    val chatPrivacySettings = chatPrivacyResult.getOrDefault(before.chatPrivacySettings)
                    if (chatPrivacyResult.isSuccess && inboxOwner != null &&
                        supabaseService.getCurrentUserId() == inboxOwner
                    ) {
                        NotificationPreferenceStore.rememberChatPreviewMode(
                            appContext, inboxOwner, chatPrivacySettings.notificationPreview
                        )
                    }
                    if (conversationsResult.isSuccess) {
                        cacheWriteMutex.withLock {
                            runCatching { offlineContentStore.replaceConversations(conversations, _uiState.value.myProfile.username) }
                                .onFailure { Log.w(TAG, "Conversation cache update failed", it) }
                        }
                    }

                    val leaderboard = leaderboardRequest.await()
                        .getOrDefault(before.leaderboardUsers)
                    val gameLeaderboard = gameLeaderboardRequest.await()
                        .getOrDefault(before.gameLeaderboardUsers)

                    val connectHub = connectHubRequest.await()
                        .getOrDefault(before.connectHub)
                        .retainFailedSectionsFrom(before.connectHub)

                    val scheduledPosts = scheduledPostsRequest.await()
                        .getOrDefault(before.scheduledPosts)

                    val cloudStories = storiesRequest.await()
                        .getOrDefault(before.stories.filterNot { it.id == "story_me" })

                    val myProfile = _uiState.value.myProfile
                    val userStoryHeader = Story(
                        id = "story_me",
                        username = "Your Story",
                        avatar = myProfile.avatarUrl,
                        hasUnseen = false,
                        isUser = true
                    )

                    val mine = cloudStories.filter {
                        it.isUser || it.username.equals(myProfile.username, true)
                    }
                    val others = cloudStories.filter {
                        !it.isUser && !it.username.equals(myProfile.username, true)
                    }
                    val mergedStories = if (mine.isNotEmpty()) {
                        mine + others
                    } else {
                        listOf(userStoryHeader) + others
                    }

                    _uiState.value = _uiState.value.copy(
                        profiles = liveProfiles,
                        marketItems = market,
                        isMarketLoading = if (marketSyncIsRelevant) false else _uiState.value.isMarketLoading,
                        marketHasMore = if (marketSyncIsRelevant) {
                            marketResult.isSuccess && market.size >= 40
                        } else _uiState.value.marketHasMore,
                        marketErrorMessage = if (marketSyncIsRelevant) {
                            if (marketResult.isFailure) "Couldn't update Marketplace. Tap to retry." else null
                        } else _uiState.value.marketErrorMessage,
                        conversations = conversations,
                        chatPrivacySettings = chatPrivacySettings,
                        leaderboardUsers = leaderboard,
                        gameLeaderboardUsers = gameLeaderboard,
                        connectHub = connectHub,
                        scheduledPosts = scheduledPosts,
                        isConnectHubLoading = false,
                        stories = mergedStories,
                        activitiesLoading = true,
                        activitiesError = null
                    )

                    activitiesRequest.await()
                        .onSuccess { result ->
                            result.fold(
                                { page ->
                                    if (_uiState.value.myProfile.id == before.myProfile.id &&
                                        notificationRefreshJob?.isActive != true &&
                                        olderNotificationJob?.isActive != true) {
                                        if (!page.activitySourceUnavailable) {
                                            activityHistoryCursor = page.activityCursor
                                        }
                                        if (!page.notificationSourceUnavailable) {
                                            canonicalHistoryCursor = page.notificationCursor
                                        }
                                        _uiState.value = _uiState.value.copy(
                                            activities = mergeAvailableNotificationSources(page, before.activities),
                                            activitiesLoading = false,
                                            activitiesHasMore = activityHistoryCursor != null || canonicalHistoryCursor != null,
                                            activitiesLoadingMore = false,
                                            activitiesError = page.warning
                                        )
                                    } else if (_uiState.value.myProfile.id == before.myProfile.id &&
                                        notificationRefreshJob?.isActive != true &&
                                        olderNotificationJob?.isActive != true) {
                                        _uiState.value = _uiState.value.copy(activitiesLoading = false)
                                    }
                                },
                                { _ ->
                                    if (_uiState.value.myProfile.id == before.myProfile.id &&
                                        notificationRefreshJob?.isActive != true &&
                                        olderNotificationJob?.isActive != true) {
                                        _uiState.value = _uiState.value.copy(
                                            activitiesLoading = false,
                                            activitiesError = "Couldn't load notifications. Please try again."
                                        )
                                    }
                                }
                            )
                        }
                        .onFailure { _ ->
                            if (_uiState.value.myProfile.id == before.myProfile.id &&
                                notificationRefreshJob?.isActive != true &&
                                olderNotificationJob?.isActive != true) {
                                _uiState.value = _uiState.value.copy(
                                    activitiesLoading = false,
                                    activitiesError = "Couldn't load notifications. Please try again."
                                )
                            }
                        }

                    val curUser = supabaseService.getCurrentUsername() ?: myProfile.username
                    val curUid = supabaseService.getCurrentUserId() ?: ""
                    if (curUid.isNotBlank() && myProfile.username.isNotBlank()) {
                        AccountSessionStore.recordCurrentSession(appContext, curUid, myProfile.username, myProfile.fullName, myProfile.email.value, myProfile.avatarUrl)
                    }
                    if (curUser.isNotBlank() || curUid.isNotBlank()) {
                        realtimeManager.connect(curUser, curUid)
                    }
                } finally {
                    _uiState.value = _uiState.value.copy(
                        isFeedLoading = false,
                        isLoadingReels = false,
                        isLoadingFollowing = false,
                        isRefreshingContent = false,
                        isSyncingContent = false,
                        isConversationsLoading = false,
                        isMarketLoading = if (marketWasUnfilteredAtSyncStart &&
                            marketVersionAtSyncStart == marketRequestVersion
                        ) false else _uiState.value.isMarketLoading
                    )
                    persistExtendedCache()
                }
            }
        }
    }

    /**
     * Refresh one visible lane without refetching Market, conversations, or leaderboards.
     * Existing rows stay on screen and in the offline cache if the request fails.
     */
    fun refreshFeedLane(isReel: Boolean = false, following: Boolean = false) {
        val before = _uiState.value
        if (!before.isOnline) {
            showToast("You're offline. Showing saved content.")
            return
        }
        if ((following && before.isRefreshingFollowing) ||
            (!following && isReel && before.isRefreshingReels) ||
            (!following && !isReel && before.isRefreshingHome)
        ) return

        // A pull-to-refresh supersedes a pending pagination result. Reset the visible
        // loading-more state now so stale requests cannot splice old rows into a new page.
        when {
            following -> followingPageEpoch++
            isReel -> reelPageEpoch++
            else -> postPageEpoch++
        }
        _uiState.value = when {
            following -> before.copy(
                isRefreshingFollowing = true,
                isLoadingMoreFollowingPosts = false,
                followingFeedErrorMessage = null,
                followingPaginationErrorMessage = null
            )
            isReel -> before.copy(
                isRefreshingReels = true,
                isLoadingMoreReels = false,
                reelsPaginationErrorMessage = null,
                feedErrorMessage = null
            )
            else -> before.copy(
                isRefreshingHome = true,
                isLoadingMorePosts = false,
                feedPaginationErrorMessage = null,
                feedErrorMessage = null
            )
        }

        viewModelScope.launch {
            try {
                // Ranked discovery pages have a server-maintained cursor; restarting it on
                // explicit refresh should not race a load-more or background sync.
                syncMutex.withLock {
                    val pageSize = if (following) 30 else 60
                    val page = when {
                        following -> postRepository.fetchFollowingFeedPage(limit = pageSize)
                        isReel -> postRepository.fetchFeedPage(isReel = true, limit = pageSize)
                        else -> postRepository.fetchFeedPage(isReel = false, limit = pageSize)
                    }
                    val now = _uiState.value
                    val previous = when {
                        following -> now.followingPosts
                        isReel -> now.reels
                        else -> now.posts
                    }
                    val refreshed = planSmartRefresh(
                        previous = previous,
                        fetched = page,
                        idOf = { it.id },
                        prioritizeNew = !following,
                        // Offer a fairer mix of newly discovered organic creators.
                        // Never reorder a paid placement or Following chronology.
                        organicAuthorKey = { it.authorProfileId.ifBlank { it.authorUsername } },
                        isPromoted = { it.isSponsored }
                    )
                    _uiState.value = when {
                        following -> now.copy(
                            followingPosts = reconcileFollowingChronologicalPage(
                                previous, page, pageSize, FeedPost::id
                            ),
                            followingRefreshRevision = now.followingRefreshRevision + 1,
                            hasMoreFollowingPosts = page.size >= pageSize,
                            followingPaginationErrorMessage = null,
                            followingFeedErrorMessage = null
                        )
                        isReel -> now.copy(
                            reels = refreshed.items,
                            hasMoreReels = page.firstOrNull()?.hasMore ?: (page.size >= pageSize),
                            reelsPaginationErrorMessage = null
                        )
                        else -> now.copy(
                            posts = refreshed.items,
                            postsRefreshRevision = now.postsRefreshRevision + 1,
                            hasMorePosts = page.firstOrNull()?.hasMore ?: (page.size >= pageSize),
                            feedPaginationErrorMessage = null
                        )
                    }
                    // A manual refresh of one lane must not postpone fresh
                    // Messages, Market or Connect content on the next app resume.
                    val ownerKey = now.myProfile.id.ifBlank { now.myProfile.username.lowercase() }
                    val refreshedScope = when {
                        following -> "following"
                        isReel -> "reels"
                        else -> "feed"
                    }
                    visibleRefreshAt["$ownerKey:$refreshedScope"] = SystemClock.elapsedRealtime()
                    if (!following) {
                        val updated = _uiState.value
                        cacheWriteMutex.withLock {
                            runCatching {
                                offlineContentStore.replaceFeed(
                                    updated.posts, updated.reels, updated.myProfile.username
                                )
                            }.onFailure { Log.w(TAG, "Manual refresh cache write failed", it) }
                        }
                    }
                    if (refreshed.newlyDiscoveredCount == 0) {
                        showToast(
                            when {
                                following -> "No new posts from people you follow."
                                isReel -> "No new reels right now."
                                else -> "No new posts right now."
                            }
                        )
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Manual feed refresh failed", error)
                _uiState.value = if (following) {
                    _uiState.value.copy(
                        followingFeedErrorMessage = "Couldn't refresh Following. Showing existing posts."
                    )
                } else {
                    _uiState.value.copy(
                        feedErrorMessage = "Couldn't refresh right now. Showing existing posts."
                    )
                }
                showToast("Refresh failed. Please try again.")
            } finally {
                val latest = _uiState.value
                _uiState.value = when {
                    following -> latest.copy(isRefreshingFollowing = false)
                    isReel -> latest.copy(isRefreshingReels = false)
                    else -> latest.copy(isRefreshingHome = false)
                }
            }
        }
    }

    fun refreshContent() = fetchSupabaseData(showRefreshIndicator = true)

    fun refreshProgressState() {
        viewModelScope.launch {
            refreshMyProfileFromSupabase(showErrorToast = false)
            refreshProfileRewards()
            runCatching { supabaseService.fetchLeaderboard() }
                .onSuccess { live ->
                    _uiState.value = _uiState.value.copy(leaderboardUsers = live)
                }
                .onFailure { Log.w(TAG, "Progress leaderboard refresh failed", it) }
        }
    }

    fun recordActivityPulseEvent(
        surface: String,
        eventType: String,
        realCount: Int,
        displayedValue: Int?,
        metadata: Map<String, String> = emptyMap(),
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                supabaseService.recordActivityPulseEvent(
                    surface = surface,
                    eventType = eventType,
                    realCount = realCount,
                    displayedValue = displayedValue,
                    metadata = metadata,
                )
            }.onFailure { Log.w(TAG, "Activity pulse analytics failed", it) }
        }
    }

    fun refreshLeaderboard() {
        viewModelScope.launch {
            runCatching { supabaseService.fetchLeaderboard() }
                .onSuccess { live ->
                    _uiState.value = _uiState.value.copy(leaderboardUsers = live)
                    persistExtendedCache()
                    showToast("Leaderboard is up to date.")
                }
                .onFailure {
                    Log.e(TAG, "Leaderboard refresh failed", it)
                    showToast("Couldn't refresh the leaderboard.")
                }
        }
    }



    fun searchDiscover(query: String) {
        discoverSearchJob?.cancel()
        val clean = query.trim().removePrefix("#")
        if (clean.isBlank()) {
            _uiState.value = _uiState.value.copy(
                discoverProfiles = emptyList(),
                discoverPosts = emptyList(),
                isDiscoverSearching = false
            )
            return
        }

        discoverSearchJob = viewModelScope.launch {
            delay(280)
            _uiState.value = _uiState.value.copy(isDiscoverSearching = true)
            try {
                val people = profileRepository.searchProfiles(clean)
                val posts = postRepository.searchPosts(clean, limit = 30)
                _uiState.value = _uiState.value.copy(
                    discoverProfiles = people.distinctBy { it.id.ifBlank { it.username.lowercase() } },
                    discoverPosts = posts.distinctBy { it.id },
                    isDiscoverSearching = false
                )
            } catch (e: Exception) {
                Log.e(TAG, "Discover search failed", e)
                _uiState.value = _uiState.value.copy(isDiscoverSearching = false)
            }
        }
    }

    fun loadMoreFeed(isReel: Boolean) {
        val state = _uiState.value
        if (!state.isOnline) return
        if (isReel && (state.isLoadingMoreReels || state.isRefreshingReels || !state.hasMoreReels)) return
        if (!isReel && (state.isLoadingMorePosts || state.isRefreshingHome || !state.hasMorePosts)) return

        val current = if (isReel) state.reels else state.posts
        val last = current.lastOrNull() ?: return
        // Ranked discovery advances with its score + post ID cursor. A timeout may
        // fall back to chronological paging, which still needs both ID and timestamp.
        if (last.id.isBlank() || last.createdAt.isBlank()) return
        val requestEpoch = if (isReel) reelPageEpoch else postPageEpoch

        _uiState.value = if (isReel) {
            state.copy(isLoadingMoreReels = true)
        } else {
            state.copy(isLoadingMorePosts = true)
        }

        viewModelScope.launch {
            try {
                // Serialize ranked cursor mutations with manual refresh and reconnect sync.
                val page = syncMutex.withLock {
                    if (requestEpoch != (if (isReel) reelPageEpoch else postPageEpoch)) null
                    else postRepository.fetchFeedPage(
                        isReel = isReel,
                        beforeCreatedAt = last.createdAt.takeIf { it.isNotBlank() },
                        beforeId = last.id,
                        limit = 30
                    )
                }
                if (page != null && requestEpoch == (if (isReel) reelPageEpoch else postPageEpoch)) {
                    val latest = _uiState.value
                    if (isReel) {
                        _uiState.value = latest.copy(
                            reels = (latest.reels + page).distinctBy { it.id },
                            // Server-side ranking/fallback must advance the visible cursor.
                            hasMoreReels = page.firstOrNull()?.hasMore ?: (
                                page.size >= 30 && page.any { item -> latest.reels.none { it.id == item.id } }
                            ),
                            reelsPaginationErrorMessage = null
                        )
                    } else {
                        _uiState.value = latest.copy(
                            posts = (latest.posts + page).distinctBy { it.id },
                            hasMorePosts = page.firstOrNull()?.hasMore ?: (
                                page.size >= 30 && page.any { item -> latest.posts.none { it.id == item.id } }
                            ),
                            feedPaginationErrorMessage = null
                        )
                    }
                    persistCurrentFeed()
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Load more feed failed", error)
                if (requestEpoch == (if (isReel) reelPageEpoch else postPageEpoch)) {
                    val latest = _uiState.value
                    _uiState.value = if (isReel) latest.copy(
                        reelsPaginationErrorMessage = "Couldn't load more reels."
                    ) else latest.copy(
                        feedPaginationErrorMessage = "Couldn't load more posts."
                    )
                }
            } finally {
                if (requestEpoch == (if (isReel) reelPageEpoch else postPageEpoch)) {
                    val latest = _uiState.value
                    _uiState.value = if (isReel) {
                        latest.copy(isLoadingMoreReels = false)
                    } else {
                        latest.copy(isLoadingMorePosts = false)
                    }
                }
            }
        }
    }

    fun loadMoreFollowingFeed() {
        val state = _uiState.value
        if (!state.isOnline || state.isLoadingMoreFollowingPosts || state.isRefreshingFollowing || !state.hasMoreFollowingPosts) return
        val last = state.followingPosts.lastOrNull() ?: return
        if (last.createdAt.isBlank()) return
        val requestEpoch = followingPageEpoch

        _uiState.value = state.copy(isLoadingMoreFollowingPosts = true, followingPaginationErrorMessage = null)
        viewModelScope.launch {
            try {
                val page = syncMutex.withLock {
                    if (requestEpoch != followingPageEpoch) null
                    else postRepository.fetchFollowingFeedPage(
                        beforeCreatedAt = last.createdAt,
                        beforeId = last.id,
                        limit = 30
                    )
                }
                if (page != null && requestEpoch == followingPageEpoch) {
                    val latest = _uiState.value
                    _uiState.value = latest.copy(
                        followingPosts = (latest.followingPosts + page).distinctBy { it.id },
                        hasMoreFollowingPosts = page.size >= 30 &&
                            page.any { item -> latest.followingPosts.none { it.id == item.id } },
                        followingPaginationErrorMessage = null
                    )
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Load more following feed failed", error)
                if (requestEpoch == followingPageEpoch) {
                    _uiState.value = _uiState.value.copy(
                        followingPaginationErrorMessage = "Couldn't load more Following posts."
                    )
                }
            } finally {
                if (requestEpoch == followingPageEpoch) {
                    _uiState.value = _uiState.value.copy(isLoadingMoreFollowingPosts = false)
                }
            }
        }
    }

    /** Reflect the authoritative balance returned by a successful Connect Match RPC. */
    fun onConnectMatchSpinCoinsUpdated(remainingCoins: Long) {
        if (remainingCoins >= 0L) {
            _uiState.value = _uiState.value.copy(blinkCoinBalance = remainingCoins)
        }
    }

    /** Re-fetch the profile directory without clearing previously loaded results on failure. */
    private var connectStudentSearchEpoch: Long = 0

    /** Search beyond the first directory page; stale results cannot replace newer queries. */
    fun searchConnectStudents(query: String) {
        val cleaned = query.trim()
        val epoch = ++connectStudentSearchEpoch
        if (cleaned.length < 2) return
        val accountId = _uiState.value.myProfile.id
        viewModelScope.launch {
            val found = runCatching { supabaseService.searchProfilesPage(cleaned, limit = 60) }
                .getOrDefault(emptyList())
            if (epoch == connectStudentSearchEpoch &&
                _uiState.value.myProfile.id == accountId && found.isNotEmpty()) {
                val current = _uiState.value
                _uiState.value = current.copy(
                    profiles = (listOf(current.myProfile) + found + current.profiles)
                        .distinctBy { it.id.ifBlank { it.username.lowercase() } }
                        .take(600)
                )
            }
        }
    }

    fun refreshConnectStudents() {
        viewModelScope.launch {
            runCatching { supabaseService.fetchProfiles() }
                .onSuccess { fresh ->
                    if (fresh.isNotEmpty()) {
                        val own = _uiState.value.myProfile
                        _uiState.value = _uiState.value.copy(
                            profiles = (listOf(own) + fresh).distinctBy { it.id.ifBlank { it.username.lowercase() } }
                        )
                    }
                }
                .onFailure { Log.w(TAG, "Connect students refresh failed", it) }
        }
    }

    fun refreshConnectHub() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isConnectHubLoading = true)
            runCatching { connectHubRepository.fetchSnapshot() }
                .onSuccess { snapshot ->
                    _uiState.value = _uiState.value.copy(
                        connectHub = snapshot.retainFailedSectionsFrom(_uiState.value.connectHub),
                        isConnectHubLoading = false
                    )
                    persistExtendedCache()
                }
                .onFailure {
                    Log.e(TAG, "Connect Hub refresh failed", it)
                    _uiState.value = _uiState.value.copy(isConnectHubLoading = false)
                    showToast("Couldn't refresh Connect. Please try again.")
                }
        }
    }

    private val pendingConnectActions = mutableSetOf<String>()

    /** Ignore rapid repeated taps while the same Connect request is in flight. */
    private fun runConnectAction(
        successMessage: String,
        actionKey: String = successMessage,
        action: suspend () -> Boolean
    ) {
        if (!pendingConnectActions.add(actionKey)) return
        viewModelScope.launch {
            try {
                runCatching { action() }
                    .onSuccess { ok ->
                        if (ok) {
                            showToast(successMessage)
                            refreshConnectHub()
                        } else {
                            showToast("That request is no longer available.")
                        }
                    }
                    .onFailure {
                        Log.e(TAG, "Connect Hub action failed", it)
                        showToast("Couldn't complete this action. Please try again.")
                    }
            } finally {
                pendingConnectActions.remove(actionKey)
            }
        }
    }

    /** Publish a Connect form with explicit acknowledgement so user input survives failures. */
    fun submitConnectForm(
        kind: String,
        first: String,
        second: String,
        third: String,
        fourth: String,
        fifth: String,
        onResult: (Boolean, String?) -> Unit
    ) {
        viewModelScope.launch {
            val result = runCatching {
                val values = first.split(",").map { it.trim() }.filter { it.isNotBlank() }
                val otherValues = second.split(",").map { it.trim() }.filter { it.isNotBlank() }
                val budget = third.takeIf { it.isNotBlank() }?.toDoubleOrNull()
                require(third.isBlank() || kind !in setOf("ROOMMATE", "HOUSING") ||
                    (budget != null && budget.isFinite() && budget >= 0.0)) {
                    "Enter a valid non-negative budget."
                }
                when (kind) {
                    "ROOMMATE" -> connectHubRepository.upsertRoommate(
                        first, fourth, second, null, budget
                    )
                    "MENTOR" -> connectHubRepository.upsertMentor("mentor", values, second, third)
                    "READING" -> connectHubRepository.upsertReadingMate(
                        values, fourth.ifBlank { "Focused" }, otherValues, third, fifth
                    )
                    "AGENT" -> connectHubRepository.applyAsHousingAgent(first, otherValues, third)
                    "HOUSING" -> connectHubRepository.createHousingRequest(first, second, null, budget, fourth)
                    else -> throw IllegalArgumentException("Unknown Connect form.")
                }
            }
            result.onSuccess { ok ->
                if (ok) {
                    refreshConnectHub()
                    onResult(true, null)
                } else {
                    onResult(false, "The server did not confirm your submission.")
                }
            }.onFailure { error ->
                Log.w(TAG, "Connect form submission failed", error)
                onResult(false, "Couldn't submit your request. Please try again.")
            }
        }
    }

    fun publishRoommateProfile(
        title: String,
        description: String,
        location: String,
        budgetMin: Double?,
        budgetMax: Double?
    ) = runConnectAction("Roommate profile published.") {
        connectHubRepository.upsertRoommate(title, description, location, budgetMin, budgetMax)
    }

    fun applyForRoommate(profileId: String) =
        runConnectAction("Roommate request sent.", actionKey = "roommate:$profileId") {
            connectHubRepository.applyRoommate(profileId)
        }

    fun publishMentorProfile(
        subjects: List<String>,
        headline: String,
        description: String,
        mode: String = "mentor"
    ) = runConnectAction("Mentor profile saved.") {
        connectHubRepository.upsertMentor(mode, subjects, headline, description)
    }

    fun requestMentor(profileId: String) =
        runConnectAction("Mentor request sent.", actionKey = "mentor:$profileId") {
            connectHubRepository.requestMentor(profileId)
        }

    fun publishReadingMateProfile(
        courses: List<String>,
        studyStyle: String,
        preferredTimes: List<String>,
        location: String,
        description: String
    ) = runConnectAction("Reading-mate profile published.") {
        connectHubRepository.upsertReadingMate(courses, studyStyle, preferredTimes, location, description)
    }

    fun requestReadingMate(profileId: String) =
        runConnectAction("Reading-mate request sent.", actionKey = "reading:$profileId") {
            connectHubRepository.requestReadingMate(profileId)
        }

    fun applyAsHousingAgent(
        businessName: String,
        serviceAreas: List<String>,
        bio: String
    ) = runConnectAction("Housing-agent application submitted for verification.") {
        connectHubRepository.applyAsHousingAgent(businessName, serviceAreas, bio)
    }

    fun publishHousingRequest(
        title: String,
        location: String,
        budgetMin: Double?,
        budgetMax: Double?,
        description: String
    ) = runConnectAction("Housing request published.") {
        connectHubRepository.createHousingRequest(title, location, budgetMin, budgetMax, description)
    }

    fun applyToHousingRequest(requestId: String, message: String) =
        runConnectAction("Housing application sent.", actionKey = "housing:$requestId") {
            connectHubRepository.applyToHousingRequest(requestId, message)
        }

    fun challengeUser(
        userId: String,
        gameType: String = ChallengeGameType.GENERAL_KNOWLEDGE.apiName
    ) =
        runConnectAction("Game challenge sent.", actionKey = "challenge:$userId:$gameType") {
            connectHubRepository.challengeUser(userId, gameType)
        }

    fun respondToGameChallenge(challengeId: String, accept: Boolean) {
        viewModelScope.launch {
            runCatching { connectHubRepository.respondToChallenge(challengeId, accept) }
                .onSuccess { updated ->
                    if (!updated) {
                        showToast("This challenge is no longer available.")
                        return@onSuccess
                    }
                    showToast(if (accept) "Challenge accepted — game on!" else "Challenge declined.")
                    if (accept) {
                        _uiState.value = _uiState.value.copy(feedSubTab = 3)
                    }
                    refreshConnectHub()
                }
                .onFailure { error ->
                    Log.e(TAG, "Game challenge response failed", error)
                    showToast("Couldn't update the challenge. Please try again.")
                }
        }
    }

    fun respondToConnectRequest(kind: String, requestId: String, accept: Boolean) =
        runConnectAction(if (accept) "Request accepted." else "Request declined.", actionKey = "respond:$kind:$requestId") {
            connectHubRepository.respondToConnectRequest(kind, requestId, accept)
        }

    fun submitChallengeScore(challengeId: String, score: Int) =
        runConnectAction("Challenge score submitted.", actionKey = "challenge-score:$challengeId") {
            connectHubRepository.submitChallengeScore(challengeId, score)
        }

    fun recordGameResult(gameType: String, score: Int) {
        runConnectAction("Game result synced.") {
            val synced = connectHubRepository.recordGameSession(gameType, score)
            if (synced) {
                val live = runCatching { supabaseService.fetchGameLeaderboard() }
                    .getOrDefault(_uiState.value.gameLeaderboardUsers)
                _uiState.value = _uiState.value.copy(gameLeaderboardUsers = live)
            }
            synced
        }
    }

    suspend fun refreshMyProfileFromSupabase(showErrorToast: Boolean = true) {
        try {
            val userId = supabaseService.getCurrentUserId()
            if (userId.isNullOrBlank()) return
            profileRepository.fetchById(userId)?.let { profile ->
                _uiState.value = _uiState.value.copy(myProfile = profile)
                saveLocalProfile(profile)
                persistProfile(profile)
            }
        } catch (e: Exception) {
            Log.e(TAG, "refreshMyProfileFromSupabase failed", e)
            if (showErrorToast) showToast("Unable to refresh your profile.")
        }
    }

    fun signInWithCredentials(emailOrUsername: String, password: String, onResult: (Boolean, String?) -> Unit) {
        if (emailOrUsername.isBlank() || password.isBlank()) { onResult(false, "Please enter both email/username and password."); return }
        viewModelScope.launch {
            val result = authRepository.signInWithEmail(emailOrUsername, password)
            if (result.isSuccess && result.userProfile != null) {
                val profile = result.userProfile
                _uiState.value = _uiState.value.copy(
                    myProfile = profile,
                    destination = authenticatedDestination(profile)
                )
                saveLocalProfile(profile)
                loadDraftsFromPrefs()
                prepareAuthenticatedStartup()
                showToast(
                    if (profile.onboardingCompleted) "✨ Signed in as @${profile.username}"
                    else "Complete your BLINK profile to continue."
                )
                onResult(true, null)
            } else { val msg = result.errorMessage ?: "Unable to sign in."; showToast(msg); onResult(false, msg) }
        }
    }

    fun loginWithGoogle(email: String = "") {
        viewModelScope.launch {
            try {
                showToast("🔐 Connecting to Google...")
                val result = authRepository.signInWithGoogle(email)
                if (result.errorMessage == "GOOGLE_OAUTH_STARTED") return@launch
                if (result.isSuccess && result.userProfile != null) {
                    val profile = result.userProfile
                    _uiState.value = _uiState.value.copy(
                        myProfile = profile,
                        destination = authenticatedDestination(profile)
                    )
                    saveLocalProfile(profile)
                    refreshMyProfileFromSupabase(false)
                    prepareAuthenticatedStartup()
                    showToast(
                        if (profile.onboardingCompleted) "✨ Welcome back, @${_uiState.value.myProfile.username}"
                        else "Choose your BLINK username to continue."
                    )
                } else showToast(result.errorMessage ?: "Google authentication failed.")
            } catch (e: Exception) { Log.e(TAG, "loginWithGoogle failed", e); showToast("Google sign-in didn't complete. Please try again.") }
        }
    }

    fun sendPasswordReset(email: String, onResult: (Boolean, String) -> Unit) {
        if (email.isBlank() || !email.contains("@")) { onResult(false, "Please enter a valid university or Gmail address."); return }
        viewModelScope.launch {
            val success = authRepository.recoverPassword(email)
            val msg = if (success) "If an account exists for that email, a password reset link has been sent." else "Could not send the password reset email. Check your connection and try again."
            showToast(msg); onResult(success, msg)
        }
    }

    fun signUp(fullName: String, email: String, password: String, referrerId: String? = null, birthDate: String = "", onResult: (Boolean, String?) -> Unit = { _, _ -> }) {
        val temporaryUsername = "blink_" + UUID.randomUUID()
            .toString()
            .replace("-", "")
            .take(12)

        signUp(
            fullName = fullName,
            username = temporaryUsername,
            email = email,
            password = password,
            faculty = "",
            referrerId = referrerId,
            birthDate = birthDate,
            onResult = onResult
        )
    }

    fun signUp(fullName: String, username: String, email: String, password: String = "", faculty: String = "", referrerId: String? = null, birthDate: String = "", onResult: (Boolean, String?) -> Unit = { _, _ -> }) {
        fun fail(message: String) { showToast(message); onResult(false, message) }
        if (fullName.isBlank()) { fail("Please enter your real name."); return }
        if (username.isBlank()) { fail("Please choose a username."); return }
        if (password.isBlank()) { fail("Please create a password before continuing."); return }

        val cleanName = fullName.trim()
        val cleanUsername = username.trim().lowercase().removePrefix("@")
        val cleanEmail = email.trim().lowercase()

        if (cleanUsername.isBlank()) { fail("Please choose a username."); return }
        if (cleanEmail.isBlank() || !cleanEmail.contains("@")) { fail("Please enter a valid email address."); return }
        if (!signupInFlight.compareAndSet(false, true)) {
            onResult(false, "Account creation is already in progress.")
            return
        }
        val initialProfile = _uiState.value.myProfile.copy(fullName = cleanName, username = cleanUsername, email = ContactField(cleanEmail, true), faculty = faculty.trim())
        _uiState.value = _uiState.value.copy(myProfile = initialProfile)
        // Keep signup input in memory only. Mark the user logged in locally only after
        // Supabase Auth and BLINK profile initialization have both succeeded.
        viewModelScope.launch {
            try {
                val result = authRepository.signUpWithEmail(cleanEmail, password, cleanUsername, cleanName, faculty.trim(), referrerId)
                if (result.isSuccess && result.userProfile != null) {
                    val profile = result.userProfile
                    // Birth dates belong only in the account's private details, not auth metadata.
                    val savedBirthday = birthDate.isBlank() ||
                        runCatching { supabaseService.updatePrivateBirthDate(birthDate) }.getOrDefault(false)
                    val completed = if (savedBirthday && birthDate.isNotBlank())
                        profile.copy(birthDate = birthDate) else profile
                    _uiState.value = _uiState.value.copy(
                        myProfile = completed,
                        destination = authenticatedDestination(completed)
                    )
                    saveLocalProfile(completed)
                    if (!savedBirthday) showToast("Birthday not saved yet. Confirm it in your profile.")
                    showToast(
                        if (profile.onboardingCompleted) "Welcome back, @${profile.username}."
                        else "Account created! Set up your BLINK profile."
                    )
                    onResult(true, null)
                } else fail(result.errorMessage ?: "Sign up failed.")
            } catch (e: Exception) {
                Log.e(TAG, "signUp failed", e)
                fail("Couldn't create your account. Please try again.")
            } finally {
                signupInFlight.set(false)
            }
        }
    }

    fun checkOnboardingUsername(
        username: String,
        onResult: (Boolean, String?) -> Unit
    ) {
        val clean = BlinkOnboardingPolicy.normalizeUsername(username)
        BlinkOnboardingPolicy.usernameValidationMessage(clean)?.let { validationMessage ->
            onResult(false, validationMessage)
            return
        }

        viewModelScope.launch {
            try {
                val available = supabaseService.isOnboardingUsernameAvailable(clean)
                onResult(available, if (available) "Username available" else "Username already taken.")
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                onResult(false, "Unable to check username. Check your connection and retry.")
            }
        }
    }

    fun saveOnboardingUsername(
        username: String,
        onResult: (Boolean, String?) -> Unit,
        displayName: String? = null
    ) {
        val cleanDisplayName = displayName?.trim()
        if (cleanDisplayName != null && cleanDisplayName.length !in 2..80) {
            onResult(false, "Enter your name (2–80 characters).")
            return
        }
        checkOnboardingUsername(username) { available, message ->
            if (!available) {
                onResult(false, message)
                return@checkOnboardingUsername
            }

            val clean = BlinkOnboardingPolicy.normalizeUsername(username)
            viewModelScope.launch {
                val current = _uiState.value.myProfile
                val updated = current.copy(
                    username = clean,
                    fullName = cleanDisplayName ?: current.fullName,
                    onboardingCompleted = false,
                    onboardingStep = maxOf(current.onboardingStep, 1)
                )
                val saved = runCatching { supabaseService.updateProfile(updated) }
                    .getOrDefault(false)
                if (saved) {
                    _uiState.value = _uiState.value.copy(myProfile = updated)
                    saveLocalProfile(updated)
                    onResult(true, null)
                } else {
                    onResult(false, "Unable to save your username. Check your connection and try again.")
                }
            }
        }
    }

    fun saveGoogleOnboardingReferrer(referrerId: String, onResult: (Boolean, String?) -> Unit) {
        if (referrerId.isBlank()) {
            onResult(true, null)
            return
        }
        viewModelScope.launch {
            val valid = runCatching {
                com.example.data.supabase.BlinkReferralClient
                    .claimGoogleOnboardingReferrer(referrerId)
            }.getOrDefault(false)
            onResult(valid, if (valid) null else
                "Could not apply this referral. Choose another name or skip it.")
        }
    }

    fun saveOnboardingBasics(
        university: String,
        department: String,
        level: String,
        gender: String,
        birthDate: String,
        avatarUrl: String,
        phone: String,
        referrerId: String?,
        onResult: (Boolean, String?) -> Unit
    ) {
        val cleanUniversity = university.trim()
        val cleanDepartment = department.trim()
        val cleanLevel = level.trim()
        val cleanGender = gender.trim()
        val cleanBirthDate = birthDate.trim()
        val notStudent = cleanUniversity.isBlank() && cleanDepartment.isBlank()

        BlinkOnboardingPolicy.basicsValidationMessage(
            cleanUniversity, cleanDepartment, cleanGender, cleanBirthDate, phone, notStudent
        )?.let { message ->
            onResult(false, message)
            return
        }

        viewModelScope.launch {
            val current = _uiState.value.myProfile
            val number = if (phone.isBlank()) "" else com.blinkng.shared.BlinkPhonePolicy.normalize(phone).orEmpty()
            val updated = current.copy(
                university = cleanUniversity,
                faculty = if (notStudent) "" else current.faculty,
                department = cleanDepartment,
                accountType = if (notStudent) BlinkOnboardingPolicy.NON_STUDENT else "STUDENT",
                academicLevel = cleanLevel,
                gender = cleanGender,
                birthDate = cleanBirthDate,
                avatarUrl = avatarUrl.trim(),
                phone = ContactField(number, false),
                phoneVisibility = com.blinkng.shared.ProfileVisibilityScope.PRIVATE,
                onboardingCompleted = false,
                onboardingStep = maxOf(current.onboardingStep, 2)
            )

            val privateSaved = runCatching {
                supabaseService.updatePrivateBirthDate(cleanBirthDate)
            }.getOrDefault(false)
            if (!privateSaved) {
                onResult(false, "Unable to save your private birthday setting. Check your connection and try again.")
                return@launch
            }

            // Keep the persisted step unchanged until ALL details have succeeded.
            // Retrying an interrupted step is safe; an optional referral is idempotent.
            val phoneSaved = supabaseService.updateMyProfilePhone(number)
            if (!phoneSaved) {
                onResult(false, "Unable to save your private phone number. Please retry.")
                return@launch
            }
            if (!referrerId.isNullOrBlank()) {
                val referralSaved = runCatching {
                    com.example.data.supabase.BlinkReferralClient.claimGoogleOnboardingReferrer(referrerId)
                }.getOrDefault(false)
                if (!referralSaved) {
                    onResult(false, "Could not apply this referral. Choose another name or skip it.")
                    return@launch
                }
            }
            val saved = runCatching { supabaseService.updateProfile(updated) }
                .getOrDefault(false)
            if (saved) {
                _uiState.value = _uiState.value.copy(myProfile = updated)
                saveLocalProfile(updated)
                onResult(true, null)
            } else {
                onResult(false, "Unable to save your profile. Check your connection and try again.")
            }
        }
    }

    fun saveOnboardingInterests(
        interests: List<String>,
        onResult: (Boolean, String?) -> Unit
    ) {
        val cleanInterests = interests
            .map { it.trim() }
            .filter { it.isNotBlank() && it in BlinkOnboardingCatalog.allInterests }
            .distinct()

        if (cleanInterests.isEmpty()) {
            onResult(false, "Choose at least one interest.")
            return
        }

        viewModelScope.launch {
            val current = _uiState.value.myProfile
            val updated = current.copy(
                interests = cleanInterests,
                onboardingCompleted = false,
                onboardingStep = maxOf(current.onboardingStep, 3)
            )
            val saved = runCatching {
                supabaseService.updateOnboardingProgress(updated.onboardingStep, false, cleanInterests)
            }
                .getOrDefault(false)
            if (saved) {
                _uiState.value = _uiState.value.copy(myProfile = updated)
                saveLocalProfile(updated)
                onResult(true, null)
            } else {
                onResult(false, "Unable to save your interests. Check your connection and try again.")
            }
        }
    }

    fun finishAccountOnboarding(
        onResult: (Boolean, String?) -> Unit
    ) {
        viewModelScope.launch {
            val following = runCatching { FollowStateStore.refresh() }
                .getOrDefault(emptySet())

            if (following.size < BlinkOnboardingPolicy.REQUIRED_FOLLOWS) {
                onResult(false, "Follow at least ${BlinkOnboardingPolicy.REQUIRED_FOLLOWS} people to continue.")
                return@launch
            }

            val current = _uiState.value.myProfile
            if (
                current.username.isBlank() ||
                (BlinkOnboardingPolicy.campusRequired(current.accountType) &&
                    (current.university.isBlank() || current.department.isBlank())) ||
                current.gender.isBlank() ||
                current.interests.isEmpty()
            ) {
                onResult(false, "Complete the required onboarding details before continuing.")
                return@launch
            }

            val completed = current.copy(
                onboardingCompleted = true,
                onboardingStep = 4
            )
            val saved = runCatching { supabaseService.updateOnboardingProgress(4, true) }
                .getOrDefault(false)

            if (saved) {
                _uiState.value = _uiState.value.copy(
                    myProfile = completed,
                    destination = AppDestination.MAIN
                )
                saveLocalProfile(completed)
                fetchSupabaseData()
                showToast("Welcome to BLINK, @${completed.username} ✨")
                onResult(true, null)
            } else {
                onResult(false, "Unable to finish onboarding. Check your connection and try again.")
            }
        }
    }

    fun completeProfileOnboarding(university: String, department: String, academicLevel: String, bio: String, skills: List<String>, phone: String = "", whatsapp: String = "") {
        val current = _uiState.value.myProfile
        val updatedSkills = skills.filter { it.isNotBlank() }.map { SkillEndorsement(it, 1, true) }
        val completed = current.copy(
            university = university.trim(), department = department.trim(), academicLevel = academicLevel.trim(), bio = bio.trim(),
            skillEndorsements = if (updatedSkills.isNotEmpty()) updatedSkills.toMutableList() else current.skillEndorsements,
            phone = ContactField(if (phone.isNotBlank()) phone.trim() else current.phone.value, true),
            whatsapp = ContactField(if (whatsapp.isNotBlank()) whatsapp.trim() else current.whatsapp.value, true)
        )
        _uiState.value = _uiState.value.copy(myProfile = completed); saveLocalProfile(completed)
        viewModelScope.launch {
            val userId = supabaseService.getCurrentUserId()
            if (userId.isNullOrBlank()) { _uiState.value = _uiState.value.copy(destination = authenticatedDestination()); showToast("Profile saved on this device. Sign in to sync it."); return@launch }
            if (supabaseService.updateProfile(completed)) { _uiState.value = _uiState.value.copy(myProfile = completed, destination = AppDestination.MAIN); showToast("Profile created and synced successfully.") }
            else { _uiState.value = _uiState.value.copy(destination = authenticatedDestination()); showToast("Profile saved on this device, but sync failed. Please try again.") }
        }
    }

    fun setDestination(destination: AppDestination) { _uiState.value = _uiState.value.copy(destination = destination) }
    fun navigateTo(destination: AppDestination) = setDestination(destination)
    /**
     * One state transition per primary navigation action. Reels and Connect are
     * Home sub-tabs, but must not briefly render Home before their destination.
     */
    private fun navigationEntry(state: BlinkUiState): BlinkNavigationEntry = BlinkNavigationEntry(
        accountId = state.myProfile.id,
        selectedTab = state.selectedTab,
        feedSubTab = state.feedSubTab,
        viewingProfile = state.viewingProfile,
        viewingProduct = state.viewingProduct,
        activeConversationPartner = state.activeConversationPartner,
        isConversationFullScreen = state.isConversationFullScreen
    )

    private fun pushRoute(
        state: BlinkUiState,
        destination: BlinkNavigationEntry
    ): List<BlinkNavigationEntry> {
        val current = navigationEntry(state)
        val history = state.navigationHistory.filter { it.accountId == state.myProfile.id }
        return com.blinkng.shared.BlinkNavigationHistoryPolicy.push(history, current, destination)
    }

    /** Back restores the prior route and its retained Compose feed/list state. */
    fun navigateBackInHistory(): Boolean {
        val state = _uiState.value
        val history = state.navigationHistory.filter { it.accountId == state.myProfile.id }
        val (remaining, previous) = com.blinkng.shared.BlinkNavigationHistoryPolicy.pop(history)
            ?: return false
        _uiState.value = state.copy(
            selectedTab = previous.selectedTab,
            feedSubTab = previous.feedSubTab,
            viewingProfile = previous.viewingProfile,
            viewingProduct = previous.viewingProduct,
            activeConversationPartner = previous.activeConversationPartner,
            isConversationFullScreen = previous.isConversationFullScreen,
            navigationHistory = remaining,
            routedReelId = null
        )
        persistUiPreferences()
        if (previous.selectedTab == MainTab.MESSAGES) loadInboxOnEntry()
        return true
    }

    fun navigateToPrimaryTab(tab: MainTab, homeSubTab: Int = 0) {
        val current = _uiState.value
        val nextFeedSubTab = if (tab == MainTab.HOME) homeSubTab.coerceIn(0, 3) else current.feedSubTab
        if (
            current.selectedTab != tab || current.feedSubTab != nextFeedSubTab ||
            current.routedReelId != null || current.viewingProfile != null ||
            current.viewingProduct != null || current.isConversationFullScreen ||
            current.activeConversationPartner != null
        ) {
            val destination = navigationEntry(current).copy(
                selectedTab = tab,
                feedSubTab = nextFeedSubTab,
                viewingProfile = null,
                viewingProduct = null,
                activeConversationPartner = null,
                isConversationFullScreen = false
            )
            _uiState.value = current.copy(
                navigationHistory = pushRoute(current, destination),
                selectedTab = tab,
                feedSubTab = nextFeedSubTab,
                routedReelId = null,
                viewingProfile = null,
                viewingProduct = null,
                activeConversationPartner = null,
                isConversationFullScreen = false
            )
            persistUiPreferences()
        }
        if (tab == MainTab.MESSAGES) loadInboxOnEntry()
    }

    fun selectTab(tab: MainTab) = navigateToPrimaryTab(tab)
    fun setTab(tab: MainTab) = selectTab(tab)

    /** Fetch only the inbox when it has no cached summaries and no full sync is active. */
    private fun loadInboxOnEntry() {
        val state = _uiState.value
        if (!state.isOnline || state.conversations.isNotEmpty() ||
            inboxEntryJob?.isActive == true || syncJob?.isActive == true
        ) return
        val accountId = state.myProfile.id
        _uiState.value = state.copy(isConversationsLoading = true)
        inboxEntryJob = viewModelScope.launch {
            try {
                runCatching { chatRepository.fetchConversations() }
                    .onSuccess { summaries ->
                        if (_uiState.value.myProfile.id != accountId) return@onSuccess
                        val latest = _uiState.value
                        _uiState.value = latest.copy(
                            conversations = mergeConversationSummaries(
                                summaries = summaries,
                                local = latest.conversations
                            )
                        )
                        persistConversations()
                    }
                    .onFailure { Log.w(TAG, "Inbox-only refresh failed", it) }
            } finally {
                if (_uiState.value.myProfile.id == accountId) {
                    _uiState.value = _uiState.value.copy(isConversationsLoading = false)
                }
            }
        }
    }
    fun setFeedSubTab(tab: Int) {
        _uiState.value = _uiState.value.copy(
            feedSubTab = tab.coerceIn(0, 3),
            routedReelId = null
        )
        persistUiPreferences()
    }
    fun toggleDarkMode() {
        _uiState.value = _uiState.value.copy(isDarkMode = !_uiState.value.isDarkMode)
        persistUiPreferences()
    }
    fun openMenu(open: Boolean) { _uiState.value = _uiState.value.copy(isMenuOpen = open) }
    fun openActivity(open: Boolean) {
        _uiState.value = _uiState.value.copy(isActivityOpen = open)
        if (open && _uiState.value.isOnline) refreshNotifications()
    }

    private fun reconcileNotificationTimeline(items: List<ActivityItem>): List<ActivityItem> {
        val unique = items.filter { it.id.isNotBlank() }.distinctBy { it.id }
        val canonical = unique.filter { it.id.startsWith("notification:") }
        val canonicalIds = canonical.mapNotNull { it.targetEntityId }.toSet()

        return unique.filterNot { legacy ->
            !legacy.id.startsWith("notification:") && (
                com.blinkng.shared.notification.BlinkNotificationTimelinePolicy.isOfficialMirror(
                    legacy.targetType, legacy.targetEntityId, canonicalIds
                ) || canonical.any { item ->
                    com.blinkng.shared.notification.BlinkNotificationTimelinePolicy.isSameSocialEvent(
                        legacy.user, item.user, legacy.eventType, item.eventType,
                        legacy.rawTimestamp, item.rawTimestamp,
                        legacy.targetPostId, item.targetPostId, item.targetType
                    )
                }
            )
        }.sortedWith { left, right ->
            val byTime = com.blinkng.shared.notification.BlinkNotificationTimelinePolicy
                .compareTimestamps(right.rawTimestamp, left.rawTimestamp)
            if (byTime != 0) byTime else right.id.compareTo(left.id)
        }
    }

    private fun mergeAvailableNotificationSources(
        page: SupabaseService.NotificationHistoryPage,
        existing: List<ActivityItem>
    ): List<ActivityItem> {
        val retainedFromUnavailableSources = existing.filter { item ->
            val isCanonical = item.id.startsWith("notification:")
            com.blinkng.shared.notification.BlinkNotificationTimelinePolicy.shouldRetainCachedItem(
                isCanonicalNotification = isCanonical,
                activitySourceUnavailable = page.activitySourceUnavailable,
                notificationSourceUnavailable = page.notificationSourceUnavailable
            )
        }
        return reconcileNotificationTimeline(page.items + retainedFromUnavailableSources)
    }

    private var notificationRefreshJob: kotlinx.coroutines.Job? = null
    private var olderNotificationJob: kotlinx.coroutines.Job? = null
    private var activityHistoryCursor: com.blinkng.shared.notification.BlinkNotificationTimelinePolicy.Cursor? = null
    private var canonicalHistoryCursor: com.blinkng.shared.notification.BlinkNotificationTimelinePolicy.Cursor? = null

    fun refreshNotifications() {
        val before = _uiState.value
        if (!before.isOnline) {
            _uiState.value = before.copy(activitiesError = "You're offline. Showing saved activity.")
            return
        }

        // A user-requested refresh is authoritative: cancel an older-page read and
        // any previous refresh rather than silently ignoring the retry.
        notificationRefreshJob?.cancel()
        olderNotificationJob?.cancel()
        val accountId = before.myProfile.id
        _uiState.value = before.copy(
            activitiesLoading = before.activities.isEmpty(),
            activitiesLoadingMore = false,
            activitiesError = null
        )

        notificationRefreshJob = viewModelScope.launch {
            supabaseService.fetchActivitiesPage().fold(
                onSuccess = { page ->
                    val latest = _uiState.value
                    if (latest.myProfile.id != accountId) return@fold

                    if (!page.activitySourceUnavailable) {
                        activityHistoryCursor = page.activityCursor
                    }
                    if (!page.notificationSourceUnavailable) {
                        canonicalHistoryCursor = page.notificationCursor
                    }
                    // Preserve the cached rows belonging to either source while it is unavailable.
                    _uiState.value = latest.copy(
                        activities = mergeAvailableNotificationSources(page, latest.activities),
                        activitiesLoading = false,
                        activitiesHasMore = activityHistoryCursor != null || canonicalHistoryCursor != null,
                        activitiesLoadingMore = false,
                        activitiesError = page.warning
                    )
                    persistExtendedCache()
                },
                onFailure = {
                    val latest = _uiState.value
                    if (latest.myProfile.id == accountId) {
                        _uiState.value = latest.copy(
                            activitiesLoading = false,
                            activitiesLoadingMore = false,
                            activitiesError = "Couldn't refresh notifications."
                        )
                    }
                }
            )
        }
    }

    fun loadOlderNotifications() {
        val current = _uiState.value
        if (!current.activitiesHasMore || current.activitiesLoadingMore ||
            !current.isOnline || current.activities.isEmpty() ||
            notificationRefreshJob?.isActive == true ||
            olderNotificationJob?.isActive == true) return
        val activityBefore = activityHistoryCursor
        val notificationBefore = canonicalHistoryCursor
        if (activityBefore == null && notificationBefore == null) return
        val accountId = current.myProfile.id
        _uiState.value = current.copy(activitiesLoadingMore = true)
        olderNotificationJob = viewModelScope.launch {
            supabaseService.fetchActivitiesPage(
                activityBefore = activityBefore,
                notificationBefore = notificationBefore,
                includeActivities = activityBefore != null,
                includeNotifications = notificationBefore != null
            ).fold(
                onSuccess = { page ->
                    val latest = _uiState.value
                    if (latest.myProfile.id != accountId) return@fold
                    if (!page.activitySourceUnavailable) {
                        activityHistoryCursor = page.activityCursor
                    }
                    if (!page.notificationSourceUnavailable) {
                        canonicalHistoryCursor = page.notificationCursor
                    }
                    _uiState.value = latest.copy(
                        activities = mergeAvailableNotificationSources(page, latest.activities),
                        activitiesHasMore = activityHistoryCursor != null || canonicalHistoryCursor != null,
                        activitiesLoadingMore = false,
                        activitiesError = page.warning
                    )
                    persistExtendedCache()
                },
                onFailure = {
                    val latest = _uiState.value
                    if (latest.myProfile.id == accountId) {
                        _uiState.value = latest.copy(
                            activitiesLoadingMore = false,
                            activitiesError = "Couldn't load older notifications."
                        )
                    }
                }
            )
        }
    }

    fun openCommentsForPost(postId: String?) {
        if (postId == null) {
            _uiState.value = _uiState.value.copy(
                activeCommentsPostId = null,
                comments = emptyList(),
                isCommentsLoading = false,
                isPostingComment = false
            )
            return
        }

        _uiState.value = _uiState.value.copy(
            activeCommentsPostId = postId,
            comments = emptyList(),
            isCommentsLoading = true
        )
        viewModelScope.launch {
            val result = runCatching { postRepository.fetchComments(postId) }
            if (_uiState.value.activeCommentsPostId != postId) return@launch
            _uiState.value = _uiState.value.copy(
                comments = result.getOrDefault(emptyList()),
                isCommentsLoading = false
            )
            if (result.isFailure) showToast("Couldn't load comments. Please try again.")
        }
    }
    fun openPostOptions(post: FeedPost?) { _uiState.value = _uiState.value.copy(activePostOptionsPost = post) }
    fun openCreatePost(open: Boolean) { _uiState.value = _uiState.value.copy(isCreatePostOpen = open) }
    fun openCreateStory(open: Boolean) { _uiState.value = _uiState.value.copy(isCreateStoryOpen = open) }
    fun openPostItem(open: Boolean) { _uiState.value = _uiState.value.copy(isPostItemOpen = open) }
    private fun sellerApplicationDraftFromJson(json: JSONObject): SellerApplicationDraft {
        fun readList(key: String): List<String> {
            val values = json.optJSONArray(key) ?: return emptyList()
            return (0 until values.length()).mapNotNull { index ->
                values.optString(index).takeIf(String::isNotBlank)
            }
        }
        return SellerApplicationDraft(
            storeName = json.optString("store_name"),
            sellerKind = json.optString("seller_kind", "individual"),
            logoUrl = json.optString("logo_url"),
            bannerUrl = json.optString("banner_url"),
            description = json.optString("description"),
            state = json.optString("state"),
            city = json.optString("city"),
            university = json.optString("university"),
            pickupLocation = json.optString("pickup_location"),
            categories = readList("categories"),
            offersDelivery = json.optBoolean("offers_delivery", false),
            offersPickup = json.optBoolean("offers_pickup", true),
            deliveryAreas = readList("delivery_areas"),
            deliveryFee = json.optLong("delivery_fee", 0L),
            operatingHours = json.optString("operating_hours"),
            phone = json.optString("phone"),
            whatsapp = json.optString("whatsapp"),
            showPhone = json.optBoolean("show_phone", false),
            showWhatsapp = json.optBoolean("show_whatsapp", false)
        )
    }

    fun openBecomeSeller(open: Boolean) {
        _uiState.value = _uiState.value.copy(isBecomeSellerOpen = open)
        if (open) {
            val owner = _uiState.value.myProfile.id
            viewModelScope.launch {
                runCatching { supabaseService.getMyMarketSellerApplication() }.onSuccess { application ->
                    if (_uiState.value.myProfile.id == owner) {
                        _uiState.value = _uiState.value.copy(
                            sellerApplicationStatus = application.optString("status", "not_started"),
                            sellerApplicationReviewReason = application.optString("review_reason", ""),
                            sellerApplicationDraft = application.takeIf { it.has("store_name") }?.let(::sellerApplicationDraftFromJson)
                        )
                    }
                }.onFailure { Log.w(TAG, "MARKET_APPLICATION_LOAD failed", it) }
            }
        }
    }
    fun openEditProfile(open: Boolean) { _uiState.value = _uiState.value.copy(isEditProfileOpen = open) }
    fun openGetVerified(open: Boolean) { _uiState.value = _uiState.value.copy(isGetVerifiedOpen = open) }

    fun isMe(identifier: String?): Boolean {
        if (identifier.isNullOrBlank()) return false
        val clean = identifier.trim().removePrefix("@").trim()
        val myUser = _uiState.value.myProfile.username.trim().removePrefix("@").trim()
        val myId = _uiState.value.myProfile.id.trim()
        // Display names are not unique. Never equate someone else's identity to
        // the signed-in account because they happen to have the same name.
        return clean.equals("you", true) || clean.equals("me", true) ||
            (myUser.isNotBlank() && clean.equals(myUser, true)) ||
            (myId.isNotBlank() && clean.equals(myId, true))
    }

    private fun cachedProfile(identifier: String): UserProfile? {
        val clean = identifier.trim().removePrefix("@")
        return _uiState.value.profiles.firstOrNull {
            it.username.equals(clean, true) ||
                it.id.equals(clean, true) ||
                it.fullName.equals(clean, true)
        }
    }


    /** Independently load every active listing belonging to the viewed seller. */
    fun loadProfileMarketData(profile: UserProfile, force: Boolean = false) {
        val key = profile.id.ifBlank { profile.username.trim().removePrefix("@").lowercase() }
        if (key.isBlank()) return
        val ownerId = supabaseService.getCurrentUserId()
        if (ownerId.isNullOrBlank() || !_uiState.value.isOnline) {
            _uiState.value = _uiState.value.copy(
                profileMarketFailedIds = _uiState.value.profileMarketFailedIds + key,
                profileMarketLoadingIds = _uiState.value.profileMarketLoadingIds - key
            )
            return
        }
        val state = _uiState.value
        if (key in state.profileMarketLoadingIds || (!force && key in state.profileMarketLoadedIds)) return
        _uiState.value = state.copy(
            profileMarketLoadingIds = state.profileMarketLoadingIds + key,
            profileMarketFailedIds = state.profileMarketFailedIds - key
        )
        viewModelScope.launch {
            try {
                val resolved = profile.id.takeIf { it.isNotBlank() }
                    ?: profileRepository.fetchByUsername(profile.username)?.id
                    ?: throw IllegalStateException("Seller profile is missing.")
                val items = supabaseService.fetchProfileMarketItems(resolved)
                if (supabaseService.getCurrentUserId() != ownerId) return@launch
                val latest = _uiState.value
                _uiState.value = latest.copy(
                    profileMarketItemsByUserId = latest.profileMarketItemsByUserId +
                        mapOf(key to items, resolved to items),
                    profileMarketLoadedIds = latest.profileMarketLoadedIds + key + resolved,
                    profileMarketFailedIds = latest.profileMarketFailedIds - key - resolved
                )
            } catch (error: Exception) {
                Log.w(TAG, "PROFILE_MARKET_LOAD failed", error)
                if (supabaseService.getCurrentUserId() == ownerId) {
                    _uiState.value = _uiState.value.copy(
                        profileMarketFailedIds = _uiState.value.profileMarketFailedIds + key
                    )
                }
            } finally {
                if (supabaseService.getCurrentUserId() == ownerId) {
                    val latest = _uiState.value
                    _uiState.value = latest.copy(
                        profileMarketLoadingIds = latest.profileMarketLoadingIds - key
                    )
                }
            }
        }
    }

    fun loadProfileSurfaceData(profile: UserProfile, force: Boolean = false) {
        val key = profile.id.ifBlank { profile.username.trim().removePrefix("@").lowercase() }
        if (key.isBlank()) return
        loadProfileMarketData(profile, force)
        val ownerId = supabaseService.getCurrentUserId()
        if (ownerId.isNullOrBlank() || !_uiState.value.isOnline) {
            // Do not leave a profile with no cached posts permanently shimmering offline.
            _uiState.value = _uiState.value.copy(
                profileSurfaceFailedIds = _uiState.value.profileSurfaceFailedIds + key,
                profileSurfaceLoadingIds = _uiState.value.profileSurfaceLoadingIds - key
            )
            return
        }
        val current = _uiState.value
        if (key in current.profileSurfaceLoadingIds || (!force && key in current.profileSurfaceLoadedIds)) return
        _uiState.value = current.copy(
            profileSurfaceLoadingIds = current.profileSurfaceLoadingIds + key,
            profileSurfaceFailedIds = current.profileSurfaceFailedIds - key,
            privateProfileCollectionsLoadingIds = if (profile.id == ownerId) current.privateProfileCollectionsLoadingIds + key else current.privateProfileCollectionsLoadingIds,
            privateProfileCollectionsFailedIds = current.privateProfileCollectionsFailedIds - key
        )
        viewModelScope.launch {
            try {
                val resolved = if (profile.id.isNotBlank()) profile
                    else profileRepository.fetchByUsername(profile.username) ?: profile
                if (resolved.id.isBlank()) throw IllegalStateException("Profile has no user ID.")
                // Show actual profile posts as soon as one short request completes.
                // The liked/saved collections are optional secondary requests and
                // must not hold the entire Posts/Reels timeline hostage.
                val posts = supabaseService.fetchProfilePostsOnly(resolved.id)
                if (supabaseService.getCurrentUserId() != ownerId) return@launch
                val latest = _uiState.value
                val isOwner = resolved.id == ownerId
                _uiState.value = latest.copy(
                    profilePostsByUserId = latest.profilePostsByUserId + mapOf(key to posts, resolved.id to posts),
                    profileSurfaceLoadedIds = latest.profileSurfaceLoadedIds + key + resolved.id,
                    profileSurfaceFailedIds = latest.profileSurfaceFailedIds - key - resolved.id
                )
                if (isOwner) {
                    // Private tabs must not claim "nothing saved/liked" while still loading.
                    _uiState.value = _uiState.value.copy(
                        privateProfileCollectionsLoadingIds = _uiState.value.privateProfileCollectionsLoadingIds + key
                    )
                    try {
                        val content = supabaseService.fetchProfileSurfaceContent(resolved.id, postsOverride = posts)
                        if (supabaseService.getCurrentUserId() == ownerId) {
                            val state = _uiState.value
                            _uiState.value = state.copy(
                                profilePostsByUserId = state.profilePostsByUserId +
                                    mapOf(key to content.posts, resolved.id to content.posts),
                                myLikedPosts = content.likedPosts,
                                mySavedPosts = content.savedPosts,
                                privateProfileCollectionsFailedIds = state.privateProfileCollectionsFailedIds - key
                            )
                        }
                    } catch (error: Exception) {
                        Log.w(TAG, "Private profile collections sync failed", error)
                        if (supabaseService.getCurrentUserId() == ownerId) {
                            _uiState.value = _uiState.value.copy(
                                privateProfileCollectionsFailedIds = _uiState.value.privateProfileCollectionsFailedIds + key
                            )
                        }
                    } finally {
                        if (supabaseService.getCurrentUserId() == ownerId) {
                            _uiState.value = _uiState.value.copy(
                                privateProfileCollectionsLoadingIds = _uiState.value.privateProfileCollectionsLoadingIds - key
                            )
                        }
                    }
                }
            } catch (error: Exception) {
                Log.w(TAG, "PROFILE_SURFACE_LOAD failed", error)
                if (supabaseService.getCurrentUserId() == ownerId) {
                    _uiState.value = _uiState.value.copy(
                        profileSurfaceFailedIds = _uiState.value.profileSurfaceFailedIds + key
                    )
                    showToast("Could not load profile content. Tap Retry to try again.")
                }
            } finally {
                val latest = _uiState.value
                _uiState.value = latest.copy(profileSurfaceLoadingIds = latest.profileSurfaceLoadingIds - key)
            }
        }
    }

    private fun profileSurfacePosts(state: BlinkUiState): List<FeedPost> =
        state.profilePostsByUserId.values.flatten() + state.myLikedPosts + state.mySavedPosts

    /**
     * Shared authenticated discovery source for mention, message-recipient and invitation pickers.
     * The server RPC already excludes block relationships and masks private presence.
     */
    suspend fun searchMentionProfiles(
        query: String,
        limit: Int = 60,
        afterUsername: String? = null,
        afterId: String? = null
    ): List<UserProfile> {
        val clean = query.trim().removePrefix("@")
        if (clean.isBlank() || !_uiState.value.isOnline) return emptyList()
        return supabaseService.searchProfilesPage(clean, limit, afterUsername, afterId)
    }

    /** Open the signed-in account profile without depending on username hydration. */
    fun openMyProfile() = openProfile("you")

    fun openProfile(username: String) {
        if (isMe(username)) {
            val current = _uiState.value
            val profile = current.myProfile
            _uiState.value = current.copy(
                navigationHistory = pushRoute(current, navigationEntry(current).copy(viewingProfile = profile)),
                viewingProfile = profile
            )
            return
        }
        val cached = cachedProfile(username)
        if (cached != null) {
            val current = _uiState.value
            _uiState.value = current.copy(
                navigationHistory = pushRoute(current, navigationEntry(current).copy(viewingProfile = cached)),
                viewingProfile = cached
            )
        }
        if (!_uiState.value.isOnline) {
            if (cached == null) showToast("That profile is not saved on this device yet.")
            return
        }
        viewModelScope.launch {
            val cleanIdentifier = username.trim().removePrefix("@")
            val remoteProfile = if (runCatching { UUID.fromString(cleanIdentifier) }.isSuccess) {
                supabaseService.fetchProfileById(cleanIdentifier)
            } else {
                profileRepository.fetchByUsername(cleanIdentifier)
            }
            if (remoteProfile != null) {
                val beforeRemote = _uiState.value
                _uiState.value = beforeRemote.copy(
                    navigationHistory = if (cached == null) pushRoute(
                        beforeRemote, navigationEntry(beforeRemote).copy(viewingProfile = remoteProfile)
                    ) else beforeRemote.navigationHistory,
                    viewingProfile = remoteProfile,
                    profiles = listOf(remoteProfile) + _uiState.value.profiles.filterNot {
                        it.id == remoteProfile.id || it.username.equals(remoteProfile.username, true)
                    }
                )
                persistProfile(remoteProfile)
                return@launch
            }
            if (cached == null) showToast("User @${username.removePrefix("@")} was not found.")
        }
    }

    fun openProfileFromChat(username: String) {
        if (isMe(username)) {
            val current = _uiState.value
            val target = current.myProfile
            _uiState.value = current.copy(
                navigationHistory = pushRoute(current, navigationEntry(current).copy(
                    viewingProfile = target, activeConversationPartner = null, isConversationFullScreen = false
                )),
                viewingProfile = target, isConversationFullScreen = false, activeConversationPartner = null
            )
            return
        }
        val cached = cachedProfile(username)
        if (cached != null) {
            val current = _uiState.value
            _uiState.value = current.copy(
                navigationHistory = pushRoute(current, navigationEntry(current).copy(
                    viewingProfile = cached, activeConversationPartner = null, isConversationFullScreen = false
                )),
                viewingProfile = cached,
                isConversationFullScreen = false,
                activeConversationPartner = null
            )
        }
        if (!_uiState.value.isOnline) {
            if (cached == null) showToast("That profile is not saved on this device yet.")
            return
        }
        viewModelScope.launch {
            val remote = profileRepository.fetchByUsername(username)
            if (remote != null) {
                val beforeRemote = _uiState.value
                _uiState.value = beforeRemote.copy(
                    navigationHistory = if (cached == null) pushRoute(
                        beforeRemote, navigationEntry(beforeRemote).copy(
                            viewingProfile = remote, activeConversationPartner = null, isConversationFullScreen = false
                        )
                    ) else beforeRemote.navigationHistory,
                    viewingProfile = remote,
                    isConversationFullScreen = false,
                    activeConversationPartner = null,
                    profiles = listOf(remote) + _uiState.value.profiles.filterNot {
                        it.id == remote.id || it.username.equals(remote.username, true)
                    }
                )
                persistProfile(remote)
            } else if (cached == null) {
                showToast("User @${username.removePrefix("@")} was not found.")
            }
        }
    }
    /** Reconcile profile counters, verification, XP and other server-owned fields. */
    fun refreshViewedProfile() {
        val viewing = _uiState.value.viewingProfile ?: return
        val actorId = supabaseService.getCurrentUserId() ?: return
        viewModelScope.launch {
            val refreshed = runCatching {
                if (viewing.id.isNotBlank()) profileRepository.fetchById(viewing.id)
                else profileRepository.fetchByUsername(viewing.username)
            }.getOrNull() ?: return@launch
            if (supabaseService.getCurrentUserId() != actorId) return@launch
            val state = _uiState.value
            if (state.viewingProfile?.id != refreshed.id) return@launch
            val isOwner = refreshed.id == actorId
            _uiState.value = state.copy(
                viewingProfile = refreshed,
                myProfile = if (isOwner) refreshed else state.myProfile,
                profiles = listOf(refreshed) + state.profiles.filterNot { it.id == refreshed.id }
            )
            if (isOwner) saveLocalProfile(refreshed)
            persistProfile(refreshed)
        }
    }

    fun closeProfile() {
        if (_uiState.value.viewingProfile == null || !navigateBackInHistory()) {
            _uiState.value = _uiState.value.copy(viewingProfile = null)
        }
    }

    fun updateProfile(updated: UserProfile) {
        viewModelScope.launch {
            try {
                val cleanUsername = updated.username.trim().lowercase().removePrefix("@")
                val cleanName = updated.fullName.trim()
                if (!cleanUsername.matches(Regex("^[a-z0-9][a-z0-9._-]{1,29}$"))) {
                    showToast("Use 2–30 lowercase letters, numbers, dots, dashes or underscores for your username.")
                    return@launch
                }
                if (cleanName.length !in 2..60 || cleanName.equals("Blink User", ignoreCase = true)) {
                    showToast("Please choose a display name between 2 and 60 characters.")
                    return@launch
                }
                val availability = supabaseService.checkProfileIdentity(
                    username = cleanUsername,
                    fullName = cleanName,
                    excludeCurrentUser = true
                )
                if (availability?.usernameAvailable == false) {
                    showToast("That username is already taken. Please choose another one.")
                    return@launch
                }
                if (availability?.fullNameAvailable == false) {
                    showToast("That display name is already in use. Add a middle name or another identifier.")
                    return@launch
                }
                val normalized = updated.copy(username = cleanUsername, fullName = cleanName)
                if (profileRepository.updateProfile(normalized)) {
                    val authoritative = profileRepository.fetchCurrent(normalized.username) ?: normalized
                    onProfilePersisted(authoritative)
                    showToast("✅ Profile saved successfully.")
                } else showToast("❌ Failed to update profile.")
            } catch (e: Exception) { Log.e(TAG, "updateProfile error", e); showToast("Couldn't update your profile. Please try again.") }
        }
    }
    /**
     * Called only after EditProfileScreen has received successful confirmation from Supabase.
     * Never POST/PATCH this profile again: that used to create duplicate requests.
     */
    fun onProfilePersisted(updated: UserProfile) {
        val old = _uiState.value.myProfile
        if (old.id.isNotBlank() && updated.id != old.id) {
            Log.w(TAG, "Rejected persisted profile for a different signed-in account")
            return
        }
        // Update cached author metadata while the former display name and username
        // are still known, then switch the account's public identity.
        updateLocalAuthorData(updated)
        val state = _uiState.value
        _uiState.value = state.copy(
            myProfile = updated,
            viewingProfile = if (state.viewingProfile?.id == updated.id ||
                state.viewingProfile?.username?.equals(old.username, ignoreCase = true) == true
            ) updated else state.viewingProfile,
            profiles = listOf(updated) + state.profiles.filterNot {
                it.id == updated.id || it.username.equals(old.username, ignoreCase = true)
            },
            isEditProfileOpen = false
        )
        saveLocalProfile(updated)
        persistProfile(updated)
        persistCurrentFeed()
    }

    fun updateMyProfile(updated: UserProfile) = updateProfile(updated)

    private fun updateLocalAuthorData(profile: UserProfile) {
        val old = _uiState.value.myProfile
        val names = setOf(old.username.lowercase(), old.fullName.lowercase())
        _uiState.value = _uiState.value.copy(
            posts = _uiState.value.posts.map { if (it.author.lowercase() in names) it.copy(author = profile.username, authorAvatar = profile.avatarUrl) else it },
            reels = _uiState.value.reels.map { if (it.author.lowercase() in names) it.copy(author = profile.username, authorAvatar = profile.avatarUrl) else it },
            marketItems = _uiState.value.marketItems.map { if (it.sellerUsername.lowercase() in names) it.copy(sellerUsername = profile.username, sellerAvatar = profile.avatarUrl, sellerName = profile.fullName, sellerPhone = profile.phone.value, sellerWhatsapp = profile.whatsapp.value) else it }
        )
        persistCurrentFeed()
    }

    // Each account sees only its own encrypted phone drafts. The legacy global
    // preference had no owner marker, so it must not be adopted across accounts.
    private fun draftOwnerScope(): String? =
        _uiState.value.myProfile.id.trim().takeIf { it.isNotBlank() }

    private fun loadDraftsFromPrefs() {
        val owner = draftOwnerScope()
        if (owner == null) {
            _uiState.value = _uiState.value.copy(savedDrafts = emptyList())
            return
        }
        try {
            val raw = PersistentTextDraftStore.readValue(appContext, "saved_drafts_v2", owner).orEmpty()
            val drafts = if (raw.isBlank()) emptyList() else {
                val array = JSONArray(raw)
                buildList {
                    for (index in 0 until array.length()) {
                        array.optJSONObject(index)?.let { objectValue ->
                            runCatching { postDraftFromJson(objectValue) }.getOrNull()?.let(::add)
                        }
                    }
                }
            }
            _uiState.value = _uiState.value.copy(savedDrafts = drafts)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load account-specific drafts", e)
            _uiState.value = _uiState.value.copy(savedDrafts = emptyList())
        }
    }

    private fun postDraftToJson(draft: PostDraft): JSONObject = JSONObject().apply {
        put("id", draft.id)
        put("text", draft.text)
        put("faculty", draft.faculty)
        put("image_uri", draft.imageUri ?: JSONObject.NULL)
        put("video_uri", draft.videoUri ?: JSONObject.NULL)
        put("is_reel", draft.isReel)
        put("tags", JSONArray(draft.tags))
        put("mentions", JSONArray(draft.mentions))
        put("category", draft.category)
        put("audience", draft.audience)
        put("location", draft.location ?: JSONObject.NULL)
        put("link_url", draft.linkUrl ?: JSONObject.NULL)
        put("allow_comments", draft.allowComments)
        put("hide_likes", draft.hideLikes)
        put("is_pinned", draft.isPinned)
        put("is_disappearing", draft.isDisappearing)
        put("poll_question", draft.pollQuestion)
        put("poll_options", JSONArray(draft.pollOptions))
        put("poll_duration_hours", draft.pollDurationHours)
        put("saved_at", draft.savedAtTimestamp)
        put("audio_track", draft.audioTrack ?: JSONObject.NULL)
        put("alt_text", draft.altText ?: JSONObject.NULL)
        put("text_style", draft.textStyle ?: JSONObject.NULL)
    }

    private fun postDraftFromJson(value: JSONObject): PostDraft = PostDraft(
        id = value.optString("id").ifBlank { "draft_${System.currentTimeMillis()}" },
        text = value.optString("text"),
        faculty = value.optString("faculty", "SIMME"),
        imageUri = value.optString("image_uri").takeIf { it.isNotBlank() && it != "null" },
        videoUri = value.optString("video_uri").takeIf { it.isNotBlank() && it != "null" },
        isReel = value.optBoolean("is_reel", false),
        tags = value.optJSONArray("tags").toStringList(),
        mentions = value.optJSONArray("mentions").toStringList(),
        category = value.optString("category", "Campus Life"),
        audience = value.optString("audience", "Everyone"),
        location = value.optString("location").takeIf { it.isNotBlank() && it != "null" },
        linkUrl = value.optString("link_url").takeIf { it.isNotBlank() && it != "null" },
        allowComments = value.optBoolean("allow_comments", true),
        hideLikes = value.optBoolean("hide_likes", false),
        isPinned = value.optBoolean("is_pinned", false),
        isDisappearing = value.optBoolean("is_disappearing", false),
        pollQuestion = value.optString("poll_question"),
        pollOptions = value.optJSONArray("poll_options").toStringList(),
        pollDurationHours = value.optInt("poll_duration_hours", 24)
            .takeIf { it in listOf(1, 24, 72, 168) } ?: 24,
        savedAtTimestamp = value.optLong("saved_at", System.currentTimeMillis()),
        audioTrack = value.optString("audio_track").takeIf { it.isNotBlank() && it != "null" },
        altText = value.optString("alt_text").takeIf { it.isNotBlank() && it != "null" },
        textStyle = value.optString("text_style").takeIf { it.isNotBlank() && it != "null" }
    )

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return buildList {
            for (index in 0 until length()) {
                optString(index).takeIf { it.isNotBlank() }?.let(::add)
            }
        }
    }

    private fun saveDraftsToPrefs(drafts: List<PostDraft>): Boolean {
        val owner = draftOwnerScope() ?: return false
        return try {
            val serialized = JSONArray().apply {
                drafts.forEach { put(postDraftToJson(it)) }
            }.toString()
            PersistentTextDraftStore.writeValue(appContext, "saved_drafts_v2", owner, serialized)
            PersistentTextDraftStore.readValue(appContext, "saved_drafts_v2", owner) == serialized
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save account-specific drafts", e)
            false
        }
    }

    fun saveDraft(draft: PostDraft): Boolean {
        val updated = listOf(draft) + _uiState.value.savedDrafts.filter { it.id != draft.id }
        val saved = saveDraftsToPrefs(updated)
        if (saved) {
            _uiState.value = _uiState.value.copy(savedDrafts = updated)
            showToast("Draft saved to this account on your phone.")
        } else showToast("Couldn't save the draft. Sign in and try again.")
        return saved
    }

    fun deleteDraft(draftId: String) {
        val updated = _uiState.value.savedDrafts.filter { it.id != draftId }
        if (saveDraftsToPrefs(updated)) {
            _uiState.value = _uiState.value.copy(savedDrafts = updated)
            showToast("Draft deleted.")
        } else showToast("Couldn't delete the draft.")
    }

    fun refreshScheduledPosts() {
        if (!_uiState.value.isOnline) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val remote = scheduledPostRepository.fetchMine()
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(scheduledPosts = remote)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Scheduled posts refresh failed", e)
            }
        }
    }

    fun schedulePost(post: FeedPost, timeMillis: Long, timeFormatted: String) {
        if (_uiState.value.isCreatingPost) return
        if (com.blinkng.shared.BlinkPostGrowthTips.marketOnlyReason(
                category = post.category,
                text = post.text,
                altText = post.altText
            ) != null
        ) {
            showToast(com.blinkng.shared.BlinkPostGrowthTips.marketHint)
            return
        }
        if (timeMillis < System.currentTimeMillis() + 60_000L) {
            showToast("Choose a time at least one minute from now.")
            return
        }

        val profile = _uiState.value.myProfile
        val userId = supabaseService.getCurrentUserId()
            ?: profile.id.takeIf { it.isNotBlank() }
        if (userId.isNullOrBlank()) {
            showToast("Please sign in again before scheduling a post.")
            return
        }

        _uiState.value = _uiState.value.copy(isCreatingPost = true, postUploadProgress = 0)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val mediaInputs = post.images + listOfNotNull(post.videoUrl)
                val weights = mediaInputs.map { input ->
                    if (!input.startsWith("content://")) 0L else
                        runCatching {
                            appContext.contentResolver.openAssetFileDescriptor(Uri.parse(input), "r")
                                ?.use { it.length.coerceAtLeast(1L) } ?: 1L
                        }.getOrDefault(1L)
                }
                val weightSum = weights.sum().coerceAtLeast(1L)
                fun report(index: Int, sent: Long, length: Long) {
                    if (length <= 0L || index !in weights.indices) return
                    val weighted = weights.take(index).sum() +
                        (weights[index] * sent.coerceIn(0L, length).toDouble() / length).toLong()
                    _uiState.value = _uiState.value.copy(
                        postUploadProgress = (weighted * 100.0 / weightSum).toInt().coerceIn(0, 100)
                    )
                }
                val uploadedImages = mutableListOf<String>()
                for ((index, input) in post.images.withIndex()) {
                    val uploaded = if (input.startsWith("content://")) {
                        uploadPostUri(userId, input, false) { sent, length ->
                            report(index, sent, length)
                        }
                    } else input
                    if (uploaded.isNullOrBlank()) {
                        throw IllegalStateException("One of the selected images could not be uploaded.")
                    }
                    uploadedImages += uploaded
                }

                val uploadedVideo = post.videoUrl?.let { input ->
                    if (input.startsWith("content://")) {
                        uploadPostUri(userId, input, true) { sent, length ->
                            report(post.images.size, sent, length)
                        }
                    } else input
                }
                _uiState.value = _uiState.value.copy(postUploadProgress = null)
                if (!post.videoUrl.isNullOrBlank() && uploadedVideo.isNullOrBlank()) {
                    throw IllegalStateException("The selected video could not be uploaded.")
                }

                if (supabaseService.getCurrentUserId() != userId) {
                    throw IllegalStateException("Account changed while scheduling.")
                }
                val remotePost = post.copy(
                    author = profile.username,
                    authorAvatar = profile.avatarUrl,
                    images = uploadedImages,
                    videoUrl = uploadedVideo,
                    isReel = post.isReel || !uploadedVideo.isNullOrBlank()
                )
                val scheduleId = scheduledPostRepository.schedule(remotePost, timeMillis)
                if (scheduleId.isBlank()) throw IllegalStateException("Supabase did not save the schedule.")
                val latest = scheduledPostRepository.fetchMine()

                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        scheduledPosts = latest,
                        isCreatePostOpen = false,
                        isCreatingPost = false,
                        postUploadProgress = null
                    )
                    clearCreatePostPersistentState(profile)
                    cleanupPublishedEditorMedia(post.videoUrl)
                    post.images.forEach(::cleanupPublishedEditorMedia)
                    showToast("Post scheduled for $timeFormatted")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Schedule post failed", e)
                withContext(Dispatchers.Main) {
                    showToast("Couldn't schedule the post. Please try again.")
                }
            } finally {
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(isCreatingPost = false, postUploadProgress = null)
                }
            }
        }
    }

    fun deleteScheduledPost(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                scheduledPostRepository.cancel(id)
                val latest = scheduledPostRepository.fetchMine()
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(scheduledPosts = latest)
                    showToast("Scheduled post cancelled.")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Cancel scheduled post failed", e)
                withContext(Dispatchers.Main) { showToast("Couldn't cancel the scheduled post. Please try again.") }
            }
        }
    }

    fun publishScheduledPostNow(id: String) {
        val scheduled = _uiState.value.scheduledPosts.firstOrNull { it.id == id }
        if (scheduled != null &&
            com.blinkng.shared.BlinkPostGrowthTips.marketOnlyReason(
                category = scheduled.post.category,
                text = scheduled.post.text,
                altText = scheduled.post.altText
            ) != null
        ) {
            showToast(com.blinkng.shared.BlinkPostGrowthTips.marketHint)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                scheduledPostRepository.publishNow(id)
                val latest = scheduledPostRepository.fetchMine()
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(scheduledPosts = latest)
                    showToast("Scheduled post published.")
                    fetchSupabaseData()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Publish scheduled post failed", e)
                withContext(Dispatchers.Main) { showToast("Couldn't publish the scheduled post. Please try again.") }
            }
        }
    }

    fun addPost(
        text: String,
        faculty: String,
        imageUri: String?,
        videoUri: String? = null,
        tags: List<String> = emptyList(),
        mentions: List<String> = emptyList(),
        poll: PostPoll? = null,
        isReel: Boolean = false,
        audience: String = "Everyone",
        category: String = "Campus Life",
        location: String? = null,
        linkUrl: String? = null,
        allowComments: Boolean = true,
        hideLikes: Boolean = false,
        isPinned: Boolean = false,
        isDisappearing: Boolean = false,
        audioTitle: String? = null,
        altText: String? = null,
        textStyle: String? = null,
        clientRequestId: String? = null
    ) {
        if (_uiState.value.isCreatingPost) return
        if (com.blinkng.shared.BlinkPostGrowthTips.marketOnlyReason(
                category = category,
                text = text,
                altText = altText
            ) != null
        ) {
            showToast(com.blinkng.shared.BlinkPostGrowthTips.marketHint)
            return
        }

        val profile = _uiState.value.myProfile
        val userId = supabaseService.getCurrentUserId()
            ?: profile.id.takeIf { it.isNotBlank() }
            ?: run {
                showToast("Please sign in again before publishing.")
                return
            }
        val requestId = clientRequestId?.takeIf { runCatching { UUID.fromString(it) }.isSuccess }
            ?: UUID.randomUUID().toString()
        val outboxPayload = JSONObject().apply {
            put("author", profile.username)
            put("avatar", profile.avatarUrl)
            put("faculty", faculty)
            put("text", text)
            put("images", JSONArray(parseImagePayload(imageUri)))
            put("video", videoUri ?: JSONObject.NULL)
            put("tags", JSONArray(tags))
            put("mentions", JSONArray(mentions))
            poll?.let { value ->
                put("poll", JSONObject().put("question", value.question)
                    .put("options", JSONArray(value.options.map { it.text })))
            }
            put("audience", audience)
            put("category", category)
            put("location", location ?: JSONObject.NULL)
            put("link", linkUrl ?: JSONObject.NULL)
            put("comments", allowComments)
            put("hide_likes", hideLikes)
            put("pinned", isPinned)
            put("disappearing", isDisappearing)
            put("audio", audioTitle ?: JSONObject.NULL)
            put("alt", altText ?: JSONObject.NULL)
            put("style", textStyle ?: JSONObject.NULL)
        }
        val outboxQueued = BlinkPostOutbox.enqueue(appContext, userId, requestId, outboxPayload)
        if (!BlinkPostOutbox.begin(requestId)) {
            showToast("This post is already being uploaded.")
            return
        }

        _uiState.value = _uiState.value.copy(isCreatingPost = true, postUploadProgress = 0)

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val imageInputs = parseImagePayload(imageUri)
                // Weight by actual bytes, not by number of attachments. A 40 MB Reel
                // must not be treated as equal to a tiny cover JPEG.
                val mediaInputs = imageInputs + listOfNotNull(videoUri)
                val byteWeights = mediaInputs.map { source ->
                    if (!source.startsWith("content://")) 0L else
                        runCatching {
                            appContext.contentResolver.openAssetFileDescriptor(Uri.parse(source), "r")
                                ?.use { it.length.coerceAtLeast(1L) } ?: 1L
                        }.getOrDefault(1L)
                }
                val totalBytes = byteWeights.sum().coerceAtLeast(1L)
                fun reportTransfer(index: Int, sent: Long, total: Long) {
                    if (total <= 0 || index !in byteWeights.indices) return
                    val preceding = byteWeights.take(index).sum()
                    val completed = (byteWeights[index] * sent.coerceIn(0L, total).toDouble() /
                        total.toDouble()).toLong()
                    val overall = (((preceding + completed).toDouble() /
                        totalBytes) * 100).toInt().coerceIn(0, 100)
                    _uiState.value = _uiState.value.copy(postUploadProgress = overall)
                }
                val uploadedImageUrls = mutableListOf<String>()

                for ((mediaIndex, input) in imageInputs.withIndex()) {
                    val uploaded = if (input.startsWith("content://")) {
                        uploadPostUri(userId, input, false) { sent, total ->
                            reportTransfer(mediaIndex, sent, total)
                        }
                    } else {
                        input
                    }

                    if (uploaded.isNullOrBlank()) {
                        throw IllegalStateException("One of the selected images could not be uploaded.")
                    }
                    uploadedImageUrls += uploaded
                }

                val uploadedVideoUrl = if (!videoUri.isNullOrBlank()) {
                    if (videoUri.startsWith("content://")) {
                        uploadPostUri(userId, videoUri, true) { sent, total ->
                            reportTransfer(imageInputs.size, sent, total)
                        }
                    } else videoUri
                } else null
                _uiState.value = _uiState.value.copy(postUploadProgress = null)

                if (!videoUri.isNullOrBlank() && uploadedVideoUrl.isNullOrBlank()) {
                    throw IllegalStateException("The selected video could not be uploaded.")
                }

                // Persist a real image poster in the existing post-images contract.
                // The video upload succeeds independently if a device cannot decode its frame.
                if (uploadedImageUrls.isEmpty() && !videoUri.isNullOrBlank() &&
                    (videoUri.startsWith("content://") || videoUri.startsWith("file://"))) {
                    runCatching {
                        com.example.media.BlinkReelPoster.extract(appContext, Uri.parse(videoUri))
                    }.getOrNull()?.let { posterBytes ->
                        runCatching {
                            supabaseService.uploadPostMedia(
                                userId = userId, bytes = posterBytes,
                                mimeType = "image/jpeg", isVideo = false
                            )
                        }.getOrNull()?.takeIf { it.isNotBlank() }?.let(uploadedImageUrls::add)
                    }
                }

                val imagePayload = when (uploadedImageUrls.size) {
                    0 -> null
                    1 -> uploadedImageUrls.first()
                    else -> JSONArray(uploadedImageUrls).toString()
                }

                // A queued upload must not post to another user after an account switch.
                if (supabaseService.getCurrentUserId() != userId) {
                    throw IllegalStateException("Account changed during upload.")
                }
                val finalIsReel = isReel || !uploadedVideoUrl.isNullOrBlank()
                val resultPost = supabaseService.createFeedPost(
                    profile.username,
                    profile.avatarUrl,
                    faculty,
                    text,
                    imagePayload,
                    uploadedVideoUrl,
                    tags,
                    mentions,
                    poll,
                    finalIsReel,
                    audience,
                    category,
                    location,
                    linkUrl,
                    allowComments,
                    hideLikes,
                    isPinned,
                    isDisappearing,
                    audioTitle,
                    altText,
                    textStyle,
                    requestId
                ) ?: throw IllegalStateException("The server did not save the post.")

                withContext(Dispatchers.Main) {
                    val current = _uiState.value
                    _uiState.value = current.copy(
                        posts = if (resultPost.isReel || !resultPost.videoUrl.isNullOrBlank()) current.posts else listOf(resultPost) + current.posts,
                        reels = if (resultPost.isReel || !resultPost.videoUrl.isNullOrBlank()) listOf(resultPost) + current.reels else current.reels,
                        profilePostsByUserId = current.profilePostsByUserId.toMutableMap().apply {
                            listOf(profile.id, profile.username.trim().lowercase()).filter { it.isNotBlank() }
                                .forEach { ownerKey ->
                                    put(ownerKey, (listOf(resultPost) + get(ownerKey).orEmpty()).distinctBy { it.id })
                                }
                        },
                        feedErrorMessage = null,
                        isCreatePostOpen = false,
                        isCreatingPost = false,
                        postUploadProgress = null
                    )
                    persistCurrentFeed()
                    clearCreatePostPersistentState(profile)
                    if (outboxQueued) BlinkPostOutbox.complete(appContext, userId, requestId)
                    cleanupPublishedEditorMedia(videoUri)
                    imageInputs.forEach(::cleanupPublishedEditorMedia)
                    showToast(if (finalIsReel) "Reel published." else "Post published.")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Background sync for post creation failed", e)
                showToast(
                    when {
                        e is java.io.IOException -> "Connection interrupted. Your draft is safe; try again."
                        e.message.orEmpty().contains("upload", ignoreCase = true) ->
                            "Media upload failed. Check your connection and try again."
                        else -> if (outboxQueued)
                            "Upload interrupted. BLINK will retry when connected."
                        else "Couldn't publish. Your draft is safe; try again."
                    }
                )
            } finally {
                BlinkPostOutbox.end(requestId)
                _uiState.value = _uiState.value.copy(isCreatingPost = false, postUploadProgress = null)
            }
        }
    }

    /** Delete only our private, fully uploaded exports/covers, not media owned by
     * other applications or still referenced by a saved draft on this account.
     */
    private fun cleanupPublishedEditorMedia(mediaUri: String?) {
        if (mediaUri.isNullOrBlank() ||
            _uiState.value.savedDrafts.any {
                it.videoUri == mediaUri ||
                    it.imageUri == mediaUri ||
                    it.imageUri?.contains(mediaUri) == true
            }) return
        val uri = runCatching { Uri.parse(mediaUri) }.getOrNull() ?: return
        if (uri.scheme != "content" ||
            uri.authority != "${appContext.packageName}.chatfiles") return
        val filename = uri.lastPathSegment ?: return
        if (!Regex("^(reel_[0-9a-fA-F-]{36}\\.mp4|reel_cover_[0-9a-fA-F-]{36}\\.jpg)$")
                .matches(filename)) return
        val renderDir = java.io.File(appContext.filesDir, "reel_edits")
        val mediaFile = java.io.File(renderDir, filename)
        if (mediaFile.parentFile == renderDir && mediaFile.isFile) {
            runCatching { mediaFile.delete() }
                .onFailure { Log.w(TAG, "Unable to remove uploaded editor media", it) }
        }
    }

    private fun clearCreatePostPersistentState(profile: UserProfile) {
        val scope = profile.id.ifBlank { profile.username }
        listOf(
            "create_post_text",
            "create_post_poll_question",
            "create_post_poll_options",
            "create_post_tags",
            "create_post_autosave_v2"
        ).forEach { key ->
            PersistentTextDraftStore.clearValue(appContext, key, scope)
        }
    }

    private fun parseImagePayload(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        val value = raw.trim()
        if (!value.startsWith("[")) return listOf(value)

        return runCatching {
            val array = JSONArray(value)
            buildList {
                for (index in 0 until array.length()) {
                    array.optString(index)
                        .trim()
                        .takeIf { it.isNotBlank() }
                        ?.let { add(it) }
                }
            }
        }.getOrElse { listOf(value) }
    }

    private suspend fun uploadPostUri(
        userId: String,
        uriString: String,
        isVideo: Boolean,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): String? = withContext(Dispatchers.IO) {
        try {
            val uri = Uri.parse(uriString)
            val mimeType = appContext.contentResolver.getType(uri)
                ?: if (isVideo) "video/mp4" else "image/jpeg"
            supabaseService.uploadPostMediaUri(
                userId = userId,
                uriString = uriString,
                mimeType = mimeType,
                isVideo = isVideo,
                onProgress = onProgress
            )
        } catch (e: Exception) {
            Log.e(TAG, "uploadPostUri failed", e)
            null
        }
    }

    fun togglePostLike(postId: String) {
        val state = _uiState.value
        val target = (state.posts + state.followingPosts + state.reels + state.discoverPosts + profileSurfacePosts(state))
            .firstOrNull { it.id == postId } ?: return
        if (!pendingLikePostIds.add(postId)) return
        val nextLiked = !target.isLiked
        val nextCount = (target.likes + if (nextLiked) 1 else -1).coerceAtLeast(0)
        fun update(items: List<FeedPost>, liked: Boolean, count: Int): List<FeedPost> =
            items.map { if (it.id == postId) it.copy(isLiked = liked, likes = count) else it }

        _uiState.value = state.copy(
            posts = update(state.posts, nextLiked, nextCount),
            followingPosts = update(state.followingPosts, nextLiked, nextCount),
            reels = update(state.reels, nextLiked, nextCount),
            discoverPosts = update(state.discoverPosts, nextLiked, nextCount),
            profilePostsByUserId = state.profilePostsByUserId.mapValues { update(it.value, nextLiked, nextCount) },
            myLikedPosts = syncInteractionCollection(
                state.myLikedPosts, target, nextLiked
            ) { it.copy(isLiked = nextLiked, likes = nextCount) },
            mySavedPosts = update(state.mySavedPosts, nextLiked, nextCount)
        )
        persistCurrentFeed()

        viewModelScope.launch {
            val success = runCatching {
                postRepository.togglePostLike(postId, nextLiked, nextCount)
            }.getOrDefault(false)
            if (success && nextLiked) {
                if (target.author.isNotBlank()) {
                    supabaseService.recordActivity(
                        target.author,
                        "liked your post",
                        NotificationFilter.LIKES,
                        postId,
                        targetType = "POST"
                    )
                }
            } else if (!success) {
                val latest = _uiState.value
                _uiState.value = latest.copy(
                    posts = update(latest.posts, target.isLiked, target.likes),
                    followingPosts = update(latest.followingPosts, target.isLiked, target.likes),
                    reels = update(latest.reels, target.isLiked, target.likes),
                    discoverPosts = update(latest.discoverPosts, target.isLiked, target.likes),
                    profilePostsByUserId = latest.profilePostsByUserId.mapValues { update(it.value, target.isLiked, target.likes) },
                    myLikedPosts = syncInteractionCollection(
                        latest.myLikedPosts, target, target.isLiked
                    ) { it.copy(isLiked = target.isLiked, likes = target.likes) },
                    mySavedPosts = update(latest.mySavedPosts, target.isLiked, target.likes)
                )
                persistCurrentFeed()
                showToast("Could not update like. A Like used to claim a Giveaway reward cannot be removed.")
            }
        }.invokeOnCompletion {
            pendingLikePostIds.remove(postId)
        }
    }
    fun toggleRepost(postId: String) {
        val state = _uiState.value
        val target = (state.posts + state.followingPosts + state.reels + state.discoverPosts + profileSurfacePosts(state))
            .firstOrNull { it.id == postId } ?: return
        if (!pendingRepostPostIds.add(postId)) return
        val optimisticReposted = !target.isRepostedByMe
        val optimisticCount = (target.repostsCount + if (optimisticReposted) 1 else -1).coerceAtLeast(0)

        fun update(
            items: List<FeedPost>,
            reposted: Boolean,
            count: Int
        ): List<FeedPost> = items.map { post ->
            if (post.id == postId) {
                post.copy(isRepostedByMe = reposted, repostsCount = count)
            } else {
                post
            }
        }

        _uiState.value = state.copy(
            posts = update(state.posts, optimisticReposted, optimisticCount),
            followingPosts = update(state.followingPosts, optimisticReposted, optimisticCount),
            reels = update(state.reels, optimisticReposted, optimisticCount),
            discoverPosts = update(state.discoverPosts, optimisticReposted, optimisticCount),
            profilePostsByUserId = state.profilePostsByUserId.mapValues { update(it.value, optimisticReposted, optimisticCount) },
            myLikedPosts = update(state.myLikedPosts, optimisticReposted, optimisticCount),
            mySavedPosts = update(state.mySavedPosts, optimisticReposted, optimisticCount)
        )
        persistCurrentFeed()

        viewModelScope.launch {
            val result = runCatching { postRepository.togglePostRepost(postId) }.getOrNull()
            if (result == null) {
                val latest = _uiState.value
                _uiState.value = latest.copy(
                    posts = update(latest.posts, target.isRepostedByMe, target.repostsCount),
                    followingPosts = update(latest.followingPosts, target.isRepostedByMe, target.repostsCount),
                    reels = update(latest.reels, target.isRepostedByMe, target.repostsCount),
                    discoverPosts = update(latest.discoverPosts, target.isRepostedByMe, target.repostsCount),
                    profilePostsByUserId = latest.profilePostsByUserId.mapValues { update(it.value, target.isRepostedByMe, target.repostsCount) },
                    myLikedPosts = update(latest.myLikedPosts, target.isRepostedByMe, target.repostsCount),
                    mySavedPosts = update(latest.mySavedPosts, target.isRepostedByMe, target.repostsCount)
                )
                persistCurrentFeed()
                showToast("Couldn't update repost.")
                return@launch
            }

            val (serverReposted, serverCount) = result
            val latest = _uiState.value
            _uiState.value = latest.copy(
                posts = update(latest.posts, serverReposted, serverCount),
                followingPosts = update(latest.followingPosts, serverReposted, serverCount),
                reels = update(latest.reels, serverReposted, serverCount),
                discoverPosts = update(latest.discoverPosts, serverReposted, serverCount),
                profilePostsByUserId = latest.profilePostsByUserId.mapValues { update(it.value, serverReposted, serverCount) },
                myLikedPosts = update(latest.myLikedPosts, serverReposted, serverCount),
                mySavedPosts = update(latest.mySavedPosts, serverReposted, serverCount)
            )
            persistCurrentFeed()
        }.invokeOnCompletion {
            pendingRepostPostIds.remove(postId)
        }
    }
    fun toggleBookmark(postId: String) {
        val state = _uiState.value
        val target = (state.posts + state.followingPosts + state.reels + state.discoverPosts + profileSurfacePosts(state))
            .firstOrNull { it.id == postId } ?: return
        if (!pendingBookmarkPostIds.add(postId)) return
        val next = !target.isBookmarked
        fun updatedPost(post: FeedPost, value: Boolean): FeedPost {
            val saves = post.savesCount?.let { count ->
                // Keep the displayed aggregate honest and stable during optimistic saves.
                if (value == target.isBookmarked) target.savesCount ?: count
                else (target.savesCount ?: count).plus(if (value) 1 else -1).coerceAtLeast(0)
            }
            return post.copy(isBookmarked = value, savesCount = saves)
        }
        fun update(items: List<FeedPost>, value: Boolean): List<FeedPost> =
            items.map { if (it.id == postId) updatedPost(it, value) else it }

        _uiState.value = state.copy(
            posts = update(state.posts, next),
            followingPosts = update(state.followingPosts, next),
            reels = update(state.reels, next),
            discoverPosts = update(state.discoverPosts, next),
            profilePostsByUserId = state.profilePostsByUserId.mapValues { update(it.value, next) },
            myLikedPosts = update(state.myLikedPosts, next),
            mySavedPosts = syncInteractionCollection(
                state.mySavedPosts, target, next
            ) { updatedPost(it, next) }
        )
        persistCurrentFeed()

        viewModelScope.launch {
            if (!runCatching { postRepository.togglePostBookmark(postId, next) }.getOrDefault(false)) {
                val latest = _uiState.value
                _uiState.value = latest.copy(
                    posts = update(latest.posts, target.isBookmarked),
                    followingPosts = update(latest.followingPosts, target.isBookmarked),
                    reels = update(latest.reels, target.isBookmarked),
                    discoverPosts = update(latest.discoverPosts, target.isBookmarked),
                    profilePostsByUserId = latest.profilePostsByUserId.mapValues { update(it.value, target.isBookmarked) },
                    myLikedPosts = update(latest.myLikedPosts, target.isBookmarked),
                    mySavedPosts = syncInteractionCollection(
                        latest.mySavedPosts, target, target.isBookmarked
                    ) { updatedPost(it, target.isBookmarked) }
                )
                persistCurrentFeed()
                showToast("Failed to update bookmark.")
            }
        }.invokeOnCompletion {
            pendingBookmarkPostIds.remove(postId)
        }
    }
    fun sharePost(postId: String) {
        viewModelScope.launch {
            if (supabaseService.sharePost(postId, "share")) {
                fun update(items: List<FeedPost>): List<FeedPost> = items.map {
                    if (it.id == postId) it.copy(sharesCount = it.sharesCount + 1) else it
                }
                val state = _uiState.value
                _uiState.value = state.copy(
                    posts = update(state.posts),
                    followingPosts = update(state.followingPosts),
                    reels = update(state.reels),
                    discoverPosts = update(state.discoverPosts),
                    profilePostsByUserId = state.profilePostsByUserId.mapValues { update(it.value) },
                    myLikedPosts = update(state.myLikedPosts),
                    mySavedPosts = update(state.mySavedPosts)
                )
                persistCurrentFeed()
                showToast("🔗 Post shared.")
            } else {
                showToast("Couldn't record the share. Please try again.")
            }
        }
    }
    fun deletePost(postId: String) {
        val state = _uiState.value
        val target = (state.posts + state.followingPosts + state.reels + profileSurfacePosts(state))
            .firstOrNull { it.id == postId } ?: return
        val me = state.myProfile.username.trim()
        if (me.isBlank() || !target.authorUsername.ifBlank { target.author }.equals(me, ignoreCase = true)) {
            _uiState.value = state.copy(activePostOptionsPost = null)
            showToast("You can only delete your own post or reel.")
            return
        }

        val postsBefore = state.posts
        val followingBefore = state.followingPosts
        val reelsBefore = state.reels
        _uiState.value = state.copy(
            posts = postsBefore.filterNot { it.id == postId },
            followingPosts = followingBefore.filterNot { it.id == postId },
            reels = reelsBefore.filterNot { it.id == postId },
            profilePostsByUserId = state.profilePostsByUserId.mapValues { it.value.filterNot { post -> post.id == postId } },
            myLikedPosts = state.myLikedPosts.filterNot { it.id == postId },
            mySavedPosts = state.mySavedPosts.filterNot { it.id == postId },
            hiddenFeedPostIds = state.hiddenFeedPostIds + postId,
            activePostOptionsPost = null
        )
        persistCurrentFeed()

        viewModelScope.launch {
            val deleted = runCatching { supabaseService.deleteFeedPost(postId) }.getOrDefault(false)
            if (deleted) {
                showToast(if (target.videoUrl.isNullOrBlank()) "Post deleted." else "Reel deleted.")
            } else {
                _uiState.value = _uiState.value.copy(
                    posts = postsBefore,
                    followingPosts = followingBefore,
                    reels = reelsBefore,
                    profilePostsByUserId = state.profilePostsByUserId,
                    myLikedPosts = state.myLikedPosts,
                    mySavedPosts = state.mySavedPosts,
                    hiddenFeedPostIds = _uiState.value.hiddenFeedPostIds - postId
                )
                persistCurrentFeed()
                showToast("Delete failed. Only the owner can delete this content.")
            }
        }
    }
    fun markPostNotInterested(postId: String) {
        val state = _uiState.value
        val target = (state.posts + state.followingPosts + state.reels + state.discoverPosts + profileSurfacePosts(state))
            .firstOrNull { it.id == postId } ?: return

        _uiState.value = state.copy(
            activePostOptionsPost = null,
            posts = state.posts.filterNot { it.id == postId },
            followingPosts = state.followingPosts.filterNot { it.id == postId },
            reels = state.reels.filterNot { it.id == postId },
            discoverPosts = state.discoverPosts.filterNot { it.id == postId },
            hiddenFeedPostIds = state.hiddenFeedPostIds + postId
        )
        persistCurrentFeed()
        showToast(
            if (target.isReel) "We'll show fewer reels like this."
            else "We'll show fewer posts like this."
        )

        viewModelScope.launch {
            val synced = ReelRecommendationService().recordRecommendationSignal(
                postId = postId,
                eventType = "hide",
                surface = if (target.isReel) "reels" else "feed"
            )
            if (!synced) {
                showToast("Hidden for now. Your preference couldn't sync yet.")
            }
        }
    }

    fun reportPost(postId: String, reason: String) {
        _uiState.value = _uiState.value.copy(activePostOptionsPost = null)
        viewModelScope.launch {
            if (supabaseService.reportPost(postId, reason)) {
                showToast("🚨 Report submitted for moderation.")
            } else {
                showToast("Couldn't submit the report. Please try again.")
            }
        }
    }
    fun muteUser(username: String) {
        val clean = username.trim().removePrefix("@")
        if (clean.isBlank() || clean.equals("null", true)) return
        _uiState.value = _uiState.value.copy(activePostOptionsPost = null)
        viewModelScope.launch {
            if (supabaseService.muteUser(clean)) {
                val normalized = clean.lowercase()
                val state = _uiState.value
                _uiState.value = state.copy(
                    mutedUsers = state.mutedUsers + normalized,
                    posts = state.posts.filterNot { it.author.equals(clean, true) },
                    followingPosts = state.followingPosts.filterNot { it.author.equals(clean, true) },
                    reels = state.reels.filterNot { it.author.equals(clean, true) },
                    discoverPosts = state.discoverPosts.filterNot { it.author.equals(clean, true) },
                    stories = state.stories.filterNot {
                        !it.isUser && it.username.equals(clean, true)
                    }
                )
                persistCurrentFeed()
                showToast("🔇 @$clean muted.")
            } else {
                showToast("Couldn't mute @$clean.")
            }
        }
    }
    fun votePoll(postId: String, optionId: String) {
        val state = _uiState.value
        val target = (state.posts + state.followingPosts + state.reels + profileSurfacePosts(state))
            .firstOrNull { it.id == postId } ?: return
        val poll = target.poll ?: return
        if (poll.hasVoted || poll.options.any { it.isVotedByMe }) {
            showToast("You already voted in this poll.")
            return
        }

        fun update(items: List<FeedPost>): List<FeedPost> = items.map { item ->
            if (item.id != postId || item.poll == null) item
            else {
                val options = item.poll.options.map { option ->
                    if (option.id == optionId) {
                        option.copy(votes = option.votes + 1, isVotedByMe = true)
                    } else option
                }
                item.copy(
                    poll = item.poll.copy(
                        options = options,
                        totalVotes = item.poll.totalVotes + 1,
                        hasVoted = true
                    )
                )
            }
        }

        val updatedPosts = update(state.posts)
        val updatedFollowing = update(state.followingPosts)
        val updatedReels = update(state.reels)
        _uiState.value = state.copy(
            posts = updatedPosts,
            followingPosts = updatedFollowing,
            reels = updatedReels
        )
        persistCurrentFeed()

        val pollState = (updatedPosts + updatedFollowing + updatedReels)
            .firstOrNull { it.id == postId }?.poll ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val success = runCatching {
                postRepository.votePoll(postId, optionId, pollState)
            }.getOrDefault(false)
            withContext(Dispatchers.Main) {
                if (success) {
                    showToast("🗳️ Vote recorded.")
                } else {
                    _uiState.value = _uiState.value.copy(
                        posts = state.posts,
                        followingPosts = state.followingPosts,
                        reels = state.reels
                    )
                    persistCurrentFeed()
                    showToast("Vote wasn't saved. Please try again.")
                }
            }
        }
    }
    fun addComment(postId: String, text: String, parentCommentId: String? = null) {
        val cleanText = text.trim()
        if (cleanText.isBlank() || _uiState.value.isPostingComment) return
        if (cleanText.length > 2_000) {
            showToast("Comments can be up to 2,000 characters.")
            return
        }
        _uiState.value = _uiState.value.copy(isPostingComment = true)
        viewModelScope.launch {
            val posted = postRepository.addComment(postId, cleanText, parentCommentId)
            if (!posted) {
                _uiState.value = _uiState.value.copy(isPostingComment = false)
                showToast("Failed to post comment.")
                return@launch
            }

            val refreshed = runCatching { postRepository.fetchComments(postId) }.getOrNull()
            val state = _uiState.value
            _uiState.value = state.copy(
                comments = if (state.activeCommentsPostId == postId && refreshed != null) {
                    refreshed
                } else {
                    state.comments
                },
                posts = state.posts.map {
                    if (it.id == postId) it.copy(commentsCount = it.commentsCount + 1) else it
                },
                followingPosts = state.followingPosts.map {
                    if (it.id == postId) it.copy(commentsCount = it.commentsCount + 1) else it
                },
                reels = state.reels.map {
                    if (it.id == postId) it.copy(commentsCount = it.commentsCount + 1) else it
                },
                isPostingComment = false
            )
            showToast(if (parentCommentId == null) "💬 Comment posted." else "↩️ Reply posted.")
        }
    }

    fun toggleCommentLike(commentId: String) {
        val before = _uiState.value.comments
        var found = false
        var next = false
        var targetUsername = ""
        var targetText = ""
        var targetPostId = _uiState.value.activeCommentsPostId.orEmpty()

        val updated = before.map { comment ->
            if (comment.id == commentId) {
                found = true
                next = !comment.isLiked
                targetUsername = comment.user
                targetText = comment.text
                targetPostId = comment.postId.ifBlank { targetPostId }
                comment.copy(
                    isLiked = next,
                    likes = (comment.likes + if (next) 1 else -1).coerceAtLeast(0)
                )
            } else {
                val updatedReplies = comment.replies.map { reply ->
                    if (reply.id == commentId) {
                        found = true
                        next = !reply.isLiked
                        targetUsername = reply.user
                        targetText = reply.text
                        targetPostId = reply.postId.ifBlank { comment.postId.ifBlank { targetPostId } }
                        reply.copy(
                            isLiked = next,
                            likes = (reply.likes + if (next) 1 else -1).coerceAtLeast(0)
                        )
                    } else {
                        reply
                    }
                }
                if (updatedReplies != comment.replies) comment.copy(replies = updatedReplies) else comment
            }
        }
        if (!found) return

        _uiState.value = _uiState.value.copy(comments = updated)
        viewModelScope.launch {
            if (runCatching { postRepository.toggleCommentLike(commentId, next) }.getOrDefault(false)) {
                if (next && targetUsername.isNotBlank() && !isMe(targetUsername)) {
                    supabaseService.recordActivity(
                        recipientUsername = targetUsername,
                        action = "liked your comment",
                        category = NotificationFilter.LIKES,
                        targetPostId = targetPostId.takeIf { it.isNotBlank() },
                        previewText = targetText,
                        targetType = "POST"
                    )
                }
            } else {
                _uiState.value = _uiState.value.copy(comments = before)
                showToast("Failed to update comment like.")
            }
        }
    }

    fun reportComment(commentId: String, reason: String) {
        if (commentId.isBlank() || reason.isBlank()) return
        viewModelScope.launch {
            if (postRepository.reportComment(commentId, reason)) {
                showToast("🚨 Comment reported for moderation.")
            } else {
                showToast("Couldn't submit the report. Please try again.")
            }
        }
    }

    /** Mark as read only while the chat is genuinely visible in the foreground. */
    fun setChatUiForeground(isForeground: Boolean) {
        chatUiForeground = isForeground
        val current = _uiState.value
        val partner = current.activeConversationPartner
        if (isForeground && !partner.isNullOrBlank() && current.isOnline &&
            current.chatPrivacySettings.sendReadReceipts &&
            (current.selectedTab == MainTab.MESSAGES || current.isConversationFullScreen)) {
            viewModelScope.launch {
                runCatching { chatRepository.markConversationRead(partner) }
            }
        }
    }

    fun openChatWithUser(username: String, sellerName: String? = null, sellerAvatar: String? = null) {
        val clean = username.trim().removePrefix("@")
        if (clean.isBlank() || clean.equals("null", true)) {
            showToast("This profile can't receive messages.")
            return
        }
        val state = _uiState.value
        val existing = state.conversations.find { it.partnerUsername.equals(clean, true) }
        if (com.blinkng.shared.BlinkGroupRoute.conversationId(clean) != null && existing?.isGroup != true) {
            showToast("This group is no longer available. Refresh Messages.")
            return
        }
        val newChatRoute = navigationEntry(state).copy(
            selectedTab = MainTab.MESSAGES,
            viewingProfile = null,
            viewingProduct = null,
            activeConversationPartner = clean,
            isConversationFullScreen = false
        )
        if (existing != null) {
            _uiState.value = state.copy(
                navigationHistory = pushRoute(state, newChatRoute),
                selectedTab = MainTab.MESSAGES,
                viewingProfile = null,
                viewingProduct = null,
                conversations = state.conversations.map {
                    if (it.partnerUsername.equals(clean, true)) {
                        it.copy(unreadCount = 0, isMarkedUnread = false)
                    } else it
                },
                activeConversationPartner = clean,
                isConversationFullScreen = false
            )
            persistUiPreferences()
            viewModelScope.launch {
                if (_uiState.value.isOnline && existing.id.isNotBlank() && !existing.id.startsWith("local_")) {
                    runCatching { chatRepository.setConversationMarkedUnread(existing.id, false) }
                    loadConversationHistory(existing.id, clean, older = false)
                }
            }
            return
        }

        _uiState.value = state.copy(
            navigationHistory = pushRoute(state, newChatRoute),
            selectedTab = MainTab.MESSAGES,
            viewingProfile = null,
            viewingProduct = null,
            activeConversationPartner = clean,
            isConversationFullScreen = false
        )
        persistUiPreferences()

        viewModelScope.launch {
            val profile = supabaseService.fetchProfileByUsername(clean)
            if (profile == null) {
                if (_uiState.value.activeConversationPartner.equals(clean, true)) {
                    _uiState.value = _uiState.value.copy(
                        activeConversationPartner = null,
                        isConversationFullScreen = false
                    )
                }
                showToast("User @$clean wasn't found.")
                return@launch
            }
            val latest = _uiState.value
            val convo = ChatConversation(
                id = "local_${UUID.randomUUID()}",
                partnerUsername = profile.username,
                partnerId = profile.id,
                partnerName = sellerName ?: profile.fullName.ifBlank { profile.username },
                partnerAvatar = sellerAvatar ?: profile.avatarUrl,
                isOnline = profile.onlineNow,
                lastMessageTime = "New",
                messages = mutableListOf()
            )
            _uiState.value = latest.copy(
                selectedTab = MainTab.MESSAGES,
                viewingProfile = null,
                viewingProduct = null,
                conversations = listOf(convo) + latest.conversations.filterNot {
                    it.partnerUsername.equals(profile.username, true)
                },
                activeConversationPartner = profile.username,
                isConversationFullScreen = false
            )
            persistUiPreferences()
            persistConversations()
            // CHAT_OPEN_HISTORY_EDGE_V1: every chat entry path resolves an existing server chat
            // and hydrates its latest 50 messages, even if summaries have not synced yet.
            if (_uiState.value.isOnline) {
                loadConversationHistory(convo.id, profile.username, older = false)
            }
        }
    }
    /** Refreshes the authenticated inbox and opens a newly created group only after the
     * server confirms that the current account is an active group participant.
     */
    fun openGroupConversation(conversationId: String) {
        val groupRoute = runCatching { com.blinkng.shared.BlinkGroupRoute.key(conversationId) }
            .getOrElse {
                showToast("The new group could not be opened. Refresh Messages and try again.")
                return
            }
        val accountId = _uiState.value.myProfile.id
        if (!_uiState.value.isOnline) {
            showToast("Connect to the internet to open this group.")
            return
        }
        viewModelScope.launch {
            val fresh = try {
                chatRepository.fetchConversations()
            } catch (cause: Exception) {
                Log.w(TAG, "New group refresh failed", cause)
                showToast("The group was created, but Messages could not refresh. Pull to refresh.")
                return@launch
            }
            if (_uiState.value.myProfile.id != accountId) return@launch
            val current = _uiState.value
            val merged = mergeConversationSummaries(fresh, current.conversations)
            val group = merged.firstOrNull { it.id == conversationId && it.isGroup }
            if (group == null || !group.partnerUsername.equals(groupRoute, true)) {
                _uiState.value = current.copy(
                    conversations = merged,
                    isConversationsLoading = false
                )
                persistConversations()
                showToast("Group created. It will appear after membership sync completes.")
                return@launch
            }
            val destination = navigationEntry(current).copy(
                selectedTab = MainTab.MESSAGES,
                viewingProfile = null,
                viewingProduct = null,
                activeConversationPartner = group.partnerUsername,
                isConversationFullScreen = false
            )
            _uiState.value = current.copy(
                navigationHistory = pushRoute(current, destination),
                selectedTab = MainTab.MESSAGES,
                viewingProfile = null,
                viewingProduct = null,
                conversations = merged,
                activeConversationPartner = group.partnerUsername,
                isConversationFullScreen = false
            )
            persistUiPreferences()
            persistConversations()
            loadConversationHistory(group.id, group.partnerUsername, older = false)
        }
    }

    fun loadOlderMessages(partnerUsername: String) {
        val conversation = _uiState.value.conversations.firstOrNull {
            it.partnerUsername.equals(partnerUsername, true)
        } ?: return
        viewModelScope.launch {
            loadConversationHistory(conversation.id, conversation.partnerUsername, older = true)
        }
    }

    private suspend fun loadConversationHistory(
        conversationId: String,
        partnerUsername: String,
        older: Boolean
    ) {
        if (conversationId.isBlank()) return

        var resolvedConversationId = conversationId
        if (resolvedConversationId.startsWith("local_") && _uiState.value.isOnline) {
            val server = runCatching { chatRepository.fetchConversations() }.getOrDefault(emptyList())
                .firstOrNull { it.partnerUsername.equals(partnerUsername, true) }
            if (server != null && server.id.isNotBlank() && !server.id.startsWith("local_")) {
                withContext(Dispatchers.Main) {
                    val latest = _uiState.value
                    val conversations = latest.conversations.toMutableList()
                    val index = conversations.indexOfFirst { it.partnerUsername.equals(partnerUsername, true) }
                    if (index >= 0) {
                        val local = conversations[index]
                        conversations[index] = server.copy(
                            messages = local.messages.toMutableList(),
                            isMuted = local.isMuted
                        )
                        val historyMap = latest.messageHistoryHasMore.toMutableMap().apply {
                            remove(local.id)
                            put(server.id, get(server.id) ?: true)
                        }
                        _uiState.value = latest.copy(
                            conversations = conversations,
                            messageHistoryHasMore = historyMap
                        )
                    }
                }
                persistConversationsNow()
                resolvedConversationId = server.id
            } else {
                return
            }
        }
        if (resolvedConversationId.startsWith("local_")) return

        val state = _uiState.value
        val current = state.conversations.firstOrNull {
            it.id == resolvedConversationId || it.partnerUsername.equals(partnerUsername, true)
        } ?: return
        if (older && state.loadingOlderConversationId == resolvedConversationId) return
        if (!older && state.loadingInitialConversationId == resolvedConversationId) return

        val oldest = current.messages
            .filter { it.rawTimestamp.isNotBlank() && !it.id.startsWith("temp_") }
            .minWithOrNull(compareBy<ChatMessage> { it.rawTimestamp }.thenBy { it.id })
        val beforeAt = if (older) oldest?.rawTimestamp else null
        val beforeId = if (older) oldest?.id else null

        _uiState.value = if (older) {
            state.copy(loadingOlderConversationId = resolvedConversationId)
        } else {
            state.copy(loadingInitialConversationId = resolvedConversationId)
        }

        try {
            val page = MessageMediaService.hydrateMessagePage(
                chatRepository.fetchMessagePage(
                    conversationId = resolvedConversationId,
                    beforeCreatedAt = beforeAt,
                    beforeId = beforeId,
                    limit = 50
                )
            )

            withContext(Dispatchers.Main) {
                val latest = _uiState.value
                val conversations = latest.conversations.toMutableList()
                val index = conversations.indexOfFirst {
                    it.id == resolvedConversationId || it.partnerUsername.equals(partnerUsername, true)
                }
                if (index >= 0) {
                    val old = conversations[index]
                    val merged = LinkedHashMap<String, ChatMessage>()
                    old.messages.forEach { message ->
                        val key = message.id.ifBlank { "local:${message.rawTimestamp}:${message.text}" }
                        merged[key] = message
                    }
                    // Server rows win for matching IDs so delivery/read status is refreshed.
                    page.forEach { message ->
                        val key = message.id.ifBlank { "server:${message.rawTimestamp}:${message.text}" }
                        val cached = merged[key]
                        merged[key] = message.copy(
                            conversationId = resolvedConversationId,
                            status = cached?.let { strongestReceipt(it.status, message.status) }
                                ?: message.status,
                            isRead = message.isRead || cached?.isRead == true
                        )
                    }
                    val messages = merged.values
                        .sortedWith(chatMessageComparator)
                        .toMutableList()
                    val newest = messages.lastOrNull()
                    conversations[index] = old.copy(
                        id = resolvedConversationId,
                        messages = messages,
                        lastMessage = newest?.text ?: old.lastMessage,
                        lastMessageTime = newest?.timestamp ?: old.lastMessageTime,
                        lastMessageRawTime = newest?.rawTimestamp ?: old.lastMessageRawTime
                    )
                    _uiState.value = latest.copy(
                        conversations = conversations,
                        messageHistoryHasMore = latest.messageHistoryHasMore + (resolvedConversationId to (page.size >= 50))
                    )
                }
            }

            // Make the merged page durable before acknowledging it to the server.
            persistConversationsNow()
            runCatching { chatRepository.ackPendingDeliveries() }
            // Read only after this chat is actively visible, never merely hydrated.
            if (!older && chatUiForeground &&
                _uiState.value.chatPrivacySettings.sendReadReceipts &&
                (_uiState.value.selectedTab == MainTab.MESSAGES || _uiState.value.isConversationFullScreen) &&
                _uiState.value.activeConversationPartner.equals(partnerUsername, ignoreCase = true)) {
                runCatching { chatRepository.markConversationRead(partnerUsername) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Message history hydration failed for @$partnerUsername", e)
        } finally {
            val latest = _uiState.value
            _uiState.value = if (older) {
                latest.copy(loadingOlderConversationId = null)
            } else {
                latest.copy(loadingInitialConversationId = null)
            }
        }
    }

    fun setConversationFullScreen(fullScreen: Boolean) {
        val state = _uiState.value
        if (state.activeConversationPartner == null && fullScreen) return
        _uiState.value = state.copy(isConversationFullScreen = fullScreen)
    }

    fun closeConversation() {
        if (_uiState.value.activeConversationPartner == null || !navigateBackInHistory()) {
            _uiState.value = _uiState.value.copy(
                activeConversationPartner = null, isConversationFullScreen = false
            )
        }
    }

    fun updateChatPrivacySettings(settings: ChatPrivacySettings) {
        val before = _uiState.value.chatPrivacySettings
        val ownerId = supabaseService.getCurrentUserId().orEmpty()
        val previousPreview = NotificationPreferenceStore.chatPreviewMode(appContext)
        _uiState.value = _uiState.value.copy(chatPrivacySettings = settings)
        // Restrictive choices take effect immediately. A less private choice is
        // not used by notifications until the server confirms its successful save.
        if (ownerId.isNotBlank() &&
            ChatNotificationPreviewPolicy.disclosureRank(settings.notificationPreview) <=
            ChatNotificationPreviewPolicy.disclosureRank(previousPreview)
        ) {
            NotificationPreferenceStore.rememberChatPreviewMode(
                appContext, ownerId, settings.notificationPreview
            )
        }
        viewModelScope.launch {
            chatPrivacySaveMutex.withLock {
                val saved = runCatching { chatRepository.updateChatPrivacySettings(settings) }
                    .getOrDefault(false)
                if (supabaseService.getCurrentUserId() != ownerId) return@withLock
                // Rapid privacy edits must not reapply an older choice over the
                // user's newest selected setting.
                if (_uiState.value.chatPrivacySettings != settings) return@withLock
                if (saved) {
                    NotificationPreferenceStore.rememberChatPreviewMode(
                        appContext, ownerId, settings.notificationPreview
                    )
                } else {
                    _uiState.value = _uiState.value.copy(chatPrivacySettings = before)
                    NotificationPreferenceStore.rememberChatPreviewMode(
                        appContext, ownerId, previousPreview
                    )
                    showToast("Couldn't update message privacy.")
                }
            }
        }
    }

    fun updateChatPresence(partnerUsername: String, state: String) {
        val privacy = _uiState.value.chatPrivacySettings
        when (state.lowercase()) {
            "typing" -> if (!privacy.showTyping) return
            "recording" -> if (!privacy.showRecording) return
            "online" -> if (!privacy.showOnline) return
        }
        val cleanPartner = partnerUsername.trim().removePrefix("@")
        val conversation = _uiState.value.conversations.firstOrNull {
            it.partnerUsername.equals(cleanPartner, true)
        } ?: return
        if (conversation.id.isBlank() || conversation.id.startsWith("local_")) return
        val deviceId = android.provider.Settings.Secure.getString(
            appContext.contentResolver,
            android.provider.Settings.Secure.ANDROID_ID
        ).orEmpty().ifBlank { "blink-android" }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                chatRepository.updateConversationPresence(
                    conversationId = conversation.id,
                    deviceId = deviceId,
                    state = state,
                    ttlSeconds = if (state == "typing" || state == "recording") 12 else 30
                )
            }.onFailure { Log.w(TAG, "Chat presence update failed", it) }
        }
    }

    private fun scheduleTextOutboxWorker(ownerId: String, username: String) {
        if (ownerId.isBlank() || username.isBlank() || ownerId == "local_user") return
        val request = OneTimeWorkRequestBuilder<BlinkTextOutboxWorker>()
            .setConstraints(Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30L, TimeUnit.SECONDS)
            .setInputData(workDataOf("ownerId" to ownerId, "ownerUsername" to username))
            .addTag("blink_text_outbox").build()
        WorkManager.getInstance(appContext).enqueueUniqueWork(
            "blink_text_outbox_$ownerId", ExistingWorkPolicy.APPEND_OR_REPLACE, request
        )
    }

    fun sendMessage(
        partnerUsername: String,
        text: String,
        isFromMe: Boolean = true,
        replyToMessageId: String? = null
    ) {
        val cleanText = text.trim()
        val cleanPartner = partnerUsername.trim().removePrefix("@")
        if (cleanText.isBlank() || cleanPartner.isBlank()) return

        val group = _uiState.value.conversations.firstOrNull {
            it.partnerUsername == cleanPartner && it.isGroup
        }
        if (group != null) {
            val senderId = supabaseService.getCurrentUserId()
            if (senderId.isNullOrBlank()) {
                showToast("Sign in again to send group messages.")
                return
            }
            val tempId = "temp_group_${UUID.randomUUID()}"
            appendMessageToState(cleanPartner, ChatMessage(
                id = tempId,
                conversationId = group.id,
                senderId = senderId,
                receiverUsername = cleanPartner,
                text = cleanText,
                timestamp = "Sending…",
                rawTimestamp = Instant.now().toString(),
                isFromMe = true,
                isRead = false,
                status = MessageStatus.SENDING,
                replyToMessageId = replyToMessageId
            ))
            viewModelScope.launch(Dispatchers.IO) {
                offlineContentStore.enqueueMessage(tempId, cleanPartner, cleanText, replyToMessageId)
                scheduleTextOutboxWorker(senderId, offlineContentStore.cachedOwnerUsername())
                if (!_uiState.value.isOnline) return@launch
                if (!activeOutboxIds.add(tempId)) return@launch
                try {
                    chatRepository.sendGroupMessage(
                        group.id,
                        cleanText,
                        tempId.removePrefix("temp_group_"),
                        replyToMessageId
                    ).fold(
                        onSuccess = { confirmed ->
                            withContext(Dispatchers.Main) {
                                replaceMessageInState(cleanPartner, tempId, confirmed)
                            }
                            persistConversationsNow()
                            offlineContentStore.deleteOutbox(tempId)
                            chatRepository.triggerMessagePushBestEffort(confirmed.id)
                        },
                        onFailure = { failure ->
                            withContext(Dispatchers.Main) {
                                updateMessageStatusInState(cleanPartner, tempId, MessageStatus.FAILED)
                            }
                            // WorkManager independently retries the exact same client UUID.
                            Log.w(TAG, "Queued failed group message for safe automatic retry", failure)
                        }
                    )
                } finally { activeOutboxIds.remove(tempId) }
            }
            return
        }
        // Never interpret synthetic group IDs as usernames, even if local
        // conversation history has not hydrated from the database yet.
        if (com.blinkng.shared.BlinkGroupRoute.conversationId(cleanPartner) != null) {
            showToast("Refresh your group list before sending.")
            return
        }

        val uid = supabaseService.getCurrentUserId() ?: "local_user"
        val currentUsername = supabaseService.getCurrentUsername()
            ?: _uiState.value.myProfile.username.ifBlank { "you" }
        val tempId = "temp_${UUID.randomUUID()}"
        val currentConversationId = _uiState.value.conversations
            .firstOrNull { it.partnerUsername.equals(cleanPartner, true) }
            ?.id
            ?.takeUnless { it.startsWith("local_") }
        val optimistic = ChatMessage(
            id = tempId,
            conversationId = currentConversationId,
            senderId = uid,
            senderUsername = currentUsername,
            receiverUsername = cleanPartner,
            text = cleanText,
            rawTimestamp = java.time.Instant.now().toString(),
            timestamp = "Sending...",
            isFromMe = isFromMe,
            isRead = false,
            status = MessageStatus.SENDING,
            replyToMessageId = replyToMessageId
        )
        if (!replyToMessageId.isNullOrBlank()) pendingReplyTargets[tempId] = replyToMessageId
        appendMessageToState(cleanPartner, optimistic)

        viewModelScope.launch(Dispatchers.IO) {
            offlineContentStore.enqueueMessage(tempId, cleanPartner, cleanText, replyToMessageId)
            scheduleTextOutboxWorker(uid, offlineContentStore.cachedOwnerUsername())
            if (!_uiState.value.isOnline) return@launch // stays queued; outbox worker sends it
            if (!activeOutboxIds.add(tempId)) return@launch
            try {
                chatRepository.sendMessage(cleanPartner, cleanText, replyToMessageId,
                    tempId.removePrefix("temp_")).fold(
                    onSuccess = { serverMsg ->
                        withContext(Dispatchers.Main) {
                            replaceMessageInState(
                                cleanPartner,
                                tempId,
                                serverMsg.copy(receiverUsername = cleanPartner, status = MessageStatus.SENT)
                            )
                        }
                        // Confirmed server identity must reach Room before the outbox row is removed.
                        persistConversationsNow()
                        offlineContentStore.deleteOutbox(tempId)
                        pendingReplyTargets.remove(tempId)
                        chatRepository.triggerMessagePushBestEffort(serverMsg.id)
                    },
                    onFailure = { error ->
                        withContext(Dispatchers.Main) {
                            updateMessageStatusInState(cleanPartner, tempId, MessageStatus.FAILED)
                            showToast("Message couldn't be sent. It will retry when you're online.")
                        }
                    }
                )
            } finally {
                activeOutboxIds.remove(tempId)
            }
        }
    }

    /**
     * One-time images are posted ONLY to the verified private Edge Function.
     * They must never fall back to an ordinary signed-url attachment.
     */
    private fun updateAttachmentProgressInState(partnerUsername: String, messageId: String, percent: Int) {
        _uiState.update { state ->
            state.copy(conversations = state.conversations.map { conversation ->
                if (!conversation.partnerUsername.equals(partnerUsername, true)) conversation
                else conversation.copy(messages = conversation.messages.map { message ->
                    if (message.id == messageId && message.status == MessageStatus.SENDING)
                        message.copy(uploadProgress = percent.coerceIn(0, 100))
                    else message
                }.toMutableList())
            })
        }
    }


    fun sendViewOncePicture(
        partnerUsername: String,
        uri: Uri,
        caption: String = "",
        quality: com.blinkng.shared.BlinkChatImageQuality =
            com.blinkng.shared.BlinkChatImageQuality.STANDARD
    ) {
        val partner = partnerUsername.trim().removePrefix("@")
        val owner = supabaseService.getCurrentUserId().orEmpty()
        val conversationId = _uiState.value.conversations
            .firstOrNull { it.partnerUsername.equals(partner, ignoreCase = true) }
            ?.id?.takeUnless { it.startsWith("local_") }
        if (partner.isBlank() || owner.isBlank() || conversationId.isNullOrBlank()) {
            showToast("Open an existing conversation to send a private picture.")
            return
        }
        val messageId = UUID.randomUUID().toString()
        val tempId = "temp_view_once_$messageId"
        appendMessageToState(
            partner,
            ChatMessage(
                id = tempId,
                conversationId = conversationId,
                senderId = owner,
                receiverUsername = partner,
                text = caption.take(1024).ifBlank { "View once photo" },
                timestamp = "Sending…",
                rawTimestamp = java.time.Instant.now().toString(),
                isFromMe = true,
                isRead = false,
                status = MessageStatus.SENDING,
                messageType = "image",
                imageViewOnce = true
            )
        )
        viewModelScope.launch(Dispatchers.IO) {
            MessageMediaService.sendViewOncePicture(
                appContext, conversationId, uri, caption, quality, messageId
            ).fold(
                onSuccess = { message ->
                    if (supabaseService.getCurrentUserId() != owner) return@fold
                    withContext(Dispatchers.Main) {
                        replaceMessageInState(
                            partner, tempId, message.copy(receiverUsername = partner)
                        )
                    }
                    persistConversationsNow()
                    chatRepository.triggerMessagePushBestEffort(message.id)
                },
                onFailure = {
                    if (supabaseService.getCurrentUserId() != owner) return@fold
                    withContext(Dispatchers.Main) {
                        updateMessageStatusInState(partner, tempId, MessageStatus.FAILED)
                        showToast("View-once photo couldn't be sent. No ordinary photo was shared.")
                    }
                }
            )
        }
    }

    fun sendAttachmentMessage(
        partnerUsername: String,
        uri: Uri,
        kind: BlinkChatAttachmentKind,
        durationMs: Long = 0L,
        caption: String = "",
        imageQuality: BlinkChatImageQuality = BlinkChatImageQuality.STANDARD,
        album: BlinkChatPhotoAlbum = BlinkChatPhotoAlbum.single()
    ) {
        val partner = partnerUsername.trim().removePrefix("@")
        if (partner.isBlank()) return
        val tempId = "temp_attachment_${UUID.randomUUID()}"
        val senderId = supabaseService.getCurrentUserId().orEmpty()
        if (senderId.isBlank()) { showToast("Sign in before sharing a file."); return }
        pendingAttachments[tempId] = PendingAttachment(uri, kind, durationMs, senderId, caption.trim().take(1024), imageQuality, album)
        val currentConversation = _uiState.value.conversations
            .firstOrNull { it.partnerUsername.equals(partner, true) }
            ?.id?.takeUnless { it.startsWith("local_") }
        appendMessageToState(partner, ChatMessage(
            id = tempId,
            conversationId = currentConversation,
            senderId = supabaseService.getCurrentUserId().orEmpty(),
            receiverUsername = partner,
            text = if (kind == BlinkChatAttachmentKind.IMAGE && caption.isNotBlank()) caption.trim().take(1024)
                else if (kind == BlinkChatAttachmentKind.DOCUMENT) "Document" else kind.title,
            isFromMe = true,
            timestamp = "Sending...",
            rawTimestamp = java.time.Instant.now().toString(),
            isRead = false,
            isVoiceNote = kind == BlinkChatAttachmentKind.VOICE,
            attachedImageUrl = uri.toString().takeIf { kind == BlinkChatAttachmentKind.IMAGE },
            attachedVideoUrl = uri.toString().takeIf { kind == BlinkChatAttachmentKind.VIDEO },
            messageType = kind.wireType,
            imageAlbumId = album.id.takeIf {
                (kind == BlinkChatAttachmentKind.IMAGE ||
                    kind == BlinkChatAttachmentKind.VIDEO) && album.grouped
            },
            imageAlbumPosition = if (album.grouped) album.position else 0,
            imageAlbumSize = if (album.grouped) album.size else 1,
            uploadProgress = 0,
            status = MessageStatus.SENDING
        ))
        dispatchAttachment(partner, tempId)
    }

    /** Only delete captures or editor/forward copies created inside BLINK's own cache. */
    private fun cleanupPrivatePictureSource(uri: Uri) {
        if (uri.scheme != "file") return
        val photo = java.io.File(uri.path.orEmpty())
        val allowed = (photo.parentFile == appContext.cacheDir &&
            (photo.name.startsWith("blink-forward-") ||
                photo.name.startsWith("blink-edited-"))) ||
            (photo.parentFile?.name == "blink-camera" &&
                photo.parentFile?.parentFile == appContext.cacheDir &&
                photo.name.startsWith("blink-camera-"))
        if (allowed) runCatching { photo.delete() }
    }

    /** Restore the original message ID and private local file after process restart,
     * so manual retry/cancel can refer to the same server-side idempotency key. */
    private fun restoreDurablePictureDrafts() {
        val currentUserId = supabaseService.getCurrentUserId().orEmpty()
        if (currentUserId.isBlank()) return
        val directory = java.io.File(appContext.filesDir, "blink-chat-image-outbox")
        directory.listFiles()?.filter { it.name.endsWith(".pending") }?.forEach { marker ->
            runCatching {
                val obj = JSONObject(marker.readText())
                val uid = obj.optString("ownerId")
                if (uid != currentUserId) return@runCatching
                val id = UUID.fromString(obj.getString("messageId")).toString()
                val imageFile = java.io.File(directory, obj.getString("filename"))
                if (imageFile.canonicalFile.parentFile != directory.canonicalFile ||
                    !imageFile.isFile || !imageFile.name.startsWith("$id.")) return@runCatching
                val kind = runCatching {
                    BlinkChatImageQuality.valueOf(obj.optString("imageQuality"))
                }.getOrDefault(BlinkChatImageQuality.STANDARD)
                pendingAttachments["temp_attachment_$id"] = PendingAttachment(
                    Uri.fromFile(imageFile), BlinkChatAttachmentKind.IMAGE, 0L, uid,
                    obj.optString("caption").take(1024), kind,
                    runCatching {
                        val albumId = obj.optString("albumId")
                        if (albumId.isBlank()) BlinkChatPhotoAlbum.single()
                        else BlinkChatPhotoAlbum.of(
                            albumId, obj.optInt("albumPosition"), obj.optInt("albumSize")
                        )
                    }.getOrDefault(BlinkChatPhotoAlbum.single())
                )
            }.onFailure { Log.w(TAG, "Skipped invalid local picture draft", it) }
        }
    }

    /** Restore durable non-image attachment metadata so cancel/retry still works after restart. */
    private fun restoreDurableAttachmentDrafts() {
        val currentUserId = supabaseService.getCurrentUserId().orEmpty()
        if (currentUserId.isBlank()) return
        val directory = java.io.File(appContext.filesDir, "blink-chat-attachment-outbox")
        directory.listFiles()?.filter { it.name.endsWith(".pending") }?.forEach { marker ->
            runCatching {
                val obj = JSONObject(marker.readText())
                val owner = obj.optString("ownerId")
                if (owner != currentUserId) return@runCatching
                val id = UUID.fromString(obj.getString("messageId")).toString()
                val file = java.io.File(directory, obj.getString("filename"))
                if (file.canonicalFile.parentFile != directory.canonicalFile ||
                    !file.isFile || !file.name.startsWith("$id.")) return@runCatching
                val kind = BlinkChatAttachmentKind.valueOf(obj.getString("kind"))
                if (kind == BlinkChatAttachmentKind.IMAGE) return@runCatching
                val album = runCatching {
                    val albumId = obj.optString("albumId")
                    if (albumId.isBlank()) BlinkChatPhotoAlbum.single()
                    else BlinkChatPhotoAlbum.of(albumId, obj.optInt("albumPosition"), obj.optInt("albumSize"))
                }.getOrDefault(BlinkChatPhotoAlbum.single())
                pendingAttachments["temp_attachment_$id"] = PendingAttachment(
                    Uri.fromFile(file), kind, obj.optLong("durationMs"), owner,
                    obj.optString("caption").take(1024), BlinkChatImageQuality.STANDARD, album
                )
            }.onFailure { Log.w(TAG, "Skipped invalid local attachment draft", it) }
        }
    }

    /** Restore durable non-image attachment metadata so cancel/retry still works after restart. */
    private fun enqueueImageAttachment(partner: String, tempId: String, pending: PendingAttachment) {
        viewModelScope.launch(Dispatchers.IO) {
            val messageId = tempId.removePrefix("temp_attachment_")
            try {
                val outbox = java.io.File(appContext.filesDir, "blink-chat-image-outbox")
                    .apply { mkdirs() }
                val durableFile = BoundedMessageAttachment.open(
                    appContext, pending.uri, BlinkChatAttachmentKind.IMAGE
                ).use { stage ->
                    val file = java.io.File(outbox, "$messageId.${stage.extension}")
                    stage.file.copyTo(file, overwrite = true)
                    file
                }
                if (cancelledImageUploads.contains(tempId)) {
                    durableFile.delete()
                    return@launch
                }
                // Replace the picker URI with our app-private durable copy so queued
                // previews remain readable after the system revokes document grants.
                withContext(Dispatchers.Main) {
                    val current = _uiState.value
                    _uiState.value = current.copy(conversations = current.conversations.map { conversation ->
                        if (!conversation.partnerUsername.equals(partner, true)) conversation
                        else conversation.copy(messages = conversation.messages.map { message ->
                            if (message.id == tempId && message.status == MessageStatus.SENDING)
                                message.copy(attachedImageUrl = Uri.fromFile(durableFile).toString())
                            else message
                        }.toMutableList())
                    })
                    persistConversations()
                }
                val record = java.io.File(outbox, "$messageId.pending")
                val json = JSONObject()
                    .put("messageId", messageId)
                    .put("ownerId", pending.ownerId)
                    .put("partner", partner)
                    .put("caption", pending.caption)
                    .put("imageQuality", pending.imageQuality.name)
                    .put("filename", durableFile.name)
                    .put("albumId", pending.album.id ?: "")
                    .put("albumPosition", pending.album.position)
                    .put("albumSize", pending.album.size)
                val writing = java.io.File(outbox, "$messageId.pending.tmp")
                writing.writeText(json.toString())
                check(writing.renameTo(record)) { "Could not persist picture upload." }
                val request = OneTimeWorkRequestBuilder<BlinkChatImageUploadWorker>()
                    .setConstraints(Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
                    .setInputData(workDataOf(
                        "ownerId" to pending.ownerId,
                        "partner" to partner,
                        "messageId" to messageId,
                        "filename" to durableFile.name,
                        "caption" to pending.caption,
                        "imageQuality" to pending.imageQuality.name,
                        "albumId" to (pending.album.id ?: ""),
                        "albumPosition" to pending.album.position,
                        "albumSize" to pending.album.size
                    ))
                    .addTag("blink_chat_picture").build()
                WorkManager.getInstance(appContext).enqueueUniqueWork(
                    "blink_chat_image_$messageId", ExistingWorkPolicy.KEEP, request
                )
                withContext(Dispatchers.Main) {
                    val workManager = WorkManager.getInstance(appContext)
                    val source = workManager.getWorkInfoByIdLiveData(request.id)
                    val observer = object : Observer<WorkInfo?> {
                        override fun onChanged(info: WorkInfo?) {
                            if (info == null) return
                            if (cancelledImageUploads.contains(tempId)) {
                                source.removeObserver(this)
                                chatImageObservers.removeAll { it.first === source && it.second === this }
                                return
                            }
                            if (supabaseService.getCurrentUserId() == pending.ownerId) {
                                updateAttachmentProgressInState(
                                    partner, tempId, info.progress.getInt("progress", 0)
                                )
                            }
                            if (!info.state.isFinished) return
                            source.removeObserver(this)
                            chatImageObservers.removeAll { it.first === source && it.second === this }
                            if (supabaseService.getCurrentUserId() != pending.ownerId) return
                            if (info.state == WorkInfo.State.SUCCEEDED) {
                                pendingAttachments.remove(tempId)
                                cleanupPrivatePictureSource(pending.uri)
                                viewModelScope.launch(Dispatchers.IO) {
                                    val remoteId = info.outputData.getString("serverMessageId")
                                    val remote = runCatching {
                                        val conversationId = chatRepository.fetchConversations()
                                            .firstOrNull { it.partnerUsername.equals(partner, true) }
                                            ?.id.orEmpty()
                                        chatRepository.fetchMessagePage(conversationId)
                                            .firstOrNull { it.id == remoteId }
                                    }.getOrNull()
                                    withContext(Dispatchers.Main) {
                                        if (remote != null) replaceMessageInState(partner, tempId, remote)
                                        else {
                                            updateMessageStatusInState(partner, tempId, MessageStatus.SENT)
                                            fetchSupabaseData()
                                        }
                                    }
                                }
                            } else {
                                updateMessageStatusInState(partner, tempId, MessageStatus.FAILED)
                                showToast("Picture wasn't sent. Tap to retry.")
                            }
                        }
                    }
                    chatImageObservers.add(source to observer)
                    source.observeForever(observer)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    updateMessageStatusInState(partner, tempId, MessageStatus.FAILED)
                    showToast(e.message ?: "Could not queue picture. Tap to retry.")
                }
            }
        }
    }

    private fun enqueueDurableNonImageAttachment(
        partner: String, tempId: String, pending: PendingAttachment
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val messageId = tempId.removePrefix("temp_attachment_")
            try {
                val outbox = java.io.File(appContext.filesDir, "blink-chat-attachment-outbox")
                    .apply { mkdirs() }
                val durableFile = BoundedMessageAttachment.open(
                    appContext, pending.uri, pending.kind
                ).use { staged ->
                    java.io.File(outbox, "$messageId.${staged.extension}").also { file ->
                        staged.file.copyTo(file, overwrite = true)
                    }
                }
                if (cancelledImageUploads.contains(tempId)) {
                    durableFile.delete()
                    return@launch
                }
                withContext(Dispatchers.Main) {
                    val current = _uiState.value
                    _uiState.value = current.copy(conversations = current.conversations.map { conversation ->
                        if (!conversation.partnerUsername.equals(partner, true)) conversation
                        else conversation.copy(messages = conversation.messages.map { message ->
                            if (message.id == tempId && message.status == MessageStatus.SENDING) {
                                message.copy(
                                    localAttachmentUri = Uri.fromFile(durableFile).toString(),
                                    attachedVideoUrl = Uri.fromFile(durableFile).toString()
                                        .takeIf { pending.kind == BlinkChatAttachmentKind.VIDEO },
                                    attachedAudioUrl = Uri.fromFile(durableFile).toString()
                                        .takeIf { pending.kind == BlinkChatAttachmentKind.VOICE },
                                    voiceAudioUrl = Uri.fromFile(durableFile).toString()
                                        .takeIf { pending.kind == BlinkChatAttachmentKind.VOICE },
                                    attachedDocumentUrl = Uri.fromFile(durableFile).toString()
                                        .takeIf { pending.kind == BlinkChatAttachmentKind.DOCUMENT }
                                )
                            } else message
                        }.toMutableList())
                    })
                    persistConversations()
                }
                val record = java.io.File(outbox, "$messageId.pending")
                val json = JSONObject()
                    .put("messageId", messageId)
                    .put("ownerId", pending.ownerId)
                    .put("partner", partner)
                    .put("filename", durableFile.name)
                    .put("kind", pending.kind.name)
                    .put("durationMs", pending.durationMs)
                    .put("caption", pending.caption)
                    .put("albumId", pending.album.id ?: "")
                    .put("albumPosition", pending.album.position)
                    .put("albumSize", pending.album.size)
                val writing = java.io.File(outbox, "$messageId.pending.tmp")
                writing.writeText(json.toString())
                check(writing.renameTo(record)) { "Could not persist attachment upload." }
                val request = OneTimeWorkRequestBuilder<BlinkChatAttachmentUploadWorker>()
                    .setConstraints(Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
                    .setInputData(workDataOf(
                        "ownerId" to pending.ownerId,
                        "partner" to partner,
                        "messageId" to messageId,
                        "filename" to durableFile.name,
                        "kind" to pending.kind.name,
                        "durationMs" to pending.durationMs,
                        "caption" to pending.caption,
                        "albumId" to (pending.album.id ?: ""),
                        "albumPosition" to pending.album.position,
                        "albumSize" to pending.album.size
                    ))
                    .addTag("blink_chat_attachment").build()
                WorkManager.getInstance(appContext).enqueueUniqueWork(
                    "blink_chat_attachment_$messageId", ExistingWorkPolicy.KEEP, request
                )
                withContext(Dispatchers.Main) {
                    val workManager = WorkManager.getInstance(appContext)
                    val source = workManager.getWorkInfoByIdLiveData(request.id)
                    val observer = object : Observer<WorkInfo?> {
                        override fun onChanged(info: WorkInfo?) {
                            if (info == null) return
                            if (supabaseService.getCurrentUserId() != pending.ownerId) {
                                source.removeObserver(this)
                                chatImageObservers.removeAll { it.first === source && it.second === this }
                                return
                            }
                            if (info.progress.getInt("progress", 0) > 0) {
                                updateAttachmentProgressInState(
                                    partner, tempId, info.progress.getInt("progress", 0)
                                )
                            }
                            if (!info.state.isFinished) return
                            source.removeObserver(this)
                            chatImageObservers.removeAll { it.first === source && it.second === this }
                            pendingAttachments.remove(tempId)
                            if (info.state == WorkInfo.State.SUCCEEDED) {
                                cleanupPrivatePictureSource(pending.uri)
                                if (pending.kind == BlinkChatAttachmentKind.VOICE && pending.uri.scheme == "file") {
                                    runCatching {
                                        java.io.File(pending.uri.path.orEmpty()).takeIf {
                                            it.parentFile == appContext.cacheDir && it.name.startsWith("blink-voice-")
                                        }?.delete()
                                    }
                                }
                                updateMessageStatusInState(partner, tempId, MessageStatus.SENT)
                                viewModelScope.launch(Dispatchers.IO) {
                                    runCatching { fetchSupabaseData() }
                                }
                            } else {
                                updateMessageStatusInState(partner, tempId, MessageStatus.FAILED)
                                showToast(info.outputData.getString("error")
                                    ?: "Attachment wasn't sent. Tap to retry.")
                            }
                        }
                    }
                    chatImageObservers.add(source to observer)
                    source.observeForever(observer)
                }
            } catch (failure: Exception) {
                withContext(Dispatchers.Main) {
                    updateMessageStatusInState(partner, tempId, MessageStatus.FAILED)
                    showToast(failure.message ?: "Could not queue attachment. Tap to retry.")
                }
            }
        }
    }

    private fun dispatchAttachment(partner: String, tempId: String) {
        val pending = pendingAttachments[tempId] ?: return
        if (pending.ownerId != supabaseService.getCurrentUserId()) {
            pendingAttachments.remove(tempId)
            showToast("Attachment belongs to a previous account. Choose the file again.")
            return
        }
        if (pending.kind == BlinkChatAttachmentKind.IMAGE) {
            enqueueImageAttachment(partner, tempId, pending)
            return
        }
        enqueueDurableNonImageAttachment(partner, tempId, pending)
    }

    /** Best effort cancellation: remove only the pending local picture and stop its unique job.
     * Never delete or change a confirmed server message from this control. */
    fun cancelAttachmentMessage(partnerUsername: String, message: ChatMessage) {
        restoreDurablePictureDrafts()
        restoreDurableAttachmentDrafts()
        val tempId = message.id
        if (!tempId.startsWith("temp_attachment_") || !message.isFromMe ||
            message.status != MessageStatus.SENDING) return
        val pending = pendingAttachments[tempId] ?: return
        if (pending.ownerId != supabaseService.getCurrentUserId()) return
        // The media uploader polls this cancellation flag between transfer stages;
        // durable image and non-image WorkManager jobs are also cancelled below.
        cancelledImageUploads.add(tempId)
        pendingAttachments.remove(tempId)
        cleanupPrivatePictureSource(pending.uri)
        if (pending.kind == BlinkChatAttachmentKind.VOICE && pending.uri.scheme == "file") {
            runCatching {
                java.io.File(pending.uri.path.orEmpty()).takeIf {
                    it.parentFile == appContext.cacheDir && it.name.startsWith("blink-voice-")
                }?.delete()
            }
        }
        val messageId = tempId.removePrefix("temp_attachment_")
        if (pending.kind == BlinkChatAttachmentKind.IMAGE) {
            java.io.File(appContext.filesDir, "blink-chat-image-outbox")
                .resolve("$messageId.pending").delete()
            WorkManager.getInstance(appContext).cancelUniqueWork("blink_chat_image_$messageId")
            java.io.File(appContext.filesDir, "blink-chat-image-outbox")
                .listFiles()?.filter { it.name.startsWith("$messageId.") }
                ?.forEach { runCatching { it.delete() } }
        } else {
            java.io.File(appContext.filesDir, "blink-chat-attachment-outbox")
                .resolve("$messageId.pending").delete()
            WorkManager.getInstance(appContext).cancelUniqueWork("blink_chat_attachment_$messageId")
            java.io.File(appContext.filesDir, "blink-chat-attachment-outbox")
                .listFiles()?.filter { it.name.startsWith("$messageId.") }
                ?.forEach { runCatching { it.delete() } }
        }
        removePendingAttachmentFromState(partnerUsername, tempId)
    }

    private fun removePendingAttachmentFromState(partnerUsername: String, tempId: String) {
        val state = _uiState.value
        _uiState.value = state.copy(conversations = state.conversations.map { conversation ->
            if (!conversation.partnerUsername.equals(partnerUsername, true)) conversation
            else {
                val remaining = conversation.messages.filterNot { it.id == tempId }
                val latest = remaining.lastOrNull()
                conversation.copy(
                    messages = remaining.toMutableList(),
                    lastMessage = latest?.text.orEmpty(),
                    lastMessageTime = latest?.timestamp.orEmpty(),
                    lastMessageRawTime = latest?.rawTimestamp.orEmpty()
                )
            }
        })
        persistConversations()
    }


    fun sendVideoMessage(partnerUsername: String, uri: Uri) {
        sendAttachmentMessage(partnerUsername, uri, BlinkChatAttachmentKind.VIDEO)
    }

    /** Persistent 2..10-video group; each private video still gets its own id
     * and retries safely through the existing attachment sender. */
    fun sendVideoAlbum(partnerUsername: String, videos: List<Uri>) {
        val picked = videos.take(10)
        if (picked.isEmpty()) return
        val albumId = if (picked.size > 1) UUID.randomUUID().toString() else null
        picked.forEachIndexed { index, uri ->
            sendAttachmentMessage(
                partnerUsername, uri, BlinkChatAttachmentKind.VIDEO,
                album = if (albumId == null) BlinkChatPhotoAlbum.single()
                    else BlinkChatPhotoAlbum.of(albumId, index, picked.size)
            )
        }
    }

    fun sendAttachmentMessage(partnerUsername: String, uri: Uri, kind: String) {
        val normalized = kind.trim().lowercase()
        val attachmentKind = BlinkChatAttachmentKind.entries.firstOrNull {
            it.wireType.equals(normalized, ignoreCase = true)
        } ?: run {
            showToast("This attachment type is not supported.")
            return
        }
        // The typed sender stages an app-private copy and enqueues a unique,
        // network-constrained WorkManager job. Keep this legacy API as an adapter.
        sendAttachmentMessage(partnerUsername, uri, attachmentKind)
    }

    private fun retryAttachmentMessage(partnerUsername: String, failedMessage: ChatMessage) {
        val localUri = failedMessage.localAttachmentUri?.takeIf { it.isNotBlank() } ?: run {
            showToast("Choose the attachment again to resend it.")
            return
        }
        val uri = runCatching { Uri.parse(localUri) }.getOrNull() ?: return
        val kind = BlinkChatAttachmentKind.entries.firstOrNull {
            it.wireType.equals(failedMessage.messageType, ignoreCase = true)
        } ?: run {
            showToast("Choose the attachment again to resend it.")
            return
        }
        val ownerId = supabaseService.getCurrentUserId()
        if (ownerId.isNullOrBlank()) {
            showToast("Sign in again before retrying this attachment.")
            return
        }
        val voiceDurationMs = failedMessage.voiceDuration
            .filter(Char::isDigit).toLongOrNull()?.times(1_000L) ?: 0L
        pendingAttachments[failedMessage.id] = PendingAttachment(
            uri = uri,
            kind = kind,
            durationMs = voiceDurationMs,
            ownerId = ownerId,
            caption = failedMessage.text.take(1024),
            imageQuality = BlinkChatImageQuality.STANDARD,
            album = BlinkChatPhotoAlbum.single()
        )
        updateMessageStatusInState(partnerUsername, failedMessage.id, MessageStatus.SENDING)
        persistConversations()
        dispatchAttachment(partnerUsername.trim().removePrefix("@"), failedMessage.id)
    }

    fun retrySendMessage(partnerUsername: String, failedMessage: ChatMessage) {
        if (failedMessage.id.startsWith("temp_attachment_")) {
            if (!pendingAttachments.containsKey(failedMessage.id)) {
                restoreDurablePictureDrafts()
                restoreDurableAttachmentDrafts()
            }
            if (pendingAttachments.containsKey(failedMessage.id)) {
                updateMessageStatusInState(
                    partnerUsername, failedMessage.id, MessageStatus.SENDING
                )
                dispatchAttachment(partnerUsername, failedMessage.id)
                return
            }
        }
        if (failedMessage.messageType != "text" && !failedMessage.localAttachmentUri.isNullOrBlank()) {
            retryAttachmentMessage(partnerUsername, failedMessage)
            return
        }
        if (failedMessage.text.isBlank()) return
        val retryPartner = partnerUsername.trim().removePrefix("@")
        if (!ChatMessageRetryPolicy.isSafeTextRetry(retryPartner, failedMessage.id)) {
            showToast("Refresh this conversation before retrying this message.")
            return
        }
        updateMessageStatusInState(retryPartner, failedMessage.id, MessageStatus.SENDING)
        persistConversations()
        viewModelScope.launch(Dispatchers.IO) {
            val pending = offlineContentStore.pendingOutbox(100).firstOrNull { it.localId == failedMessage.id }
            failedMessage.replyToMessageId?.takeIf { it.isNotBlank() }?.let { pendingReplyTargets[failedMessage.id] = it }
            if (pending == null) {
                offlineContentStore.enqueueMessage(
                    failedMessage.id,
                    retryPartner,
                    failedMessage.text.trim(),
                    failedMessage.replyToMessageId
                )
            } else {
                offlineContentStore.resetOutbox(failedMessage.id)
            }
            // Re-arm durable delivery even when the previous WorkManager run has finished.
            scheduleTextOutboxWorker(
                supabaseService.getCurrentUserId().orEmpty(),
                offlineContentStore.cachedOwnerUsername()
            )
            drainMessageOutbox()
        }
    }

    private suspend fun drainMessageOutbox() {
        if (supabaseService.getCurrentUserId().isNullOrBlank() || !_uiState.value.isOnline) return
        val pending = messageOutboxMutex.withLock { offlineContentStore.pendingOutbox(100) }
        if (pending.isEmpty()) return

        for (item in pending) {
            if (!activeOutboxIds.add(item.localId)) continue
            try {
                val stableId = item.localId.removePrefix("temp_group_").removePrefix("temp_")
                val groupId = com.blinkng.shared.BlinkGroupRoute.conversationId(item.receiverUsername)
                val delivery = if (groupId != null) chatRepository.sendGroupMessage(
                    groupId,
                    item.content,
                    stableId,
                    item.replyToMessageId
                ) else chatRepository.sendMessage(
                    item.receiverUsername, item.content,
                    item.replyToMessageId ?: pendingReplyTargets[item.localId], stableId
                )
                delivery.fold(
                    onSuccess = { serverMsg ->
                        withContext(Dispatchers.Main) {
                            replaceMessageInState(
                                item.receiverUsername,
                                item.localId,
                                serverMsg.copy(receiverUsername = item.receiverUsername, status = MessageStatus.SENT)
                            )
                        }
                        persistConversationsNow()
                        offlineContentStore.deleteOutbox(item.localId)
                        pendingReplyTargets.remove(item.localId)
                        chatRepository.triggerMessagePushBestEffort(serverMsg.id)
                    },
                    onFailure = { error ->
                        offlineContentStore.markOutboxFailure(item, error.message ?: "Send failed")
                        withContext(Dispatchers.Main) {
                            updateMessageStatusInState(item.receiverUsername, item.localId, MessageStatus.FAILED)
                        }
                    }
                )
            } finally {
                activeOutboxIds.remove(item.localId)
            }
        }
    }

    private fun mutateChatMessage(
        partnerUsername: String,
        messageId: String,
        transform: (ChatMessage) -> ChatMessage
    ) {
        val state = _uiState.value
        val conversations = state.conversations.map { conversation ->
            if (!conversation.partnerUsername.equals(partnerUsername, true)) conversation
            else conversation.copy(
                messages = conversation.messages.map { message ->
                    if (message.id == messageId) transform(message) else message
                }.toMutableList()
            )
        }
        _uiState.value = state.copy(conversations = conversations)
        persistConversations()
    }

    fun toggleMessageReaction(partnerUsername: String, message: ChatMessage, emoji: String) {
        if (emoji.isBlank() || message.id.startsWith("temp_")) return
        val wasMine = emoji in message.myReactions
        val active = !wasMine
        val before = message
        mutateChatMessage(partnerUsername, message.id) { current ->
            val counts = current.reactionCounts.toMutableMap()
            val next = (counts[emoji] ?: 0) + if (active) 1 else -1
            if (next <= 0) counts.remove(emoji) else counts[emoji] = next
            current.copy(
                reactionCounts = counts,
                myReactions = if (active) current.myReactions + emoji else current.myReactions - emoji
            )
        }
        viewModelScope.launch {
            if (!chatRepository.setMessageReaction(message.id, emoji, active)) {
                mutateChatMessage(partnerUsername, message.id) { before }
                showToast("Couldn't update reaction.")
            }
        }
    }

    fun editChatMessage(partnerUsername: String, message: ChatMessage, newText: String) {
        val clean = newText.trim()
        if (!message.isFromMe || message.id.startsWith("temp_") || clean.isBlank()) return
        val before = message
        mutateChatMessage(partnerUsername, message.id) {
            it.copy(text = clean, editedAt = java.time.Instant.now().toString())
        }
        viewModelScope.launch {
            if (!chatRepository.editMessage(message.id, clean)) {
                mutateChatMessage(partnerUsername, message.id) { before }
                showToast("Couldn't edit message.")
            }
        }
    }

    fun deleteChatMessageForMe(partnerUsername: String, message: ChatMessage) {
        val state = _uiState.value
        val updated = state.conversations.map { conversation ->
            if (!conversation.partnerUsername.equals(partnerUsername, true)) conversation
            else conversation.copy(messages = conversation.messages.filterNot { it.id == message.id }.toMutableList())
        }
        _uiState.value = state.copy(conversations = updated)
        persistConversations()
        viewModelScope.launch(Dispatchers.IO) {
            if (message.id.startsWith("temp_")) {
                offlineContentStore.deleteOutbox(message.id)
                pendingReplyTargets.remove(message.id)
                return@launch
            }
            if (!chatRepository.hideMessageForMe(message.id)) {
                withContext(Dispatchers.Main) {
                    // Restore only the affected message into the newest state. Never restore
                    // an old whole-list snapshot because messages may have arrived meanwhile.
                    val latest = _uiState.value
                    val restored = latest.conversations.map { conversation ->
                        if (!conversation.partnerUsername.equals(partnerUsername, true) ||
                            conversation.messages.any { it.id == message.id }
                        ) {
                            conversation
                        } else {
                            val messages = (conversation.messages + message)
                                .distinctBy { it.id }
                                .sortedWith(chatMessageComparator)
                                .toMutableList()
                            conversation.copy(messages = messages)
                        }
                    }
                    _uiState.value = latest.copy(conversations = restored)
                    persistConversations()
                    showToast("Couldn't delete message for you.")
                }
            }
        }
    }

    fun deleteChatMessageForEveryone(partnerUsername: String, message: ChatMessage) {
        if (!message.isFromMe || message.id.startsWith("temp_")) return
        val before = message
        mutateChatMessage(partnerUsername, message.id) {
            it.copy(
                text = "",
                attachedImageUrl = null,
                attachedVideoUrl = null,
                deletedForEveryone = true
            )
        }
        viewModelScope.launch {
            if (!chatRepository.deleteMessageForEveryone(message.id)) {
                mutateChatMessage(partnerUsername, message.id) { before }
                showToast("Couldn't delete message for everyone.")
            }
        }
    }

    fun toggleChatMessageStar(partnerUsername: String, message: ChatMessage) {
        if (message.id.startsWith("temp_")) return
        val before = message
        val next = !message.isStarred
        mutateChatMessage(partnerUsername, message.id) { it.copy(isStarred = next) }
        viewModelScope.launch {
            if (!chatRepository.setMessageStarred(message.id, next)) {
                mutateChatMessage(partnerUsername, message.id) { before }
                showToast("Couldn't update starred message.")
            }
        }
    }

    fun toggleChatMessagePin(partnerUsername: String, message: ChatMessage) {
        if (message.id.startsWith("temp_")) return
        val before = message
        val next = !message.isPinned
        mutateChatMessage(partnerUsername, message.id) { it.copy(isPinned = next) }
        viewModelScope.launch {
            if (!chatRepository.setMessagePinned(message.id, next)) {
                mutateChatMessage(partnerUsername, message.id) { before }
                showToast("Couldn't update pinned message.")
            }
        }
    }

    fun reportChatMessage(message: ChatMessage, reason: String) {
        if (message.id.startsWith("temp_")) return
        viewModelScope.launch {
            if (chatRepository.reportMessage(message.id, reason)) showToast("Message reported.")
            else showToast("Couldn't report message.")
        }
    }

    fun clearConversationForMe(conversation: ChatConversation) {
        val state = _uiState.value
        val originalIndex = state.conversations.indexOfFirst { it.id == conversation.id }
        _uiState.value = state.copy(
            conversations = state.conversations.filterNot { it.id == conversation.id },
            activeConversationPartner = if (state.activeConversationPartner.equals(conversation.partnerUsername, true)) null else state.activeConversationPartner,
            isConversationFullScreen = false
        )
        persistConversations()
        if (conversation.id.startsWith("local_")) return
        viewModelScope.launch {
            if (!chatRepository.clearConversationForMe(conversation.id)) {
                // Roll back only this conversation into the newest state. This preserves any
                // conversations/messages that appeared while the server request was running.
                val latest = _uiState.value
                if (latest.conversations.none { it.id == conversation.id }) {
                    val restored = latest.conversations.toMutableList()
                    restored.add(originalIndex.coerceIn(0, restored.size), conversation)
                    _uiState.value = latest.copy(conversations = restored)
                    persistConversations()
                }
                showToast("Couldn't clear chat.")
            }
        }
    }

    fun setConversationMuted(conversation: ChatConversation, muted: Boolean) {
        applyConversationMute(conversation, muted = muted, durationMillis = null)
    }

    fun muteConversationFor(conversation: ChatConversation, durationMillis: Long?) {
        applyConversationMute(conversation, muted = true, durationMillis = durationMillis)
    }

    private fun applyConversationMute(
        conversation: ChatConversation,
        muted: Boolean,
        durationMillis: Long?
    ) {
        val before = conversation.isMuted
        val workName = "blink_conversation_unmute_" + conversation.id

        val state = _uiState.value
        _uiState.value = state.copy(conversations = state.conversations.map {
            if (it.id == conversation.id) it.copy(isMuted = muted) else it
        })
        persistConversations()

        if (muted) {
            ConversationNotificationMuteStore.mute(appContext, conversation.id, durationMillis)
            if (durationMillis != null && durationMillis > 0L && !conversation.id.startsWith("local_")) {
                val request = OneTimeWorkRequestBuilder<ConversationMuteExpiryWorker>()
                    .setInitialDelay(durationMillis, TimeUnit.MILLISECONDS)
                    .setInputData(
                        workDataOf(
                            ConversationMuteExpiryWorker.KEY_CONVERSATION_ID to conversation.id,
                            ConversationMuteExpiryWorker.KEY_OWNER_ID to supabaseService.getCurrentUserId().orEmpty()
                        )
                    )
                    .build()
                WorkManager.getInstance(appContext).enqueueUniqueWork(
                    workName,
                    ExistingWorkPolicy.REPLACE,
                    request
                )
            } else {
                WorkManager.getInstance(appContext).cancelUniqueWork(workName)
            }
        } else {
            ConversationNotificationMuteStore.unmute(appContext, conversation.id)
            WorkManager.getInstance(appContext).cancelUniqueWork(workName)
        }

        if (conversation.id.startsWith("local_")) return
        viewModelScope.launch {
            val serverUpdated = if (muted && durationMillis != null && durationMillis > 0L) {
                chatRepository.setConversationMutedUntil(
                    conversation.id,
                    Instant.ofEpochMilli(System.currentTimeMillis() + durationMillis).toString()
                )
            } else {
                chatRepository.setConversationMuted(conversation.id, muted)
            }

            if (!serverUpdated) {
                val latest = _uiState.value
                _uiState.value = latest.copy(conversations = latest.conversations.map {
                    if (it.id == conversation.id) it.copy(isMuted = before) else it
                })
                if (before) {
                    ConversationNotificationMuteStore.mute(appContext, conversation.id, null)
                } else {
                    ConversationNotificationMuteStore.unmute(appContext, conversation.id)
                    WorkManager.getInstance(appContext).cancelUniqueWork(workName)
                }
                persistConversations()
                showToast("Couldn't update chat notifications.")
            } else {
                val durationLabel = when (durationMillis) {
                    null -> if (muted) "until you turn them back on" else ""
                    60L * 60L * 1_000L -> "for 1 hour"
                    8L * 60L * 60L * 1_000L -> "for 8 hours"
                    24L * 60L * 60L * 1_000L -> "for 24 hours"
                    else -> "temporarily"
                }
                if (muted) showToast("Chat notifications muted " + durationLabel + ".")
                else showToast("Chat notifications unmuted.")
            }
        }
    }

    fun reportConversation(conversation: ChatConversation, reason: String) {
        if (conversation.id.startsWith("local_")) return
        viewModelScope.launch {
            if (chatRepository.reportConversation(conversation.id, reason)) showToast("Conversation reported.")
            else showToast("Couldn't report conversation.")
        }
    }

    fun setConversationArchived(conversation: ChatConversation, archived: Boolean) {
        if (conversation.id.startsWith("local_")) return
        val latest = _uiState.value
        _uiState.value = latest.copy(
            conversations = latest.conversations.map {
                if (it.id == conversation.id) it.copy(isArchived = archived) else it
            }
        )
        persistConversations()
        viewModelScope.launch {
            if (!chatRepository.setConversationArchived(conversation.id, archived)) {
                val current = _uiState.value
                _uiState.value = current.copy(
                    conversations = current.conversations.map {
                        if (it.id == conversation.id) it.copy(isArchived = !archived) else it
                    }
                )
                persistConversations()
                showToast("Couldn't update archive.")
            }
        }
    }

    fun setConversationPinned(conversation: ChatConversation, pinned: Boolean) {
        if (conversation.id.startsWith("local_")) return
        val latest = _uiState.value
        _uiState.value = latest.copy(
            conversations = latest.conversations.map {
                if (it.id == conversation.id) it.copy(isConversationPinned = pinned) else it
            }
        )
        persistConversations()
        viewModelScope.launch {
            if (!chatRepository.setConversationPinned(conversation.id, pinned)) {
                val current = _uiState.value
                _uiState.value = current.copy(
                    conversations = current.conversations.map {
                        if (it.id == conversation.id) it.copy(isConversationPinned = !pinned) else it
                    }
                )
                persistConversations()
                showToast("Couldn't update pinned chat.")
            }
        }
    }

    fun setConversationMarkedUnread(conversation: ChatConversation, unread: Boolean) {
        if (conversation.id.startsWith("local_")) return
        val latest = _uiState.value
        _uiState.value = latest.copy(
            conversations = latest.conversations.map {
                if (it.id == conversation.id) it.copy(isMarkedUnread = unread) else it
            }
        )
        persistConversations()
        viewModelScope.launch {
            if (!chatRepository.setConversationMarkedUnread(conversation.id, unread)) {
                val current = _uiState.value
                _uiState.value = current.copy(
                    conversations = current.conversations.map {
                        if (it.id == conversation.id) it.copy(isMarkedUnread = !unread) else it
                    }
                )
                persistConversations()
                showToast("Couldn't update unread state.")
            }
        }
    }

    fun setChatNotificationSettings(
        conversation: ChatConversation,
        mode: String,
        muteUntil: String? = null
    ) {
        if (conversation.id.startsWith("local_")) return
        val cleanMode = mode.lowercase().takeIf { it in setOf("all", "mentions", "none") } ?: return
        val beforeMode = conversation.notificationMode
        val beforeUntil = conversation.muteUntil
        val latest = _uiState.value
        _uiState.value = latest.copy(
            conversations = latest.conversations.map {
                if (it.id == conversation.id) {
                    it.copy(
                        notificationMode = cleanMode,
                        muteUntil = muteUntil,
                        isMuted = cleanMode == "none"
                    )
                } else it
            }
        )
        persistConversations()
        viewModelScope.launch {
            if (!chatRepository.setConversationNotificationSettings(
                    conversationId = conversation.id,
                    mode = cleanMode,
                    muteUntil = muteUntil
                )
            ) {
                val current = _uiState.value
                _uiState.value = current.copy(
                    conversations = current.conversations.map {
                        if (it.id == conversation.id) {
                            it.copy(
                                notificationMode = beforeMode,
                                muteUntil = beforeUntil,
                                isMuted = beforeMode == "none"
                            )
                        } else it
                    }
                )
                persistConversations()
                showToast("Couldn't update notification settings.")
            }
        }
    }

    fun respondToMessageRequest(conversation: ChatConversation, accept: Boolean) {
        if (conversation.id.startsWith("local_")) return
        viewModelScope.launch {
            if (chatRepository.respondMessageRequest(conversation.id, accept)) {
                val latest = _uiState.value
                _uiState.value = latest.copy(
                    conversations = latest.conversations.map {
                        if (it.id == conversation.id) {
                            it.copy(
                                inboxCategory = if (accept) "primary" else "requests",
                                isArchived = !accept
                            )
                        } else it
                    },
                    activeConversationPartner = if (!accept &&
                        latest.activeConversationPartner.equals(conversation.partnerUsername, true)
                    ) null else latest.activeConversationPartner
                )
                persistConversations()
                showToast(if (accept) "Message request accepted." else "Message request deleted.")
            } else {
                showToast("Couldn't update message request.")
            }
        }
    }

    fun blockChatUser(conversation: ChatConversation) {
        viewModelScope.launch {
            if (chatRepository.blockChatUser(conversation.partnerUsername, true)) {
                val latest = _uiState.value
                _uiState.value = latest.copy(
                    conversations = latest.conversations.filterNot {
                        it.partnerUsername.equals(conversation.partnerUsername, true)
                    },
                    activeConversationPartner = if (
                        latest.activeConversationPartner.equals(conversation.partnerUsername, true)
                    ) null else latest.activeConversationPartner
                )
                persistConversations()
                showToast("@${conversation.partnerUsername.removePrefix("@")} blocked.")
            } else {
                showToast("Couldn't block this user.")
            }
        }
    }

    fun forwardChatMessage(targetUsername: String, message: ChatMessage) {
        if (message.id.startsWith("temp_")) {
            showToast("Wait for the message to finish sending before forwarding.")
            return
        }
        viewModelScope.launch {
            val newMessageId = chatRepository.forwardMessage(message.id, targetUsername)
            if (newMessageId == null) {
                showToast("Couldn't forward message.")
                return@launch
            }
            reconcileConversationSummary(targetUsername)
            val targetConversation = _uiState.value.conversations.firstOrNull {
                it.partnerUsername.equals(targetUsername, true)
            }
            if (targetConversation != null) {
                loadConversationHistory(
                    targetConversation.id,
                    targetConversation.partnerUsername,
                    older = false
                )
            }
        }
    }

    private suspend fun reconcileConversationSummary(partnerUsername: String) {
        val server = runCatching { chatRepository.fetchConversations() }.getOrDefault(emptyList())
            .firstOrNull { it.partnerUsername.equals(partnerUsername, true) }
            ?: return
        withContext(Dispatchers.Main) {
            val latest = _uiState.value
            val index = latest.conversations.indexOfFirst {
                it.partnerUsername.equals(partnerUsername, true)
            }
            val conversations = latest.conversations.toMutableList()
            if (index >= 0) {
                val local = conversations[index]
                conversations[index] = server.copy(messages = local.messages.toMutableList())
            } else {
                conversations.add(0, server)
            }
            _uiState.value = latest.copy(conversations = conversations)
            persistConversations()
        }
    }

    /** Debounce conversation change events, then reconcile server summaries without dropping locally loaded messages. */
    private fun scheduleConversationSummaryRefresh() {
        chatSummaryRefreshJob?.cancel()
        chatSummaryRefreshJob = viewModelScope.launch {
            delay(350L)
            val refreshed = try {
                chatRepository.fetchConversations()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Realtime conversation summary refresh failed", error)
                return@launch
            }
            withContext(Dispatchers.Main) {
                val latest = _uiState.value
                val existing = latest.conversations.associateBy {
                    it.partnerUsername.trim().lowercase()
                }
                val reconciled = refreshed.map { server ->
                    val local = existing[server.partnerUsername.trim().lowercase()]
                    if (local == null) server
                    else server.copy(messages = local.messages.toMutableList())
                }.toMutableList()
                val serverKeys = reconciled.map { it.partnerUsername.trim().lowercase() }.toSet()
                latest.conversations.filter {
                    (it.id.startsWith("local_") || it.id.startsWith("temp_")) &&
                        it.partnerUsername.trim().lowercase() !in serverKeys
                }.forEach { reconciled.add(it) }
                _uiState.value = latest.copy(conversations = reconciled)
                persistConversations()
            }
        }
    }

    /** Expire stale typing/recording/uploading labels without clearing a newer presence event. */
    private fun schedulePresenceExpiry(conversationId: String, expectedLabel: String) {
        if (expectedLabel.isBlank()) return
        viewModelScope.launch {
            delay(8_000L)
            val latest = _uiState.value
            var changed = false
            val conversations = latest.conversations.map { conversation ->
                if (conversation.id == conversationId && conversation.presenceLabel == expectedLabel) {
                    changed = true
                    conversation.copy(presenceLabel = "")
                } else conversation
            }
            if (changed) {
                _uiState.value = latest.copy(conversations = conversations)
                persistConversations()
            }
        }
    }


    private fun handleRealtimeEvent(event: RealtimeEvent) {
        when (event) {
            is RealtimeEvent.MessageEvent -> handleIncomingRealtimeMessage(event.message, event.eventType)
            is RealtimeEvent.MessageReactionEvent -> {
                if (event.messageId.isNotBlank()) {
                    val conversation = _uiState.value.conversations.firstOrNull {
                        it.messages.any { message -> message.id == event.messageId }
                    }
                    if (conversation != null && conversation.partnerUsername.isNotBlank()) {
                        viewModelScope.launch {
                            loadConversationHistory(conversation.id, conversation.partnerUsername, older = false)
                        }
                    }
                }
            }
            is RealtimeEvent.ConversationPresenceEvent -> {
                val myId = _uiState.value.myProfile.id
                if (event.userId.isNotBlank() && event.userId != myId && event.conversationId.isNotBlank()) {
                    val label = if (event.eventType.equals("DELETE", true)) {
                        ""
                    } else {
                        when (event.state.lowercase()) {
                            "typing" -> "Typing…"
                            "recording" -> "Recording voice…"
                            "uploading" -> "Sending attachment…"
                            else -> ""
                        }
                    }
                    val latest = _uiState.value
                    _uiState.value = latest.copy(
                        conversations = latest.conversations.map { conversation ->
                            if (conversation.id == event.conversationId) {
                                conversation.copy(presenceLabel = label)
                            } else conversation
                        }
                    )
                    schedulePresenceExpiry(event.conversationId, label)
                }
            }
            is RealtimeEvent.ConversationEvent -> scheduleConversationSummaryRefresh()
            is RealtimeEvent.ActivityEvent -> handleIncomingRealtimeActivity(event)
            is RealtimeEvent.NotificationEvent -> handleIncomingRealtimeNotification(event)
            is RealtimeEvent.IncomingCallEvent -> viewModelScope.launch {
                val currentUserId = _uiState.value.myProfile.id
                if (
                    currentUserId.isBlank() ||
                    event.calleeId != currentUserId ||
                    event.callId.isBlank() ||
                    event.callerId.isBlank()
                ) return@launch

                val peer = CallRepository().fetchPeer(event.callerId).getOrNull()
                IncomingCallNotification.showIncoming(
                    context = appContext,
                    callId = event.callId,
                    callType = CallType.fromWire(event.callType),
                    peerId = event.callerId,
                    peerUsername = peer?.username.orEmpty(),
                    peerName = peer?.name.orEmpty().ifBlank { "Blink user" },
                    peerAvatar = peer?.avatar.orEmpty(),
                    conversationId = event.conversationId
                )
            }
            is RealtimeEvent.ConnectHubEvent -> refreshConnectHub()
            is RealtimeEvent.WalletBalanceEvent -> {
                if (event.userId == _uiState.value.myProfile.id) {
                    BlinkWalletStore.publish(event.balance)
                    _uiState.value = _uiState.value.copy(blinkCoinBalance = event.balance)
                    persistExtendedCache()
                }
            }
            is RealtimeEvent.FeedPostEvent -> {
                if (event.eventType.equals("DELETE", ignoreCase = true)) {
                    val current = _uiState.value
                    _uiState.value = current.copy(
                        posts = current.posts.filterNot { it.id == event.postId },
                        followingPosts = current.followingPosts.filterNot { it.id == event.postId },
                        reels = current.reels.filterNot { it.id == event.postId },
                        hiddenFeedPostIds = current.hiddenFeedPostIds + event.postId
                    )
                    persistCurrentFeed()
                } else {
                    realtimeFeedRefreshRequests.trySend(Unit)
                }
            }
        }
    }

    /**
     * Reconcile feed changes from a coalesced realtime notification.
     * Keep cached rows on errors and never apply a response to a different account.
     */
    private suspend fun refreshFeedsFromRealtime() {
        val start = _uiState.value
        if (start.destination != AppDestination.MAIN ||
            start.selectedTab != MainTab.HOME ||
            start.feedSubTab !in 0..1 ||
            !start.isOnline ||
            start.myProfile.id.isBlank()
        ) return
        val accountId = start.myProfile.id

        val (fresh, following) = coroutineScope {
            val rankedRequest = async {
                try {
                    postRepository.fetchFeed()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Log.w(TAG, "Realtime ranked refresh failed; retaining cached posts", error)
                    emptyList()
                }
            }
            val followingRequest = async {
                try {
                    postRepository.fetchFollowingFeed(limit = 30)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Log.w(TAG, "Realtime Following refresh failed; retaining cached posts", error)
                    emptyList()
                }
            }
            rankedRequest.await() to followingRequest.await()
        }

        val latest = _uiState.value
        if (latest.myProfile.id != accountId ||
            latest.destination != AppDestination.MAIN ||
            latest.selectedTab != MainTab.HOME ||
            latest.feedSubTab !in 0..1
        ) return

        val muted = latest.mutedUsers
        if (fresh.isNotEmpty() || following.isNotEmpty()) {
            val freshPosts = fresh.filter {
                it.videoUrl.isNullOrBlank() &&
                    !it.isReel &&
                    it.author.lowercase() !in muted
            }
            val freshReels = fresh.filter {
                !it.videoUrl.isNullOrBlank() &&
                    it.author.lowercase() !in muted
            }
            _uiState.value = latest.copy(
                posts = if (freshPosts.isNotEmpty()) reconcileRefreshedFeed(latest.posts, freshPosts) else latest.posts,
                followingPosts = if (following.isNotEmpty()) {
                    reconcileFollowingChronologicalPage(latest.followingPosts, following, 30, FeedPost::id)
                } else latest.followingPosts,
                reels = if (freshReels.isNotEmpty()) reconcileRefreshedFeed(latest.reels, freshReels) else latest.reels
            )
            persistCurrentFeed()
        }
    }

    private fun handleIncomingRealtimeActivity(event: RealtimeEvent.ActivityEvent) {
        if (!event.eventType.equals("INSERT", ignoreCase = true) || event.isRead || event.id.isBlank()) return

        val state = _uiState.value
        val myId = state.myProfile.id
        if (myId.isNotBlank() && event.recipientId.isNotBlank() && event.recipientId != myId) return

        val normalizedType = event.activityType.trim().uppercase()
        // Official broadcasts already arrive as canonical notification events.
        if (event.entityType.equals("notification", ignoreCase = true)) return
        if (normalizedType in setOf(
                "LIKE", "LIKES", "COMMENT", "COMMENTS", "REPLY", "MENTION",
                "FOLLOW", "REPOST"
            )
        ) {
            // These are mirrored by authoritative public.notifications rows in production.
            // Ignore the legacy realtime copy so one event can create only one banner/timeline row.
            return
        }
        val category = when (normalizedType) {
            "LIKE", "LIKES", "BOOKMARK", "SAVE" -> NotificationFilter.LIKES
            "COMMENT", "COMMENTS", "REPLY", "MENTION" -> NotificationFilter.COMMENTS
            "MARKET", "ORDER", "MARKET_ORDER" -> NotificationFilter.MARKET
            else -> NotificationFilter.ALL
        }
        val entityType = event.entityType.trim()
        val postId = event.entityId.takeIf {
            it.isNotBlank() && entityType.equals("post", ignoreCase = true)
        }
        val marketId = event.entityId.takeIf {
            it.isNotBlank() && entityType.equals("market", ignoreCase = true)
        }
        val action = event.message.ifBlank {
            event.activityType.replace('_', ' ').lowercase().ifBlank { "New activity" }
        }
        val activity = ActivityItem(
            id = event.id,
            user = event.actorId,
            avatar = "",
            action = action,
            time = "Just now",
            rawTimestamp = event.createdAt,
            isUnread = true,
            category = category,
            targetPostId = postId,
            targetMarketId = marketId,
            targetType = entityType.takeIf { it.isNotBlank() },
            targetEntityId = event.entityId.takeIf { it.isNotBlank() },
            targetResourceId = event.entityId.takeIf { it.isNotBlank() },
            eventType = normalizedType
        )

        val semanticKey = notificationSemanticKey(activity)
        if (state.activities.none {
                it.id == activity.id || notificationSemanticKey(it) == semanticKey
            }) {
            _uiState.value = state.copy(activities = listOf(activity) + state.activities)
            persistExtendedCache()
        }

        val wireType = when (normalizedType) {
            "LIKES" -> "like"
            "COMMENTS" -> "comment"
            "ALL" -> "social"
            else -> normalizedType.lowercase().ifBlank { "social" }
        }
        val notificationType = BlinkNotificationType.fromWire(wireType)
        if (!NotificationPreferenceStore.isAllowed(appContext, notificationType)) return

        val actorProfile = state.profiles.firstOrNull { it.id == event.actorId }
        val actorName = actorProfile?.fullName?.takeIf { it.isNotBlank() }
            ?: actorProfile?.username?.takeIf { it.isNotBlank() }
            ?: ""
        val actorUsername = actorProfile?.username.orEmpty()
        val title = if (actorName.isNotBlank()) {
            "$actorName $action"
        } else {
            action.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        }
        val destination = when {
            postId != null -> BlinkInAppNotificationDestination.POST
            marketId != null -> BlinkInAppNotificationDestination.MARKET
            event.actorId.isNotBlank() -> BlinkInAppNotificationDestination.PROFILE
            else -> BlinkInAppNotificationDestination.NOTIFICATIONS
        }
        val targetKey = event.entityId.ifBlank { event.id }

        BlinkInAppNotificationCenter.publish(
            BlinkInAppNotification(
                key = "social:" + wireType + ":" + event.actorId + ":" + targetKey,
                title = title,
                body = actorUsername.takeIf { it.isNotBlank() }?.let { "@$it" }.orEmpty(),
                destination = destination,
                senderId = event.actorId,
                senderUsername = actorUsername,
                senderName = actorName,
                senderAvatar = actorProfile?.avatarUrl.orEmpty(),
                postId = postId,
                marketId = marketId,
                targetType = entityType.takeIf { it.isNotBlank() },
                targetId = event.entityId.takeIf { it.isNotBlank() },
                activity = activity
            )
        )
    }

    private fun notificationSemanticKey(item: ActivityItem): String = listOf(
        item.user.trim().lowercase(),
        item.action.trim().lowercase(),
        item.targetPostId.orEmpty(),
        item.targetMarketId.orEmpty(),
        item.targetType.orEmpty().uppercase(),
        item.eventType.orEmpty().uppercase(),
        com.blinkng.shared.notification.BlinkNotificationTimelinePolicy.normalizedTimestampIdentity(item.rawTimestamp)
    ).joinToString("|")

    private fun handleIncomingRealtimeNotification(event: RealtimeEvent.NotificationEvent) {
        if (!event.eventType.equals("INSERT", ignoreCase = true) || event.isRead || event.id.isBlank()) return

        val state = _uiState.value
        val myId = state.myProfile.id
        if (myId.isNotBlank() && event.userId.isNotBlank() && event.userId != myId) return

        val normalizedType = event.type.trim().lowercase()
        val action = event.text.ifBlank {
            normalizedType.replace('_', ' ').ifBlank { "New notification" }
        }
        val isMessage = normalizedType == "system" &&
            action.contains("sent you a message", ignoreCase = true)
        val targetPostId = event.postId.takeIf { it.isNotBlank() }
            ?: event.targetId.takeIf {
                it.isNotBlank() && event.targetType.equals("post", ignoreCase = true)
            }
        val targetMarketId = event.targetId.takeIf {
            it.isNotBlank() && event.targetType.equals("market", ignoreCase = true)
        }
        val targetType = when {
            isMessage -> "CHAT"
            normalizedType == "follow" -> "PROFILE"
            event.targetType.isNotBlank() -> event.targetType
            else -> "NOTIFICATION"
        }
        val activity = ActivityItem(
            id = "notification:" + event.id,
            user = event.actorId,
            avatar = "",
            action = action,
            time = "Just now",
            rawTimestamp = event.createdAt,
            isUnread = true,
            category = when (normalizedType) {
                "like", "repost", "save" -> NotificationFilter.LIKES
                "comment", "reply", "mention" -> NotificationFilter.COMMENTS
                "market", "market_order", "order" -> NotificationFilter.MARKET
                else -> NotificationFilter.ALL
            },
            targetPostId = targetPostId,
            targetMarketId = targetMarketId,
            targetType = targetType,
            targetEntityId = event.id,
            targetResourceId = event.targetId.takeIf { it.isNotBlank() },
            previewText = event.subText.takeIf { it.isNotBlank() },
            eventType = normalizedType
        )

        val semanticKey = notificationSemanticKey(activity)
        if (state.activities.none {
                it.id == activity.id || notificationSemanticKey(it) == semanticKey
            }) {
            _uiState.value = state.copy(activities = listOf(activity) + state.activities)
            persistExtendedCache()
        }

        // Direct messages have their own realtime + FCM pipeline. Keep the row in the
        // Notifications page, but do not render a second foreground banner here.
        if (isMessage) return

        val notificationType = BlinkNotificationType.fromWire(normalizedType)
        if (!NotificationPreferenceStore.isAllowed(appContext, notificationType)) return

        val actorProfile = state.profiles.firstOrNull { it.id == event.actorId }
        val actorName = actorProfile?.fullName?.takeIf { it.isNotBlank() }
            ?: actorProfile?.username?.takeIf { it.isNotBlank() }
            ?: ""
        val actorUsername = actorProfile?.username.orEmpty()
        val title = when {
            action.startsWith("@") -> action
            actorName.isNotBlank() && !action.contains(actorName, ignoreCase = true) -> "$actorName $action"
            else -> action.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        }
        val destination = when {
            targetPostId != null -> BlinkInAppNotificationDestination.POST
            targetMarketId != null -> BlinkInAppNotificationDestination.MARKET
            normalizedType == "follow" || targetType.equals("profile", ignoreCase = true) ->
                BlinkInAppNotificationDestination.PROFILE
            else -> BlinkInAppNotificationDestination.NOTIFICATIONS
        }
        val targetKey = targetPostId
            ?: targetMarketId
            ?: event.targetId.takeIf { it.isNotBlank() }
            ?: event.actorId.takeIf { it.isNotBlank() }
            ?: event.id

        BlinkInAppNotificationCenter.publish(
            BlinkInAppNotification(
                key = "social:" + normalizedType.ifBlank { "social" } + ":" +
                    event.actorId + ":" + targetKey,
                notificationId = event.id,
                title = title,
                body = event.subText.ifBlank {
                    actorUsername.takeIf { it.isNotBlank() }?.let { "@$it" }.orEmpty()
                },
                destination = destination,
                senderId = event.actorId,
                senderUsername = actorUsername,
                senderName = actorName,
                senderAvatar = actorProfile?.avatarUrl.orEmpty(),
                postId = targetPostId,
                marketId = targetMarketId,
                targetType = targetType,
                targetId = event.targetId.takeIf { it.isNotBlank() },
                activity = activity
            )
        )
    }

    /**
     * Rebuild inbox summaries from server truth after the messages channel rejoins.
     * This repairs unread counts and conversation ordering after dropped realtime events.
     * If a chat is currently visible, refresh its newest page to fill message gaps too.
     */
    private suspend fun reconcileChatAfterRealtimeReconnect() {
        val serverConversations = chatRepository.fetchConversations()
        withContext(Dispatchers.Main) {
            val latest = _uiState.value
            val localById = latest.conversations.associateBy { it.id }
            val localByPartner = latest.conversations.associateBy { it.partnerUsername.lowercase() }
            val reconciled = serverConversations.map { server ->
                val local = localById[server.id]
                    ?: localByPartner[server.partnerUsername.lowercase()]
                server.copy(
                    messages = local?.messages?.toMutableList() ?: mutableListOf(),
                    isMuted = local?.isMuted ?: server.isMuted,
                    // The server's unread count is authoritative; local realtime increments
                    // are only provisional and may have missed or replayed events.
                    unreadCount = server.unreadCount,
                    isMarkedUnread = local?.isMarkedUnread ?: server.isMarkedUnread
                )
            }.toMutableList()
            val knownIds = reconciled.mapTo(mutableSetOf()) { it.id }
            val knownPartners = reconciled.mapTo(mutableSetOf()) { it.partnerUsername.lowercase() }
            latest.conversations.filter { local ->
                local.id.startsWith("local_") ||
                    (local.id !in knownIds && local.partnerUsername.lowercase() !in knownPartners)
            }.forEach(reconciled::add)
            _uiState.value = latest.copy(conversations = reconciled)
        }
        persistConversationsNow()

        val latest = _uiState.value
        val activePartner = latest.activeConversationPartner
        val visible = chatUiForeground &&
            !activePartner.isNullOrBlank() &&
            latest.isOnline &&
            (latest.selectedTab == MainTab.MESSAGES || latest.isConversationFullScreen)
        if (visible) {
            val activeConversation = latest.conversations.firstOrNull {
                it.partnerUsername.equals(activePartner, true)
            }
            if (activeConversation != null && activeConversation.id.isNotBlank() &&
                !activeConversation.id.startsWith("local_")) {
                loadConversationHistory(
                    activeConversation.id,
                    activeConversation.partnerUsername,
                    older = false
                )
            }
        }
    }

    private fun handleIncomingRealtimeMessage(msg: ChatMessage, eventType: String) {
        val myId = supabaseService.getCurrentUserId().orEmpty()
        val isMine = msg.isFromMe || (myId.isNotBlank() && msg.senderId == myId)
        if (isMine) {
            val state = _uiState.value
            var changed = false
            val updated = state.conversations.map { conversation ->
                var messageChanged = false
                val messages = conversation.messages.map { existing ->
                    if (existing.id == msg.id && msg.id.isNotBlank()) {
                        val status = strongestReceipt(existing.status, msg.status)
                        if (status != existing.status || msg.isRead != existing.isRead) messageChanged = true
                        existing.copy(status = status, isRead = existing.isRead || msg.isRead)
                    } else existing
                }.toMutableList()
                // Realtime receipts also update the inbox if this conversation was
                // never opened and its message page is not loaded.
                val latestOutgoing = conversation.id == msg.conversationId &&
                    conversation.lastMessageRawTime.isNotBlank() &&
                    sameMessageTime(conversation.lastMessageRawTime, msg.rawTimestamp)
                val newStatus = if (latestOutgoing) {
                    conversation.lastOutgoingStatus?.let { strongestReceipt(it, msg.status) } ?: msg.status
                } else conversation.lastOutgoingStatus
                if (messageChanged || (latestOutgoing &&
                    (newStatus != conversation.lastOutgoingStatus || msg.id != conversation.lastReceiptMessageId))) {
                    changed = true
                    conversation.copy(
                        messages = messages,
                        lastOutgoingStatus = newStatus,
                        lastReceiptMessageId = if (latestOutgoing) msg.id else conversation.lastReceiptMessageId
                    )
                } else conversation
            }
            if (changed) {
                _uiState.value = state.copy(conversations = updated)
                persistConversations()
            }
            return
        }

        // Delivery/read UPDATEs are not new incoming messages: never increment
        // unread count, show another alert or overwrite last-message summaries.
        if (!eventType.equals("INSERT", ignoreCase = true)) return

        // A replayed INSERT must not increment unread or display a second alert.
        // Also check the persisted in-memory history so a socket replay after process
        // recreation is harmless when that message is already cached.
        val incomingId = msg.id.trim()
        if (incomingId.isNotBlank()) {
            val alreadyCached = _uiState.value.conversations.any { conversation ->
                conversation.messages.any { it.id == incomingId }
            }
            if (alreadyCached || !seenRealtimeMessageIds.add(incomingId)) return
            if (seenRealtimeMessageIds.size > 4096) {
                seenRealtimeMessageIds.clear()
                seenRealtimeMessageIds.add(incomingId)
            }
        }
        viewModelScope.launch {
            if (msg.id.isNotBlank()) {
                runCatching { chatRepository.markMessageDelivered(msg.id) }
            }
            val initial = _uiState.value
            var senderProfile = initial.profiles.firstOrNull { it.id == msg.senderId }
            if (senderProfile == null && msg.senderId.isNotBlank()) {
                senderProfile = try {
                    profileRepository.fetchById(msg.senderId)
                } catch (_: Exception) {
                    null
                }
            }

            var serverSummary = initial.conversations.firstOrNull {
                msg.conversationId?.let { id -> id.isNotBlank() && it.id == id } == true
            }
            if (serverSummary == null) {
                val fresh = runCatching { chatRepository.fetchConversations() }.getOrDefault(emptyList())
                serverSummary = fresh.firstOrNull {
                    msg.conversationId?.let { id -> id.isNotBlank() && it.id == id } == true
                } ?: fresh.firstOrNull { it.partnerId == msg.senderId }
            }

            val partner = senderProfile?.username?.takeIf { it.isNotBlank() }
                ?: serverSummary?.partnerUsername?.takeIf { it.isNotBlank() }
                ?: msg.senderUsername.takeIf { it.isNotBlank() }
                ?: return@launch
            val displayName = senderProfile?.fullName?.takeIf { it.isNotBlank() }
                ?: serverSummary?.partnerName?.takeIf { it.isNotBlank() }
                ?: partner
            val avatar = senderProfile?.avatarUrl?.takeIf { it.isNotBlank() }
                ?: serverSummary?.partnerAvatar.orEmpty()
            val conversationId = msg.conversationId?.takeIf { it.isNotBlank() }
                ?: serverSummary?.id
                ?: "conv_$partner"
            val enriched = msg.copy(
                conversationId = conversationId,
                senderUsername = partner,
                isFromMe = false
            )

            val latest = _uiState.value
            val active = chatUiForeground &&
                (latest.selectedTab == MainTab.MESSAGES || latest.isConversationFullScreen) &&
                latest.activeConversationPartner?.let { open ->
                    open.equals(partner, true) || latest.conversations.any { c ->
                        c.id == conversationId && c.partnerUsername.equals(open, true)
                    }
                } == true
            val conversations = latest.conversations.toMutableList()
            val index = conversations.indexOfFirst {
                it.id == conversationId || it.partnerUsername.equals(partner, true)
            }
            if (index >= 0) {
                val old = conversations[index]
                val messages = old.messages.toMutableList()
                val existing = messages.indexOfFirst { it.id == enriched.id }
                if (existing >= 0) messages[existing] = enriched else messages.add(enriched)
                conversations[index] = old.copy(
                    id = if (old.id.startsWith("local_") && !conversationId.startsWith("local_")) conversationId else old.id,
                    partnerId = old.partnerId.ifBlank { msg.senderId },
                    partnerName = if (old.partnerName.isBlank() || old.partnerName.equals(old.partnerUsername, true)) displayName else old.partnerName,
                    partnerAvatar = old.partnerAvatar.ifBlank { avatar },
                    lastMessage = enriched.text,
                    lastMessageTime = enriched.timestamp,
                    lastMessageRawTime = enriched.rawTimestamp,
                    unreadCount = if (active) 0 else old.unreadCount + 1,
                    lastOutgoingStatus = null,
                    lastReceiptMessageId = enriched.id,
                    messages = messages.distinctBy { it.id }.sortedWith(chatMessageComparator).toMutableList()
                )
            } else {
                conversations.add(
                    0,
                    (serverSummary ?: ChatConversation(
                        id = conversationId,
                        partnerUsername = partner,
                        partnerId = msg.senderId,
                        partnerName = displayName,
                        partnerAvatar = avatar
                    )).copy(
                        id = conversationId,
                        partnerUsername = partner,
                        partnerId = msg.senderId,
                        partnerName = displayName,
                        partnerAvatar = avatar,
                        lastMessage = enriched.text,
                        lastMessageTime = enriched.timestamp,
                        lastMessageRawTime = enriched.rawTimestamp,
                        unreadCount = if (active) 0 else 1,
                        lastOutgoingStatus = null,
                        lastReceiptMessageId = enriched.id,
                        messages = mutableListOf(enriched)
                    )
                )
            }
            _uiState.value = latest.copy(conversations = conversations)
            persistConversations()

            if (active) {
                if (_uiState.value.chatPrivacySettings.sendReadReceipts) {
                    chatRepository.markConversationRead(partner)
                }
            } else if (NotificationPreferenceStore.isAllowed(appContext, BlinkNotificationType.MESSAGE)) {
                val handledInApp = BlinkInAppNotificationCenter.publish(
                    BlinkInAppNotification(
                        key = "message:" + enriched.id,
                        title = displayName,
                        body = enriched.text.take(180),
                        destination = BlinkInAppNotificationDestination.CHAT,
                        senderId = msg.senderId,
                        senderUsername = partner,
                        senderName = displayName,
                        senderAvatar = avatar
                    )
                )
                if (!handledInApp) {
                    withContext(Dispatchers.IO) {
                        BlinkNotificationHelper.showChatMessageNotification(
                            appContext,
                            partner,
                            displayName,
                            enriched.text,
                            avatar,
                            enriched.id
                        )
                    }
                }
            }
        }
    }

    private fun appendMessageToState(partnerUsername: String, message: ChatMessage) {
        val conversations = _uiState.value.conversations.toMutableList(); val index = conversations.indexOfFirst { it.partnerUsername.equals(partnerUsername, true) }
        if (index >= 0) { val old = conversations[index]; conversations[index] = old.copy(lastMessage = message.text, lastMessageTime = message.timestamp, lastMessageRawTime = message.rawTimestamp, messages = (old.messages + message).toMutableList(),
                lastOutgoingStatus = if (message.isFromMe) message.status else null,
                lastReceiptMessageId = message.id) }
        else conversations.add(0, ChatConversation("local_${UUID.randomUUID()}", partnerUsername, partnerName = partnerUsername.replace(".", " ").replace("_", " ").capitalizeWords(), partnerAvatar = "", lastMessage = message.text, lastMessageTime = message.timestamp, messages = mutableListOf(message),
                lastOutgoingStatus = if (message.isFromMe) message.status else null,
                lastReceiptMessageId = message.id))
        _uiState.value = _uiState.value.copy(conversations = conversations)
        persistConversations()
    }
    private fun replaceMessageInState(partnerUsername: String, oldId: String, newMsg: ChatMessage) {
        val state = _uiState.value
        val conversations = state.conversations.toMutableList()
        var index = conversations.indexOfFirst { it.partnerUsername.equals(partnerUsername, true) }
        val serverConversationId = newMsg.conversationId
            ?.takeIf { it.isNotBlank() && !it.startsWith("local_") }

        if (index < 0) {
            val id = serverConversationId ?: "local_${UUID.randomUUID()}"
            conversations.add(
                0,
                ChatConversation(
                    id = id,
                    partnerUsername = partnerUsername,
                    partnerName = partnerUsername.replace(".", " ").replace("_", " ").capitalizeWords(),
                    partnerAvatar = "",
                    lastMessage = newMsg.text,
                    lastMessageTime = newMsg.timestamp,
                    lastMessageRawTime = newMsg.rawTimestamp,
                    messages = mutableListOf(newMsg.copy(conversationId = serverConversationId)),
                    lastOutgoingStatus = if (newMsg.isFromMe) newMsg.status else null,
                    lastReceiptMessageId = newMsg.id
                )
            )
            _uiState.value = state.copy(conversations = conversations)
            persistConversations()
            return
        }

        val old = conversations[index]
        val resolvedConversationId = if (old.id.startsWith("local_") && serverConversationId != null) {
            serverConversationId
        } else old.id
        val normalized = newMsg.copy(conversationId = serverConversationId ?: newMsg.conversationId)
        val messages = old.messages.toMutableList()
        val messageIndex = messages.indexOfFirst { it.id == oldId || (normalized.id.isNotBlank() && it.id == normalized.id) }
        if (messageIndex >= 0) messages[messageIndex] = normalized
        else if (messages.none { it.id == normalized.id }) messages.add(normalized)

        val orderedMessages = messages
            .distinctBy { it.id.ifBlank { "${it.rawTimestamp}:${it.senderId}:${it.text}" } }
            .sortedWith(chatMessageComparator)
        // A late send acknowledgement must not move an older message back to the
        // top of the inbox or replace the receipt for a newer outgoing message.
        val newest = orderedMessages.lastOrNull()
        conversations[index] = old.copy(
            id = resolvedConversationId,
            lastMessage = newest?.text ?: old.lastMessage,
            lastMessageTime = newest?.timestamp ?: old.lastMessageTime,
            lastMessageRawTime = newest?.rawTimestamp ?: old.lastMessageRawTime,
            lastOutgoingStatus = newest?.takeIf { it.isFromMe }?.status,
            lastReceiptMessageId = newest?.id.orEmpty(),
            messages = orderedMessages.toMutableList()
        )

        // If a server summary arrived while this local conversation was sending, merge it.
        val duplicateIndex = conversations.indexOfFirst { candidate ->
            candidate.id == resolvedConversationId && candidate.partnerUsername.equals(partnerUsername, true)
        }
        if (duplicateIndex >= 0 && duplicateIndex != index) {
            val primary = conversations[index]
            val duplicate = conversations[duplicateIndex]
            val mergedMessages = (duplicate.messages + primary.messages)
                .groupBy { it.id.ifBlank { "local:${it.rawTimestamp}:${it.senderId}:${it.text}" } }
                .values
                .map { copies ->
                    val newestCopy = copies.last()
                    copies.dropLast(1).fold(newestCopy) { merged, earlier ->
                        merged.copy(
                            status = strongestReceipt(merged.status, earlier.status),
                            isRead = merged.isRead || earlier.isRead
                        )
                    }
                }
                .sortedWith(chatMessageComparator)
                .toMutableList()
            val mergedNewest = mergedMessages.lastOrNull()
            conversations[index] = primary.copy(
                messages = mergedMessages,
                lastMessage = mergedNewest?.text ?: primary.lastMessage,
                lastMessageTime = mergedNewest?.timestamp ?: primary.lastMessageTime,
                lastMessageRawTime = mergedNewest?.rawTimestamp ?: primary.lastMessageRawTime,
                lastOutgoingStatus = mergedNewest?.takeIf { it.isFromMe }?.status,
                lastReceiptMessageId = mergedNewest?.id.orEmpty()
            )
            conversations.removeAt(duplicateIndex)
            if (duplicateIndex < index) index -= 1
        }

        var history = state.messageHistoryHasMore
        if (resolvedConversationId != old.id) {
            history = history - old.id + (resolvedConversationId to (history[old.id] ?: history[resolvedConversationId] ?: true))
        }
        _uiState.value = state.copy(
            conversations = conversations,
            messageHistoryHasMore = history,
            loadingOlderConversationId = if (state.loadingOlderConversationId == old.id) resolvedConversationId else state.loadingOlderConversationId,
            loadingInitialConversationId = if (state.loadingInitialConversationId == old.id) resolvedConversationId else state.loadingInitialConversationId
        )
        persistConversations()
    }
    private fun updateMessageStatusInState(
        partnerUsername: String,
        messageId: String,
        status: MessageStatus,
        pendingLabel: String = "Sending..."
    ) {
        val conversations = _uiState.value.conversations.toMutableList()
        val index = conversations.indexOfFirst { it.partnerUsername.equals(partnerUsername, true) }
        if (index >= 0) {
            val old = conversations[index]
            conversations[index] = old.copy(
                messages = old.messages.map {
                    if (it.id == messageId) {
                        it.copy(
                            status = status,
                            timestamp = if (status == MessageStatus.SENDING) pendingLabel else it.timestamp
                        )
                    } else it
                }.toMutableList()
            )
            _uiState.value = _uiState.value.copy(conversations = conversations)
            persistConversations()
        }
    }

    fun searchMarketItems(
        query: String,
        category: String?,
        sort: String,
        minPrice: Long? = null,
        maxPrice: Long? = null,
        savedOnly: Boolean = false,
        verifiedOnly: Boolean = false,
        university: String? = null
    ) {
        val cleanQuery = query.trim()
        val cleanCategory = category?.takeUnless { it.equals("All Categories", true) }
        if (minPrice != null && maxPrice != null && minPrice > maxPrice) return
        val sameQuery = marketQuery == cleanQuery && marketCategory == cleanCategory &&
            marketSort == sort && marketMinPrice == minPrice && marketMaxPrice == maxPrice &&
            marketSavedOnly == savedOnly && marketVerifiedOnly == verifiedOnly &&
            marketUniversity == university?.takeIf { it.isNotBlank() }
        // Restoring Market must not reissue identical in-flight or fresh queries.
        if (sameQuery && _uiState.value.marketErrorMessage == null &&
            (_uiState.value.isMarketLoading ||
                !BlinkRefreshPolicy.isStale(lastMarketQueryCompletedAt, SystemClock.elapsedRealtime()))
        ) return
        marketQuery = cleanQuery
        marketCategory = cleanCategory
        marketUniversity = university?.trim()?.takeIf { it.isNotBlank() }
        marketSort = sort
        marketMinPrice = minPrice
        marketMaxPrice = maxPrice
        marketSavedOnly = savedOnly
        marketVerifiedOnly = verifiedOnly
        refreshMarketItems()
    }

    fun refreshMarketItems() {
        val generation = ++marketRequestVersion
        if (!_uiState.value.isOnline) {
            _uiState.value = _uiState.value.copy(
                isMarketLoading = false,
                isLoadingMoreMarket = false,
                marketErrorMessage = "Offline: showing previously loaded Market listings."
            )
            return
        }
        val requestQuery = marketQuery
        val requestCategory = marketCategory
        val requestUniversity = marketUniversity
        val requestSort = marketSort
        val requestMin = marketMinPrice
        val requestMax = marketMaxPrice
        val requestSaved = marketSavedOnly
        val requestVerified = marketVerifiedOnly
        _uiState.value = _uiState.value.copy(
            isMarketLoading = true, isLoadingMoreMarket = false, marketErrorMessage = null
        )
        viewModelScope.launch {
            val result = runCatching {
                supabaseService.fetchMarketItems(
                    limit = 40,
                    offset = 0,
                    query = requestQuery,
                    category = requestCategory,
                    university = requestUniversity,
                    sort = requestSort,
                    minPrice = requestMin,
                    maxPrice = requestMax,
                    savedOnly = requestSaved,
                    verifiedOnly = requestVerified
                )
            }
            if (generation != marketRequestVersion) return@launch
            result.onSuccess { fresh ->
                lastMarketQueryCompletedAt = SystemClock.elapsedRealtime()
                marketNextOffset = fresh.size
                _uiState.value = _uiState.value.copy(
                    marketItems = fresh,
                    isMarketLoading = false,
                    isLoadingMoreMarket = false,
                    marketHasMore = fresh.size >= 40,
                    marketErrorMessage = null
                )
                persistExtendedCache()
            }.onFailure { error ->
                Log.w(TAG, "Market refresh failed", error)
                _uiState.value = _uiState.value.copy(
                    isMarketLoading = false,
                    isLoadingMoreMarket = false,
                    marketErrorMessage = "Couldn't refresh Marketplace. Tap to retry."
                )
            }
        }
    }

    fun loadMoreMarketItems() {
        val current = _uiState.value
        if (!current.isOnline || current.isMarketLoading || current.isLoadingMoreMarket || !current.marketHasMore) return
        val generation = marketRequestVersion
        val offset = marketNextOffset.coerceAtLeast(current.marketItems.size)
        val requestQuery = marketQuery
        val requestCategory = marketCategory
        val requestUniversity = marketUniversity
        val requestSort = marketSort
        val requestMin = marketMinPrice
        val requestMax = marketMaxPrice
        val requestSaved = marketSavedOnly
        val requestVerified = marketVerifiedOnly
        _uiState.value = current.copy(isLoadingMoreMarket = true)
        viewModelScope.launch {
            val result = runCatching {
                supabaseService.fetchMarketItems(
                    limit = 40,
                    offset = offset,
                    query = requestQuery,
                    category = requestCategory,
                    university = requestUniversity,
                    sort = requestSort,
                    minPrice = requestMin,
                    maxPrice = requestMax,
                    savedOnly = requestSaved,
                    verifiedOnly = requestVerified
                )
            }
            if (generation != marketRequestVersion) return@launch
            result.onSuccess { page ->
                marketNextOffset = offset + page.size
                val latest = _uiState.value
                _uiState.value = latest.copy(
                    marketItems = (latest.marketItems + page).distinctBy { it.id },
                    isLoadingMoreMarket = false,
                    marketHasMore = page.size >= 40,
                    marketErrorMessage = null
                )
                persistExtendedCache()
            }.onFailure { error ->
                Log.w(TAG, "Market pagination failed", error)
                _uiState.value = _uiState.value.copy(
                    isLoadingMoreMarket = false,
                    marketErrorMessage = "Couldn't load more listings. Tap to retry."
                )
            }
        }
    }

    private suspend fun uploadMarketImage(source: String, userId: String): String? = withContext(Dispatchers.IO) {
        val clean = source.trim()
        if (clean.startsWith("https://") || clean.startsWith("http://")) return@withContext clean
        val uri = runCatching { Uri.parse(clean) }.getOrNull() ?: return@withContext null
        val resolver = appContext.contentResolver
        val mimeType = resolver.getType(uri) ?: "image/jpeg"
        if (!mimeType.startsWith("image/")) return@withContext null
        val bytes = runCatching {
            resolver.openInputStream(uri)?.use { stream ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                var total = 0
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > 10 * 1024 * 1024) return@use ByteArray(0)
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
        }.getOrNull() ?: return@withContext null
        if (bytes.isEmpty()) return@withContext null
        supabaseService.uploadMarketMedia(userId, bytes, mimeType)
    }

    private suspend fun marketFirstPhotoSha256(source: String): String? =
        withContext(Dispatchers.IO) {
            val uri = runCatching { Uri.parse(source) }.getOrNull() ?: return@withContext null
            if (uri.scheme != "content") return@withContext null
            runCatching {
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                appContext.contentResolver.openInputStream(uri)?.use { stream ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > 10 * 1024 * 1024) return@use null
                        digest.update(buffer, 0, count)
                    }
                    digest.digest().joinToString("") { "%02x".format(it) }
                }
            }.getOrNull()
        }

    private suspend fun uploadMarketVideo(source: String, userId: String): String? =
        withContext(Dispatchers.IO) {
            val uri = runCatching { Uri.parse(source) }.getOrNull() ?: return@withContext null
            if (uri.scheme != "content") return@withContext null
            val resolver = appContext.contentResolver
            val mime = resolver.getType(uri)?.lowercase().orEmpty()
            if (mime !in setOf("video/mp4","video/webm")) return@withContext null
            val bytes = runCatching {
                resolver.openInputStream(uri)?.use { stream ->
                    val sink = ByteArrayOutputStream()
                    val buffer = ByteArray(64 * 1024)
                    var n = 0
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        n += count
                        if (n > 25 * 1024 * 1024) return@use ByteArray(0)
                        sink.write(buffer,0,count)
                    }
                    sink.toByteArray()
                }
            }.getOrNull() ?: return@withContext null
            if (bytes.isEmpty()) return@withContext null
            supabaseService.uploadMarketVideo(userId,bytes,mime)
        }

    fun addMarketItem(
        title: String,
        price: Long,
        category: String,
        condition: String,
        description: String,
        imageSources: List<String>,
        quantity: Int,
        negotiable: Boolean,
        deliveryMethod: String,
        pickupLocation: String,
        videoSource: String? = null,
        contactOptions: List<String> = MarketContactPolicy.SELLER_DEFAULT,
        sellerPhone: String = "",
        sellerWhatsapp: String = ""
    ) {
        val state = _uiState.value
        val p = state.myProfile
        if (!state.isPostItemOpen) return
        if (!p.isSellerActive || !p.hasActiveMarketVerification()) {
            showToast("Register as a seller and keep your verification active to publish.")
            return
        }
        val cleanTitle = title.trim()
        val cleanDescription = description.trim()
        val cleanSources = imageSources.map(String::trim).filter(String::isNotBlank).distinct().take(8)
        val cleanContactOptions = contactOptions.distinct().filter {
            it in setOf(MarketContactChannel.BLINK_CHAT, MarketContactChannel.WHATSAPP, MarketContactChannel.PHONE)
        }.ifEmpty { MarketContactPolicy.SELLER_DEFAULT }
        val cleanPhone = MarketContactPolicy.normalizePhoneForDial(sellerPhone)
        val cleanWhatsapp = MarketContactPolicy.normalizeNigerianWhatsapp(sellerWhatsapp)
        if (cleanTitle.length < 3 || cleanDescription.length < 10 || price <= 0L || cleanSources.isEmpty()) {
            showToast("Add a title, price, description and at least one product photo.")
            return
        }
        if ((MarketContactChannel.PHONE in cleanContactOptions && cleanPhone.isBlank()) ||
            (MarketContactChannel.WHATSAPP in cleanContactOptions && cleanWhatsapp.isBlank())) {
            showToast("Add a valid phone or WhatsApp number for each contact option you enabled.")
            return
        }

        _uiState.value = state.copy(isPublishingMarketItem = true)
        viewModelScope.launch {
            val coverDigest = marketFirstPhotoSha256(cleanSources.first())
            if (coverDigest == null) {
                _uiState.value = _uiState.value.copy(isPublishingMarketItem = false)
                showToast("Can't verify the product cover photo. Choose it again.")
                return@launch
            }
            val uploaded = mutableListOf<String>()
            for (source in cleanSources) {
                val url = uploadMarketImage(source, p.id)
                if (url == null) {
                    // Prevent abandoned storage objects from earlier successful uploads.
                    uploaded.forEach { supabaseService.deleteStagedMarketMedia(p.id, it) }
                    _uiState.value = _uiState.value.copy(isPublishingMarketItem = false)
                    showToast("One of the product photos couldn't be uploaded. Please try again.")
                    return@launch
                }
                uploaded += url
            }
            val videoUrl = videoSource?.takeIf(String::isNotBlank)?.let {
                uploadMarketVideo(it,p.id)
            }
            if (!videoSource.isNullOrBlank() && videoUrl.isNullOrBlank()) {
                uploaded.forEach { supabaseService.deleteStagedMarketMedia(p.id,it) }
                _uiState.value = _uiState.value.copy(isPublishingMarketItem = false)
                showToast("Product video must be MP4/WebM and 25 MB or smaller.")
                return@launch
            }

            val listing = MarketItem(
                id = "",
                title = cleanTitle,
                price = price,
                images = uploaded,
                sellerUsername = p.username,
                sellerAvatar = p.avatarUrl,
                sellerName = p.fullName.ifBlank { p.username },
                // Contact details become listing-public only when the seller
                // explicitly enables the matching contact option.
                sellerPhone = cleanPhone.takeIf { MarketContactChannel.PHONE in cleanContactOptions }.orEmpty(),
                sellerWhatsapp = cleanWhatsapp.takeIf { MarketContactChannel.WHATSAPP in cleanContactOptions }.orEmpty(),
                sellerIsVerified = p.activeVerificationBadge() != VerificationBadge.NONE,
                verificationBadge = p.activeVerificationBadge(),
                university = p.university,
                location = p.currentCityState,
                category = category,
                condition = condition,
                description = cleanDescription,
                postedTime = "Just now",
                quantity = quantity.coerceIn(1,9999),
                isNegotiable = negotiable,
                deliveryMethod = deliveryMethod,
                pickupLocation = pickupLocation.trim(),
                videoUrl = videoUrl.orEmpty(),
                mediaDigest = coverDigest,
                contactOptions = cleanContactOptions
            )

            if (supabaseService.createMarketItem(listing)) {
                val live = runCatching { supabaseService.fetchMarketItems(limit = 40, query = marketQuery, category = marketCategory, university = marketUniversity, sort = marketSort, minPrice = marketMinPrice, maxPrice = marketMaxPrice, savedOnly = marketSavedOnly, verifiedOnly = marketVerifiedOnly) }
                    .getOrDefault(_uiState.value.marketItems)
                _uiState.value = _uiState.value.copy(
                    marketItems = live,
                    isPostItemOpen = false,
                    isPublishingMarketItem = false,
                    marketHasMore = live.size >= 40,
                    marketErrorMessage = null
                )
                persistExtendedCache()
                showToast("Product published to BLINK Market.")
            } else {
                uploaded.forEach { supabaseService.deleteStagedMarketMedia(p.id, it) }
                if (!videoUrl.isNullOrBlank()) supabaseService.deleteStagedMarketVideo(p.id,videoUrl)
                _uiState.value = _uiState.value.copy(isPublishingMarketItem = false)
                showToast("Product wasn't published. Check your seller status and details.")
            }
        }
    }

    fun makeMarketOffer(item: MarketItem, price: Long, message: String) {
        if (item.id.isBlank() || price <= 0L) return
        viewModelScope.launch {
            val created = supabaseService.makeMarketOffer(item.id, price, message)
            showToast(if (created) "Your offer was sent privately to the seller."
                else "Couldn't send this offer. Check that you have no other pending offer.")
        }
    }

    fun requestMarketModerationReview(item: MarketItem, reason: String) {
        if (item.id.isBlank() || reason.trim().length < 15) return
        viewModelScope.launch {
            val sent = supabaseService.requestMarketModerationReview(item.id, reason)
            showToast(if (sent) "Your listing has been submitted for a moderation review."
                else "Couldn't submit the review. Please try again.")
        }
    }

    fun confirmMarketAvailability(item: MarketItem) {
        if (item.id.isBlank()) return
        viewModelScope.launch {
            val confirmed = supabaseService.confirmMarketAvailability(item.id)
            showToast(if (confirmed) "Availability confirmed for another 30 days."
                else "Couldn't renew availability. Check your seller verification.")
            if (confirmed) refreshMarketItems()
        }
    }

    fun openProductDetail(item: MarketItem) {
        val current = _uiState.value
        _uiState.value = current.copy(
            navigationHistory = pushRoute(
                current, navigationEntry(current).copy(viewingProduct = item)
            ),
            viewingProduct = item
        )
        if (item.id.isBlank() || !_uiState.value.isOnline) return
        viewModelScope.launch {
            // Opening a detail route is only a candidate exposure. Count it after
            // two seconds with the same listing still genuinely on screen.
            kotlinx.coroutines.delay(2_000L)
            if (_uiState.value.viewingProduct?.id != item.id || !_uiState.value.isOnline) {
                return@launch
            }
            val count = supabaseService.recordMarketView(item.id) ?: return@launch
            val latest = _uiState.value
            val currentBaseline = latest.viewingProduct
                ?.takeIf { it.id == item.id }?.viewsCount
                ?: item.viewsCount
            if (count > currentBaseline) {
                com.example.data.views.MarketViewDisplayCoordinator.recordExposure(
                    itemId = item.id,
                    modelCount = currentBaseline,
                    authoritativeCount = count,
                )
            }
            val update: (MarketItem) -> MarketItem = { current ->
                if (current.id == item.id) current.copy(viewsCount = count) else current
            }
            _uiState.value = latest.copy(
                marketItems = latest.marketItems.map(update),
                viewingProduct = latest.viewingProduct?.let(update)
            )
        }
    }

    fun openMarketFromNotification(marketId: String?) {
        setTab(MainTab.MARKET)
        val cleanId = marketId?.trim().orEmpty()
        if (cleanId.isBlank()) return

        _uiState.value.marketItems.firstOrNull { it.id == cleanId }?.let {
            openProductDetail(it)
            return
        }

        viewModelScope.launch {
            val item = runCatching { supabaseService.fetchMarketItemById(cleanId) }.getOrNull()
            if (item == null) {
                showToast("This marketplace listing is no longer available.")
                return@launch
            }
            val current = _uiState.value
            _uiState.value = current.copy(
                marketItems = (listOf(item) + current.marketItems.filterNot { it.id == item.id })
            )
            openProductDetail(item)
        }
    }

    fun closeProductDetail() {
        if (_uiState.value.viewingProduct == null || !navigateBackInHistory()) {
            _uiState.value = _uiState.value.copy(viewingProduct = null)
        }
    }

    fun toggleMarketSaved(item: MarketItem) {
        if (item.id.isBlank() || !marketplaceSaveInFlight.add(item.id)) return
        val previousSaved = item.isSaved
        val previousCount = item.savesCount
        val optimisticSaved = !previousSaved
        fun optimistic(row: MarketItem): MarketItem =
            if (row.id == item.id) row.copy(
                isSaved = optimisticSaved,
                savesCount = (row.savesCount + if (optimisticSaved) 1 else -1).coerceAtLeast(0)
            ) else row
        val current = _uiState.value
        _uiState.value = current.copy(
            marketItems = current.marketItems.map(::optimistic),
            viewingProduct = current.viewingProduct?.let(::optimistic)
        )
        viewModelScope.launch {
            try {
                val saved = supabaseService.toggleMarketWishlist(item.id)
                fun reconcile(row: MarketItem): MarketItem =
                    if (row.id == item.id) row.copy(
                        isSaved = saved ?: previousSaved,
                        savesCount = if (saved == null) previousCount else row.savesCount
                    ) else row
                // Reconcile just this listing. Do not overwrite a newer app state.
                val latest = _uiState.value
                _uiState.value = latest.copy(
                    marketItems = latest.marketItems.map(::reconcile),
                    viewingProduct = latest.viewingProduct?.let(::reconcile)
                )
                if (saved == null) showToast("Couldn't update saved listing.")
                else persistExtendedCache()
            } finally {
                marketplaceSaveInFlight.remove(item.id)
            }
        }
    }

    fun requestMarketplaceOrder(item: MarketItem, quantity: Int) {
        if (item.id.isBlank() || item.isSold || item.status != "active" ||
            quantity !in 1..20 || item.quantity < quantity) {
            showToast("This listing is no longer available in the requested quantity.")
            return
        }
        if (_uiState.value.isRequestingMarketOrder) return
        _uiState.value = _uiState.value.copy(isRequestingMarketOrder = true)
        viewModelScope.launch {
            try {
                val orderId = supabaseService.createMarketplaceOrder(item.id, quantity)
                if (orderId != null) {
                    showToast("Purchase request sent. Continue in BLINK DM to arrange pickup or delivery.")
                    if (item.sellerUsername.isNotBlank()) {
                        openChatWithUser(item.sellerUsername, item.sellerName, item.sellerAvatar)
                    }
                } else {
                    showToast("Couldn't create the purchase request. The item may have changed.")
                }
            } finally {
                _uiState.value = _uiState.value.copy(isRequestingMarketOrder = false)
            }
        }
    }

    fun reportMarketItem(item: MarketItem, reason: String, details: String = "") {
        if (item.id.isBlank()) return
        viewModelScope.launch {
            if (supabaseService.reportMarketItem(item.id, reason, details)) {
                showToast("Listing reported. Thank you for helping keep Market safe.")
            } else {
                showToast("Couldn't submit that report.")
            }
        }
    }

    fun updateMarketListingStatus(item: MarketItem, status: String) {
        if (item.id.isBlank()) return
        viewModelScope.launch {
            if (supabaseService.updateMarketListingStatus(item.id, status)) {
                val live = runCatching { supabaseService.fetchMarketItems(limit = 40, query = marketQuery, category = marketCategory, sort = marketSort, minPrice = marketMinPrice, maxPrice = marketMaxPrice, savedOnly = marketSavedOnly, verifiedOnly = marketVerifiedOnly) }
                    .getOrDefault(_uiState.value.marketItems)
                val latest = _uiState.value
                val updatedViewing = latest.viewingProduct?.let { current ->
                    if (current.id == item.id) {
                        current.copy(status = status, isSold = status == "sold")
                    } else {
                        current
                    }
                }
                _uiState.value = latest.copy(
                    marketItems = live,
                    viewingProduct = updatedViewing
                )
                persistExtendedCache()
                showToast("Listing updated.")
            } else {
                showToast("Couldn't update the listing.")
            }
        }
    }

    fun deleteMarketListing(item: MarketItem) {
        if (item.id.isBlank()) return
        viewModelScope.launch {
            if (supabaseService.deleteMarketListing(item.id)) {
                _uiState.value = _uiState.value.copy(
                    marketItems = _uiState.value.marketItems.filterNot { it.id == item.id },
                    viewingProduct = null
                )
                persistExtendedCache()
                showToast("Listing removed.")
            } else {
                showToast("Couldn't remove the listing.")
            }
        }
    }

    fun activateSellerAccount(draft: SellerApplicationDraft, submit: Boolean) {
        val snapshot = _uiState.value
        val current = snapshot.myProfile
        if (submit && !current.hasActiveMarketVerification()) {
            showToast("An active Blue or Gold badge is required to submit. Save a draft and renew your verification first.")
            return
        }
        if (submit && (
                draft.storeName.trim().length !in 2..80 ||
                draft.description.trim().length !in 20..1000 ||
                draft.university.isBlank() || draft.state.isBlank() || draft.city.trim().length < 2 ||
                draft.categories.isEmpty() || draft.categories.size > 6 ||
                (!draft.offersDelivery && !draft.offersPickup)
            )) {
            showToast("Complete the required store, location, product and fulfilment details before submitting.")
            return
        }
        _uiState.value = snapshot.copy(isSellerActivationLoading = true)
        viewModelScope.launch {
            try {
                val saved = supabaseService.saveMarketSellerApplication(draft, submit)
                val status = saved.optString("status", if (submit) "submitted" else "draft")
                val reason = saved.optString("review_reason", "")
                val fresh = if (submit) runCatching { profileRepository.fetchById(current.id) }.getOrNull() else null
                _uiState.value = _uiState.value.copy(
                    myProfile = fresh ?: _uiState.value.myProfile,
                    sellerApplicationStatus = status,
                    sellerApplicationReviewReason = reason,
                    sellerApplicationDraft = draft,
                    isSellerActivationLoading = false,
                    isBecomeSellerOpen = !submit,
                    showSellerCongratulationsDialog = submit
                )
                if (fresh != null) {
                    saveLocalProfile(fresh)
                    persistProfile(fresh)
                    persistExtendedCache()
                }
                showToast(if (submit)
                    "Seller application submitted. BLINK will review it before listings can be published."
                else "Seller draft saved securely.")
            } catch (failure: Exception) {
                _uiState.value = _uiState.value.copy(isSellerActivationLoading = false)
                val backendMessage = failure.message.orEmpty()
                val normalizedMessage = backendMessage.lowercase()
                val userMessage = when {
                    "pgrst202" in normalizedMessage ||
                        "schema cache" in normalizedMessage ||
                        "save_market_seller_application" in normalizedMessage ->
                        "Seller applications are temporarily unavailable. Your entries are still on this screen; please try again shortly."
                    "incomplete_seller_application" in normalizedMessage ->
                        "Complete the required store, location, category and fulfilment details before submitting."
                    "verification_required_or_expired" in normalizedMessage ->
                        "An active Blue or Gold BLINK verification is required before submitting. You can save a draft and renew verification first."
                    "invalid_seller_phone" in normalizedMessage ->
                        "Enter a valid phone number containing 10–15 digits."
                    "invalid_seller_whatsapp" in normalizedMessage ->
                        "Enter a valid WhatsApp number containing 10–15 digits."
                    "phone_visibility_requires_number" in normalizedMessage ->
                        "Add a phone number before making it visible to buyers."
                    "whatsapp_visibility_requires_number" in normalizedMessage ->
                        "Add a WhatsApp number before making it visible to buyers."
                    "seller_already_approved" in normalizedMessage ->
                        "Your store is already approved. Use your seller settings to update its details."
                    "unable to resolve host" in normalizedMessage ||
                        "timeout" in normalizedMessage ||
                        "network" in normalizedMessage ||
                        "connection" in normalizedMessage ->
                        "We couldn't reach BLINK. Your entries are still on this screen; check your connection and retry."
                    else ->
                        "We couldn't save your seller application. Your entries are still on this screen; please try again."
                }
                showToast(userMessage)
                Log.w(TAG, "MARKET_APPLICATION_SAVE failed", failure)
            }
        }
    }

    fun requestMarketUniversityAddition(name: String, state: String, ownership: String) {
        viewModelScope.launch {
            runCatching { supabaseService.requestMarketUniversityAddition(name, state, ownership) }
                .onSuccess { showToast(if (it) "University request sent to BLINK for review." else "University request was not confirmed.") }
                .onFailure { showToast(it.message?.takeIf(String::isNotBlank) ?: "University request failed.") }
        }
    }

    fun appealMarketSellerDecision(reason: String) {
        viewModelScope.launch {
            runCatching { supabaseService.appealMarketSellerDecision(reason) }
                .onSuccess {
                    if (it) showToast("Your appeal has been submitted for BLINK review.")
                    openBecomeSeller(true)
                }
                .onFailure { showToast(it.message?.takeIf(String::isNotBlank) ?: "Your appeal could not be submitted.") }
        }
    }

    fun dismissSellerCongratulations() {
        _uiState.value = _uiState.value.copy(showSellerCongratulationsDialog = false)
    }

    fun endorseSkill(skill: String) {
        val viewing = _uiState.value.viewingProfile
        val target = viewing ?: _uiState.value.myProfile
        val targetUsername = target.username
        if (targetUsername.isBlank()) return

        fun toggled(profile: UserProfile): UserProfile {
            return profile.copy(
                skillEndorsements = profile.skillEndorsements.map {
                    if (it.skill.equals(skill, true)) {
                        it.copy(
                            endorsedByMe = !it.endorsedByMe,
                            endorsements = (it.endorsements + if (!it.endorsedByMe) 1 else -1)
                                .coerceAtLeast(0)
                        )
                    } else it
                }.toMutableList()
            )
        }

        val beforeViewing = _uiState.value.viewingProfile
        val beforeMine = _uiState.value.myProfile
        if (viewing != null) {
            _uiState.value = _uiState.value.copy(viewingProfile = toggled(viewing))
        } else {
            _uiState.value = _uiState.value.copy(myProfile = toggled(beforeMine))
        }

        viewModelScope.launch {
            val success = supabaseService.recordSkillEndorsement(
                targetUsername,
                skill,
                _uiState.value.myProfile.username
            )
            if (success) {
                showToast("Endorsement updated for $skill.")
            } else {
                _uiState.value = _uiState.value.copy(
                    viewingProfile = beforeViewing,
                    myProfile = beforeMine
                )
                showToast("Couldn't update the endorsement.")
            }
        }
    }

    fun applyVerification(
        tier: VerificationBadge,
        paymentReference: String = "",
        amount: Int = if (tier == VerificationBadge.GOLD) 2000 else 800
    ) {
        if (tier == VerificationBadge.NONE) return
        val reference = paymentReference.trim()
        if (reference.isBlank()) {
            showToast("Secure cash checkout is not connected yet. Use Blink Coins for BLINK Verified.")
            return
        }
        viewModelScope.launch {
            val success = supabaseService.submitVerificationRequest(
                if (tier == VerificationBadge.GOLD) "GOLD" else "BLUE",
                reference,
                amount
            )
            if (success) {
                _uiState.value = _uiState.value.copy(isGetVerifiedOpen = false)
                showToast("Verification request submitted. Your badge will activate only after approval.")
            } else {
                showToast("Couldn't submit the verification request.")
            }
        }
    }

    suspend fun recordTriviaResult(questionId: String, correct: Boolean): GameActionResult? {
        val result = supabaseService.recordTriviaResult(questionId, correct)
        if (result != null) {
            val live = runCatching { supabaseService.fetchGameLeaderboard() }
                .getOrDefault(_uiState.value.gameLeaderboardUsers)
            _uiState.value = _uiState.value.copy(gameLeaderboardUsers = live)
        }
        return result
    }

    fun recordPostView(postId: String) {
        viewModelScope.launch {
            val views = supabaseService.recordPostView(postId, _uiState.value.myProfile.username)
            if (views <= 0) return@launch
            _uiState.value = _uiState.value.copy(
                posts = _uiState.value.posts.map { if (it.id == postId) it.copy(viewsCount = maxOf(it.viewsCount, views)) else it },
                followingPosts = _uiState.value.followingPosts.map { if (it.id == postId) it.copy(viewsCount = maxOf(it.viewsCount, views)) else it },
                reels = _uiState.value.reels.map { if (it.id == postId) it.copy(viewsCount = maxOf(it.viewsCount, views)) else it }
            )
            persistCurrentFeed()
        }
    }

    fun handleNotificationClick(activity: ActivityItem) {
        _uiState.value = _uiState.value.copy(
            isActivityOpen = false,
            activities = _uiState.value.activities.map {
                if (it.id == activity.id) it.copy(isUnread = false) else it
            }
        )
        viewModelScope.launch {
            val synced = runCatching { supabaseService.markActivityRead(activity.id) }.getOrDefault(false)
            if (!synced) {
                _uiState.value = _uiState.value.copy(
                    activities = _uiState.value.activities.map {
                        if (it.id == activity.id) it.copy(isUnread = true) else it
                    }
                )
            }
        }

        if (activity.targetType.equals("CHAT", ignoreCase = true)) {
            val actorId = activity.user.trim()
            val cached = cachedProfile(actorId)
            if (cached != null && cached.username.isNotBlank()) {
                setTab(MainTab.MESSAGES)
                openChatWithUser(cached.username, cached.fullName, cached.avatarUrl)
                return
            }
            if (actorId.isBlank() || !_uiState.value.isOnline) {
                if (actorId.isBlank()) openActivity(true)
                else showToast("This conversation isn't available offline yet.")
                return
            }
            viewModelScope.launch {
                val profile = runCatching { supabaseService.fetchProfileById(actorId) }.getOrNull()
                if (profile != null && profile.username.isNotBlank()) {
                    val latest = _uiState.value
                    _uiState.value = latest.copy(
                        profiles = listOf(profile) + latest.profiles.filterNot {
                            it.id == profile.id || it.username.equals(profile.username, true)
                        }
                    )
                    persistProfile(profile)
                    setTab(MainTab.MESSAGES)
                    openChatWithUser(profile.username, profile.fullName, profile.avatarUrl)
                } else {
                    openActivity(true)
                    showToast("This conversation is no longer available.")
                }
            }
            return
        }

        // These destination types are handled by MainActivity after read acknowledgement.
        if (activity.targetType?.lowercase() in setOf(
                "channel", "giveaway", "drops", "boost", "wallet", "coins", "coin", "reward", "coin_gift", "items"
            )) return

        activity.targetPostId?.let { postId ->
            val target = (_uiState.value.posts + _uiState.value.followingPosts + _uiState.value.reels).find { it.id == postId }
            val isReel = activity.targetType.equals("reel", ignoreCase = true) || target?.isReel == true
            _uiState.value = _uiState.value.copy(
                selectedTab = MainTab.HOME,
                feedSubTab = if (isReel) 1 else 0,
                routedReelId = postId.takeIf { isReel }
            )
            handleDeepLink(
                AppDeepLink(
                    type = if (isReel) ShareContentType.REEL else ShareContentType.POST,
                    id = postId
                )
            )
            if (activity.category == NotificationFilter.COMMENTS && target != null) {
                openCommentsForPost(postId)
            }
            return
        }

        activity.targetMarketId?.let { marketId ->
            openMarketFromNotification(marketId)
            return
        }

        if (activity.user.isNotBlank()) {
            openProfile(activity.user)
        } else {
            openActivity(true)
        }
    }

    fun toggleActivityReadState(activity: ActivityItem) {
        val initiatingAccount = _uiState.value.myProfile.id
        val newUnreadState = !activity.isUnread
        _uiState.value = _uiState.value.copy(
            activities = _uiState.value.activities.map {
                if (it.id == activity.id) it.copy(isUnread = newUnreadState) else it
            }
        )
        persistExtendedCache()

        viewModelScope.launch {
            val synced = runCatching {
                if (newUnreadState) {
                    supabaseService.markActivityUnread(activity.id)
                } else {
                    supabaseService.markActivityRead(activity.id)
                }
            }.getOrDefault(false)

            if (_uiState.value.myProfile.id != initiatingAccount) return@launch
            if (!synced) {
                _uiState.value = _uiState.value.copy(
                    activities = _uiState.value.activities.map {
                        if (it.id == activity.id) it.copy(isUnread = activity.isUnread) else it
                    }
                )
                persistExtendedCache()
                showToast("Couldn't sync notification read status.")
            } else persistExtendedCache()
        }
    }

    fun markAllActivitiesRead() {
        val initiatingAccount = _uiState.value.myProfile.id
        val unreadIds = _uiState.value.activities.filter { it.isUnread }.mapTo(hashSetOf()) { it.id }
        if (unreadIds.isEmpty()) return
        _uiState.value = _uiState.value.copy(
            activities = _uiState.value.activities.map { it.copy(isUnread = false) }
        )
        viewModelScope.launch {
            val success = runCatching { supabaseService.markAllActivitiesRead() }.getOrDefault(false)
            if (_uiState.value.myProfile.id != initiatingAccount) return@launch
            if (!success) {
                _uiState.value = _uiState.value.copy(
                    activities = _uiState.value.activities.map {
                        if (it.id in unreadIds) it.copy(isUnread = true) else it
                    }
                )
                showToast("Couldn't sync notification read status.")
            }
            persistExtendedCache()
        }
    }

    fun logout() {
        // Account-scoped, queued private picture drafts must never be sent by the
        // next user who signs in on this device.
        WorkManager.getInstance(appContext).cancelAllWorkByTag("blink_chat_picture")
        WorkManager.getInstance(appContext).cancelAllWorkByTag("blink_chat_attachment")
        BlinkPostOutbox.cancelAll(appContext)
        pendingAttachments.values.forEach { attachment ->
            cleanupPrivatePictureSource(attachment.uri)
        }
        pendingAttachments.clear()
        cancelledImageUploads.clear()
        java.io.File(appContext.filesDir, "blink-chat-image-outbox")
            .listFiles()?.forEach { runCatching { it.delete() } }
        java.io.File(appContext.filesDir, "blink-chat-attachment-outbox")
            .listFiles()?.forEach { runCatching { it.delete() } }
        startupPreparedUserIds.clear()
        realtimeManager.disconnect()
        viewModelScope.launch {
            runCatching { supabaseService.setMyPresence(false) }
            runCatching { authRepository.signOut() }
            SupabaseService.clearSession(); prefs.edit().clear().apply()
            _uiState.value = BlinkUiState(destination = AppDestination.ONBOARDING, isDarkMode = _uiState.value.isDarkMode)
            showToast("Logged out successfully.")
        }
    }

    fun updatePresence(online: Boolean) {
        viewModelScope.launch {
            runCatching { supabaseService.setMyPresence(online) }
        }
    }

    fun openStory(story: Story) { val updated = _uiState.value.stories.map { if (it.id == story.id) it.copy(hasUnseen = false) else it }; _uiState.value = _uiState.value.copy(stories = updated, activeViewingStory = updated.find { it.id == story.id } ?: story.copy(hasUnseen = false)); markStoryViewed(story.id) }
    fun closeStory() { _uiState.value = _uiState.value.copy(activeViewingStory = null) }
    fun createStory(storyImage: String, caption: String, faculty: String = "") {
        val p=_uiState.value.myProfile
        val s=Story(UUID.randomUUID().toString(),p.username,p.avatarUrl,false,true,storyImage,caption,"Just now",faculty.ifBlank{p.faculty},p.university,0,false,p.activeVerificationBadge())
        viewModelScope.launch(Dispatchers.IO){
            if(postRepository.createStory(s,false)){
                _uiState.value=_uiState.value.copy(stories=listOf(s)+_uiState.value.stories.filter{it.id!="story_me"&&it.id!=s.id})
                showToast("✨ Story published!")
            }else showToast("Couldn't save your story. Please try again.")
        }
    }

    fun publishStory(uriString:String,caption:String,isVideo:Boolean){
        if(_uiState.value.isCreatingStory)return
        _uiState.value=_uiState.value.copy(isCreatingStory=true)
        viewModelScope.launch{
            try{
                val uid=supabaseService.getCurrentUserId()?:throw IllegalStateException("Please sign in again.")
                val uri=Uri.parse(uriString)
                val mime=appContext.contentResolver.getType(uri)?:if(isVideo)"video/mp4" else "image/jpeg"
                val bytes=withContext(Dispatchers.IO){appContext.contentResolver.openInputStream(uri)?.use{it.readBytes()}}?:throw IllegalStateException("Unable to read selected media.")
                val url=postRepository.uploadStoryMedia(uid,bytes,mime,isVideo)?:throw IllegalStateException("Story upload failed.")
                val p=_uiState.value.myProfile
                val story=Story(UUID.randomUUID().toString(),p.username,p.avatarUrl,false,true,url,caption.trim(),"Just now",p.faculty,p.university,0,false,p.activeVerificationBadge())
                if(!postRepository.createStory(story,isVideo))throw IllegalStateException("Story save failed.")
                _uiState.value=_uiState.value.copy(stories=listOf(story)+_uiState.value.stories.filter{it.id!="story_me"&&it.id!=story.id},isCreateStoryOpen=false)
                showToast("Story shared.")
            }catch(e:Exception){
                Log.e(TAG,"publishStory failed",e)
                showToast("Unable to share your story. Please try again.")
            }finally{
                _uiState.value=_uiState.value.copy(isCreatingStory=false)
            }
        }
    }
    fun markStoryViewed(storyId: String) { _uiState.value = _uiState.value.copy(stories = _uiState.value.stories.map { if (it.id == storyId) it.copy(hasUnseen = false) else it }); if (storyId != "story_me") viewModelScope.launch(Dispatchers.IO) { postRepository.markStoryViewed(storyId) } }
    fun toggleStoryLike(storyId: String) {
        var next = false
        var count = 0
        val before = _uiState.value.stories
        val updated = before.map {
            if (it.id == storyId) {
                next = !it.isLiked
                count = (it.likesCount + if (next) 1 else -1).coerceAtLeast(0)
                it.copy(isLiked = next, likesCount = count)
            } else it
        }
        _uiState.value = _uiState.value.copy(
            stories = updated,
            activeViewingStory = updated.find { it.id == storyId } ?: _uiState.value.activeViewingStory
        )
        viewModelScope.launch(Dispatchers.IO) {
            val success = runCatching {
                postRepository.toggleStoryLike(storyId, next, count)
            }.getOrDefault(false)
            if (!success) {
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        stories = before,
                        activeViewingStory = before.find { it.id == storyId } ?: _uiState.value.activeViewingStory
                    )
                    showToast("Couldn't update the story like.")
                }
            }
        }
    }

    fun reactToStory(storyId: String, emoji: String) {
        viewModelScope.launch {
            val success = runCatching { postRepository.reactToStory(storyId, emoji) }.getOrDefault(false)
            if (success) showToast("Reacted $emoji")
            else showToast("Reaction wasn't sent.")
        }
    }

    fun replyToStory(storyUsername: String, replyText: String) {
        val cleanText = replyText.trim()
        val cleanUser = storyUsername.trim().removePrefix("@")
        if (cleanText.isBlank() || cleanUser.isBlank() || cleanUser.equals("null", true)) return
        viewModelScope.launch {
            chatRepository.sendMessage(cleanUser, cleanText).fold(
                onSuccess = {
                    showToast("💬 Message sent to @$cleanUser")
                    supabaseService.recordActivity(
                        cleanUser,
                        "replied to your story",
                        NotificationFilter.ALL,
                        targetUsername = _uiState.value.myProfile.username,
                        targetType = "CHAT"
                    )
                },
                onFailure = { showToast("Story reply wasn't sent.") }
            )
        }
    }

    override fun onCleared() {
        chatImageObservers.forEach { (source, observer) -> source.removeObserver(observer) }
        chatImageObservers.clear()
        super.onCleared()
    }

    fun showToast(message: String) { _snackBarMessages.tryEmit(message) }
}

private fun String.capitalizeWords(): String = split(" ").filter { it.isNotBlank() }.joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }
