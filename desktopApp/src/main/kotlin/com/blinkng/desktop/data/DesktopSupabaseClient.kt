package com.blinkng.desktop.data

import com.blinkng.shared.BlinkSmartTags
import com.blinkng.shared.ProfileVisitSettings
import com.blinkng.shared.ProfileVisitor
import com.blinkng.shared.ProfileVisitHistory
import com.blinkng.shared.ProfileContentMetrics
import com.blinkng.shared.BlinkActivityPulseDefaults
import com.blinkng.shared.BlinkActivityPulsePolicy
import com.blinkng.shared.BlinkBackendDefaults
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.OutputStream
import java.io.FileInputStream
import java.io.File
import okio.BufferedSink
import java.io.ByteArrayOutputStream
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import com.blinkng.shared.BlinkChatUploadProgress
import com.blinkng.shared.BlinkChatAttachmentKind
import com.blinkng.shared.BlinkChatPhotoAlbum
import com.blinkng.shared.BlinkChatImageQuality
import com.blinkng.shared.BlinkOnboardingPolicy
import com.blinkng.shared.BlinkAuthFeedback
import com.blinkng.shared.discovery.BlinkReferralPolicy
import com.blinkng.shared.discovery.BlinkReferralSuggestion
import com.blinkng.shared.discovery.BlinkReferralStats
import com.blinkng.shared.discovery.BlinkReferralGrowthStats
import com.blinkng.shared.discovery.BlinkReferralCoinStatus
import com.blinkng.shared.discovery.BlinkReferralSourceStats
import com.blinkng.shared.discovery.BlinkReferralLeaderboardEntry
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.awt.Desktop
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

private class DesktopApiException(
    val statusCode: Int,
    val responseBody: String,
    message: String,
) : IllegalStateException(message)

data class DesktopPendingGroupInvite(
    val groupId: String,
    val groupTitle: String,
    val inviterUsername: String,
)

class DesktopSupabaseClient(
    private val sessionStore: DesktopSessionStore = DesktopSessionStore(),
    httpClient: OkHttpClient? = null,
    initialSession: DesktopSession? = null,
) {
    private val baseUrl = BlinkBackendDefaults.resolve(
        System.getenv("SUPABASE_URL") ?: System.getenv("VITE_SUPABASE_URL"),
        BlinkBackendDefaults.SUPABASE_URL,
    ).trimEnd('/')
    private val anonKey = BlinkBackendDefaults.resolve(
        System.getenv("SUPABASE_ANON_KEY") ?: System.getenv("VITE_SUPABASE_ANON_KEY"),
        BlinkBackendDefaults.SUPABASE_ANON_KEY,
    )
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val http = httpClient ?: OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .build()
    private val profileCache = mutableMapOf<String, DesktopProfile>()
    private data class DesktopDiscoveryState(
        val requestSeed: String,
        val asOf: String? = null,
        val cursorScore: String? = null,
        val cursorPostId: String? = null,
    )
    private val discoveryState = mutableMapOf<String, DesktopDiscoveryState>()

    private data class DesktopFeedPageHydration(
        val authors: Map<String, DesktopProfile>,
        val likedIds: Set<String>,
        val bookmarkedIds: Set<String>,
        val repostedIds: Set<String>,
        val pollPostIds: Set<String>,
        val pollMetadataAvailable: Boolean,
    )

    @Volatile
    var session: DesktopSession? = initialSession ?: sessionStore.load()
        private set

    suspend fun restoreSession(): DesktopSession? = withContext(Dispatchers.IO) {
        val stored = session ?: return@withContext null
        runCatching {
            ensureFreshSession()
            fetchProfile(requireSession().userId)
            session
        }.getOrElse { error ->
            if (isConfirmedSessionExpiry(error)) {
                clearSession()
                null
            } else {
                // Network outages, 5xx responses, rate limits and temporary profile
                // failures must not erase a valid desktop session.
                session ?: stored
            }
        }
    }

    suspend fun signIn(email: String, password: String): DesktopSession = withContext(Dispatchers.IO) {
        val identifier = email.trim().lowercase()
        require(identifier.isNotBlank()) { "Email or username is required." }
        require(password.isNotBlank()) { "Password is required." }
        val body = JSONObject().put("username", identifier.removePrefix("@")).put("password", password)
        val response = try {
            // An invalid email login must not be retried as a username: that masked
            // wrong-password messages and caused duplicate authentication requests.
            if (identifier.contains("@") && !identifier.startsWith("@")) {
                authPost("/auth/v1/token?grant_type=password",
                    JSONObject().put("email", identifier).put("password", password))
            } else {
                authPost("/functions/v1/username-login", body)
            }
        } catch (error: Exception) {
            val code = (error as? DesktopApiException)?.statusCode
            val feedback = when {
                code == 402 -> BlinkAuthFeedback.friendly("HTTP 402", "Unable to sign in.")
                code == 429 -> "Too many attempts. Please wait a little and try again."
                code != null && code in 500..599 -> "Unable to sign in. Please try again later."
                else -> BlinkAuthFeedback.friendly(error.message, "Unable to sign in.")
            }
            throw IllegalStateException(feedback, error)
        }
        saveAuthResponse(response, identifier)
    }

    suspend fun signUp(
        email: String,
        password: String,
        fullName: String,
    ): DesktopSession {
        val temporaryUsername = "blink_" + UUID.randomUUID()
            .toString()
            .replace("-", "")
            .take(12)
        return signUp(email, password, temporaryUsername, fullName)
    }

    suspend fun signUpWithReferral(
        email: String,
        password: String,
        fullName: String,
        referrerId: String?,
    ): DesktopSession {
        val username = "blink_" + UUID.randomUUID().toString().replace("-", "").take(12)
        return signUp(email, password, username, fullName, referrerId)
    }

    suspend fun signUp(
        email: String,
        password: String,
        username: String,
        fullName: String,
        referrerId: String? = null,
    ): DesktopSession = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim().lowercase()
        val cleanUsername = username.trim().lowercase().removePrefix("@").replace(" ", "_")
        require(cleanEmail.contains("@")) { "Enter a valid email address." }
        require(cleanUsername.length >= 3) { "Username must be at least 3 characters." }
        require(BlinkOnboardingPolicy.isStrongPassword(password)) {
            "Use at least 8 characters with uppercase, lowercase, a number, and a symbol."
        }
        val body = JSONObject()
            .put("email", cleanEmail)
            .put("password", password)
            .put(
                "data",
                JSONObject()
                    .put("username", cleanUsername)
                    .put("full_name", fullName.trim().ifBlank { cleanUsername })
                    .put("name", fullName.trim().ifBlank { cleanUsername })
                    .apply {
                        referrerId?.takeIf { runCatching { UUID.fromString(it) }.isSuccess }
                            ?.let { put("blink_referrer_id", it) }
                    },
            )
        val response = authPost("/auth/v1/signup", body)
        if (response.optString("access_token").isBlank()) {
            throw IllegalStateException("Account created. Check your email to confirm it, then sign in.")
        }
        saveAuthResponse(response, cleanEmail)
    }

    suspend fun findReferrers(query: String, offset: Int = 0): List<BlinkReferralSuggestion> =
        withContext(Dispatchers.IO) {
            val clean = BlinkReferralPolicy.normalizedQuery(query)
            if (clean.isBlank()) return@withContext emptyList()
            val payload = JSONObject().put("p_query", clean).put("p_limit", 10)
                .put("p_offset", offset.coerceIn(0, 500))
            val request = Request.Builder()
                .url("$baseUrl/rest/v1/rpc/blink_referrer_suggestions")
                .header("apikey", anonKey)
                .header("Authorization", "Bearer $anonKey")
                .header("Accept", "application/json")
                .post(payload.toString().toRequestBody(jsonMedia))
                .build()
            val rows = JSONArray(execute(request))
            (0 until rows.length()).map { i ->
                val x = rows.getJSONObject(i)
                BlinkReferralSuggestion(
                    id = x.getString("id"),
                    username = x.getString("username"),
                    fullName = x.optString("full_name"),
                    avatarUrl = x.optString("avatar_url").takeIf(String::isNotBlank),
                    university = x.optString("university").takeIf(String::isNotBlank),
                    isVerified = x.optBoolean("is_verified"),
                    verificationBadge = x.optString("verification_badge").takeIf(String::isNotBlank),
                )
            }
        }

    suspend fun dispatchConfirmedReferralPushes() = withContext(Dispatchers.IO) {
        val rows = postArray(
            "/rest/v1/rpc/blink_my_referral_push_ids",
            JSONObject(), "return=representation",
        )
        for (i in 0 until rows.length().coerceAtMost(3)) {
            val notificationId = rows.getJSONObject(i).optString("notification_id")
            if (notificationId.isBlank()) continue
            execute(authenticatedRequest("/functions/v1/send-activity-notification")
                .post(JSONObject().put("notification_id", notificationId).toString()
                    .toRequestBody(jsonMedia))
                .build())
        }
    }

    suspend fun referralRecommendations(): List<BlinkReferralSuggestion> = withContext(Dispatchers.IO) {
        val rows = postArray(
            "/rest/v1/rpc/blink_referral_recommendations",
            JSONObject().put("p_limit", 10),
            "return=representation",
        )
        (0 until rows.length()).map { i ->
            val person = rows.getJSONObject(i)
            BlinkReferralSuggestion(
                id = person.getString("id"),
                username = person.getString("username"),
                fullName = person.optString("full_name"),
                avatarUrl = person.optString("avatar_url").takeIf(String::isNotBlank),
                university = person.optString("university").takeIf(String::isNotBlank),
                isVerified = person.optBoolean("is_verified"),
                verificationBadge = person.optString("verification_badge").takeIf(String::isNotBlank),
            )
        }
    }

    suspend fun searchPeopleWithReferralRelevance(query: String): List<BlinkReferralSuggestion> =
        withContext(Dispatchers.IO) {
            val clean = BlinkReferralPolicy.normalizedQuery(query)
            if (clean.isBlank()) return@withContext emptyList()
            val rows = postArray("/rest/v1/rpc/blink_referral_profile_search",
                JSONObject().put("p_query",clean).put("p_limit",20), "return=representation")
            (0 until rows.length()).map { index ->
                val x = rows.getJSONObject(index)
                BlinkReferralSuggestion(
                    id = x.getString("id"), username = x.getString("username"),
                    fullName = x.optString("full_name"),
                    avatarUrl = x.optString("avatar_url").takeIf(String::isNotBlank),
                    university = x.optString("university").takeIf(String::isNotBlank),
                    isVerified = x.optBoolean("is_verified"),
                    verificationBadge = x.optString("verification_badge").takeIf(String::isNotBlank),
                    visibilityPoints = x.optInt("visibility_points"),
                )
            }
        }

    suspend fun referralCoinRewardStatus(): BlinkReferralCoinStatus = withContext(Dispatchers.IO) {
        val row = postArray("/rest/v1/rpc/blink_referral_coin_status", JSONObject(),
            "return=representation").optJSONObject(0) ?: return@withContext BlinkReferralCoinStatus()
        BlinkReferralCoinStatus(
            earnedCoins = row.optLong("earned_coins"),
            nextMilestone = row.optInt("next_milestone").takeIf { !row.isNull("next_milestone") },
            rewardEnabled = row.optBoolean("reward_enabled"),
            nextRewardCoins = row.optInt("next_reward_coins"),
        )
    }

    /** Invitees join only after accepting the server-owned invitation. */
    suspend fun createGroupWithInvitations(title: String, ids: List<String>): String =
        withContext(Dispatchers.IO) {
            require(title.trim().length in 2..80) { "Choose a group name of 2–80 characters." }
            require(ids.distinct().size in 2..30) { "Choose 2–30 different students." }
            require(ids.all { runCatching { UUID.fromString(it) }.isSuccess }) {
                "Invalid student selection."
            }
            val data = postObject("/rest/v1/rpc/blink_create_invite_only_group",
                JSONObject().put("p_title", title.trim()).put("p_member_ids", JSONArray(ids.distinct())))
            (data as? JSONObject)?.optString("value").orEmpty().removeSurrounding("\"")
                .takeIf { runCatching { UUID.fromString(it) }.isSuccess }
                ?: throw IllegalStateException("The server did not confirm group creation.")
        }

    suspend fun pendingGroupInvitations(): List<DesktopPendingGroupInvite> =
        withContext(Dispatchers.IO) {
            val rows = postArray("/rest/v1/rpc/blink_my_group_invitations",
                JSONObject().put("p_limit", 20), "return=representation")
            (0 until rows.length()).mapNotNull { index ->
                val row = rows.optJSONObject(index) ?: return@mapNotNull null
                row.optString("group_id").takeIf {
                    runCatching { UUID.fromString(it) }.isSuccess
                }?.let { group ->
                    DesktopPendingGroupInvite(
                        groupId = group,
                        groupTitle = row.optString("group_title"),
                        inviterUsername = row.optString("inviter_username"),
                    )
                }
            }
        }

    suspend fun respondToGroupInvitation(groupId: String, accept: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            if (runCatching { UUID.fromString(groupId) }.isFailure) return@withContext false
            rpcBoolean(postObject("/rest/v1/rpc/blink_respond_to_group_invite",
                JSONObject().put("p_group_id", groupId).put("p_accept", accept)))
        }

    suspend fun referralLinkStats(): com.blinkng.shared.discovery.BlinkReferralLinkStats =
        withContext(Dispatchers.IO) {
            val row = postArray("/rest/v1/rpc/blink_referral_link_stats",
                JSONObject(), "return=representation").optJSONObject(0)
                ?: return@withContext com.blinkng.shared.discovery.BlinkReferralLinkStats()
            com.blinkng.shared.discovery.BlinkReferralLinkStats(
                estimatedUniqueOpens30Days = row.optLong("unique_link_opens_30d"),
                confirmedSignups30Days = row.optLong("confirmed_referrals_30d"),
            )
        }

    suspend fun recordReferralImpression(profileId: String, source: String): Boolean =
        withContext(Dispatchers.IO) {
            if (source !in setOf("search", "recommendations") ||
                runCatching { UUID.fromString(profileId) }.isFailure) return@withContext false
            rpcBoolean(postObject("/rest/v1/rpc/blink_record_referral_impression",
                JSONObject().put("p_profile", profileId).put("p_source", source)))
        }

    suspend fun referralImpressionStats(): com.blinkng.shared.discovery.BlinkReferralImpressionStats =
        withContext(Dispatchers.IO) {
            val row = postArray("/rest/v1/rpc/blink_referral_impression_stats", JSONObject(),
                "return=representation").optJSONObject(0)
                ?: return@withContext com.blinkng.shared.discovery.BlinkReferralImpressionStats()
            com.blinkng.shared.discovery.BlinkReferralImpressionStats(
                searchImpressions7d = row.optLong("search_impressions_7d"),
                recommendationImpressions7d = row.optLong("recommendation_impressions_7d"),
            )
        }

    suspend fun referralSourceStats(): BlinkReferralSourceStats = withContext(Dispatchers.IO) {
        val row = postArray("/rest/v1/rpc/blink_referral_source_analytics", JSONObject(),
            "return=representation").optJSONObject(0) ?: return@withContext BlinkReferralSourceStats()
        BlinkReferralSourceStats(
            searchProfileOpens = row.optLong("search_profile_opens"),
            recommendationProfileOpens = row.optLong("recommendation_profile_opens"),
        )
    }

    suspend fun referralGrowthStats(): BlinkReferralGrowthStats = withContext(Dispatchers.IO) {
        val row = postArray("/rest/v1/rpc/blink_referral_growth_stats",
            JSONObject(), "return=representation").optJSONObject(0)
            ?: return@withContext BlinkReferralGrowthStats()
        BlinkReferralGrowthStats(
            profileViewsThisWeek = row.optLong("profile_views_this_week"),
            followersGainedThisWeek = row.optLong("followers_gained_this_week"),
            shareActions = row.optLong("share_actions"),
        )
    }

    suspend fun referralLeaderboard(): List<BlinkReferralLeaderboardEntry> = withContext(Dispatchers.IO) {
        val rows = postArray("/rest/v1/rpc/blink_referral_leaderboard",
            JSONObject().put("p_days", 7).put("p_limit", 20), "return=representation")
        (0 until rows.length()).map { i ->
            val row = rows.getJSONObject(i)
            BlinkReferralLeaderboardEntry(
                position = row.optLong("rank_position"), id = row.getString("id"),
                username = row.getString("username"), fullName = row.optString("full_name"),
                avatarUrl = row.optString("avatar_url").takeIf(String::isNotBlank),
                university = row.optString("university").takeIf(String::isNotBlank),
                confirmedReferrals = row.optLong("successful_referrals"),
            )
        }
    }

    suspend fun recordReferralShare(channel: String): Boolean = withContext(Dispatchers.IO) {
        if (channel !in setOf("copy", "share", "desktop", "web")) return@withContext false
        val result = postObject("/rest/v1/rpc/blink_record_referral_share",
            JSONObject().put("p_channel", channel))
        (result as? JSONObject)?.optString("value")?.trim()?.equals("true", ignoreCase = true) == true
    }

    suspend fun referralDashboard(): BlinkReferralStats = withContext(Dispatchers.IO) {
        val rows = postArray("/rest/v1/rpc/blink_referral_dashboard", JSONObject(), "return=representation")
        val row = rows.optJSONObject(0) ?: return@withContext BlinkReferralStats()
        BlinkReferralStats(
            total = row.optLong("total_referrals"),
            activeLast30Days = row.optLong("active_referrals"),
            visibilityPoints = row.optInt("visibility_points"),
            visibilityLabel = row.optString("visibility_label", "Normal discovery"),
            achievementTier = row.optString("achievement_tier", "New member"),
            nextAchievementTarget = if (row.isNull("achievement_next_target"))
                null else row.optInt("achievement_next_target", 1),
        )
    }

    /**
     * Follow a suggested student via the established desktop follow workflow.
     * Use local UUID validation rather than an optional notification policy class.
     */
    suspend fun followBack(profileId: String) {
        val id = profileId.trim()
        require(id.matches(Regex("^[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}$"))) {
            "Invalid profile identifier."
        }
        require(id != requireSession().userId) { "You cannot follow yourself." }
        setFollowing(id, true)
    }


    suspend fun sendPasswordReset(email: String) = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim().lowercase()
        require(cleanEmail.contains("@")) { "Enter a valid email address." }
        val body = JSONObject().put("email", cleanEmail)
        System.getenv("BLINK_RESET_REDIRECT_URL")
            ?.trim()
            ?.takeIf { it.startsWith("https://") || it.startsWith("http://127.0.0.1") }
            ?.let { body.put("redirect_to", it) }
        authPost("/auth/v1/recover", body)
    }

    /**
     * Google OAuth for Windows.
     *
     * Supabase redirects the PKCE authorization code through the stable BLINK web origin,
     * which immediately relays that one-time code to this loopback listener. This avoids
     * relying on a random localhost port being present in Supabase's redirect allow-list.
     * No Google client secret or Supabase service-role credential is stored in the EXE.
     */
    suspend fun signInWithGoogle(): DesktopSession = withContext(Dispatchers.IO) {
        require(Desktop.isDesktopSupported()) { "The default browser is unavailable." }

        val verifierBytes = ByteArray(64).also(SecureRandom()::nextBytes)
        val verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(verifierBytes)
        val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(StandardCharsets.US_ASCII)),
        )
        val relayToken = Base64.getUrlEncoder().withoutPadding().encodeToString(
            ByteArray(32).also(SecureRandom()::nextBytes),
        )

        val codeFuture = CompletableFuture<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/callback") { exchange ->
            val params = parseQuery(exchange.requestURI.rawQuery.orEmpty())
            val returnedRelay = params["relay"].orEmpty()
            val code = params["code"]
            val error = params["error_description"] ?: params["error"]
            val relayMatches = MessageDigest.isEqual(
                returnedRelay.toByteArray(StandardCharsets.UTF_8),
                relayToken.toByteArray(StandardCharsets.UTF_8),
            )
            val success = relayMatches && !code.isNullOrBlank()
            val message = when {
                !relayMatches -> "The Google sign-in callback could not be verified."
                !error.isNullOrBlank() -> error
                code.isNullOrBlank() -> "No authorization code returned."
                else -> "Sign-in complete. You can return to BLINK."
            }
            val html = if (success) {
                "<html><body><h2>BLINK sign-in complete</h2><p>You can close this browser tab and return to BLINK.</p></body></html>"
            } else {
                "<html><body><h2>BLINK sign-in failed</h2><p>${escapeHtml(message)}</p></body></html>"
            }
            val bytes = html.toByteArray(StandardCharsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            exchange.responseHeaders.add("Cache-Control", "no-store")
            exchange.sendResponseHeaders(if (success) 200 else 400, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
            if (success) {
                codeFuture.complete(code)
            } else {
                codeFuture.completeExceptionally(IllegalStateException(message))
            }
        }
        server.start()

        try {
            val configuredWebUrl = (System.getenv("BLINK_WEB_URL") ?: "https://www.blink.com.ng")
                .trim()
                .trimEnd('/')
            require(
                configuredWebUrl.startsWith("https://") ||
                    configuredWebUrl.startsWith("http://localhost") ||
                    configuredWebUrl.startsWith("http://127.0.0.1"),
            ) { "BLINK_WEB_URL must use HTTPS outside local development." }

            val relayRedirect = buildString {
                append(configuredWebUrl)
                append("/?desktop_oauth=1")
                append("&port=${server.address.port}")
                append("&relay=${encode(relayToken)}")
            }
            val authorizeUrl = buildString {
                append("$baseUrl/auth/v1/authorize?provider=google")
                append("&redirect_to=${encode(relayRedirect)}")
                append("&code_challenge=${encode(challenge)}")
                append("&code_challenge_method=s256")
            }

            Desktop.getDesktop().browse(URI(authorizeUrl))
            val code = codeFuture.get(3, TimeUnit.MINUTES)
            val response = authPost(
                "/auth/v1/token?grant_type=pkce",
                JSONObject().put("auth_code", code).put("code_verifier", verifier),
            )
            saveAuthResponse(response, response.optJSONObject("user")?.optString("email").orEmpty())
        } finally {
            server.stop(0)
        }
    }

    suspend fun setMyPresence(online: Boolean): Boolean = withContext(Dispatchers.IO) {
        if (session == null) return@withContext false
        runCatching {
            postObject("/rest/v1/rpc/set_my_presence", JSONObject().put("p_online", online))
            true
        }.getOrDefault(false)
    }

    fun signOut() {
        val owner = session?.userId
        clearSession()
        owner?.let { DesktopChatImageOutbox.discardOwner(it) }
    }

    suspend fun fetchActivityPulsePolicy(): BlinkActivityPulsePolicy = withContext(Dispatchers.IO) {
        val fallback = BlinkActivityPulseDefaults.policy
        runCatching {
            val rows = getArray(
                "/rest/v1/blink_activity_pulse_config?select=*&id=eq.true&limit=1",
            )
            val row = rows.optJSONObject(0) ?: return@runCatching fallback
            BlinkActivityPulsePolicy(
                enabled = row.optBoolean("enabled", fallback.enabled),
                communityMinPerActive = row.optInt("community_min_per_active", fallback.communityMinPerActive),
                communityMaxPerActive = row.optInt("community_max_per_active", fallback.communityMaxPerActive),
                rankMinPerEvent = row.optInt("rank_min_per_event", fallback.rankMinPerEvent),
                rankMaxPerEvent = row.optInt("rank_max_per_event", fallback.rankMaxPerEvent),
                connectTickMillis = row.optLong("connect_tick_ms", fallback.connectTickMillis),
                rankTickMillis = row.optLong("rank_tick_ms", fallback.rankTickMillis),
                minHoldMillis = row.optLong("min_hold_ms", fallback.minHoldMillis),
                rankWindowMillis = row.optLong("rank_window_ms", fallback.rankWindowMillis),
                maxStep = row.optInt("max_step", fallback.maxStep),
                transitionStepMultiplier = row.optInt("transition_step_multiplier", fallback.transitionStepMultiplier),
                onlinePreviewLimit = row.optInt("online_preview_limit", fallback.onlinePreviewLimit),
                campusActiveThreshold = row.optInt("campus_active_threshold", fallback.campusActiveThreshold),
                campusHotThreshold = row.optInt("campus_hot_threshold", fallback.campusHotThreshold),
                hotRankUpsThreshold = row.optInt("hot_rank_ups_threshold", fallback.hotRankUpsThreshold),
                maxUnits = row.optInt("max_units", fallback.maxUnits),
                maxDisplayValue = row.optInt("max_display_value", fallback.maxDisplayValue),
            ).normalized()
        }.getOrDefault(fallback)
    }

    suspend fun recordActivityPulseEvent(
        surface: String,
        eventType: String,
        realCount: Int,
        displayedValue: Int?,
        metadata: Map<String, String> = emptyMap(),
    ): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val metadataJson = JSONObject().apply {
                metadata.forEach { (key, value) ->
                    if (key.isNotBlank()) put(key.take(80), value.take(240))
                }
            }
            postObject(
                "/rest/v1/rpc/record_blink_activity_pulse_event",
                JSONObject()
                    .put("p_surface", surface)
                    .put("p_event_type", eventType)
                    .put("p_real_count", realCount.coerceAtLeast(0))
                    .put("p_displayed_value", displayedValue ?: JSONObject.NULL)
                    .put("p_metadata", metadataJson),
            )
            true
        }.getOrDefault(false)
    }

    suspend fun fetchProfile(userId: String = requireSession().userId): DesktopProfile = withContext(Dispatchers.IO) {
        profileCache[userId]?.let { return@withContext it }
        val ownId = requireSession().userId

        if (userId != ownId) {
            val detail = fetchProfileDetail(userId)
            if (detail != null) {
                profileCache[userId] = detail
                return@withContext detail
            }
        }

        val rows = getArray(
            "/rest/v1/profiles?id=eq.${encode(userId)}&select=id,full_name,name,username,handle,avatar_url,cover_photo_url,profile_theme,professional_headline,current_job_title,course_of_study,graduation_year,relationship_status,daily_streak,university,account_type,faculty,department,academic_level,gender,interests,onboarding_completed,onboarding_step,bio,is_verified,verification_badge,verification_tier,follower_count,following_count,posts_count,current_wallet_balance,online_now,is_online,last_seen_at,points,total_xp,xp_level,created_at,blink_vip_until,verified_at,verification_expires_at,profile_views_this_week,phone,phone_visibility&limit=1",
        )
        val row = rows.optJSONObject(0) ?: throw IllegalStateException("Profile was not found.")
        val parsed = parseProfile(row)
        // Never cache a blank substitute when private data could not be loaded.
        val complete = if (userId == ownId) parsed.copy(birthDate = fetchMyPrivateBirthDate()) else parsed
        complete.also { profileCache[userId] = it }
    }

    suspend fun fetchProfileDetail(identifier: String): DesktopProfile? = withContext(Dispatchers.IO) {
        val clean = identifier.trim().removePrefix("@")
        if (clean.isBlank()) return@withContext null
        runCatching {
            val detailed = when (val response = postObject(
                "/rest/v1/rpc/get_profile_detail",
                JSONObject().put("p_identifier", clean),
            )) {
                is JSONObject -> response.takeIf { it.length() > 0 && !it.isNull("id") }?.let(::parseProfile)
                is JSONArray -> response.optJSONObject(0)?.let(::parseProfile)
                else -> null
            } ?: return@runCatching null

            // Public detail RPCs are versioned independently. Hydrate only the
            // redacted verification status projection so a shared profile never
            // keeps displaying a badge after its stored signed duration ends.
            val projection = runCatching {
                postObject(
                    "/rest/v1/rpc/get_public_profiles_with_verification_by_ids",
                    JSONObject().put("p_ids", JSONArray().put(detailed.id)),
                )
            }.getOrNull()
            val statusRow = when (projection) {
                is JSONArray -> projection.optJSONObject(0)
                is JSONObject -> projection
                else -> null
            } ?: return@runCatching detailed

            detailed.copy(
                isVerified = statusRow.optBoolean("is_verified"),
                verificationTier = statusRow.optString("verification_badge"),
                verificationEntitlementTier = statusRow.optString("verification_tier"),
                verificationExpiresAtMillis = parseTimestampMillis(
                    statusRow.optNullableString("verification_expires_at")
                ),
            )
        }.getOrNull()
    }

    suspend fun refreshProfile(userId: String = requireSession().userId): DesktopProfile {
        profileCache.remove(userId)
        return fetchProfile(userId)
    }

    /** Owner-only profile appearance edit, using the same authenticated RLS as Android. */
    suspend fun saveProfileTheme(theme: String): DesktopProfile = withContext(Dispatchers.IO) {
        val userId = requireSession().userId
        val chosen = com.blinkng.shared.BlinkProfileThemes.normalize(theme)
        patch(
            "/rest/v1/profiles?id=eq.${encode(userId)}",
            JSONObject().put("profile_theme", chosen)
        )
        profileCache.remove(userId)
        fetchProfile(userId).also { updated ->
            check(updated.profileTheme == chosen) {
                "Profile theme update did not persist. Verify database migration and account permissions."
            }
        }
    }


    /** Native desktop file picker validates owner identity, file types and size before uploading. */
    private fun uploadOwnerProfilePicture(image: File, avatar: Boolean): String {
        val id = requireSession().userId
        require(image.isFile && image.length() in 1..8L * 1024 * 1024) {
            "Profile images must be between 1 byte and 8 MB."
        }
        val ext = image.extension.lowercase()
        val mime = when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            else -> throw IllegalArgumentException("Choose JPEG, PNG or WebP.")
        }
        val folder = if (avatar) "avatar" else "cover"
        val key = "users/$id/$folder/${UUID.randomUUID()}.$ext"
        execute(authenticatedRequest("/storage/v1/object/profile-media/$key")
            .header("Content-Type", mime)
            .header("x-upsert", "false")
            .post(image.readBytes().toRequestBody(mime.toMediaType())).build())
        return "$baseUrl/storage/v1/object/public/profile-media/$key"
    }

    /** Owner-only basic profile editor; no identity, wallet or privacy-policy bypass. */
    suspend fun saveProfileDetails(
        fullName: String,
        headline: String,
        bio: String,
        currentRole: String,
        university: String,
        faculty: String,
        department: String,
        course: String,
        academicLevel: String,
        graduationYear: String,
        website: String = "",
        linkedin: String = "",
        twitter: String = "",
        instagram: String = "",
        featuredLink: String = "",
        featuredLinkLabel: String = "",
        phoneVisibility: String = "PRIVATE",
        whatsappVisibility: String = "PRIVATE",
        emailVisibility: String = "PRIVATE",
        avatarImage: File? = null,
        coverImage: File? = null,
    ): DesktopProfile = withContext(Dispatchers.IO) {
        val ownerId = requireSession().userId
        val prior = fetchProfile(ownerId)
        val name = fullName.trim()
        val error = com.blinkng.shared.ProfileEditValidation.validate(
            fullName = name,
            username = prior.username,
            email = "",
            phone = "",
            whatsapp = "",
            graduationYear = if (prior.accountType.equals("NON_STUDENT", ignoreCase = true)) "" else graduationYear,
            links = emptyList()
        )
        require(error == null) { error ?: "Invalid profile details." }
        val isNonStudent = prior.accountType.equals("NON_STUDENT", ignoreCase = true)
        val cleanBio = bio.trim()
        val publicLinks = listOf(website, linkedin, twitter, instagram, featuredLink)
        publicLinks.forEach { link ->
            require(link.length <= 500 && (link.isBlank() ||
                (link.startsWith("https://") || link.startsWith("http://")))) {
                "Use full HTTPS/HTTP URLs for profile links."
            }
        }
        val visibility = setOf("PRIVATE", "FOLLOWERS", "PUBLIC")
        require(listOf(phoneVisibility, whatsappVisibility, emailVisibility)
            .all { it in visibility }) { "Invalid contact privacy selection." }
        val avatarUrl = avatarImage?.let { uploadOwnerProfilePicture(it, true) }
        val coverUrl = coverImage?.let { uploadOwnerProfilePicture(it, false) }
        val body = JSONObject().apply {
            put("full_name", name)
            put("professional_headline", headline.trim())
            put("current_job_title", currentRole.trim())
            put("bio", cleanBio)
            put("website", website.trim())
            put("linkedin", linkedin.trim())
            put("twitter", twitter.trim())
            put("instagram", instagram.trim())
            put("featured_link", featuredLink.trim())
            put("featured_link_label", featuredLinkLabel.trim())
            put("phone_visibility", phoneVisibility)
            put("whatsapp_visibility", whatsappVisibility)
            put("email_visibility", emailVisibility)
            if (avatarUrl != null) put("avatar_url", avatarUrl)
            if (coverUrl != null) put("cover_photo_url", coverUrl)
            put("university", if (isNonStudent) "" else university.trim())
            put("faculty", if (isNonStudent) "" else faculty.trim())
            put("department", if (isNonStudent) "" else department.trim())
            put("course_of_study", if (isNonStudent) "" else course.trim())
            put("academic_level", if (isNonStudent) "" else academicLevel.trim())
            val year = if (isNonStudent) null else graduationYear.trim().toIntOrNull()
            put("graduation_year", year ?: JSONObject.NULL)
        }
        patch("/rest/v1/profiles?id=eq.${encode(ownerId)}", body)
        val updated = refreshProfile(ownerId)
        check(updated.fullName == name && updated.bio.orEmpty() == cleanBio) {
            "Profile update was not confirmed. Please refresh and retry."
        }
        updated
    }

    suspend fun isUsernameAvailable(username: String): Boolean = withContext(Dispatchers.IO) {
        val clean = BlinkOnboardingPolicy.normalizeUsername(username)
        BlinkOnboardingPolicy.usernameValidationMessage(clean)?.let {
            return@withContext false
        }
        val currentId = requireSession().userId
        rpcBoolean(postObject(
            "/rest/v1/rpc/is_blink_username_available",
            JSONObject().put("p_username", clean),
        ))
    }

    /** Windows uses the same server-held, permission-gated contact matches as Android.
     * It never reads another device's address book or downloads raw numbers. */
    suspend fun contactDiscovery(): JSONObject = withContext(Dispatchers.IO) {
        postObject("/functions/v1/blink-contact-discovery", JSONObject().put("action", "get")) as JSONObject
    }

    suspend fun setContactDiscovery(syncEnabled: Boolean, discoverable: Boolean, joinAlerts: Boolean): JSONObject = withContext(Dispatchers.IO) {
        postObject("/functions/v1/blink-contact-discovery", JSONObject().put("action", "settings")
            .put("sync_enabled", syncEnabled).put("discoverable", discoverable)
            .put("join_alerts", joinAlerts)) as JSONObject
    }

    suspend fun deleteContactDiscovery(): JSONObject = withContext(Dispatchers.IO) {
        postObject("/functions/v1/blink-contact-discovery", JSONObject().put("action", "delete")) as JSONObject
    }

    suspend fun isOnboardingPhoneVerified(): Boolean = withContext(Dispatchers.IO) {
        val user = JSONObject(execute(authenticatedRequest("/auth/v1/user").get().build()))
        user.optString("phone").isNotBlank() && user.optString("phone_confirmed_at").isNotBlank()
    }

    suspend fun requestOnboardingPhoneCode(raw: String) = withContext(Dispatchers.IO) {
        val number = requireNotNull(com.blinkng.shared.BlinkPhonePolicy.normalize(raw)) { "Enter a valid phone number." }
        execute(authenticatedRequest("/auth/v1/user")
            .put(JSONObject().put("phone", number).toString().toRequestBody(jsonMedia)).build())
    }

    suspend fun verifyOnboardingPhoneCode(raw: String, code: String): Boolean = withContext(Dispatchers.IO) {
        val number = requireNotNull(com.blinkng.shared.BlinkPhonePolicy.normalize(raw)) { "Invalid phone number." }
        require(com.blinkng.shared.BlinkPhonePolicy.otpIsValid(code)) { "Enter a six-digit code." }
        val rawReply = execute(authenticatedRequest("/auth/v1/verify")
            .post(JSONObject().put("phone", number).put("token", code).put("type", "phone_change")
                .toString().toRequestBody(jsonMedia)).build())
        val reply = JSONObject(rawReply)
        if (reply.optString("access_token").isNotBlank() && reply.optString("refresh_token").isNotBlank()) {
            saveAuthResponseBlocking(reply, requireSession().email)
        }
        val user = JSONObject(execute(authenticatedRequest("/auth/v1/user").get().build()))
        user.optString("phone") == number && user.optString("phone_confirmed_at").isNotBlank()
    }

    suspend fun saveOnboardingProfile(
        username: String? = null,
        university: String? = null,
        accountType: String? = null,
        department: String? = null,
        academicLevel: String? = null,
        gender: String? = null,
        interests: List<String>? = null,
        onboardingStep: Int? = null,
        onboardingCompleted: Boolean? = null,
    ): DesktopProfile = withContext(Dispatchers.IO) {
        val body = JSONObject()
        username?.let {
            val clean = BlinkOnboardingPolicy.normalizeUsername(it)
            BlinkOnboardingPolicy.usernameValidationMessage(clean)?.let { message ->
                throw IllegalArgumentException(message)
            }
            require(isUsernameAvailable(clean)) { "Username already taken." }
            body.put("username", clean)
        }
        university?.let { body.put("university", it.trim()) }
        accountType?.let { body.put("account_type", it) }
        department?.let { body.put("department", it.trim()) }
        academicLevel?.let {
            val clean = it.trim()
            if (clean.isBlank()) body.put("academic_level", JSONObject.NULL)
            else body.put("academic_level", clean)
        }
        gender?.let {
            require(it in BlinkOnboardingPolicy.genders) { "Choose a valid gender option." }
            body.put("gender", it)
        }
        interests?.let { selected ->
            val clean = selected.map(String::trim)
                .filter { it in BlinkOnboardingPolicy.allInterests }
                .distinct()
            require(clean.isNotEmpty()) { "Choose at least one interest." }
            body.put("interests", JSONArray(clean))
        }
        onboardingStep?.let { body.put("onboarding_step", it.coerceIn(0, BlinkOnboardingPolicy.TOTAL_STEPS)) }
        onboardingCompleted?.let { body.put("onboarding_completed", it) }

        require(body.length() > 0) { "No onboarding changes to save." }
        val userId = requireSession().userId
        patch("/rest/v1/profiles?id=eq.${encode(userId)}", body)
        profileCache.remove(userId)
        fetchProfile(userId)
    }

    suspend fun savePrivateBirthDate(birthDate: String) = withContext(Dispatchers.IO) {
        val clean = birthDate.trim()
        require(com.blinkng.shared.discovery.BlinkBirthdayPolicy.isValid(clean)) {
            "Enter a real birthday in YYYY-MM-DD format, not a future date."
        }
        val body = JSONObject()
            .put("user_id", requireSession().userId)
            .put("birth_date", if (clean.isBlank()) JSONObject.NULL else clean)
            .put("updated_at", Instant.now().toString())
        postArray(
            "/rest/v1/profile_private_details?on_conflict=user_id",
            body,
            prefer = "resolution=merge-duplicates,return=minimal",
        )
        profileCache.remove(requireSession().userId)
    }

    suspend fun fetchMyPrivateBirthDate(): String = withContext(Dispatchers.IO) {
        val userId = requireSession().userId
        getArray(
            "/rest/v1/profile_private_details?user_id=eq.${encode(userId)}&select=birth_date&limit=1",
        ).optJSONObject(0)?.optString("birth_date")?.takeUnless { it == "null" }.orEmpty()
    }

    /** Self-declared profile data, NOT an Auth phone change or proof of ownership. */
    suspend fun saveMyProfilePhone(rawPhone: String) = withContext(Dispatchers.IO) {
        val number = if (rawPhone.isBlank()) "" else
            requireNotNull(com.blinkng.shared.BlinkPhonePolicy.normalize(rawPhone)) { "Enter a valid phone number." }
        val userId = requireSession().userId
        patch(
            "/rest/v1/profiles?id=eq.${encode(userId)}",
            JSONObject().put("phone", number).put("phone_visibility", "PRIVATE"),
        )
        profileCache.remove(userId)
    }

    suspend fun fetchOnboardingSuggestions(limit: Int = 40): List<DesktopProfile> = withContext(Dispatchers.IO) {
        val response = postObject(
            "/rest/v1/rpc/get_profile_directory",
            JSONObject().put("p_limit", limit.coerceIn(5, 100)),
        )
        val rows = when (response) {
            is JSONArray -> response
            is JSONObject -> JSONArray().put(response)
            else -> JSONArray()
        }
        (0 until rows.length()).mapNotNull { index ->
            rows.optJSONObject(index)?.let(::parseProfile)
        }
    }

    suspend fun fetchFollowingIds(): Set<String> = withContext(Dispatchers.IO) {
        val response = postObject("/rest/v1/rpc/get_my_following_ids", JSONObject())
        val rows = when (response) {
            is JSONArray -> response
            is JSONObject -> JSONArray().put(response)
            else -> JSONArray()
        }
        buildSet {
            for (index in 0 until rows.length()) {
                when (val item = rows.opt(index)) {
                    is String -> item.takeIf(String::isNotBlank)?.let(::add)
                    is JSONObject -> item.optString("following_id").takeIf(String::isNotBlank)?.let(::add)
                }
            }
        }
    }

    suspend fun setFollowing(profileId: String, shouldFollow: Boolean): Set<String> = withContext(Dispatchers.IO) {
        val cleanId = profileId.trim()
        require(cleanId.isNotBlank()) { "Profile is required." }
        val function = if (shouldFollow) "follow_user" else "unfollow_user"
        postObject(
            "/rest/v1/rpc/$function",
            JSONObject().put("p_following_id", cleanId),
        )
        fetchFollowingIds()
    }

    suspend fun fetchProfileContent(profileId: String): List<DesktopFeedPost> = withContext(Dispatchers.IO) {
        val cleanId = profileId.trim()
        if (cleanId.isBlank()) return@withContext emptyList()
        val rows = getAllProfileRows(
            "/rest/v1/feed_posts?user_id=eq.${encode(cleanId)}&is_active=eq.true&select=*&order=is_pinned.desc,created_at.desc,id.desc",
        )
        val profile = runCatching { fetchProfile(cleanId) }.getOrNull()
        val liked = fetchMyLikedPostIds()
        val bookmarked = fetchMyBookmarkedPostIds()
        (0 until rows.length()).mapNotNull { index ->
            rows.optJSONObject(index)?.let { row ->
                parseFeedPost(row, profile, row.optString("id") in liked)
                    .copy(isBookmarked = row.optString("id") in bookmarked)
            }
        }
    }

    private suspend fun getAllProfileRows(path: String): JSONArray {
        val output = JSONArray()
        var offset = 0
        while (true) {
            val rows = getArray("$path&limit=100&offset=$offset")
            for (index in 0 until rows.length()) rows.optJSONObject(index)?.let { output.put(it) }
            if (rows.length() < 100) break
            offset += rows.length()
        }
        return output
    }

    suspend fun fetchMyProfileRelationContent(saved: Boolean): List<DesktopFeedPost> = withContext(Dispatchers.IO) {
        requireSession()
        val liked = fetchMyLikedPostIds()
        val bookmarks = fetchMyBookmarkedPostIds()
        val ids = if (saved) bookmarks else liked
        val profiles = mutableMapOf<String, DesktopProfile?>()
        val content = mutableMapOf<String, DesktopFeedPost>()
        for (chunk in ids.chunked(100)) {
            val rows = getAllProfileRows("/rest/v1/feed_posts?id=in.(${chunk.joinToString(",")})&is_active=eq.true&select=*&order=created_at.desc,id.desc")
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                val userId = row.optString("user_id")
                if (!profiles.containsKey(userId)) profiles[userId] = fetchProfileDetail(userId)
                val id = row.optString("id")
                content[id] = parseFeedPost(row, profiles[userId], id in liked).copy(isBookmarked = id in bookmarks)
            }
        }
        ids.mapNotNull { content[it] }
    }

    suspend fun fetchProfileFollowerHistory(profileId: String, days: Int = 30): List<DesktopProfileFollowerPoint> =
        withContext(Dispatchers.IO) {
            val response = runCatching {
                postObject(
                    "/rest/v1/rpc/get_profile_follower_history",
                    JSONObject().put("p_profile_id", profileId).put("p_days", days.coerceIn(1, 90)),
                )
            }.getOrNull()
            val rows = when (response) {
                is JSONArray -> response
                is JSONObject -> JSONArray().put(response)
                else -> JSONArray()
            }
            buildList {
                for (index in 0 until rows.length()) {
                    val row = rows.optJSONObject(index) ?: continue
                    add(
                        DesktopProfileFollowerPoint(
                            date = row.optString("snapshot_date"),
                            followerCount = row.optInt("follower_count").coerceAtLeast(0),
                        ),
                    )
                }
            }
        }


    suspend fun getProfileContentMetrics(profileId: String): ProfileContentMetrics? =
        withContext(Dispatchers.IO) {
            if (runCatching { UUID.fromString(profileId) }.isFailure) return@withContext null
            runCatching {
                val result = postObject("/rest/v1/rpc/get_profile_content_metrics",
                    JSONObject().put("p_profile_id", profileId)) as? JSONObject
                    ?: return@runCatching null
                ProfileContentMetrics(
                    posts = result.optLong("posts").coerceAtLeast(0),
                    reels = result.optLong("reels").coerceAtLeast(0),
                    views = result.optLong("views").coerceAtLeast(0),
                    likes = result.optLong("likes").coerceAtLeast(0),
                    comments = result.optLong("comments").coerceAtLeast(0),
                    shares = result.optLong("shares").coerceAtLeast(0)
                )
            }.getOrNull()
        }

    /** Owner-scoped visitor RPCs; errors must never silently become opt-out. */
    suspend fun getMyProfileVisitSettings(): ProfileVisitSettings = withContext(Dispatchers.IO) {
        val item = postObject("/rest/v1/rpc/get_my_profile_visit_settings", JSONObject()) as? JSONObject
            ?: error("Profile visitor history is not available yet.")
        ProfileVisitSettings(item.optBoolean("participate", false), item.optBoolean("notify_visits", false))
    }

    suspend fun setMyProfileVisitSettings(participate: Boolean, notify: Boolean): ProfileVisitSettings =
        withContext(Dispatchers.IO) {
            val item = postObject("/rest/v1/rpc/set_my_profile_visit_settings",
                JSONObject().put("p_participate", participate)
                    .put("p_notify_visits", participate && notify)) as? JSONObject
                ?: error("Couldn't save visitor privacy settings.")
            ProfileVisitSettings(item.optBoolean("participate", false), item.optBoolean("notify_visits", false))
        }

    suspend fun listMyProfileVisitors(): ProfileVisitHistory = withContext(Dispatchers.IO) {
        val item = postObject("/rest/v1/rpc/list_my_profile_visitors", JSONObject()) as? JSONObject
            ?: error("Profile visitor history is not available yet.")
        val rows = item.optJSONArray("visitors") ?: JSONArray()
        val visitors = buildList {
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val id = row.optString("id")
                val handle = row.optString("username")
                if (id.isBlank() || handle.isBlank()) continue
                add(ProfileVisitor(
                    id, handle, row.optString("full_name").ifBlank { handle },
                    row.optString("avatar_url"), row.optString("last_visited_at")
                ))
            }
        }
        ProfileVisitHistory(item.optBoolean("enabled", false), item.optString("seen_through"), visitors)
    }

    suspend fun countMyNewProfileVisitors(): Int = withContext(Dispatchers.IO) {
        val response = postObject("/rest/v1/rpc/count_my_new_profile_visitors", JSONObject())
        val payload = response as? JSONObject
        payload?.optString("value")?.removeSurrounding("\"")
            ?.toIntOrNull()?.coerceAtLeast(0) ?: 0
    }

    suspend fun acknowledgeMyProfileVisitorsSeen(watermark: String): Boolean =
        withContext(Dispatchers.IO) {
            if (watermark.isBlank()) return@withContext false
            rpcBoolean(postObject("/rest/v1/rpc/ack_my_profile_visitors_seen",
                JSONObject().put("p_seen_through", watermark)))
        }

    suspend fun recordOptInProfileVisit(profileId: String): Boolean = withContext(Dispatchers.IO) {
        if (profileId == requireSession().userId) return@withContext false
        if (runCatching { UUID.fromString(profileId) }.isFailure) return@withContext false
        runCatching {
            rpcBoolean(postObject("/rest/v1/rpc/record_opt_in_profile_visit",
                JSONObject().put("p_profile_id", profileId)))
        }.getOrDefault(false)
    }

    suspend fun getProfileNotificationPreference(profileId: String): DesktopProfileNotificationMode =
        withContext(Dispatchers.IO) {
            val response = runCatching {
                postObject(
                    "/rest/v1/rpc/get_profile_notification_preference",
                    JSONObject().put("p_profile_id", profileId),
                )
            }.getOrNull()
            val raw = when (response) {
                is JSONObject -> response.optString("value")
                is JSONArray -> response.optString(0)
                else -> ""
            }
            DesktopProfileNotificationMode.entries.firstOrNull { it.name.equals(raw.trim('"'), true) }
                ?: DesktopProfileNotificationMode.OFF
        }

    suspend fun setProfileNotificationPreference(
        profileId: String,
        mode: DesktopProfileNotificationMode,
    ): DesktopProfileNotificationMode = withContext(Dispatchers.IO) {
        postObject(
            "/rest/v1/rpc/set_profile_notification_preference",
            JSONObject().put("p_profile_id", profileId).put("p_mode", mode.name),
        )
        mode
    }

    suspend fun isProfileMuted(profileId: String): Boolean = withContext(Dispatchers.IO) {
        val response = runCatching {
            postObject(
                "/rest/v1/rpc/is_profile_muted",
                JSONObject().put("p_profile_id", profileId),
            )
        }.getOrNull()
        when (response) {
            is JSONObject -> response.optString("value").equals("true", true) || response.optBoolean("value", false)
            else -> false
        }
    }

    suspend fun fetchProfileConnections(profileId: String, kind: String): List<DesktopProfile> =
        withContext(Dispatchers.IO) {
            val payload = JSONObject()
                .put("p_profile_id", profileId)
                .put("p_kind", kind.uppercase())
                .put("p_limit", 200)
            val response = runCatching {
                postObject("/rest/v1/rpc/get_profile_connections_with_verification", payload)
            }.getOrNull() ?: runCatching {
                postObject("/rest/v1/rpc/get_profile_connections", payload)
            }.getOrNull()
            val rows = when (response) {
                is JSONArray -> response
                is JSONObject -> JSONArray().put(response)
                else -> JSONArray()
            }
            buildList {
                for (index in 0 until rows.length()) {
                    rows.optJSONObject(index)?.let(::parseProfile)?.let(::add)
                }
            }
        }

    suspend fun setProfileMuted(profileId: String, muted: Boolean): Boolean = withContext(Dispatchers.IO) {
        val response = postObject(
            "/rest/v1/rpc/set_profile_muted",
            JSONObject().put("p_profile_id", profileId).put("p_muted", muted),
        )
        when (response) {
            is JSONObject -> response.optString("value").equals("true", true) || response.optBoolean("value", muted)
            else -> muted
        }
    }

    suspend fun reportProfile(profileId: String, reason: String): Boolean = withContext(Dispatchers.IO) {
        require(reason.trim().length >= 3) { "Choose a report reason." }
        postObject(
            "/rest/v1/rpc/report_user",
            JSONObject().put("p_user_id", profileId).put("p_reason", reason.trim()),
        )
        true
    }

    suspend fun blockProfile(profileId: String): Boolean = withContext(Dispatchers.IO) {
        postObject(
            "/rest/v1/rpc/block_user",
            JSONObject().put("p_target_id", profileId),
        )
        profileCache.remove(profileId)
        true
    }

    suspend fun setProfilePin(contentId: String, pinned: Boolean): Boolean = withContext(Dispatchers.IO) {
        postObject(
            "/rest/v1/rpc/set_profile_pin",
            JSONObject().put("p_content_id", contentId).put("p_pinned", pinned),
        )
        true
    }

    suspend fun trendingTags(university: String? = null, limit: Int = 40): List<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = JSONObject()
                    .put("p_limit", limit.coerceIn(1, 50))
                    .put("p_university", university?.takeIf(String::isNotBlank) ?: JSONObject.NULL)
                val rows = postArray("/rest/v1/rpc/blink_trending_tags", body, prefer = "return=representation")
                (0 until rows.length()).mapNotNull { i ->
                    BlinkSmartTags.normalize(rows.optJSONObject(i)?.optString("tag").orEmpty())
                }.distinct()
            }.getOrDefault(emptyList())
        }

    private fun recordTagSearch(query: String) {
        val tag = if (query.startsWith("#")) BlinkSmartTags.normalize(query) else null
        if (tag != null) runCatching {
            postArray("/rest/v1/rpc/blink_record_tag_search", JSONObject().put("p_tag", tag), prefer = "return=minimal")
        }
    }

    suspend fun fetchFeed(
        reelsOnly: Boolean = false,
        search: String? = null,
        searchOffset: Int = 0,
        limit: Int = 60,
        includeReels: Boolean = false,
        resetCursor: Boolean = true,
    ): List<DesktopFeedPost> = withContext(Dispatchers.IO) {
        val cleanSearch = search?.trim()?.takeIf { it.isNotBlank() }
        cleanSearch?.takeIf { it.startsWith("#") }?.let(::recordTagSearch)
        val rows = if (cleanSearch == null) {
            val surface = when {
                reelsOnly -> "reels"
                includeReels -> "all"
                else -> "posts"
            }
            val cursorKey = surface
            val requestState = synchronized(discoveryState) {
                if (resetCursor || discoveryState[cursorKey] == null) {
                    discoveryState[cursorKey] = DesktopDiscoveryState(UUID.randomUUID().toString())
                }
                discoveryState.getValue(cursorKey)
            }
            val body = JSONObject()
                .put("p_surface", surface)
                .put("p_limit", limit.coerceIn(1, 60))
                .put("p_cursor_score", requestState.cursorScore?.let {
                    runCatching { java.math.BigDecimal(it) }.getOrNull() ?: JSONObject.NULL
                } ?: JSONObject.NULL)
                .put("p_cursor_post_id", requestState.cursorPostId ?: JSONObject.NULL)
                .put("p_as_of", requestState.asOf ?: JSONObject.NULL)
                .put("p_request_seed", requestState.requestSeed)
            val rankedRows = JSONArray(execute(
                authenticatedRequest("/rest/v1/rpc/get_for_you_feed_page")
                    .header("Cache-Control", "no-cache, no-store")
                    .header("Pragma", "no-cache")
                    .post(body.toString().toRequestBody(jsonMedia))
                    .build()
            ))
            val items = JSONArray()
            var resolvedAsOf = requestState.asOf
            var resolvedSeed = requestState.requestSeed
            var nextScore: String? = null
            var nextId: String? = null
            for (index in 0 until rankedRows.length()) {
                val ranked = rankedRows.optJSONObject(index) ?: continue
                ranked.optJSONObject("item")?.let(items::put)
                ranked.optString("as_of").takeIf(String::isNotBlank)?.let { resolvedAsOf = it }
                ranked.optString("request_seed").takeIf(String::isNotBlank)?.let { resolvedSeed = it }
                ranked.opt("next_cursor_score")?.takeIf { it != JSONObject.NULL }?.toString()
                    ?.takeIf(String::isNotBlank)?.let { nextScore = it }
                ranked.optString("next_cursor_post_id").takeIf(String::isNotBlank)?.let { nextId = it }
            }
            synchronized(discoveryState) {
                discoveryState[cursorKey] = DesktopDiscoveryState(
                    requestSeed = resolvedSeed,
                    asOf = resolvedAsOf,
                    cursorScore = nextScore,
                    cursorPostId = nextId,
                )
            }
            recordFeedImpressions(items, requestState.requestSeed)
            items
        } else {
            val filter = buildString {
                append("/rest/v1/feed_posts?select=id,user_id,text,caption,link_url,image_url,video_url,images,hashtags,like_count,comment_count,share_count,repost_count,view_count,is_reel,is_pinned,created_at")
                append("&is_active=eq.true")
                if (reelsOnly) append("&is_reel=eq.true")
                else append("&is_reel=eq.false&video_url=is.null")
                val tag = if (cleanSearch.startsWith("#")) BlinkSmartTags.normalize(cleanSearch) else null
                if (tag != null) append("&tags=cs.${encode("{$tag}")}")
                else append("&or=${encode("(text.ilike.*$cleanSearch*,caption.ilike.*$cleanSearch*)")}")
                append("&order=created_at.desc,id.desc")
                append("&limit=${limit.coerceIn(1, 60)}&offset=${searchOffset.coerceAtLeast(0)}")
            }
            getArray(filter)
        }

        val activeUserId = requireSession().userId
        val pageIds = (0 until rows.length())
            .mapNotNull { rows.optJSONObject(it)?.optString("id")?.takeIf(String::isNotBlank) }
            .filter { runCatching { UUID.fromString(it) }.isSuccess }
            .distinct()
            .take(60)
        val pageIdFilter = pageIds.joinToString(",")
        val authorIds = (0 until rows.length())
            .mapNotNull { rows.optJSONObject(it)?.optString("user_id")?.takeIf(String::isNotBlank) }
            .filter { runCatching { UUID.fromString(it) }.isSuccess }
            .distinct()

        suspend fun readPageRelations(table: String): Set<String> {
            if (pageIds.isEmpty()) return emptySet()
            val relationRows = try {
                getArray(
                    "/rest/v1/$table?user_id=eq.${encode(activeUserId)}" +
                        "&post_id=in.(${pageIdFilter})&select=post_id&limit=${pageIds.size}"
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return emptySet()
            }
            return buildSet {
                for (index in 0 until relationRows.length()) {
                    relationRows.optJSONObject(index)?.optString("post_id")
                        ?.takeIf(String::isNotBlank)?.let(::add)
                }
            }
        }

        val pageHydration = coroutineScope {
            val likedRequest = async(Dispatchers.IO) { readPageRelations("post_likes") }
            val bookmarkedRequest = async(Dispatchers.IO) { readPageRelations("post_bookmarks") }
            val repostedRequest = async(Dispatchers.IO) { readPageRelations("post_reposts") }
            val authorsRequest = async(Dispatchers.IO) {
                if (authorIds.isEmpty()) return@async emptyMap<String, DesktopProfile>()
                val payload = JSONObject().put("p_ids", JSONArray(authorIds))
                val primary = runCatching {
                    postArray(
                        "/rest/v1/rpc/get_public_profiles_with_verification_by_ids",
                        payload,
                        prefer = "return=representation",
                    )
                }.getOrNull()
                val authorRows = primary?.takeIf { it.length() > 0 } ?: runCatching {
                    postArray(
                        "/rest/v1/rpc/get_public_profiles_by_ids",
                        payload,
                        prefer = "return=representation",
                    )
                }.getOrDefault(JSONArray())
                buildMap {
                    for (index in 0 until authorRows.length()) {
                        val row = authorRows.optJSONObject(index) ?: continue
                        val id = row.optString("id")
                        if (id in authorIds) put(id, parseProfile(row))
                    }
                }
            }
            val pollsRequest = async(Dispatchers.IO) {
                if (pageIds.isEmpty()) return@async Result.success(emptySet<String>())
                try {
                    val pollRows = getArray(
                        "/rest/v1/polls?select=post_id&post_id=in.(${pageIdFilter})&limit=${pageIds.size}"
                    )
                    Result.success(buildSet {
                        for (index in 0 until pollRows.length()) {
                            pollRows.optJSONObject(index)?.optString("post_id")
                                ?.takeIf(String::isNotBlank)?.let(::add)
                        }
                    })
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Result.failure(error)
                }
            }

            val pollLookup = pollsRequest.await()
            DesktopFeedPageHydration(
                authors = authorsRequest.await(),
                likedIds = likedRequest.await(),
                bookmarkedIds = bookmarkedRequest.await(),
                repostedIds = repostedRequest.await(),
                pollPostIds = pollLookup.getOrDefault(emptySet()),
                pollMetadataAvailable = pollLookup.isSuccess,
            )
        }

        (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            val postId = row.optString("id")
            val userId = row.optString("user_id")
            parseFeedPost(
                row = row,
                profile = pageHydration.authors[userId],
                liked = postId in pageHydration.likedIds,
                bookmarked = postId in pageHydration.bookmarkedIds,
                reposted = postId in pageHydration.repostedIds,
            ).copy(
                hasPoll = postId in pageHydration.pollPostIds,
                pollMetadataAvailable = pageHydration.pollMetadataAvailable
            )
        }
    }

    private fun recordFeedImpressions(items: JSONArray, sessionId: String) {
        val postIds = JSONArray()
        val reelIds = JSONArray()
        for (index in 0 until items.length()) {
            val row = items.optJSONObject(index) ?: continue
            val id = row.optString("id")
            if (runCatching { UUID.fromString(id) }.isFailure) continue
            if (row.optBoolean("is_reel")) reelIds.put(id) else postIds.put(id)
        }
        // Best-effort telemetry must never hold up first paint or pagination.
        CompletableFuture.runAsync {
            if (postIds.length() > 0) runCatching {
                postObject(
                    "/rest/v1/rpc/record_feed_impressions",
                    JSONObject().put("p_surface", "feed")
                        .put("p_post_ids", postIds)
                        .put("p_session_id", sessionId),
                )
            }
            if (reelIds.length() > 0) runCatching {
                postObject(
                    "/rest/v1/rpc/record_feed_impressions",
                    JSONObject().put("p_surface", "reels")
                        .put("p_post_ids", reelIds)
                        .put("p_session_id", sessionId),
                )
            }
        }
    }

    suspend fun createPost(
        text: String,
        isReel: Boolean = false,
        videoUrl: String? = null,
        tags: List<String> = emptyList(),
        audience: String = "Everyone",
        category: String = "Campus Life",
        location: String? = null,
        linkUrl: String? = null,
        allowComments: Boolean = true,
        hideLikes: Boolean = false,
        isDisappearing: Boolean = false,
        clientRequestId: String = UUID.randomUUID().toString(),
        imageUrls: List<String> = emptyList(),
        poll: com.blinkng.shared.BlinkFeedPollDraft? = null,
        textStyle: String? = null,
    ): DesktopFeedPost = withContext(Dispatchers.IO) {
        com.blinkng.shared.BlinkPostComposerPolicy.requireAudience(audience)
        require(imageUrls.size <= com.blinkng.shared.BlinkPostComposerPolicy.MAX_PHOTOS)
        require(text.length <= com.blinkng.shared.BlinkPostComposerPolicy.MAX_TEXT)
        require(isReel || videoUrl.isNullOrBlank()) { "Videos must be published as Reels." }
        require(!isReel || (!videoUrl.isNullOrBlank() && imageUrls.isEmpty() && poll == null)) {
            "Choose a video for your Reel."
        }
        val preparedPoll = poll?.let {
            com.blinkng.shared.BlinkPostComposerPolicy.preparePoll(it.question, it.options, it.durationHours)
        }
        require(!com.blinkng.shared.BlinkPostGrowthTips.disallowedFeedCategory(category)) {
            "Item sales belong in BLINK Market."
        }
        val active = requireSession()
        val clean = text.trim()
        val effectiveTags = BlinkSmartTags.allTags(clean, tags)
        require(effectiveTags.size <= BlinkSmartTags.MAX_TAGS) { "Use no more than 5 hashtags." }
        require(clean.isNotBlank() || !videoUrl.isNullOrBlank() || imageUrls.isNotEmpty() || poll != null) {
            "Write something or attach media."
        }

        val requestId = runCatching { UUID.fromString(clientRequestId.trim()).toString() }
            .getOrElse { UUID.randomUUID().toString() }

        val existing = getArray(
            "/rest/v1/feed_posts?id=eq.${encode(requestId)}&user_id=eq.${encode(active.userId)}&select=*&limit=1",
        ).optJSONObject(0)
        val last = getArray(
            "/rest/v1/feed_posts?user_id=eq.${encode(active.userId)}&select=creator_post_number&order=creator_post_number.desc&limit=1",
        )
        val nextNumber = (last.optJSONObject(0)?.optInt("creator_post_number", 0) ?: 0) + 1
        val body = JSONObject()
            .put("id", requestId)
            .put("user_id", active.userId)
            .put("text", clean.ifBlank { JSONObject.NULL })
            .put("caption", clean.ifBlank { JSONObject.NULL })
            .put("is_reel", isReel)
            .put("type", if (isReel) "video" else if (imageUrls.isNotEmpty()) "image" else "text")
            .put("creator_post_number", nextNumber)
            .put("tags", JSONArray(effectiveTags))
            .put("hashtags", JSONArray(effectiveTags))
            .put("audience", audience)
            .put("category", category)
            .put("allow_comments", allowComments)
            .put("hide_likes", hideLikes)
            .put("is_disappearing", isDisappearing)
        location?.trim()?.takeIf(String::isNotBlank)?.let { body.put("location", it) }
        linkUrl?.trim()?.takeIf(String::isNotBlank)?.let { body.put("link_url", it) }
        if (!videoUrl.isNullOrBlank()) body.put("video_url", videoUrl)
        if (imageUrls.isNotEmpty()) body.put("image_url", imageUrls.first()).put("images", JSONArray(imageUrls))
        textStyle?.let { body.put("gradient", JSONObject().put("key", it)) }

        val created = existing ?: runCatching {
            postArray("/rest/v1/feed_posts", body, prefer = "return=representation").optJSONObject(0)
                ?: throw IllegalStateException("Post was created but no row was returned.")
        }.getOrElse { failure ->
            // Recover an acknowledged insert after a lost HTTP response; never create another ID.
            getArray("/rest/v1/feed_posts?id=eq.${encode(requestId)}&user_id=eq.${encode(active.userId)}&select=*&limit=1")
                .optJSONObject(0) ?: throw failure
        }
        if (preparedPoll != null) {
            val pollId = UUID.nameUUIDFromBytes("$requestId:poll".toByteArray()).toString()
            var savedPoll = getArray("/rest/v1/polls?post_id=eq.${encode(requestId)}&select=id&limit=1").optJSONObject(0)
            if (savedPoll == null) {
                val publishedAt = created.optNullableString("created_at")?.let { Instant.parse(it).toEpochMilli() }
                    ?: System.currentTimeMillis()
                val payload = JSONObject().put("id", pollId).put("post_id", requestId)
                    .put("question", preparedPoll.question).put("allows_multiple", false)
                    .put("expires_at", Instant.ofEpochMilli(preparedPoll.expiresAtMillis(publishedAt)).toString())
                savedPoll = runCatching {
                    postArray("/rest/v1/polls", payload, prefer = "return=representation").optJSONObject(0)
                }.getOrElse { failure ->
                    getArray("/rest/v1/polls?post_id=eq.${encode(requestId)}&select=id&limit=1").optJSONObject(0)
                        ?: throw failure
                }
            }
            val savedId = requireNotNull(savedPoll).getString("id")
            for ((index, option) in preparedPoll.options.withIndex()) {
                val optionId = UUID.nameUUIDFromBytes("$savedId:$index".toByteArray()).toString()
                val savedOptions = getArray("/rest/v1/poll_options?poll_id=eq.${encode(savedId)}&select=id,position")
                if ((0 until savedOptions.length()).none { savedOptions.getJSONObject(it).optInt("position", -1) == index }) {
                    val payload = JSONObject().put("id", optionId).put("poll_id", savedId)
                        .put("option_text", option).put("position", index)
                    runCatching { postArray("/rest/v1/poll_options", payload, prefer = "return=minimal") }
                        .getOrElse { failure ->
                            if (getArray("/rest/v1/poll_options?id=eq.$optionId&select=id").length() == 0) throw failure
                            JSONArray()
                        }
                }
            }
            patch("/rest/v1/feed_posts?id=eq.${encode(requestId)}&user_id=eq.${encode(active.userId)}",
                JSONObject().put("poll_id", savedId))
        }
        // A follow-up author refresh is optional. Once the server returns the
        // inserted row, a temporary profile timeout must not turn this into a
        // false "post failed" message on Windows either.
        val author = runCatching { fetchProfile(active.userId) }.getOrNull()
        parseFeedPost(created, author, false).copy(hasPoll = poll != null || !created.optNullableString("poll_id").isNullOrBlank())
    }

    suspend fun fetchFeedPoll(postId: String): DesktopFeedPoll = withContext(Dispatchers.IO) {
        val active = requireSession()
        val row = getArray("/rest/v1/polls?post_id=eq.${encode(postId)}&select=id,question,expires_at&limit=1")
            .optJSONObject(0) ?: throw IllegalStateException("This poll is unavailable.")
        val id = row.getString("id")
        val options = getArray("/rest/v1/poll_options?poll_id=eq.${encode(id)}&select=id,option_text,vote_count&order=position.asc")
        val voted = getArray("/rest/v1/poll_votes?poll_id=eq.${encode(id)}&user_id=eq.${encode(active.userId)}&select=option_id&limit=1")
            .optJSONObject(0)?.optString("option_id")
        DesktopFeedPoll(id, row.getString("question"), row.optNullableString("expires_at"),
            (0 until options.length()).map { i -> options.getJSONObject(i).let {
                DesktopFeedPollOption(it.getString("id"), it.getString("option_text"), it.optInt("vote_count"))
            } }, voted)
    }

    suspend fun voteFeedPoll(postId: String, optionId: String): DesktopFeedPoll = withContext(Dispatchers.IO) {
        val active = requireSession()
        val poll = fetchFeedPoll(postId)
        require(poll.votedOptionId == null) { "You have already voted in this poll." }
        require(poll.expiresAt == null || Instant.now().isBefore(Instant.parse(poll.expiresAt))) { "This poll has closed." }
        require(poll.options.any { it.id == optionId }) { "This answer does not belong to the poll." }
        postArray("/rest/v1/poll_votes", JSONObject().put("poll_id", poll.id).put("option_id", optionId)
            .put("user_id", active.userId), prefer = "return=minimal")
        fetchFeedPoll(postId)
    }

    suspend fun toggleLike(postId: String): Boolean = withContext(Dispatchers.IO) {
        val active = requireSession()
        val query = "/rest/v1/post_likes?post_id=eq.${encode(postId)}&user_id=eq.${encode(active.userId)}&select=id&limit=1"
        val existing = getArray(query)
        if (existing.length() > 0) {
            delete("/rest/v1/post_likes?post_id=eq.${encode(postId)}&user_id=eq.${encode(active.userId)}")
            false
        } else {
            postArray(
                "/rest/v1/post_likes",
                JSONObject().put("post_id", postId).put("user_id", active.userId),
                prefer = "return=minimal",
            )
            true
        }
    }

    suspend fun toggleBookmark(postId: String): Boolean = withContext(Dispatchers.IO) {
        val active = requireSession()
        val clean = postId.trim()
        require(clean.isNotBlank()) { "Post is required." }
        val query = "/rest/v1/post_bookmarks?post_id=eq.${encode(clean)}&user_id=eq.${encode(active.userId)}&select=id&limit=1"
        val existing = getArray(query)
        if (existing.length() > 0) {
            delete("/rest/v1/post_bookmarks?post_id=eq.${encode(clean)}&user_id=eq.${encode(active.userId)}")
            false
        } else {
            postArray(
                "/rest/v1/post_bookmarks",
                JSONObject().put("post_id", clean).put("user_id", active.userId),
                prefer = "return=minimal",
            )
            true
        }
    }

    suspend fun toggleRepost(postId: String): Pair<Boolean, Int> = withContext(Dispatchers.IO) {
        val clean = postId.trim()
        require(clean.isNotBlank()) { "Post is required." }
        val response = postObject(
            "/rest/v1/rpc/toggle_post_repost",
            JSONObject().put("p_post_id", clean),
        )
        val obj = response as? JSONObject
            ?: throw IllegalStateException("Repost update returned an invalid response.")
        obj.optBoolean("reposted", false) to obj.optInt("repostCount", 0)
    }

    suspend fun fetchContentViewCount(postId: String): Int? = withContext(Dispatchers.IO) {
        val clean = postId.trim()
        if (clean.isBlank()) return@withContext null
        val rows = getArray("/rest/v1/feed_posts?select=view_count&id=eq.${encode(clean)}&limit=1")
        if (rows.length() == 0) null else rows.optJSONObject(0)?.optInt("view_count", 0)?.coerceAtLeast(0)
    }

    suspend fun recordQualifiedContentView(postId: String): JSONObject = withContext(Dispatchers.IO) {
        val clean = postId.trim()
        require(clean.isNotBlank()) { "Post is required." }
        val response = postObject(
            "/rest/v1/rpc/record_content_view",
            JSONObject()
                .put("p_post_id", clean)
                .put("p_event_id", UUID.randomUUID().toString()),
        )
        when (response) {
            is JSONObject -> response
            else -> JSONObject()
        }
    }

    suspend fun fetchComments(postId: String): List<DesktopComment> = withContext(Dispatchers.IO) {
        val rows = postArray(
            "/rest/v1/rpc/get_post_comments",
            JSONObject().put("p_post_id", postId),
            prefer = "return=representation",
        )
        (0 until rows.length()).mapNotNull { i ->
            val row = rows.optJSONObject(i) ?: return@mapNotNull null
            DesktopComment(
                id = row.optString("id"),
                postId = row.optString("post_id"),
                parentCommentId = row.optNullableString("parent_comment_id"),
                authorId = row.optString("author_id"),
                authorName = row.optString("display_name").ifBlank {
                    row.optString("username").ifBlank { "Blink user" }
                },
                authorVerified = row.optString("verification_badge").let {
                    it.equals("BLUE", true) || it.equals("GOLD", true)
                },
                content = row.optString("content"),
                likesCount = row.optInt("likes_count"),
                createdAt = row.optString("created_at"),
                premiumStyleId = row.optNullableString("premium_style_id"),
                premiumStyleSource = row.optNullableString("premium_style_source"),
            )
        }
    }

    suspend fun addComment(postId: String, content: String) = withContext(Dispatchers.IO) {
        require(content.trim().isNotBlank()) { "Comment cannot be empty." }
        postArray(
            "/rest/v1/comments",
            JSONObject().put("post_id", postId).put("content", content.trim()),
            prefer = "return=minimal",
        )
    }

    /** Lightweight privacy-filtered, paginated username search for inline mentions. */
    private fun parseCommunity(row: JSONObject): DesktopCommunity {
        val rules = row.optJSONArray("rules") ?: JSONArray()
        return DesktopCommunity(
            id = row.optString("id"),
            ownerId = row.optString("owner_id"),
            name = row.optString("name"),
            description = row.optString("description"),
            university = row.optString("university"),
            category = row.optString("category"),
            visibility = row.optString("visibility"),
            coverUrl = row.optNullableString("cover_url"),
            rules = (0 until rules.length()).mapNotNull { rules.optString(it).takeIf(String::isNotBlank) },
        )
    }

    suspend fun fetchCommunities(limit: Int = 50): List<DesktopCommunity> = withContext(Dispatchers.IO) {
        val rows = getArray(
            "/rest/v1/blink_communities?" +
                "select=id,owner_id,name,description,university,category,visibility,cover_url,rules" +
                "&order=created_at.desc&limit=" + limit.coerceIn(1, 100)
        )
        (0 until rows.length()).mapNotNull { index ->
            rows.optJSONObject(index)?.let(::parseCommunity)
        }
    }

    suspend fun createCommunity(
        name: String,
        description: String,
        university: String,
        category: String,
        visibility: com.blinkng.shared.BlinkCommunityPolicy.Visibility,
        rules: List<String>,
        coverUrl: String? = null,
    ): DesktopCommunity = withContext(Dispatchers.IO) {
        val ownerId = requireSession().userId
        val body = JSONObject()
            .put("owner_id", ownerId)
            .put("name", com.blinkng.shared.BlinkCommunityPolicy.validatedName(name))
            .put("description", com.blinkng.shared.BlinkCommunityPolicy.validatedDescription(description))
            .put("university", com.blinkng.shared.BlinkCommunityPolicy.validatedField(university,"University"))
            .put("category", com.blinkng.shared.BlinkCommunityPolicy.validatedField(category,"Category",80))
            .put("visibility", visibility.wire)
            .put("rules", JSONArray(com.blinkng.shared.BlinkCommunityPolicy.validatedRules(rules)))
        if (!coverUrl.isNullOrBlank()) body.put("cover_url", coverUrl)
        val rows = postArray("/rest/v1/blink_communities?select=*", body, prefer = "return=representation")
        parseCommunity(rows.optJSONObject(0)
            ?: error("Community creation was not confirmed by Supabase."))
    }

    suspend fun updateChannelInfo(
        id: String, name: String, description: String, coverUrl: String?
    ): DesktopCommunity = withContext(Dispatchers.IO) {
        val uuid = UUID.fromString(id).toString()
        val cover = coverUrl?.trim().orEmpty()
        require(cover.isEmpty() || (cover.length <= 500 &&
            cover.startsWith("https://", ignoreCase = true))) {
            "Channel picture must be an HTTPS URL."
        }
        val body = JSONObject()
            .put("name", com.blinkng.shared.BlinkCommunityPolicy.validatedName(name))
            .put("description", com.blinkng.shared.BlinkCommunityPolicy.validatedDescription(description))
            .put("cover_url", if (cover.isEmpty()) JSONObject.NULL else cover)
        val raw = execute(authenticatedRequest("/rest/v1/blink_communities?id=eq.$uuid&select=*")
            .header("Prefer", "return=representation")
            .patch(body.toString().toRequestBody(jsonMedia)).build())
        parseCommunity(JSONArray(raw.ifBlank { "[]" }).optJSONObject(0)
            ?: error("Only Channel owners can edit their Channel."))
    }

    /** Native poll counts and votes are authorized by PostgreSQL membership.
     * Missing backend errors are handled by the screen's text-poll fallback. */
    suspend fun chatPollResults(messageId: String): JSONObject = withContext(Dispatchers.IO) {
        val value = postObject("/rest/v1/rpc/blink_chat_poll_results",
            JSONObject().put("p_message_id", messageId))
        value as? JSONObject ?: error("Poll results are unavailable.")
    }
    suspend fun chatVotePoll(messageId: String, choice: Int): JSONObject = withContext(Dispatchers.IO) {
        require(choice in 0..7)
        postObject("/rest/v1/rpc/blink_chat_vote_poll",
            JSONObject().put("p_message_id", messageId).put("p_option", choice))
        chatPollResults(messageId)
    }

    private suspend fun communityRpc(name: String, args: JSONObject): String = withContext(Dispatchers.IO) {
        (postObject("/rest/v1/rpc/" + name, args) as? JSONObject)
            ?.optString("value").orEmpty().removeSurrounding("\"")
    }

    suspend fun joinCommunity(id: String): String =
        communityRpc("blink_community_join", JSONObject().put("p_community_id", id))

    suspend fun requestJoinCommunity(id: String): String =
        communityRpc("blink_community_request_join", JSONObject().put("p_community_id", id))

    suspend fun inviteToCommunity(id: String, userId: String): String =
        communityRpc("blink_community_invite",
            JSONObject().put("p_community_id", id).put("p_user_id", userId))

    suspend fun leaveCommunity(id: String): Boolean =
        communityRpc("blink_community_leave",
            JSONObject().put("p_community_id", id)).equals("true", ignoreCase = true)

    suspend fun communityMemberRoster(id: String): List<DesktopProfileMembership> =
        withContext(Dispatchers.IO) {
            val response = postObject("/rest/v1/rpc/blink_community_members_page",
                JSONObject().put("p_community_id", id).put("p_limit", 100))
            val rows = response as? JSONArray ?: JSONArray()
            (0 until rows.length()).mapNotNull { i ->
                rows.optJSONObject(i)?.let { row ->
                    DesktopProfileMembership(
                        id = row.optString("user_id"),
                        username = row.optString("username"),
                        displayName = row.optString("full_name")
                            .ifBlank { row.optString("username") },
                        role = row.optString("role"),
                        status = row.optString("status")
                    )
                }
            }
        }

    suspend fun moderateCommunity(id: String, userId: String, action: String): Boolean {
        require(action in setOf("approve","ban","remove","promote","demote"))
        return communityRpc("blink_community_moderate",
            JSONObject().put("p_community_id", id)
                .put("p_target", userId).put("p_action", action)).equals("true", ignoreCase = true)
    }


    /** Public followers never receive other followers' IDs, only aggregate counts. */
    suspend fun channelRole(id: String): String =
        communityRpc("blink_channel_my_role", JSONObject().put("p_channel_id", id))

    suspend fun channelFollowerCount(id: String): Int =
        communityRpc("blink_channel_follower_count", JSONObject().put("p_channel_id", id))
            .toIntOrNull() ?: 0

    suspend fun channelUpdates(id: String): List<com.blinkng.shared.BlinkChannelUpdate> =
        withContext(Dispatchers.IO) {
            val rows = postArray("/rest/v1/rpc/blink_channel_updates_page",
                JSONObject().put("p_channel_id", id).put("p_limit", 100),
                prefer = "return=representation")
            (0 until rows.length()).mapNotNull { index ->
                val row = rows.optJSONObject(index) ?: return@mapNotNull null
                val reactions = row.optJSONObject("reactions") ?: JSONObject()
                val counts = mutableMapOf<String, Int>()
                reactions.keys().forEach { emoji -> counts[emoji] = reactions.optInt(emoji) }
                com.blinkng.shared.BlinkChannelUpdate(
                    id = row.optString("id"),
                    channelId = row.optString("channel_id"),
                    authorId = row.optString("author_id"),
                    body = row.optString("body"),
                    createdAt = row.optString("created_at"),
                    reactions = counts,
                    myReaction = row.optNullableString("my_reaction"),
                    mediaKind = row.optString("media_kind").ifBlank { "text" },
                    mediaPath = row.optNullableString("media_path"),
                    pollQuestion = row.optNullableString("poll_question"),
                    pollOptions = row.optJSONArray("poll_options")?.let { poll ->
                        (0 until poll.length()).map { index -> poll.optString(index) }
                    }.orEmpty(),
                    pollCounts = row.optJSONObject("poll_counts")?.let { counts ->
                        buildMap<Int, Int> {
                            counts.keys().forEach { key ->
                                key.toIntOrNull()?.let { put(it, counts.optInt(key)) }
                            }
                        }
                    }.orEmpty(),
                    myVote = if (row.isNull("my_vote")) null else row.optInt("my_vote"),
                    pinned = row.optBoolean("pinned", false),
                    viewCount = row.optLong("view_count", 0)
                )
            }.reversed()
        }

    suspend fun publishChannelUpdate(id: String, body: String): String =
        communityRpc("blink_channel_publish",
            JSONObject().put("p_channel_id", id)
                .put("p_body", com.blinkng.shared.BlinkChannelPolicy.validatedUpdate(body)))

    suspend fun reactToChannelUpdate(updateId: String, emoji: String): String =
        communityRpc("blink_channel_react",
            JSONObject().put("p_update_id", updateId)
                .put("p_emoji", com.blinkng.shared.BlinkChannelPolicy.validatedReaction(emoji)))


    suspend fun publishRichChannelUpdate(
        id: String, body: String, kind: String = "text",
        mediaPath: String? = null, pollQuestion: String? = null,
        options: List<String> = emptyList(), scheduledAt: String? = null,
        forwardedFrom: String? = null
    ): String {
        com.blinkng.shared.BlinkChannelPolicy.validatedMediaKind(kind)
        val poll = if (kind == "poll")
            com.blinkng.shared.BlinkChannelPolicy.validatedPoll(pollQuestion.orEmpty(), options)
            else null
        return communityRpc("blink_channel_publish_rich",
            JSONObject().put("p_channel_id", id)
                .put("p_body", body.trim().take(com.blinkng.shared.BlinkChannelPolicy.MAX_UPDATE_LENGTH))
                .put("p_media_kind", kind)
                .put("p_media_path", mediaPath ?: JSONObject.NULL)
                .put("p_poll_question", poll?.first ?: JSONObject.NULL)
                .put("p_poll_options", poll?.second?.let { JSONArray(it) } ?: JSONObject.NULL)
                .put("p_scheduled_at", scheduledAt ?: JSONObject.NULL)
                .put("p_forwarded_from", forwardedFrom ?: JSONObject.NULL))
    }

    suspend fun voteChannelPoll(updateId: String, option: Int): Boolean =
        communityRpc("blink_channel_poll_vote", JSONObject()
            .put("p_update_id", updateId).put("p_option", option)) == "true"

    suspend fun recordChannelView(updateId: String): Boolean =
        communityRpc("blink_channel_view", JSONObject()
            .put("p_update_id", updateId)) == "true"

    suspend fun reportChannelUpdate(updateId: String, reason: String): Boolean =
        communityRpc("blink_channel_report", JSONObject()
            .put("p_update_id", updateId).put("p_reason", reason.trim().take(280))) == "true"

    suspend fun moderateChannelUpdate(updateId: String, action: String): Boolean {
        require(action in setOf("pin", "unpin", "remove"))
        return communityRpc("blink_channel_manage_update", JSONObject()
            .put("p_update_id", updateId).put("p_action", action)) == "true"
    }

    suspend fun channelStats(id: String): JSONObject = withContext(Dispatchers.IO) {
        postObject("/rest/v1/rpc/blink_channel_statistics",
            JSONObject().put("p_channel_id", id)) as? JSONObject ?: JSONObject()
    }

    suspend fun muteChannel(id: String, muted: Boolean): Boolean =
        communityRpc("blink_channel_mute", JSONObject()
            .put("p_channel_id", id).put("p_muted", muted)) == "true"

    suspend fun isChannelMuted(id: String): Boolean =
        communityRpc("blink_channel_is_muted", JSONObject()
            .put("p_channel_id", id)) == "true"


    /** Uploads only allowlisted local files to the PRIVATE channel bucket. */
    suspend fun uploadChannelMedia(channelId: String, file: File): Pair<String, String> =
        withContext(Dispatchers.IO) {
            require(file.isFile && file.length() in 1..(25L * 1024 * 1024)) {
                "Channel files must be no larger than 25 MB."
            }
            val extension = file.extension.lowercase()
            val (kind, mime) = when (extension) {
                "jpg", "jpeg" -> "image" to "image/jpeg"
                "png" -> "image" to "image/png"
                "webp" -> "image" to "image/webp"
                "mp4" -> "video" to "video/mp4"
                "mp3" -> "audio" to "audio/mpeg"
                "m4a" -> "audio" to "audio/mp4"
                "pdf" -> "document" to "application/pdf"
                else -> error("Please select JPG, PNG, WebP, MP4, MP3, M4A or PDF.")
            }
            val userId = requireSession().userId
            val folder = "${UUID.fromString(channelId)}/$userId"
            val path = "$folder/${UUID.randomUUID()}.$extension"
            val escaped = path.split('/').joinToString("/") {
                URLEncoder.encode(it, "UTF-8").replace("+", "%20")
            }
            execute(authenticatedRequest("/storage/v1/object/blink-channel-media/$escaped")
                .header("Content-Type", mime)
                .header("x-upsert", "false")
                .post(file.asRequestBody(mime.toMediaType())).build())
            kind to path
        }

    /** Copy an allowed channel attachment into a channel the sender administers.
     * The source read and destination upload are independently authorized by Storage RLS.
     * Never reuse the source private object path or a short-lived signed URL in another channel.
     */
    suspend fun forwardChannelMediaToChannel(
        source: com.blinkng.shared.BlinkChannelUpdate,
        destinationChannelId: String
    ): Pair<String, String>? = withContext(Dispatchers.IO) {
        val sourcePath = source.mediaPath ?: return@withContext null
        require(source.mediaKind in setOf("image", "video", "audio", "document"))
        require(channelRole(destinationChannelId) in setOf("owner", "moderator")) {
            "Only administrators can forward media to this Channel."
        }
        val url = signedChannelMedia(sourcePath) ?: error("Source media is no longer accessible.")
        require(url.startsWith("$baseUrl/storage/v1/")) { "Invalid Channel media URL." }
        val extension = sourcePath.substringAfterLast('.').lowercase()
        require(extension in setOf("jpg", "jpeg", "png", "webp", "mp4", "mp3", "m4a", "pdf"))
        val tmp = File.createTempFile("blink_channel_forward_", ".$extension")
        try {
            http.newCall(Request.Builder().url(url).get().build()).execute().use { response ->
                check(response.isSuccessful) { "Could not read source Channel media." }
                val stream = response.body?.byteStream() ?: error("Missing media.")
                stream.use { input ->
                    tmp.outputStream().use { output ->
                        val buffer = ByteArray(8192)
                        var total = 0L
                        while (true) {
                            val length = input.read(buffer)
                            if (length < 0) break
                            total += length
                            require(total <= 25L * 1024L * 1024L) { "Channel media exceeds 25 MB." }
                            output.write(buffer, 0, length)
                        }
                        require(total > 0) { "Source media is empty." }
                    }
                }
            }
            uploadChannelMedia(destinationChannelId, tmp)
        } finally {
            tmp.delete()
        }
    }

    /** User-initiated attribution card for the existing BLINK Stories/Status backend.
     * No channel-private attachment or follower identities are included.
     */
    suspend fun shareChannelUpdateToStatus(
        channelName: String,
        update: com.blinkng.shared.BlinkChannelUpdate
    ): Boolean = withContext(Dispatchers.IO) {
        val userId = requireSession().userId
        val canvas = BufferedImage(720, 1280, BufferedImage.TYPE_INT_RGB)
        val graphics = canvas.createGraphics()
        try {
            graphics.color = java.awt.Color(16, 13, 32)
            graphics.fillRect(0, 0, 720, 1280)
            graphics.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING,
                java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            graphics.color = java.awt.Color(194, 176, 255)
            graphics.font = java.awt.Font("SansSerif", java.awt.Font.BOLD, 26)
            graphics.drawString("BLINK · CHANNEL", 52, 130)
            graphics.color = java.awt.Color.WHITE
            graphics.font = java.awt.Font("SansSerif", java.awt.Font.BOLD, 43)
            graphics.drawString(channelName.take(26), 52, 210)
            graphics.font = java.awt.Font("SansSerif", java.awt.Font.PLAIN, 31)
            val message = update.body.trim().ifBlank {
                if (update.mediaKind == "poll") update.pollQuestion.orEmpty()
                else "Shared a ${update.mediaKind} Channel update"
            }.take(600)
            var y = 335
            var current = ""
            for (word in message.split(Regex("\\s+"))) {
                val combined = if (current.isEmpty()) word else "$current $word"
                if (graphics.fontMetrics.stringWidth(combined) > 610 && current.isNotBlank()) {
                    graphics.drawString(current, 52, y)
                    y += 42
                    current = word
                    if (y > 1085) break
                } else current = combined
            }
            if (y <= 1100 && current.isNotBlank()) graphics.drawString(current.take(72), 52, y)
            graphics.color = java.awt.Color(194, 176, 255)
            graphics.font = java.awt.Font("SansSerif", java.awt.Font.PLAIN, 24)
            graphics.drawString("Open the original announcement on BLINK", 52, 1190)
        } finally { graphics.dispose() }
        val bytes = ByteArrayOutputStream().use {
            check(ImageIO.write(canvas, "png", it)) { "Unable to render Status card." }
            it.toByteArray()
        }
        val path = "$userId/${UUID.randomUUID()}.png"
        val mediaType = "image/png".toMediaType()
        execute(authenticatedRequest("/storage/v1/object/story-media/$path")
            .header("Content-Type", "image/png")
            .post(bytes.toRequestBody(mediaType)).build())
        val mediaUrl = "$baseUrl/storage/v1/object/public/story-media/$path"
        val channelLink = "https://blink.com.ng/channel/${update.channelId}/update/${update.id}"
        val story = JSONObject()
            .put("id", UUID.randomUUID().toString())
            .put("user_id", userId)
            .put("active", true)
            .put("media_url", mediaUrl)
            .put("media_type", "image")
            .put("image_url", mediaUrl)
            .put("caption", "Forwarded from $channelName · $channelLink")
            .put("likes_count", 0)
        execute(authenticatedRequest("/rest/v1/stories")
            .header("Prefer", "return=minimal")
            .post(story.toString().toRequestBody(jsonMedia)).build())
        true
    }

    suspend fun signedChannelMedia(path: String): String? = withContext(Dispatchers.IO) {
        val escaped = path.split('/').joinToString("/") {
            URLEncoder.encode(it, "UTF-8").replace("+", "%20")
        }
        val payload = JSONObject().put("expiresIn", 1200)
        val raw = execute(authenticatedRequest("/storage/v1/object/sign/blink-channel-media/$escaped")
            .post(payload.toString().toRequestBody(jsonMedia)).build())
        val obj = JSONObject(raw.ifBlank { "{}" })
        val signed = obj.optString("signedURL").ifBlank { obj.optString("signedUrl") }
        when {
            signed.startsWith("$baseUrl/storage/v1/") -> signed
            signed.startsWith("/storage/v1/") -> baseUrl + signed
            signed.startsWith("/object/") -> "$baseUrl/storage/v1$signed"
            else -> null
        }
    }


    suspend fun channelUnreadCount(id: String): Int =
        communityRpc("blink_channel_unread_count", JSONObject().put("p_channel_id", id))
            .toIntOrNull() ?: 0

    suspend fun markChannelSeen(id: String): Boolean =
        communityRpc("blink_channel_mark_seen", JSONObject().put("p_channel_id", id)) == "true"

    suspend fun scheduledChannelUpdates(id: String): List<Pair<String, String>> =
        withContext(Dispatchers.IO) {
            val rows = postArray("/rest/v1/rpc/blink_channel_scheduled_page",
                JSONObject().put("p_channel_id", id), prefer = "return=representation")
            (0 until rows.length()).mapNotNull { i ->
                rows.optJSONObject(i)?.let { it.optString("id") to
                    (it.optString("scheduled_at") + " — " + it.optString("body")) }
            }
        }

    suspend fun cancelScheduledChannelUpdate(id: String): Boolean =
        communityRpc("blink_channel_cancel_scheduled",
            JSONObject().put("p_update_id", id)) == "true"


    suspend fun channelReports(channelId: String): List<com.blinkng.shared.BlinkChannelReport> =
        withContext(Dispatchers.IO) {
            val rows = postArray("/rest/v1/rpc/blink_channel_reports_page",
                JSONObject().put("p_channel_id", channelId), prefer = "return=representation")
            (0 until rows.length()).mapNotNull { i ->
                rows.optJSONObject(i)?.let { row ->
                    com.blinkng.shared.BlinkChannelReport(row.optString("id"),
                        row.optString("update_id"), row.optString("reason"),
                        row.optBoolean("reviewed", false))
                }
            }
        }

    suspend fun reviewChannelReport(reportId: String, remove: Boolean): Boolean =
        communityRpc("blink_channel_review_report",
            JSONObject().put("p_report_id", reportId).put("p_remove", remove)) == "true"

    suspend fun forwardChannelUpdateToChat(
        username: String,
        channelName: String,
        source: com.blinkng.shared.BlinkChannelUpdate
    ): Boolean = withContext(Dispatchers.IO) {
        val recipient = username.trim().removePrefix("@")
        require(recipient.isNotEmpty()) { "Choose a BLINK account." }
        val url = "https://blink.com.ng/channel/${source.channelId}/update/${source.id}"
        val content = "Forwarded from $channelName: ${source.body.take(900)}\n$url"
        if (source.mediaKind == "image" && source.mediaPath != null) {
            val signed = signedChannelMedia(source.mediaPath)
                ?: throw IllegalStateException("Source image is not accessible.")
            require(signed.startsWith("$baseUrl/storage/v1/")) { "Unexpected private image host." }
            val ext = source.mediaPath.substringAfterLast('.').lowercase()
            require(ext in setOf("jpg", "jpeg", "png", "webp"))
            val file = File.createTempFile("blink_channel_dm_", ".$ext")
            try {
                http.newCall(Request.Builder().url(signed).get().build()).execute().use { response ->
                    check(response.isSuccessful) { "Unable to download Channel image." }
                    val sourceStream = response.body?.byteStream() ?: error("Missing Channel picture.")
                    sourceStream.use { input ->
                        file.outputStream().use { output ->
                            val buffer = ByteArray(8192)
                            var total = 0L
                            while (true) {
                                val size = input.read(buffer)
                                if (size < 0) break
                                total += size
                                require(total <= 15L * 1024L * 1024L) {
                                    "Image is too large for private messaging."
                                }
                                output.write(buffer, 0, size)
                            }
                            require(total > 0) { "Empty Channel image." }
                        }
                    }
                }
                val conversationId = getOrCreateDirectConversationForShare(recipient)
                sendChatImage(
                    conversationId, file, content.take(1024),
                    BlinkChatImageQuality.STANDARD
                )
                return@withContext true
            } finally { file.delete() }
        }
        val result = communityRpc("send_message", JSONObject()
            .put("p_receiver_username", recipient)
            .put("p_content", content))
        runCatching { UUID.fromString(result) }.isSuccess
    }

    suspend fun searchMentionProfiles(
        query: String,
        limit: Int = 60,
        afterUsername: String? = null,
        afterId: String? = null
    ): List<DesktopProfile> = withContext(Dispatchers.IO) {
        val clean = query.trim().removePrefix("@")
        if (clean.isBlank()) return@withContext emptyList()
        val payload = JSONObject()
            .put("p_query", clean)
            .put("p_limit", limit.coerceIn(1, 100))
            .put("p_after_username", afterUsername ?: JSONObject.NULL)
            .put("p_after_id", afterId ?: JSONObject.NULL)
        val response = runCatching {
            postObject("/rest/v1/rpc/search_profiles_page_with_verification", payload)
        }.getOrElse {
            postObject("/rest/v1/rpc/search_profiles_page", payload)
        }
        val rows = when (response) {
            is JSONArray -> response
            is JSONObject -> JSONArray().put(response)
            else -> JSONArray()
        }
        (0 until rows.length()).mapNotNull { index ->
            rows.optJSONObject(index)?.let(::parseProfile)
        }
    }

    suspend fun search(query: String): DesktopSearchResults = withContext(Dispatchers.IO) {
        val clean = query.trim()
        recordTagSearch(clean)
        if (clean.isBlank()) return@withContext DesktopSearchResults(emptyList(), emptyList())

        val payload = JSONObject()
            .put("p_query", clean)
            .put("p_limit", 30)
            .put("p_after_username", JSONObject.NULL)
            .put("p_after_id", JSONObject.NULL)
        val response = runCatching {
            postObject("/rest/v1/rpc/search_profiles_page_with_verification", payload)
        }.getOrElse {
            postObject("/rest/v1/rpc/search_profiles_page", payload)
        }
        val profiles = when (response) {
            is JSONArray -> response
            is JSONObject -> JSONArray().put(response)
            else -> JSONArray()
        }

        DesktopSearchResults(
            profiles = (0 until profiles.length()).mapNotNull { profiles.optJSONObject(it)?.let(::parseProfile) },
            posts = fetchFeed(search = clean).take(30),
        )
    }

    suspend fun fetchNotifications(): List<DesktopNotification> = withContext(Dispatchers.IO) {
        val userId = requireSession().userId

        fun semanticKey(item: DesktopNotification): String = listOf(
            item.actorId.orEmpty().trim().lowercase(),
            item.text.trim().lowercase(),
            item.postId.orEmpty(),
            item.targetType.orEmpty().uppercase(),
            item.targetId.orEmpty(),
            item.createdAt.take(19),
        ).joinToString("|")

        val notificationRows = runCatching {
            getArray(
                "/rest/v1/notifications?user_id=eq.${encode(userId)}&order=created_at.desc&limit=100",
            )
        }.getOrDefault(JSONArray())
        val activityRows = runCatching {
            getArray(
                "/rest/v1/activities?recipient_id=eq.${encode(userId)}&order=created_at.desc&limit=100",
            )
        }.getOrDefault(JSONArray())

        val serverNotifications = (0 until notificationRows.length()).mapNotNull { i ->
            notificationRows.optJSONObject(i)?.let { row ->
                val rawId = row.optString("id")
                if (rawId.isBlank()) return@let null
                val type = row.optString("type")
                val text = row.optString("text")
                    .ifBlank { row.optString("title") }
                    .ifBlank { type.replace('_', ' ') }
                val isMessage = type.equals("system", true) &&
                    text.contains("sent you a message", ignoreCase = true)
                val targetType = row.optNullableString("target_type")
                    ?: when {
                        isMessage -> "CHAT"
                        type.equals("follow", true) -> "PROFILE"
                        else -> "NOTIFICATION"
                    }
                val targetId = row.optNullableString("target_id")
                    ?: rawId.takeIf { targetType.equals("notification", ignoreCase = true) }
                DesktopNotification(
                    id = "notification:$rawId",
                    type = type,
                    text = text,
                    subText = row.optNullableString("sub_text"),
                    postId = row.optNullableString("post_id")
                        ?: targetId.takeIf { targetType.equals("post", true) },
                    isRead = row.optBoolean("is_read"),
                    actorIsVip = row.optBoolean("actor_is_vip"),
                    vipPriority = row.optBoolean("vip_priority"),
                    createdAt = row.optString("created_at"),
                    actorId = row.optNullableString("actor_id"),
                    targetType = targetType,
                    targetId = targetId,
                )
            }
        }

        val activityNotifications = (0 until activityRows.length()).mapNotNull { i ->
            activityRows.optJSONObject(i)?.let { row ->
                val rawId = row.optString("id")
                if (rawId.isBlank()) return@let null
                val type = row.optString("activity_type")
                val targetType = row.optNullableString("entity_type")
                val targetId = row.optNullableString("entity_id")
                DesktopNotification(
                    id = "activity:$rawId",
                    type = type,
                    text = row.optString("message").ifBlank { type.replace('_', ' ') },
                    subText = null,
                    postId = targetId.takeIf { targetType.equals("post", true) },
                    isRead = row.optBoolean("is_read"),
                    actorIsVip = false,
                    vipPriority = false,
                    createdAt = row.optString("created_at"),
                    actorId = row.optNullableString("actor_id"),
                    targetType = targetType,
                    targetId = targetId,
                )
            }
        }

        val canonicalIds = serverNotifications.map { it.id.removePrefix("notification:") }.toHashSet()
        val legacyFallback = activityNotifications.filterNot { legacy ->
            val officialMirror = com.blinkng.shared.notification.BlinkNotificationTimelinePolicy
                .isOfficialMirror(legacy.targetType, legacy.targetId, canonicalIds)
            val socialMirror = serverNotifications.any { canonical ->
                com.blinkng.shared.notification.BlinkNotificationTimelinePolicy.isSameSocialEvent(
                    legacyActorId = legacy.actorId,
                    canonicalActorId = canonical.actorId,
                    legacyType = legacy.type,
                    canonicalType = canonical.type,
                    legacyCreatedAt = legacy.createdAt,
                    canonicalCreatedAt = canonical.createdAt,
                    legacyPostId = legacy.postId,
                    canonicalPostId = canonical.postId,
                    canonicalTargetType = canonical.targetType
                )
            }
            officialMirror || socialMirror
        }
        (serverNotifications + legacyFallback)
            .sortedByDescending { it.createdAt }
            .distinctBy { it.id }
            .take(150)
    }

    suspend fun markNotificationRead(notificationId: String) = withContext(Dispatchers.IO) {
        val isActivity = notificationId.startsWith("activity:")
        val rowId = notificationId
            .removePrefix("activity:")
            .removePrefix("notification:")
        if (rowId.isBlank()) return@withContext

        val table = if (isActivity) "activities" else "notifications"
        patch(
            "/rest/v1/$table?id=eq.${encode(rowId)}",
            JSONObject().put("is_read", true),
        )
    }

    suspend fun fetchConversations(): List<DesktopConversation> = withContext(Dispatchers.IO) {
        val summaryResponse = runCatching {
            postObject(
                "/rest/v1/rpc/get_conversation_summaries_page",
                JSONObject()
                    .put("p_limit", 100)
                    .put("p_before", JSONObject.NULL)
                    .put("p_before_id", JSONObject.NULL),
            )
        }.getOrNull()
        val summaryRows = summaryResponse as? JSONArray
        if (summaryRows != null) {
            return@withContext withChatControls((0 until summaryRows.length()).mapNotNull { i ->
                summaryRows.optJSONObject(i)?.let { row ->
                    DesktopConversation(
                        id = row.optString("conversation_id"),
                        title = row.optString("partner_name").ifBlank {
                            row.optString("partner_username").ifBlank { "Conversation" }
                        },
                        avatarUrl = row.optNullableString("partner_avatar"),
                        isGroup = row.optBoolean("is_group", false),
                        lastMessageAt = row.optNullableString("last_message_at"),
                        isOnline = row.optBoolean("partner_online", false),
                        lastSeenAt = row.optNullableString("partner_last_seen"),
                        unreadCount = row.optLong("unread_count"),
                        lastMessage = row.optString("last_message").takeIf { it != "null" }.orEmpty(),
                        partnerUsername = row.optString("partner_username").takeIf { it.isNotBlank() && it != "null" },
                    )
                }
            })
        }

        val rows = getArray(
            "/rest/v1/conversations?select=id,title,avatar_url,is_group,last_message_at&order=last_message_at.desc.nullslast&limit=100",
        )
        withChatControls((0 until rows.length()).mapNotNull { i ->
            rows.optJSONObject(i)?.let { row ->
                DesktopConversation(
                    id = row.optString("id"),
                    title = row.optString("title").ifBlank { if (row.optBoolean("is_group")) "Group chat" else "Conversation" },
                    avatarUrl = row.optNullableString("avatar_url"),
                    isGroup = row.optBoolean("is_group"),
                    lastMessageAt = row.optNullableString("last_message_at"),
                )
            }
        })
    }

    private fun withChatControls(conversations: List<DesktopConversation>): List<DesktopConversation> {
        if (conversations.isEmpty()) return conversations
        val params = JSONObject().put("p_conversation_ids", JSONArray(conversations.map { it.id }))
        fun rows(function: String): Map<String, JSONObject> {
            val value = runCatching { postObject("/rest/v1/rpc/$function", params) as? JSONArray }.getOrNull()
                ?: return emptyMap()
            return (0 until value.length()).mapNotNull { value.optJSONObject(it) }
                .associateBy { it.optString("conversation_id") }
        }
        val inbox = rows("get_chat_inbox_state")
        val notifications = rows("get_conversation_notification_settings")
        // The summaries RPC returns partner metadata, not is_group. Relying on
        // optBoolean("is_group", false) silently turns groups into direct chats.
        // Fetch the conversation kind via a participant-visible RLS query.
        val ids = conversations.mapNotNull {
            it.id.takeIf { id -> runCatching { UUID.fromString(id) }.isSuccess }
        }.distinct()
        val conversationMetadata = if (ids.isEmpty()) emptyMap() else runCatching {
            val path = "/rest/v1/conversations?select=id,is_group,title&id=in.(${ids.joinToString(",")})"
            val rows = getArray(path)
            (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
                .associateBy { it.optString("id") }
        }.getOrElse { emptyMap() }
        // Group summaries may contain one partner row per group member. Display
        // a single inbox conversation card per conversation ID, not one per member.
        return conversations.distinctBy { it.id }.map { conversation ->
            val entry = inbox[conversation.id]
            val preference = notifications[conversation.id]
            val metadata = conversationMetadata[conversation.id]
            val isGroup = metadata?.optBoolean("is_group") ?: conversation.isGroup
            conversation.copy(
                isGroup = isGroup,
                title = if (isGroup && !metadata?.optString("title").isNullOrBlank()) {
                    metadata!!.optString("title")
                } else conversation.title,
                isArchived = entry?.optBoolean("is_archived") ?: false,
                isPinned = entry?.optBoolean("is_pinned") ?: false,
                markedUnread = entry?.optBoolean("marked_unread") ?: false,
                requestStatus = entry?.optString("request_status") ?: "accepted",
                notificationMode = preference?.optString("notification_mode") ?: "all",
                muteUntil = preference?.optNullableString("mute_until"),
                controlsAvailable = entry != null,
            )
        }
    }

    suspend fun setChatInboxState(
        conversationId: String, archived: Boolean? = null, pinned: Boolean? = null, unread: Boolean? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        rpcBoolean(postObject("/rest/v1/rpc/set_chat_inbox_state", JSONObject()
            .put("p_conversation_id", conversationId)
            .put("p_archived", archived ?: JSONObject.NULL)
            .put("p_pinned", pinned ?: JSONObject.NULL)
            .put("p_marked_unread", unread ?: JSONObject.NULL)))
    }

    suspend fun respondMessageRequest(conversationId: String, accept: Boolean): Boolean = withContext(Dispatchers.IO) {
        rpcBoolean(postObject("/rest/v1/rpc/respond_direct_message_request", JSONObject()
            .put("p_conversation_id", conversationId).put("p_accept", accept)))
    }

    suspend fun setChatNotifications(conversationId: String, mode: String, muteUntil: String? = null): Boolean =
        withContext(Dispatchers.IO) {
            rpcBoolean(postObject("/rest/v1/rpc/set_conversation_notification_settings", JSONObject()
                .put("p_conversation_id", conversationId).put("p_notification_mode", mode)
                .put("p_mute_until", muteUntil ?: JSONObject.NULL)))
        }

    suspend fun forwardChatMessage(messageId: String, username: String) = withContext(Dispatchers.IO) {
        postObject("/rest/v1/rpc/forward_chat_message", JSONObject()
            .put("p_message_id", messageId).put("p_target_username", username.trim().removePrefix("@")))
        Unit
    }

    /** One latest message per visible inbox conversation; existing participant RPC enforces membership. */
    suspend fun fetchLatestMessage(conversationId: String): DesktopMessage? = withContext(Dispatchers.IO) {
        if (!conversationId.matches(Regex("^[0-9a-fA-F-]{36}$"))) return@withContext null
        val result = postObject(
            "/rest/v1/rpc/get_conversation_messages_page",
            JSONObject().put("p_conversation_id", conversationId)
                .put("p_limit", 1).put("p_before", JSONObject.NULL)
                .put("p_before_id", JSONObject.NULL)
        )
        (result as? JSONArray)?.optJSONObject(0)?.let(::parseMessage)
    }

    suspend fun acknowledgePendingMessageDeliveries(): Boolean = withContext(Dispatchers.IO) {
        runCatching { postObject("/rest/v1/rpc/ack_pending_message_deliveries", JSONObject()); true }
            .getOrDefault(false)
    }

    suspend fun markVisibleConversationRead(partnerUsername: String): Boolean = withContext(Dispatchers.IO) {
        val username = partnerUsername.trim()
        if (username.isBlank()) return@withContext false
        runCatching {
            postObject("/rest/v1/rpc/mark_conversation_read",
                JSONObject().put("p_partner_username", username))
            true
        }.getOrDefault(false)
    }

    private fun supportsViewOnceSchema(): Boolean = runCatching {
        getArray("/rest/v1/messages?select=image_view_once&limit=0")
        true
    }.getOrDefault(false)

    /** Full-history paginated photo gallery, respecting the messages conversation RLS. */

    suspend fun fetchChatImagePage(conversationId: String, offset: Int = 0):
        List<DesktopMessage> = withContext(Dispatchers.IO) {
        val id = UUID.fromString(conversationId).toString()
        require(offset in 0..100000) { "Invalid gallery offset." }
        val extra = if (supportsPhotoSchema())
            ",image_album_id,image_album_position,image_album_size,image_preview_url" else ""
        val rows = getArray(
            "/rest/v1/messages?select=id,conversation_id,sender_id,content,media_url," +
                "message_type,is_read,delivered_at,read_at,created_at" + extra +
                "&conversation_id=eq.$id" +
                "&message_type=eq.image&deleted_for_everyone=eq.false" +
                "&order=created_at.desc,id.desc&limit=36&offset=$offset"
        )
        (0 until rows.length()).mapNotNull { i ->
            rows.optJSONObject(i)?.let { row ->
                val ref = row.optNullableString("media_url")
                val url = ref?.let { signedChatImageUrl(it, id) }
                if (url == null) null else parseMessage(row).copy(
                    mediaUrl = url,
                    imagePreviewUrl = row.optNullableString("image_preview_url")
                        ?.let { signedChatImageUrl(it, id) }
                )
            }
        }
    }


    /** Never expose a private storage key as a public URL. */
    private fun signedChatImageUrl(reference: String, conversationId: String): String? {
        val expectedPrefix = "message-media:conversations/$conversationId/users/"
        if (!reference.startsWith(expectedPrefix)) return null
        val objectPath = reference.removePrefix("message-media:")
        val encoded = objectPath.split('/').joinToString("/") { encode(it) }
        val url = runCatching {
            val response = postObject(
                "/storage/v1/object/sign/message-media/$encoded",
                JSONObject().put("expiresIn", 3600)
            ) as? JSONObject
            response?.optString("signedURL").orEmpty()
                .ifBlank { response?.optString("signedUrl").orEmpty() }
        }.getOrDefault("")
        return when {
            url.startsWith("/storage/v1/") -> baseUrl + url
            url.startsWith("/object/") -> baseUrl + "/storage/v1" + url
            url.startsWith("$baseUrl/storage/v1/") -> url
            else -> null
        }
    }

    suspend fun freshChatImageUrl(messageId: String, conversationId: String): String? =
        withContext(Dispatchers.IO) {
            val id = runCatching { UUID.fromString(messageId).toString() }.getOrNull()
                ?: return@withContext null
            val convo = runCatching { UUID.fromString(conversationId).toString() }.getOrNull()
                ?: return@withContext null
            runCatching {
                val row = getArray(
                    "/rest/v1/messages?id=eq.$id&conversation_id=eq.$convo&" +
                        "select=id,message_type,media_url&limit=1"
                ).optJSONObject(0)
                if (row?.optString("message_type") != "image") null
                else signedChatImageUrl(row.optString("media_url"), convo)
            }.getOrNull()
        }

    /** Save a fresh private image through messages RLS and a time-limited storage URL.
     * Only whitelisted image MIME types and at most 15 MiB can reach the output file. */
    suspend fun copyChatImageTo(messageId: String, conversationId: String, output: OutputStream):
        Pair<Long, String> = withContext(Dispatchers.IO) {
        val id = UUID.fromString(messageId).toString()
        val convo = UUID.fromString(conversationId).toString()
        val row = getArray(
            "/rest/v1/messages?id=eq.$id&conversation_id=eq.$convo&" +
                "select=id,message_type,media_url&limit=1"
        ).optJSONObject(0) ?: throw SecurityException("Picture is not accessible.")
        require(row.optString("message_type") == "image") { "Not an image message." }
        val reference = row.optString("media_url")
        val url = signedChatImageUrl(reference, convo)
            ?: throw SecurityException("Picture is no longer accessible.")
        val expected = baseUrl.toHttpUrlOrNull() ?: error("Invalid server host.")
        val actual = url.toHttpUrlOrNull() ?: error("Invalid picture link.")
        require(actual.scheme == "https" && actual.host == expected.host &&
            actual.port == expected.port) { "Picture host did not match." }
        http.newCall(Request.Builder().url(actual).get().build()).execute().use { response ->
            check(response.isSuccessful) { "Picture download failed." }
            val mime = response.header("Content-Type").orEmpty()
                .substringBefore(';').trim().lowercase()
            require(BlinkChatAttachmentKind.IMAGE.accepts(mime)) {
                "Unsupported picture content type."
            }
            val body = response.body ?: error("Image had no content.")
            require(body.contentLength() <= BlinkChatAttachmentKind.IMAGE.maxBytes) {
                "Image exceeded limit."
            }
            val buffer = ByteArray(64 * 1024)
            var downloaded = 0L
            body.byteStream().use { input ->
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    downloaded += n
                    check(downloaded <= BlinkChatAttachmentKind.IMAGE.maxBytes) {
                        "Image exceeded limit."
                    }
                    output.write(buffer, 0, n)
                }
            }
            output.flush()
            downloaded to mime
        }
    }

    /** Desktop uses the same user-owned private bucket and messages RLS as Android. */
    @Volatile private var photoSchemaAvailable: Boolean? = null
    private fun supportsPhotoSchema(): Boolean {
        photoSchemaAvailable?.let { return it }
        val supported = runCatching {
            getArray("/rest/v1/messages?select=image_album_id,image_album_position," +
                "image_album_size,image_preview_url&limit=0")
            true
        }.getOrDefault(false)
        if (supported) photoSchemaAvailable = true
        return supported
    }

    /** Decode a pixel-bounded preview, without allocating the full original bitmap. */
    private fun readResampledPhoto(file: File, maxSide: Int): BufferedImage? =
        ImageIO.createImageInputStream(file)?.use { source ->
            val decoders = ImageIO.getImageReaders(source)
            if (!decoders.hasNext()) return@use null // HEIC may lack a native decoder.
            val decoder = decoders.next()
            try {
                decoder.input = source
                val width = decoder.getWidth(0)
                val height = decoder.getHeight(0)
                require(width in 1..20000 && height in 1..20000) {
                    "Picture dimensions are not supported."
                }
                val stride = maxOf(1, (maxOf(width, height) + maxSide - 1) / maxSide)
                val options = decoder.defaultReadParam
                options.setSourceSubsampling(stride, stride, 0, 0)
                decoder.read(0, options)
            } finally {
                decoder.dispose()
            }
        }

    private fun makeSmallChatPreview(original: File): File? {
        val source = runCatching { readResampledPhoto(original, 320) }
            .getOrNull() ?: return null
        val ratio = minOf(1.0, 320.0 / maxOf(source.width, source.height))
        val w = (source.width * ratio).toInt().coerceAtLeast(1)
        val h = (source.height * ratio).toInt().coerceAtLeast(1)
        val target = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val graphics = target.createGraphics()
        try {
            graphics.color = java.awt.Color.WHITE
            graphics.fillRect(0, 0, w, h)
            graphics.drawImage(source, 0, 0, w, h, null)
        } finally { graphics.dispose() }
        val small = File.createTempFile("blink-preview-", ".jpg")
        return try {
            if (ImageIO.write(target, "jpg", small) && small.length() in 1..180000) small
            else { small.delete(); null }
        } catch (_: Exception) { small.delete(); null }
    }

    /** A retry may reach Storage after a previous attempt succeeded but before
     * the corresponding message row was committed. A deterministic owner-scoped
     * object name makes that retry safe without creating orphan duplicates. */
    private fun uploadPrivateChatObject(request: Request) {
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful && response.code != 409) {
                throw IllegalStateException(
                    "Private picture upload failed (${response.code})."
                )
            }
        }
    }

    /** Separate JWT-authenticated one-time photo endpoint, never Storage links. */
    suspend fun sendViewOnceImage(
        conversationId: String, picture: File, caption: String,
        messageId: String = UUID.randomUUID().toString()
    ): DesktopMessage = withContext(Dispatchers.IO) {
        val id = UUID.fromString(messageId).toString()
        val conversation = UUID.fromString(conversationId).toString()
        val owner = requireSession().userId
        val mime = when (picture.extension.lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "heic" -> "image/heic"
            "heif" -> "image/heif"
            else -> throw IllegalArgumentException("Unsupported view-once image.")
        }
        BlinkChatAttachmentKind.IMAGE.verify(mime, picture.length())
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("conversation_id", conversation)
            .addFormDataPart("message_id", id)
            .addFormDataPart("caption", caption.trim().take(1024))
            .addFormDataPart("photo", picture.name,
                picture.asRequestBody(mime.toMediaType())).build()
        val result = JSONObject(execute(authenticatedRequest(
            "/functions/v1/blink-view-once-image").post(body).build()))
        require(result.optString("messageId") == id) {
            "Server did not confirm the private picture."
        }
        DesktopMessage(
            id = id, conversationId = conversation, senderId = owner,
            content = caption.trim().take(1024).ifBlank { "View once photo" },
            mediaUrl = null, messageType = "image", isRead = false,
            deliveredAt = null, readAt = null,
            createdAt = Instant.now().toString(), imageViewOnce = true)
    }

    /** A single authorized server read. The payload remains in memory. */
    suspend fun openViewOnceImage(messageId: String): ByteArray = withContext(Dispatchers.IO) {
        val id = UUID.fromString(messageId).toString()
        http.newCall(authenticatedRequest(
            "/functions/v1/blink-view-once-image?message_id=$id").get().build())
            .execute().use { response ->
                check(response.isSuccessful) {
                    if (response.code == 410) "Picture already opened."
                    else "Private picture unavailable."
                }
                val mime = response.header("Content-Type").orEmpty()
                    .substringBefore(';').lowercase()
                require(BlinkChatAttachmentKind.IMAGE.accepts(mime)) {
                    "Unexpected private image type."
                }
                val file = response.body ?: throw IllegalStateException("Empty picture.")
                require(file.contentLength() <= 15L * 1024L * 1024L) {
                    "Picture exceeds safe size limit."
                }
                ByteArrayOutputStream().use { output ->
                    val chunk = ByteArray(64 * 1024)
                    var bytes = 0
                    file.byteStream().use { input ->
                        while (true) {
                            val n = input.read(chunk)
                            if (n < 0) break
                            bytes += n
                            require(bytes <= 15 * 1024 * 1024) {
                                "Picture exceeds safe size limit."
                            }
                            output.write(chunk, 0, n)
                        }
                    }
                    output.toByteArray()
                }
            }
    }

    suspend fun sendChatImage(
        conversationId: String, file: File, caption: String,
        quality: BlinkChatImageQuality,
        onProgress: (Int) -> Unit = {},
        clientMessageId: String = UUID.randomUUID().toString(),
        album: BlinkChatPhotoAlbum = BlinkChatPhotoAlbum.single()
    ): DesktopMessage = withContext(Dispatchers.IO) {
        require(UUID.fromString(conversationId).toString() == conversationId) { "Invalid conversation." }
        val userId = requireSession().userId
        // Unlike plain INSERT on messages, the existing server RPC enforces
        // recipient blocking and the exact direct-conversation identity.
        // A detached worker must recheck on every retry: never trust a staged
        // conversation ID by itself or accidentally upload into a group.
        val authorized = fetchConversations().firstOrNull {
            it.id == conversationId && !it.isGroup && !it.partnerUsername.isNullOrBlank()
        } ?: throw IllegalStateException(
            "Direct-chat recipient isn't accessible. Reopen the chat before sharing photos."
        )
        val partner = authorized.partnerUsername!!.trim().removePrefix("@")
        val verifiedTarget = postObject(
            "/rest/v1/rpc/get_or_create_direct_conversation",
            JSONObject().put("p_receiver_username", partner)
        ) as? JSONObject ?: throw IllegalStateException("Recipient check failed.")
        require(verifiedTarget.optString("value").trim().removeSurrounding("\"") == conversationId) {
            "Private chat identity changed; photo not uploaded."
        }
        val messageId = UUID.fromString(clientMessageId).toString()
        val existing = getArray(
            "/rest/v1/messages?id=eq.$messageId&select=id,conversation_id,sender_id," +
                "content,media_url,message_type,is_read,delivered_at,read_at,created_at&limit=1"
        ).optJSONObject(0)
        if (existing != null) {
            require(existing.optString("sender_id") == userId &&
                existing.optString("conversation_id") == conversationId &&
                existing.optString("message_type") == "image") {
                "This message ID belongs to a different attachment."
            }
            val previous = parseMessage(existing)
            return@withContext previous.copy(
                mediaUrl = previous.mediaUrl?.let { signedChatImageUrl(it, conversationId) }
            )
        }
        val mime = when (file.extension.lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "heic" -> "image/heic"
            "heif" -> "image/heif"
            else -> throw IllegalArgumentException("Choose a JPEG, PNG, GIF, WebP or HEIC/HEIF photo.")
        }
        BlinkChatAttachmentKind.IMAGE.verify(mime, file.length())
        var prepared = file
        var uploadMime = mime
        var extension = file.extension.lowercase().let { if (it == "jpeg") "jpg" else it }
        try {
            if (quality == BlinkChatImageQuality.STANDARD && mime != "image/gif" &&
                mime != "image/webp" && mime != "image/heic" && mime != "image/heif") {
                val original = readResampledPhoto(file, 1600)
                    ?: throw IllegalArgumentException("This picture cannot be decoded.")
                val factor = minOf(1.0, 1600.0 / maxOf(original.width, original.height))
                val w = (original.width * factor).toInt().coerceAtLeast(1)
                val h = (original.height * factor).toInt().coerceAtLeast(1)
                val scaled = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
                val painter = scaled.createGraphics()
                try {
                    painter.color = java.awt.Color.WHITE
                    painter.fillRect(0, 0, w, h)
                    painter.drawImage(original, 0, 0, w, h, null)
                } finally { painter.dispose() }
                prepared = File.createTempFile("blink-chat-standard-", ".jpg")
                check(ImageIO.write(scaled, "jpg", prepared)) { "Could not prepare picture." }
                uploadMime = "image/jpeg"
                extension = "jpg"
                BlinkChatAttachmentKind.IMAGE.verify(uploadMime, prepared.length())
            }
            val objectPath = "conversations/$conversationId/users/$userId/image/$messageId.$extension"
            val encoded = objectPath.split('/').joinToString("/") { encode(it) }
            val inputFile = prepared
            val body = object : RequestBody() {
                override fun contentType() = uploadMime.toMediaType()
                override fun contentLength() = inputFile.length()
                override fun writeTo(sink: BufferedSink) {
                    FileInputStream(inputFile).use { input ->
                        var sent = 0L
                        val block = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(block)
                            if (n < 0) break
                            sink.write(block, 0, n)
                            sent += n
                            onProgress(BlinkChatUploadProgress.percent(sent, contentLength()))
                        }
                    }
                }
            }
            uploadPrivateChatObject(authenticatedRequest("/storage/v1/object/message-media/$encoded")
                .header("x-upsert", "false").post(body).build())
            val supportsMetadata = supportsPhotoSchema()
            var previewRef: String? = null
            if (supportsMetadata) {
                val thumb = makeSmallChatPreview(prepared)
                if (thumb != null) {
                    try {
                        val thumbPath = "conversations/$conversationId/users/$userId/preview/" +
                            "$messageId.jpg"
                        val encodedThumb = thumbPath.split('/').joinToString("/") { encode(it) }
                        val uploaded = runCatching {
                            uploadPrivateChatObject(authenticatedRequest(
                                "/storage/v1/object/message-media/$encodedThumb"
                            ).header("x-upsert", "false")
                                .post(thumb.asRequestBody("image/jpeg".toMediaType())).build())
                            true
                        }.getOrDefault(false)
                        if (uploaded) previewRef = "message-media:$thumbPath"
                    } finally { thumb.delete() }
                }
            }
            val payload = JSONObject().put("id", messageId)
                .put("conversation_id", conversationId)
                .put("sender_id", userId)
                .put("content", caption.trim().take(1024).ifBlank { "Image" })
                .put("message_type", "image")
                .put("media_url", "message-media:$objectPath")
                .put("is_read", false)
            if (supportsMetadata) {
                if (album.grouped) {
                    payload.put("image_album_id", album.id)
                        .put("image_album_position", album.position)
                        .put("image_album_size", album.size)
                }
                previewRef?.let { payload.put("image_preview_url", it) }
            }
            val row = postArray(
                "/rest/v1/messages", payload,
                prefer = "return=representation"
            ).optJSONObject(0) ?: throw IllegalStateException("Picture not confirmed by server.")
            parseMessage(row).copy(
                mediaUrl = signedChatImageUrl("message-media:$objectPath", conversationId),
                imagePreviewUrl = previewRef?.let { signedChatImageUrl(it, conversationId) },
                imageAlbumId = album.id.takeIf { supportsMetadata && album.grouped },
                imageAlbumPosition = if (supportsMetadata) album.position else 0,
                imageAlbumSize = if (supportsMetadata) album.size else 1
            )
        } finally {
            if (prepared != file) prepared.delete()
        }
    }


    suspend fun fetchMessages(
        conversationId: String,
        beforeCreatedAt: String? = null,
        beforeId: String? = null,
        limit: Int = 100
    ): List<DesktopMessage> = withContext(Dispatchers.IO) {
        // The same participant-authorized cursor RPC used by Android. Fetch the
        // LATEST page, not the first 300 oldest rows of an unbounded conversation.
        val result = postObject(
            "/rest/v1/rpc/get_conversation_messages_page",
            JSONObject()
                .put("p_conversation_id", conversationId)
                .put("p_limit", limit.coerceIn(1, 100))
                .put("p_before", beforeCreatedAt ?: JSONObject.NULL)
                .put("p_before_id", beforeId ?: JSONObject.NULL)
        )
        val rows = result as? JSONArray
            ?: throw IllegalStateException("Invalid message page returned by BLINK server.")
        val parsedMessages = (rows.length() - 1 downTo 0).mapNotNull { i ->
            rows.optJSONObject(i)?.takeUnless { it.optBoolean("deleted_for_everyone", false) }?.let(::parseMessage)
        }
        if (parsedMessages.isEmpty()) return@withContext parsedMessages
        // The current pagination RPC predates image album/view-once columns.
        // Fetch privacy flags separately through the viewer's own messages RLS.
        val photoFields = if (supportsPhotoSchema()) {
            ",image_album_id,image_album_position,image_album_size,image_preview_url"
        } else ""
        val viewOnceField = if (supportsViewOnceSchema()) ",image_view_once" else ""
        val privateMetadata = if (photoFields.isNotEmpty() || viewOnceField.isNotEmpty()) {
            runCatching {
                val ids = parsedMessages.map { UUID.fromString(it.id).toString() }
                val details = getArray(
                    "/rest/v1/messages?conversation_id=eq.${encode(conversationId)}" +
                        "&id=in.(${ids.joinToString(",")})&select=id${viewOnceField}${photoFields}&limit=100"
                )
                (0 until details.length()).mapNotNull { details.optJSONObject(it) }
                    .associateBy { it.optString("id") }
            }.getOrDefault(emptyMap())
        } else emptyMap()
        val messages = parsedMessages.map { item ->
            val flags = privateMetadata[item.id]
            val once = flags?.optBoolean("image_view_once", false) == true
            item.copy(
                imageViewOnce = once,
                imageAlbumId = flags?.optNullableString("image_album_id"),
                imageAlbumPosition = flags?.optInt("image_album_position", 0) ?: 0,
                imageAlbumSize = flags?.optInt("image_album_size", 1) ?: 1,
                imagePreviewUrl = flags?.optNullableString("image_preview_url")?.let {
                    signedChatImageUrl(it, conversationId)
                },
                mediaUrl = when {
                    once -> null
                    item.messageType == "image" ->
                        item.mediaUrl?.let { signedChatImageUrl(it, conversationId) }
                    else -> item.mediaUrl
                }
            )
        }
        // Same server-authoritative action-state RPC used by Android. Only participants
        // can access the message state; never fabricate reactions or show hidden rows.
        val actionRows = runCatching {
            postObject(
                "/rest/v1/rpc/get_message_action_state",
                JSONObject().put("p_message_ids", JSONArray(messages.map { it.id }))
            ) as? JSONArray
        }.getOrNull()
        val actions = actionRows?.let { array ->
            (0 until array.length()).mapNotNull { array.optJSONObject(it) }
                .associateBy { it.optString("message_id") }
        }.orEmpty()
        messages.mapNotNull { message ->
            val action = actions[message.id] ?: return@mapNotNull message
            if (action.optBoolean("is_hidden", false)) return@mapNotNull null
            val reactionJson = action.optJSONObject("reactions") ?: JSONObject()
            val counts = buildMap {
                for (emoji in reactionJson.keys()) {
                    reactionJson.optInt(emoji).takeIf { it > 0 }?.let { put(emoji, it) }
                }
            }
            val myReactions = action.optJSONArray("my_reactions")?.let { mine ->
                (0 until mine.length()).mapNotNull { mine.optString(it).takeIf(String::isNotBlank) }.toSet()
            }.orEmpty()
            message.copy(
                reactionCounts = counts,
                myReactions = myReactions,
                isStarred = action.optBoolean("is_starred", false),
                isPinned = action.optBoolean("is_pinned", false)
            )
        }
    }

    /**
     * Upload only to this authenticated student's own profile-media avatar
     * prefix. The RPC independently enforces current group admin/owner status
     * and verifies that the uploaded object exists under the caller's prefix.
     */
    suspend fun setGroupAvatarFromPicture(conversationId: String, image: File): Boolean =
        withContext(Dispatchers.IO) {
            val group = UUID.fromString(conversationId).toString()
            val id = requireSession().userId
            val ext = image.extension.lowercase()
            val mime = when (ext) {
                "jpg", "jpeg" -> "image/jpeg"
                "png" -> "image/png"
                "webp" -> "image/webp"
                else -> throw IllegalArgumentException("Choose a JPEG, PNG or WebP group picture.")
            }
            require(image.isFile && image.length() in 1..8L * 1024 * 1024) {
                "Group picture must be under 8 MB."
            }
            val key = "users/$id/avatar/${UUID.randomUUID()}.$ext"
            val upload = authenticatedRequest("/storage/v1/object/profile-media/$key")
                .header("Content-Type", mime)
                .header("x-upsert", "false")
                .post(image.readBytes().toRequestBody(mime.toMediaType())).build()
            execute(upload)
            rpcBoolean(postObject(
                "/rest/v1/rpc/blink_set_group_avatar",
                JSONObject().put("p_conversation_id", group)
                    .put("p_avatar_url", "$baseUrl/storage/v1/object/public/profile-media/$key")
            ))
        }

    suspend fun setChatMessageStarred(messageId: String, starred: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            rpcBoolean(postObject("/rest/v1/rpc/set_message_starred", JSONObject()
                .put("p_message_id", messageId).put("p_starred", starred)))
        }

    suspend fun setChatMessageReaction(messageId: String, emoji: String, active: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            rpcBoolean(postObject("/rest/v1/rpc/set_message_reaction", JSONObject()
                .put("p_message_id", messageId).put("p_emoji", emoji).put("p_active", active)))
        }

    suspend fun editChatMessage(messageId: String, content: String): Boolean = withContext(Dispatchers.IO) {
        val clean = content.trim()
        require(clean.isNotEmpty()) { "Message cannot be empty." }
        rpcBoolean(postObject("/rest/v1/rpc/edit_message", JSONObject()
            .put("p_message_id", messageId).put("p_content", clean)))
    }

    suspend fun deleteChatMessageForEveryone(messageId: String): Boolean = withContext(Dispatchers.IO) {
        rpcBoolean(postObject("/rest/v1/rpc/delete_message_for_everyone", JSONObject()
            .put("p_message_id", messageId)))
    }

    suspend fun hideChatMessageForMe(messageId: String): Boolean = withContext(Dispatchers.IO) {
        rpcBoolean(postObject("/rest/v1/rpc/hide_message_for_me", JSONObject()
            .put("p_message_id", messageId)))
    }

    suspend fun reportChatMessage(messageId: String, reason: String): Boolean = withContext(Dispatchers.IO) {
        val clean = reason.trim().take(500)
        require(clean.isNotEmpty()) { "Report reason is required." }
        rpcBoolean(postObject("/rest/v1/rpc/report_message", JSONObject()
            .put("p_message_id", messageId).put("p_reason", clean)))
    }

    suspend fun setChatMessageReply(messageId: String, replyToMessageId: String): Boolean = withContext(Dispatchers.IO) {
        rpcBoolean(postObject("/rest/v1/rpc/set_message_reply", JSONObject()
            .put("p_message_id", messageId).put("p_reply_to_message_id", replyToMessageId)))
    }

    /**
     * Always use the same server-authoritative send RPCs as Android. Direct inserts
     * bypass recipient block/privacy checks and the group rate limit, so they must
     * not be used from the desktop client.
     *
     * Once the RPC confirms an ID, a failed follow-up fetch is not a failed send:
     * do not encourage blind retrying of an already committed message.
     */
    /** Backend-authorized group creation; shared member validation with Android. */
    suspend fun groupOwner(conversationId: String): String? = withContext(Dispatchers.IO) {
        val rows = getArray("/rest/v1/conversations?select=created_by" +
            "&id=eq." + conversationId + "&is_group=eq.true&limit=1")
        rows.optJSONObject(0)?.optString("created_by")?.takeIf(String::isNotBlank)
    }

    suspend fun groupMembers(conversationId: String): List<DesktopGroupMember> =
        withContext(Dispatchers.IO) {
            val response = postObject("/rest/v1/rpc/blink_group_members",
                JSONObject().put("p_conversation_id", conversationId))
            val rows = response as? JSONArray ?: JSONArray()
            (0 until rows.length()).mapNotNull { i ->
                rows.optJSONObject(i)?.let { row ->
                    DesktopGroupMember(
                        id = row.optString("user_id"),
                        username = row.optString("username"),
                        displayName = row.optString("full_name").ifBlank {
                            row.optString("username")
                        },
                        isAdmin = row.optBoolean("is_admin")
                    )
                }
            }
        }

    /** User-scoped pending group invitations. The backend hides other invitees. */
    suspend fun fetchGroupInvitations(): List<DesktopGroupInvitation> =
        withContext(Dispatchers.IO) {
            val response = postObject("/rest/v1/rpc/blink_group_pending_invitations",
                JSONObject().put("p_limit", 50))
            val rows = response as? JSONArray ?: JSONArray()
            (0 until rows.length()).mapNotNull { i ->
                rows.optJSONObject(i)?.let { row ->
                    DesktopGroupInvitation(
                        conversationId = row.optString("conversation_id"),
                        title = row.optString("title").ifBlank { "Group chat" },
                        inviterUsername = row.optString("inviter_username"),
                        invitedAt = row.optString("invited_at")
                    )
                }
            }.filter { it.conversationId.isNotBlank() }
        }

    suspend fun respondGroupInvitation(conversationId: String, accept: Boolean): Boolean =
        rpcBoolean(postObject("/rest/v1/rpc/blink_group_respond_invitation",
            JSONObject().put("p_conversation_id", conversationId)
                .put("p_accept", accept)))

    suspend fun inviteGroupMember(conversationId: String, userId: String): Boolean =
        rpcBoolean(postObject("/rest/v1/rpc/blink_group_invite",
            JSONObject().put("p_conversation_id", conversationId)
                .put("p_user_id", userId)))

    /** Atomic owner transfer; backend checks current creator and active successor. */
    suspend fun transferGroupOwnership(conversationId: String, successorId: String): Boolean =
        rpcBoolean(postObject("/rest/v1/rpc/blink_group_transfer_owner",
            JSONObject().put("p_conversation_id", conversationId)
                .put("p_new_owner_id", successorId)))

    suspend fun leaveGroup(conversationId: String): Boolean =
        rpcBoolean(postObject("/rest/v1/rpc/blink_group_leave",
            JSONObject().put("p_conversation_id", conversationId)))

    suspend fun moderateGroupMember(conversationId: String, userId: String, action: String): Boolean {
        require(action in setOf("remove","promote","demote"))
        return rpcBoolean(postObject("/rest/v1/rpc/blink_group_manage_member",
            JSONObject().put("p_conversation_id", conversationId)
                .put("p_user_id", userId).put("p_action", action)))
    }

    suspend fun createGroupConversation(title: String, invitedUserIds: List<String>): String =
        withContext(Dispatchers.IO) {
            val owner = requireSession().userId
            val normalizedTitle = com.blinkng.shared.BlinkGroupCreationPolicy.normalizedTitle(title)
            val members = com.blinkng.shared.BlinkGroupCreationPolicy.normalizedMembers(owner, invitedUserIds)
            val result = postObject(
                "/rest/v1/rpc/create_group_conversation",
                JSONObject().put("p_title", normalizedTitle)
                    .put("p_member_ids", JSONArray(members))
            ) as? JSONObject ?: error("Invalid group creation response.")
            val id = result.optString("value").trim().removeSurrounding("\"")
            require(runCatching { UUID.fromString(id) }.isSuccess) {
                "Could not verify new group creation."
            }
            id
        }

    /**
     * Resolve a direct-chat target through the same server ACL used by Messages.
     * Never guess conversation IDs from usernames or create local fake conversations.
     */
    suspend fun getOrCreateDirectConversationForShare(username: String): String =
        withContext(Dispatchers.IO) {
            val clean = username.trim().removePrefix("@")
            require(clean.isNotBlank()) { "Choose a recipient." }
            requireSession()
            val response = postObject(
                "/rest/v1/rpc/get_or_create_direct_conversation",
                JSONObject().put("p_receiver_username", clean)
            ) as? JSONObject ?: throw IllegalStateException("Unable to create direct conversation.")
            val id = response.optString("value").trim().removeSurrounding("\"")
            require(runCatching { UUID.fromString(id) }.isSuccess) {
                "Recipient conversation was not verified."
            }
            id
        }

    suspend fun sendMessage(
        conversationId: String,
        content: String,
        partnerUsername: String? = null,
        isGroup: Boolean = false
    ): DesktopMessage = withContext(Dispatchers.IO) {
        val clean = content.trim()
        require(clean.isNotBlank()) { "Message cannot be empty." }
        require(clean.length <= 5000) { "Message is too long (maximum 5,000 characters)." }
        val sender = requireSession().userId

        // Validate conversation kind from the server for every send, rather than
        // trusting cached UI data; prevents sending a group reply as a DM.
        val conversationRows = getArray(
            "/rest/v1/conversations?select=id,is_group&id=eq.${encode(conversationId)}&limit=1"
        )
        val actualKind = conversationRows.optJSONObject(0)
            ?: throw IllegalStateException("Conversation is no longer accessible. Refresh Messages.")
        val actualIsGroup = actualKind.optBoolean("is_group")
        if (actualIsGroup != isGroup) {
            throw IllegalStateException("Chat details changed. Refresh Messages before sending.")
        }

        val messageId: String
        val confirmedConversationId: String
        val confirmedTime: String?
        if (isGroup) {
            val result = postObject(
                "/rest/v1/rpc/send_group_message",
                JSONObject().put("p_conversation_id", conversationId).put("p_content", clean)
            ) as? JSONObject ?: error("Invalid group send confirmation.")
            messageId = result.optString("value").trim().removeSurrounding("\"")
            confirmedConversationId = conversationId
            confirmedTime = null
        } else {
            val username = partnerUsername?.trim()?.removePrefix("@")
                ?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException(
                    "Recipient account was not available. Refresh Messages and try again."
                )
            val rows = postObject(
                "/rest/v1/rpc/send_message_v2",
                JSONObject().put("p_receiver_username", username).put("p_content", clean)
            ) as? JSONArray ?: error("Invalid direct message send confirmation.")
            val row = rows.optJSONObject(0)
                ?: throw IllegalStateException("Server did not confirm the message.")
            messageId = row.optString("message_id")
            confirmedConversationId = row.optString("conversation_id")
            confirmedTime = row.optNullableString("created_at")
        }
        require(messageId.isNotBlank() && confirmedConversationId.isNotBlank()) {
            "Server returned an incomplete message confirmation."
        }

        // Read back server state, but never turn a successful send into a retryable error.
        runCatching {
            getArray(
                "/rest/v1/messages?id=eq.${encode(messageId)}&select=" +
                    "id,conversation_id,sender_id,content,media_url,message_type,is_read," +
                    "delivered_at,read_at,created_at,reply_to_message_id&limit=1"
            ).optJSONObject(0)?.let(::parseMessage)
        }.getOrNull() ?: DesktopMessage(
            id = messageId,
            conversationId = confirmedConversationId,
            senderId = sender,
            content = clean,
            mediaUrl = null,
            messageType = "text",
            isRead = false,
            deliveredAt = null,
            readAt = null,
            createdAt = confirmedTime ?: Instant.now().toString()
        )
    }

    suspend fun fetchMarketplace(
        query: String = "",
        category: String? = null,
        sort: String = "newest",
        minPrice: Long? = null,
        maxPrice: Long? = null,
        savedOnly: Boolean = false,
        verifiedOnly: Boolean = false,
        university: String? = null,
    ): List<DesktopMarketItem> = withContext(Dispatchers.IO) {
        require(com.blinkng.shared.MarketQueryPolicy.validPriceRange(minPrice, maxPrice)) {
            "Invalid price range."
        }
        if (sort == "recommended" && !savedOnly && !verifiedOnly) {
            val payload = JSONObject()
                .put("p_query",query.trim().take(80))
                .put("p_university",university?.takeIf(String::isNotBlank) ?: JSONObject.NULL)
                .put("p_category",category?.takeUnless { it=="All Categories" } ?: JSONObject.NULL)
                .put("p_limit",60)
                .put("p_offset",0)
                .put("p_min_price",minPrice ?: JSONObject.NULL)
                .put("p_max_price",maxPrice ?: JSONObject.NULL)
            val rows = postArray("/rest/v1/rpc/discover_market_items_v2",payload,"return=representation")
            return@withContext (0 until rows.length()).mapNotNull { i ->
                rows.optJSONObject(i)?.let(::parseMarketItem)
            }
        }
        val order = com.blinkng.shared.MarketQueryPolicy.order(sort)
        val url = buildString {
            append("/rest/v1/market_items?status=eq.active&is_sold=eq.false&seller_id=not.is.null")
            append("&select=id,title,price,currency,category,condition,description,image_url,image_urls,video_url,seller_id,seller_name,seller_username,seller_is_verified,seller_phone,seller_whatsapp,contact_options,university,location,is_featured,is_sold,created_at")
            if (savedOnly) append(",marketplace_wishlist!inner(user_id)")
            if (verifiedOnly) append("&seller_is_verified=eq.true")
            if (savedOnly) {
                append("&marketplace_wishlist.user_id=eq.").append(encode(requireSession().userId))
            }
            query.trim().take(80).takeIf { it.isNotBlank() }?.let {
                append("&or=").append(encode("(title.ilike.*$it*,description.ilike.*$it*,category.ilike.*$it*,seller_name.ilike.*$it*,university.ilike.*$it*)"))
            }
            university?.trim()?.takeIf(String::isNotBlank)?.let { append("&university=eq.").append(encode(it)) }
            category?.takeIf { it.isNotBlank() && it != "All Categories" }?.let {
                append("&category=eq.").append(encode(it))
            }
            minPrice?.takeIf { it > 0 }?.let { append("&price=gte.").append(it) }
            maxPrice?.takeIf { it >= 0 }?.let { append("&price=lte.").append(it) }
            append("&order=").append(encode(order))
            append("&limit=100")
        }
        val rows = getArray(url)
        (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let(::parseMarketItem) }
    }

    suspend fun canPublishMarketItems(): Boolean = withContext(Dispatchers.IO) {
        val myId = requireSession().userId
        rpcBoolean(postObject(
            "/rest/v1/rpc/market_seller_has_approval",
            JSONObject().put("p_user", myId)
        ))
    }

    suspend fun recordMarketplaceView(itemId: String): Long = withContext(Dispatchers.IO) {
        require(itemId.matches(Regex("^[0-9a-fA-F-]{36}$"))) { "Choose a valid Market listing." }
        val response = postObject(
            "/rest/v1/rpc/record_marketplace_view",
            JSONObject().put("p_item_id", itemId).put("p_event_id", UUID.randomUUID().toString()),
        )
        when (response) {
            is JSONObject -> response.optString("value").trim().trim('"').toLongOrNull()
            else -> null
        } ?: throw IllegalStateException("Marketplace view was not recorded.")
    }

    /** Desktop enrolment uses the same transactional application RPC as Android. */
    suspend fun saveMarketSellerApplication(
        storeName: String,
        kind: String,
        description: String,
        category: String,
        phone: String,
        whatsapp: String,
        stateName: String,
        city: String,
        university: String,
        delivery: Boolean,
        pickup: Boolean
    ): Boolean = withContext(Dispatchers.IO) {
        require(storeName.trim().length in 2..80)
        require(description.trim().length in 20..1000)
        require(university.trim().length >= 3)
        val areas = JSONArray().apply { if (delivery) put(city.trim()) }
        val payload = JSONObject()
            .put("p_store_name", storeName.trim())
            .put("p_kind", kind)
            .put("p_logo_url", JSONObject.NULL)
            .put("p_banner_url", JSONObject.NULL)
            .put("p_description", description.trim())
            .put("p_state", stateName.trim())
            .put("p_city", city.trim())
            .put("p_university", university.trim())
            .put("p_pickup_location", if (pickup) city.trim() else "")
            .put("p_categories", JSONArray().put(category))
            .put("p_delivery", delivery)
            .put("p_pickup", pickup)
            .put("p_delivery_areas", areas)
            .put("p_delivery_fee", 0)
            .put("p_operating_hours", "")
            .put("p_phone", phone.trim())
            .put("p_whatsapp", whatsapp.trim())
            .put("p_show_phone", false)
            .put("p_show_whatsapp", false)
            .put("p_submit", true)
        rpcBoolean(postObject("/rest/v1/rpc/save_market_seller_application", payload))
    }

    suspend fun recordMarketContact(
        itemId: String,
        channel: String,
        expectedUserId: String? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        require(itemId.matches(Regex("^[0-9a-fA-F-]{36}$"))) { "Choose a valid Market listing." }
        require(channel in setOf("blink_chat", "whatsapp", "phone")) { "Choose a valid contact option." }
        // Capture the session once: if the account changes while this best-effort task is
        // queued, never attribute the tap to the new buyer. Use this token even if the UI
        // signs out while the request is in flight.
        val active = session ?: return@withContext false
        if (expectedUserId != null && active.userId != expectedUserId) return@withContext false
        val request = Request.Builder()
            .url("$baseUrl/rest/v1/rpc/record_market_contact")
            .header("apikey", anonKey)
            .header("Authorization", "Bearer ${active.accessToken}")
            .header("Accept", "application/json")
            .post(JSONObject().put("p_item_id", itemId).put("p_channel", channel)
                .toString().toRequestBody(jsonMedia))
            .build()
        execute(request).trim().trim('"').toBooleanStrictOrNull() ?: false
    }

    suspend fun fetchMarketContactSummary(itemId: String, days: Int = 30): List<DesktopMarketContactStat> =
        withContext(Dispatchers.IO) {
            require(itemId.matches(Regex("^[0-9a-fA-F-]{36}$"))) { "Choose a valid Market listing." }
            val rows = postArray(
                "/rest/v1/rpc/market_contact_summary",
                JSONObject().put("p_item_id", itemId).put("p_days", days.coerceIn(1, 365)),
                "return=representation"
            )
            (0 until rows.length()).mapNotNull { index ->
                rows.optJSONObject(index)?.let { row ->
                    DesktopMarketContactStat(
                        channel = row.optString("channel"),
                        contacts = row.optLong("contacts").coerceAtLeast(0L),
                        uniqueBuyers = row.optLong("unique_buyers").coerceAtLeast(0L)
                    )
                }
            }
        }

    suspend fun registerVerifiedMarketSeller(
        storeName: String,
        phone: String,
        whatsapp: String,
        stateName: String,
        city: String,
        university: String
    ): Boolean = withContext(Dispatchers.IO) {
        require(storeName.trim().length in 2..80)
        require(university.trim().length >= 3)
        val payload = JSONObject()
            .put("p_store_name", storeName.trim())
            .put("p_phone", phone.trim())
            .put("p_whatsapp", whatsapp.trim())
            .put("p_state", stateName.trim())
            .put("p_city", city.trim())
            .put("p_university", university.trim())
        rpcBoolean(postObject("/rest/v1/rpc/register_verified_market_seller", payload))
    }

    suspend fun completeMarketSellerProfile(
        kind: String, description: String, category: String,
        delivery: Boolean, pickup: Boolean
    ): Boolean = withContext(Dispatchers.IO) {
        val payload = JSONObject()
            .put("p_kind", kind).put("p_description", description)
            .put("p_categories", JSONArray().put(category))
            .put("p_delivery", delivery).put("p_pickup", pickup)
        rpcBoolean(postObject("/rest/v1/rpc/complete_market_seller_profile", payload))
    }

    suspend fun getMyMarketDashboard(): JSONObject = withContext(Dispatchers.IO) {
        postObject("/rest/v1/rpc/get_my_market_dashboard", JSONObject()) as JSONObject
    }

    suspend fun getMarketSellerCard(id: String): JSONObject = withContext(Dispatchers.IO) {
        postObject("/rest/v1/rpc/get_market_public_seller_card",
            JSONObject().put("p_user", id)) as JSONObject
    }

    suspend fun fetchMyMarketOrders(): List<JSONObject> = withContext(Dispatchers.IO) {
        val uid=requireSession().userId
        val items=getArray(
            "/rest/v1/marketplace_orders?select=id,item_id,buyer_id,seller_id,status,quantity,total_price,created_at&or=(buyer_id.eq.$uid,seller_id.eq.$uid)&order=created_at.desc&limit=60"
        )
        (0 until items.length()).mapNotNull(items::optJSONObject)
    }

    suspend fun openMarketDispute(orderId: String, reason: String, details: String): Boolean =
        withContext(Dispatchers.IO) {
            require(reason.trim().length in 8..200)
            val response=postObject("/rest/v1/rpc/open_market_dispute",
                JSONObject().put("p_order",orderId)
                    .put("p_reason",reason.trim())
                    .put("p_details",details.trim().take(2000)))
            response.toString().isNotBlank()
        }

    suspend fun fetchMarketOffers(): List<JSONObject> = withContext(Dispatchers.IO) {
        val userId=requireSession().userId
        val rows=getArray(
            "/rest/v1/market_offers?select=id,item_id,buyer_id,seller_id,asking_price,proposed_price,status,message,created_at&or=(buyer_id.eq.$userId,seller_id.eq.$userId)&order=created_at.desc&limit=100"
        )
        (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
    }

    suspend fun respondMarketOffer(
        id: String, action: String, counter: Long? = null,
        note: String = ""
    ): Boolean = withContext(Dispatchers.IO) {
        val params=JSONObject().put("p_offer",id)
            .put("p_action",action)
            .put("p_counter_amount",counter ?: JSONObject.NULL)
            .put("p_note",note.take(500))
        rpcBoolean(postObject("/rest/v1/rpc/respond_market_offer",params))
    }

    suspend fun makeMarketOffer(id: String, amount: Long, note: String): Boolean =
        withContext(Dispatchers.IO) {
            val result=postObject("/rest/v1/rpc/make_market_offer",
                JSONObject().put("p_item",id).put("p_amount",amount).put("p_note",note))
            result.toString().isNotBlank()
        }

    suspend fun confirmMarketAvailability(id: String): Boolean = withContext(Dispatchers.IO) {
        rpcBoolean(postObject("/rest/v1/rpc/confirm_market_listing_availability",
            JSONObject().put("p_item",id)))
    }

    suspend fun marketPhotoFingerprint(path: String): String = withContext(Dispatchers.IO) {
        val file = java.nio.file.Path.of(path)
        require(java.nio.file.Files.isRegularFile(file)) { "Choose a product image." }
        require(java.nio.file.Files.size(file) in 1..(10L * 1024 * 1024)) {
            "Product cover photo exceeds the allowed limit."
        }
        val digest = MessageDigest.getInstance("SHA-256")
        java.nio.file.Files.newInputStream(file).use { input ->
            val buffer=ByteArray(64*1024)
            while(true) {
                val length=input.read(buffer)
                if(length<0) break
                digest.update(buffer,0,length)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    suspend fun uploadMarketAttachment(path: String, video: Boolean): String =
        withContext(Dispatchers.IO) {
            val file = java.nio.file.Path.of(path)
            require(java.nio.file.Files.isRegularFile(file)) { "Select a valid media file." }
            val ext = file.fileName.toString().substringAfterLast('.', "").lowercase()
            val mime = if (video) when(ext) {
                "mp4" -> "video/mp4"
                "webm" -> "video/webm"
                else -> throw IllegalArgumentException("Video must be MP4 or WebM.")
            } else when(ext) {
                "jpg","jpeg" -> "image/jpeg"
                "png" -> "image/png"
                "webp" -> "image/webp"
                else -> throw IllegalArgumentException("Photo must be JPEG, PNG or WebP.")
            }
            val size = java.nio.file.Files.size(file)
            require(size in 1..(if (video) 25L * 1024 * 1024 else 10L * 1024 * 1024)) {
                "Selected media exceeds the allowed upload size."
            }
            val bucket=if (video) "market-video" else "market-media"
            val id=requireSession().userId
            val key="users/$id/listings/${UUID.randomUUID()}.$ext"
            val req=authenticatedRequest("/storage/v1/object/$bucket/$key")
                .header("Content-Type",mime)
                .header("x-upsert","false")
                .post(java.nio.file.Files.readAllBytes(file).toRequestBody(mime.toMediaType()))
                .build()
            execute(req)
            "$baseUrl/storage/v1/object/public/$bucket/$key"
        }

    suspend fun createMarketplaceItem(
        title: String,
        description: String,
        price: Long,
        category: String,
        imageUrl: String,
        videoUrl: String? = null,
        mediaDigest: String,
        contactOptions: List<String> = com.blinkng.shared.MarketContactPolicy.SELLER_DEFAULT,
        sellerPhone: String = "",
        sellerWhatsapp: String = "",
    ): DesktopMarketItem = withContext(Dispatchers.IO) {
        require(title.trim().isNotBlank()) { "Title is required." }
        require(price > 0) { "Price must be greater than zero." }
        require(description.trim().length >= 10) { "Describe the product accurately." }
        require(imageUrl.startsWith("https://")) { "A product photo is required." }
        require(canPublishMarketItems()) { "Renew your verification and register as a seller before posting." }
        val profile = fetchProfile()
        val options = contactOptions.distinct().filter {
            it in setOf("blink_chat", "whatsapp", "phone")
        }.ifEmpty { com.blinkng.shared.MarketContactPolicy.SELLER_DEFAULT }
        val cleanPhone = com.blinkng.shared.MarketContactPolicy.normalizePhoneForDial(sellerPhone)
        val cleanWhatsapp = com.blinkng.shared.MarketContactPolicy.normalizeNigerianWhatsapp(sellerWhatsapp)
        require("phone" !in options || cleanPhone.isNotBlank()) { "Enter a valid phone number for this listing." }
        require("whatsapp" !in options || cleanWhatsapp.isNotBlank()) { "Enter a valid Nigerian WhatsApp number for this listing." }
        val body = JSONObject()
            .put("title", title.trim())
            .put("description", description.trim())
            .put("price", price)
            .put("category", category.ifBlank { "Other" })
            .put("image_url", imageUrl)
            .put("image_urls", JSONArray().put(imageUrl))
            .put("video_url", videoUrl ?: JSONObject.NULL)
            .put("media_digest",mediaDigest)
            .put("seller_id", profile.id)
            .put("seller_name", profile.fullName)
            .put("seller_username", profile.username)
            .put("seller_is_verified", profile.isVerified)
            .put("seller_phone", cleanPhone.takeIf { "phone" in options }.orEmpty())
            .put("seller_whatsapp", cleanWhatsapp.takeIf { "whatsapp" in options }.orEmpty())
            .put("contact_options", JSONArray(options))
            .put("university", profile.university ?: "Campus")
            .put("location", profile.university ?: "Campus")
        val created = postArray("/rest/v1/market_items", body, prefer = "return=representation")
            .optJSONObject(0) ?: throw IllegalStateException("Listing was not returned by the server.")
        parseMarketItem(created)
    }

    suspend fun fetchConnectListings(): List<DesktopConnectListing> = withContext(Dispatchers.IO) {
        val rows = getArray(
            "/rest/v1/connect_listings?is_active=eq.true&select=id,user_id,listing_type,title,description,university,department,academic_level,location,tags,created_at,category_slug&order=created_at.desc&limit=100",
        )
        (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let(::parseConnectListing) }
    }

    suspend fun createConnectListing(type: String, title: String, description: String, categorySlug: String? = null): DesktopConnectListing = withContext(Dispatchers.IO) {
        require(title.trim().isNotBlank()) { "Title is required." }
        val profile = fetchProfile()
        val body = JSONObject()
            .put("listing_type", type.ifBlank { "campus_guide" })
            .put("title", title.trim())
            .put("description", description.trim())
            .put("category_slug", categorySlug ?: JSONObject.NULL)
            .put("university", profile.university ?: JSONObject.NULL)
            .put("department", profile.department ?: JSONObject.NULL)
        val created = postArray("/rest/v1/connect_listings", body, prefer = "return=representation")
            .optJSONObject(0) ?: throw IllegalStateException("Connect listing was not returned.")
        parseConnectListing(created)
    }

    suspend fun applyConnectListing(listingId: String, message: String) = withContext(Dispatchers.IO) {
        postArray(
            "/rest/v1/connect_applications",
            JSONObject().put("listing_id", listingId).put("message", message.take(500)),
            prefer = "return=minimal",
        )
        Unit
    }

    suspend fun fetchConnectApplications(listingIds: List<String>): List<DesktopConnectApplication> = withContext(Dispatchers.IO) {
        if (listingIds.isEmpty()) return@withContext emptyList()
        val rows = getArray(
            "/rest/v1/connect_applications?select=id,listing_id,applicant_id,message,status" +
                "&listing_id=in.(${listingIds.joinToString(",")})&order=created_at.desc&limit=80",
        )
        (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }.map { row ->
            DesktopConnectApplication(
                id = row.optString("id"),
                listingId = row.optString("listing_id"),
                applicantId = row.optString("applicant_id"),
                message = row.optString("message"),
                status = row.optString("status"),
            )
        }
    }

    suspend fun respondConnectApplication(applicationId: String, accept: Boolean) = withContext(Dispatchers.IO) {
        patch(
            "/rest/v1/connect_applications?id=eq.${encode(applicationId)}",
            JSONObject().put("status", if (accept) "accepted" else "declined"),
        )
    }

    suspend fun fetchConnectInbox(): DesktopConnectInbox = withContext(Dispatchers.IO) {
        val currentId = requireSession().userId

        val requests = runCatching {
            val payload = postObject(
                "/rest/v1/rpc/get_connect_request_inbox",
                JSONObject().put("p_limit", 120),
            )
            val rows = payload as? JSONArray ?: JSONArray()
            (0 until rows.length()).mapNotNull { index ->
                rows.optJSONObject(index)?.let { row ->
                    DesktopConnectRequestItem(
                        kind = row.optString("kind"),
                        requestId = row.optString("request_id"),
                        direction = row.optString("direction"),
                        status = row.optString("status"),
                        title = row.optString("title"),
                        otherUserId = row.optString("other_user_id"),
                        createdAt = row.optString("created_at"),
                    )
                }
            }
        }.getOrDefault(emptyList())

        val challenges = runCatching {
            val rows = getArray(
                "/rest/v1/game_challenges" +
                    "?select=id,challenger_id,opponent_id,game_type,status,created_at" +
                    "&or=(challenger_id.eq.${encode(currentId)},opponent_id.eq.${encode(currentId)})" +
                    "&order=created_at.desc&limit=60",
            )
            (0 until rows.length()).mapNotNull { index ->
                rows.optJSONObject(index)?.let { row ->
                    DesktopGameChallenge(
                        id = row.optString("id"),
                        challengerId = row.optString("challenger_id"),
                        opponentId = row.optString("opponent_id"),
                        gameType = row.optString("game_type"),
                        status = row.optString("status"),
                        createdAt = row.optString("created_at"),
                    )
                }
            }
        }.getOrDefault(emptyList())

        DesktopConnectInbox(requests = requests, challenges = challenges)
    }

    suspend fun respondConnectRequest(kind: String, requestId: String, accept: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            rpcBoolean(
                postObject(
                    "/rest/v1/rpc/respond_connect_request",
                    JSONObject()
                        .put("p_kind", kind)
                        .put("p_request_id", requestId)
                        .put("p_accept", accept),
                ),
            )
        }

    suspend fun respondGameChallenge(challengeId: String, accept: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            rpcBoolean(
                postObject(
                    "/rest/v1/rpc/respond_game_challenge",
                    JSONObject()
                        .put("p_challenge_id", challengeId)
                        .put("p_accept", accept),
                ),
            )
        }

    suspend fun fetchStore(): Pair<List<DesktopStoreItem>, List<DesktopInventoryItem>> = withContext(Dispatchers.IO) {
        val catalogRows = getArray(
            "/rest/v1/blink_store_catalog?is_active=eq.true&select=id,name,description,category,price,item_type,target_type,duration_seconds,vip_only,boost_multipliers&order=sort_order.asc",
        )
        val inventoryRows = getArray(
            "/rest/v1/blink_inventory?user_id=eq.${encode(requireSession().userId)}&select=id,catalog_id,quantity,status,purchased_at,activated_at,expires_at,target_type,target_id,boost_multiplier&order=purchased_at.desc",
        )
        val catalog = (0 until catalogRows.length()).mapNotNull { i ->
            catalogRows.optJSONObject(i)?.let { row ->
                DesktopStoreItem(
                    id = row.optString("id"),
                    name = row.optString("name"),
                    description = row.optString("description"),
                    category = row.optString("category"),
                    price = row.optInt("price"),
                    itemType = row.optString("item_type"),
                    targetType = row.optString("target_type"),
                    durationSeconds = row.optNullableLong("duration_seconds"),
                    vipOnly = row.optBoolean("vip_only"),
                    boostMultipliers = row.optIntList("boost_multipliers"),
                )
            }
        }
        val inventory = (0 until inventoryRows.length()).mapNotNull { i ->
            inventoryRows.optJSONObject(i)?.let { row ->
                DesktopInventoryItem(
                    id = row.optString("id"),
                    catalogId = row.optString("catalog_id"),
                    quantity = row.optInt("quantity"),
                    status = row.optString("status"),
                    purchasedAt = row.optString("purchased_at"),
                    activatedAt = row.optNullableString("activated_at"),
                    expiresAt = row.optNullableString("expires_at"),
                    targetType = row.optNullableString("target_type"),
                    targetId = row.optNullableString("target_id"),
                    boostMultiplier = row.optNullableInt("boost_multiplier"),
                )
            }
        }
        catalog to inventory
    }

    suspend fun fetchCoinBalance(): Long = withContext(Dispatchers.IO) {
        val rows = getArray(
            "/rest/v1/user_balances?user_id=eq.${encode(requireSession().userId)}&select=spendable_coin_balance&limit=1",
        )
        rows.optJSONObject(0)?.optDouble("spendable_coin_balance", 0.0)?.toLong() ?: 0L
    }

    suspend fun initializePaystackCoinCheckout(packId: String): JSONObject = withContext(Dispatchers.IO) {
        require(packId.isNotBlank()) { "Choose a Blink Coin pack." }
        postObject(
            "/functions/v1/paystack-initialize",
            JSONObject()
                .put("kind", "COIN_PACK")
                .put("pack_id", packId.trim()),
        ) as JSONObject
    }

    suspend fun initializePaystackVerificationCheckout(): JSONObject = withContext(Dispatchers.IO) {
        postObject(
            "/functions/v1/paystack-initialize",
            JSONObject().put("kind", "BLUE_VERIFICATION"),
        ) as JSONObject
    }

    suspend fun initializePaystackMarketCheckout(listingId: String): JSONObject = withContext(Dispatchers.IO) {
        require(listingId.matches(Regex("^[0-9a-fA-F-]{36}$"))) { "Choose a valid Market listing." }
        postObject(
            "/functions/v1/paystack-checkout",
            JSONObject().put("kind","marketplace").put("itemCode","MARKET_ITEM")
                .put("listingId",listingId).put("months",1),
        ) as JSONObject
    }

    suspend fun initializePaystackGiftCheckout(
        recipientUsername: String, packId: String, note: String
    ): JSONObject = withContext(Dispatchers.IO) {
        require(recipientUsername.matches(Regex("^[a-zA-Z0-9_.]{2,40}$")))
        require(packId.matches(Regex("^coins_[0-9]+$")))
        require(note.length<=160)
        postObject(
            "/functions/v1/paystack-checkout",
            JSONObject().put("kind","gift").put("itemCode","GIFT_COINS")
                .put("recipientUsername",recipientUsername).put("packId",packId)
                .put("message",note).put("months",1),
        ) as JSONObject
    }

    suspend fun verifyPaystackV2Checkout(reference: String): JSONObject = withContext(Dispatchers.IO) {
        require(reference.matches(Regex("^blink-ps-[0-9a-f]{32}$")))
        postObject(
            "/functions/v1/paystack-confirm",
            JSONObject().put("reference",reference),
        ) as JSONObject
    }

    // Shared receipt semantics with Android, but without changing existing
    // call sites that consume Paystack's complete JSON response.
    suspend fun paystackV2ReceiptState(reference: String): com.blinkng.shared.BlinkCheckoutVerificationState =
        com.blinkng.shared.BlinkCheckoutStatusPolicy.parse(
            verifyPaystackV2Checkout(reference).optString("status")
        )

    suspend fun verifyPaystackCashOrder(orderId: String): JSONObject = withContext(Dispatchers.IO) {
        require(orderId.isNotBlank()) { "Payment order is missing." }
        postObject(
            "/functions/v1/paystack-verify",
            JSONObject().put("order_id", orderId.trim()),
        ) as JSONObject
    }

    suspend fun fetchCashOrderStatus(orderId: String): JSONObject = withContext(Dispatchers.IO) {
        require(orderId.isNotBlank()) { "Payment order is missing." }
        postObject(
            "/rest/v1/rpc/get_blink_cash_order_status",
            JSONObject().put("p_order_id", orderId.trim()),
        ) as JSONObject
    }

    /** Retry-safe server-authoritative gift; returns the confirmed sender balance. */
    suspend fun giftCoinsOnceWithBalance(receiverId: String, amount: Int, requestId: String): Long? =
        withContext(Dispatchers.IO) {
            val receiver = receiverId.trim()
            if (receiver.isBlank() || amount !in setOf(20, 50, 100) ||
                runCatching { UUID.fromString(requestId) }.isFailure
            ) return@withContext null

            runCatching {
                val payload = JSONObject()
                    .put("p_receiver_id", receiver)
                    .put("p_amount", amount)
                    .put("p_request_id", requestId)
                execute(
                    authenticatedRequest("/rest/v1/rpc/gift_blink_coins_once")
                        .post(payload.toString().toRequestBody(jsonMedia))
                        .build()
                ).trim().trim('"').toLongOrNull()
            }.getOrNull()
        }

    suspend fun fetchLeaderboard(): List<DesktopLeaderboardEntry> = withContext(Dispatchers.IO) {
        val rows = runCatching {
            // The SECURITY DEFINER RPC is STABLE and returns only redacted leaderboard fields.
            getArray("/rest/v1/rpc/get_leaderboard_with_verification_expiry")
        }.getOrElse {
            getArray(
                "/rest/v1/game_leaderboard?select=user_id,name,username,university,verification_badge,score,world_rank,campus_rank&order=world_rank.asc&limit=200",
            )
        }
        (0 until rows.length()).mapNotNull { i ->
            rows.optJSONObject(i)?.let { row ->
                DesktopLeaderboardEntry(
                    userId = row.optString("user_id"),
                    name = row.optString("name"),
                    handle = row.optString("username"),
                    university = row.optNullableString("university"),
                    verificationTier = row.optString("verification_badge"),
                    verificationEntitlementTier = row.optString("verification_tier"),
                    verificationExpiresAtMillis = parseTimestampMillis(
                        row.optNullableString("verification_expires_at")
                    ),
                    worldScore = row.optLong("score"),
                    worldRank = row.optNullableInt("world_rank"),
                    campusScore = row.optLong("score"),
                    campusRank = row.optNullableInt("campus_rank"),
                )
            }
        }
    }

    /** Same authenticated user_chat_privacy settings as Android; no new tables or API. */
    suspend fun fetchChatLinkPreviewsEnabled(): Boolean = withContext(Dispatchers.IO) {
        val rows = getArray("/rest/v1/user_chat_privacy?user_id=eq.${encode(requireSession().userId)}" +
            "&select=allow_link_previews&limit=1")
        rows.optJSONObject(0)?.optBoolean("allow_link_previews", true) ?: true
    }

    /** Preserve every unrelated chat-privacy field in the existing all-fields RPC. */
    suspend fun setChatLinkPreviewsEnabled(enabled: Boolean): Boolean = withContext(Dispatchers.IO) {
        val fields = "who_can_message,who_can_call,who_can_group_invite,show_online," +
            "show_last_seen,send_read_receipts,show_typing,show_recording," +
            "show_profile_photo_in_chat,allow_link_previews,notification_preview"
        val rows = getArray("/rest/v1/user_chat_privacy?user_id=eq.${encode(requireSession().userId)}" +
            "&select=$fields&limit=1")
        val row = rows.optJSONObject(0) ?: JSONObject()
        val request = JSONObject()
            .put("p_who_can_message", row.optString("who_can_message", "everyone"))
            .put("p_who_can_call", row.optString("who_can_call", "everyone"))
            .put("p_who_can_group_invite", row.optString("who_can_group_invite", "everyone"))
            .put("p_show_online", row.optBoolean("show_online", true))
            .put("p_show_last_seen", row.optBoolean("show_last_seen", true))
            .put("p_send_read_receipts", row.optBoolean("send_read_receipts", true))
            .put("p_show_typing", row.optBoolean("show_typing", true))
            .put("p_show_recording", row.optBoolean("show_recording", true))
            .put("p_show_profile_photo_in_chat", row.optBoolean("show_profile_photo_in_chat", true))
            .put("p_allow_link_previews", enabled)
            .put("p_notification_preview", row.optString("notification_preview", "full"))
        val result = execute(authenticatedRequest("/rest/v1/rpc/update_chat_privacy")
            .post(request.toString().toRequestBody(jsonMedia)).build())
        result.trim().equals("true", ignoreCase = true)
    }

    suspend fun fetchSettings(): DesktopUserSettings = withContext(Dispatchers.IO) {
        val rows = getArray(
            "/rest/v1/user_settings?user_id=eq.${encode(requireSession().userId)}&select=theme,language,push_notifs_enabled,email_notifs_enabled,dm_privacy,private_account,show_online_status,read_receipts,autoplay_videos,data_saver,reduce_motion&limit=1",
        )
        rows.optJSONObject(0)?.let(::parseSettings) ?: DesktopUserSettings(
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
        )
    }

    suspend fun saveSettings(settings: DesktopUserSettings) = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("user_id", requireSession().userId)
            .put("theme", settings.theme)
            .put("language", settings.language)
            .put("push_notifs_enabled", settings.pushNotificationsEnabled)
            .put("email_notifs_enabled", settings.emailNotificationsEnabled)
            .put("dm_privacy", settings.dmPrivacy)
            .put("private_account", settings.privateAccount)
            .put("show_online_status", settings.showOnlineStatus)
            .put("read_receipts", settings.readReceipts)
            .put("autoplay_videos", settings.autoplayVideos)
            .put("data_saver", settings.dataSaver)
            .put("reduce_motion", settings.reduceMotion)
        postArray(
            "/rest/v1/user_settings?on_conflict=user_id",
            body,
            prefer = "resolution=merge-duplicates,return=minimal",
        )
    }

    suspend fun fetchAdminCapability(): DesktopAdminCapability = withContext(Dispatchers.IO) {
        runCatching {
            val response = postObject("/rest/v1/rpc/admin_get_capability", JSONObject())
            val obj = when (response) {
                is JSONObject -> response
                is JSONArray -> response.optJSONObject(0) ?: JSONObject()
                else -> JSONObject()
            }
            val allowed = obj.optBoolean("allowed", obj.optBoolean("is_admin", obj.optBoolean("admin", false)))
            DesktopAdminCapability(
                allowed = allowed,
                role = obj.optNullableString("role") ?: obj.optNullableString("admin_role"),
                isOwner = obj.optBoolean("is_owner", false),
            )
        }.getOrElse { DesktopAdminCapability(false, null, false) }
    }

    suspend fun fetchGameSummary(): Pair<Int, Long> = withContext(Dispatchers.IO) {
        val challenges = runCatching { getArray("/rest/v1/game_challenges?select=id&limit=100").length() }.getOrDefault(0)
        challenges to fetchCoinBalance()
    }

    private suspend fun fetchMyLikedPostIds(): Set<String> = withContext(Dispatchers.IO) {
        val active = session ?: return@withContext emptySet()
        val rows = runCatching {
            getAllProfileRows("/rest/v1/post_likes?user_id=eq.${encode(active.userId)}&select=post_id&order=created_at.desc,post_id.desc")
        }.getOrNull() ?: return@withContext emptySet()
        buildSet {
            for (i in 0 until rows.length()) rows.optJSONObject(i)?.optString("post_id")?.takeIf(String::isNotBlank)?.let(::add)
        }
    }

    private suspend fun fetchMyBookmarkedPostIds(): Set<String> = withContext(Dispatchers.IO) {
        val active = session ?: return@withContext emptySet()
        val rows = runCatching {
            getAllProfileRows("/rest/v1/post_bookmarks?user_id=eq.${encode(active.userId)}&select=post_id&order=created_at.desc,post_id.desc")
        }.getOrNull() ?: return@withContext emptySet()
        buildSet {
            for (i in 0 until rows.length()) {
                rows.optJSONObject(i)?.optString("post_id")
                    ?.takeIf(String::isNotBlank)
                    ?.let(::add)
            }
        }
    }

    private suspend fun fetchMyRepostedPostIds(): Set<String> = withContext(Dispatchers.IO) {
        val active = session ?: return@withContext emptySet()
        val rows = runCatching {
            getArray("/rest/v1/post_reposts?user_id=eq.${encode(active.userId)}&select=post_id&limit=1000")
        }.getOrNull() ?: return@withContext emptySet()
        buildSet {
            for (i in 0 until rows.length()) {
                rows.optJSONObject(i)?.optString("post_id")
                    ?.takeIf(String::isNotBlank)
                    ?.let(::add)
            }
        }
    }

    private fun parseProfile(row: JSONObject): DesktopProfile = DesktopProfile(
        id = row.optString("id"),
        fullName = row.optString("full_name").ifBlank { row.optString("name").ifBlank { row.optString("username") } },
        username = row.optString("username").ifBlank { row.optString("handle") },
        avatarUrl = row.optNullableString("avatar_url"),
        coverPhotoUrl = row.optNullableString("cover_photo_url"),
        profileTheme = com.blinkng.shared.BlinkProfileThemes.normalize(row.optString("profile_theme")),
        professionalHeadline = row.optNullableString("professional_headline"),
        currentJobTitle = row.optNullableString("current_job_title"),
        courseOfStudy = row.optNullableString("course_of_study"),
        graduationYear = row.optNullableString("graduation_year"),
        relationshipStatus = row.optNullableString("relationship_status"),
        phoneVisibility = row.optString("phone_visibility").ifBlank { "PRIVATE" },
        whatsappVisibility = row.optString("whatsapp_visibility").ifBlank { "PRIVATE" },
        emailVisibility = row.optString("email_visibility").ifBlank { "PRIVATE" },
        website = row.optNullableString("website"),
        linkedin = row.optNullableString("linkedin"),
        twitter = row.optNullableString("twitter"),
        instagram = row.optNullableString("instagram"),
        featuredLink = row.optNullableString("featured_link"),
        featuredLinkLabel = row.optNullableString("featured_link_label"),
        dailyStreak = row.optInt("daily_streak", 0).coerceAtLeast(0),
        university = row.optNullableString("university"),
        accountType = row.optString("account_type"),
        faculty = row.optNullableString("faculty"),
        department = row.optNullableString("department"),
        academicLevel = row.optNullableString("academic_level"),
        gender = row.optNullableString("gender"),
        interests = row.optStringList("interests"),
        onboardingCompleted = row.optBoolean("onboarding_completed", true),
        onboardingStep = row.optInt(
            "onboarding_step",
            if (row.optBoolean("onboarding_completed", true)) BlinkOnboardingPolicy.TOTAL_STEPS else 0,
        ).coerceIn(0, BlinkOnboardingPolicy.TOTAL_STEPS),
        bio = row.optNullableString("bio"),
        isVerified = row.optBoolean("is_verified"),
        verificationTier = row.optString("verification_badge")
            .takeIf { it.equals("BLUE", ignoreCase = true) || it.equals("GOLD", ignoreCase = true) }
            ?: row.optString("verification_tier"),
        followerCount = row.optInt("follower_count"),
        followingCount = row.optInt("following_count"),
        postsCount = row.optInt("posts_count"),
        coinBalance = row.optLong("current_wallet_balance"),
        isOnline = row.optBoolean("online_now", row.optBoolean("is_online")),
        lastSeenAt = row.optNullableString("last_seen_at"),
        points = row.optInt("points"),
        totalXp = row.optLong("total_xp").coerceAtLeast(0L),
        xpLevel = row.optInt("xp_level", 1).coerceIn(1, 100),
        createdAt = row.optString("created_at"),
        isBlinkVip = isFutureTimestamp(row.optNullableString("blink_vip_until")),
        blinkVipUntil = row.optNullableString("blink_vip_until"),
        verifiedAtMillis = parseTimestampMillis(row.optNullableString("verified_at")),
        verificationExpiresAtMillis = parseTimestampMillis(row.optNullableString("verification_expires_at")),
        verificationEntitlementTier = row.optString("verification_tier"),
        profileViewsThisWeek = row.optInt("profile_views_this_week"),
        email = row.optNullableString("email"),
        phone = row.optNullableString("phone"),
        whatsapp = row.optNullableString("whatsapp"),
        presenceVisibility = row.optString("presence_visibility").ifBlank { "PUBLIC" },
    )

    private fun parseFeedPost(
        row: JSONObject,
        profile: DesktopProfile?,
        liked: Boolean,
        bookmarked: Boolean = false,
        reposted: Boolean = false,
    ) = DesktopFeedPost(
        id = row.optString("id"),
        userId = row.optString("user_id"),
        authorName = profile?.fullName ?: profile?.username ?: "Blink user",
        authorUsername = profile?.username ?: "user",
        authorVerified = profile?.isVerificationActive == true,
        authorVerificationTier = profile?.verificationTier.orEmpty(),
        authorVerificationExpiresAtMillis = profile?.verificationExpiresAtMillis ?: 0L,
        authorVerificationEntitlementTier = profile?.verificationEntitlementTier.orEmpty(),
        authorOnline = profile?.isOnline == true,
        text = row.optNullableString("text"),
        caption = row.optNullableString("caption"),
        linkUrl = row.optNullableString("link_url"),
        textStyle = row.optJSONObject("gradient")?.optString("key"),
        imageUrl = row.optNullableString("image_url"),
        videoUrl = row.optNullableString("video_url"),
        images = row.optStringList("images"),
        hashtags = row.optStringList("hashtags"),
        likeCount = row.optInt("like_count"),
        commentCount = row.optInt("comment_count"),
        shareCount = row.optInt("share_count"),
        viewCount = row.optInt("view_count"),
        isReel = row.optBoolean("is_reel"),
        isPinned = row.optBoolean("is_pinned"),
        createdAt = row.optString("created_at"),
        isLiked = liked,
        isBookmarked = bookmarked,
        isRepostedByMe = reposted,
        repostCount = row.optInt("repost_count"),
        hasMore = if (row.has("has_more") && !row.isNull("has_more")) row.optBoolean("has_more") else null,
    )

    private fun parseMessage(row: JSONObject) = DesktopMessage(
        id = row.optString("id"),
        conversationId = row.optString("conversation_id"),
        senderId = row.optString("sender_id"),
        content = row.optString("content"),
        mediaUrl = row.optNullableString("media_url"),
        messageType = row.optString("message_type").ifBlank { "text" },
        isRead = row.optBoolean("is_read"),
        deliveredAt = row.optNullableString("delivered_at"),
        readAt = row.optNullableString("read_at"),
        createdAt = row.optString("created_at"),
        replyToMessageId = row.optNullableString("reply_to_message_id"),
        imageAlbumId = row.optNullableString("image_album_id"),
        imageAlbumPosition = row.optInt("image_album_position", 0),
        imageAlbumSize = row.optInt("image_album_size", 1),
        imagePreviewUrl = row.optNullableString("image_preview_url"),
        imageViewOnce = row.optBoolean("image_view_once", false),
    )

    private fun parseMarketItem(row: JSONObject) = DesktopMarketItem(
        id = row.optString("id"),
        title = row.optString("title"),
        price = row.optLong("price"),
        currency = row.optString("currency").ifBlank { "NGN" },
        category = row.optString("category"),
        condition = row.optString("condition"),
        description = row.optString("description"),
        imageUrl = row.optNullableString("image_url"),
        sellerId = row.optNullableString("seller_id"),
        sellerName = row.optString("seller_name"),
        sellerUsername = row.optString("seller_username"),
        sellerVerified = row.optBoolean("seller_is_verified"),
        university = row.optString("university"),
        location = row.optString("location"),
        isFeatured = row.optBoolean("is_featured"),
        isSold = row.optBoolean("is_sold"),
        videoUrl = row.optNullableString("video_url"),
        imageUrls = row.optStringList("image_urls").ifEmpty {
            row.optNullableString("image_url")?.let(::listOf) ?: emptyList()
        },
        createdAt = row.optString("created_at"),
        quantity = if (row.has("quantity") && !row.isNull("quantity")) row.optInt("quantity").coerceAtLeast(0) else null,
        viewCount = if (row.has("views_count") && !row.isNull("views_count")) row.optLong("views_count").coerceAtLeast(0L) else null,
        saveCount = if (row.has("saves_count") && !row.isNull("saves_count")) row.optLong("saves_count").coerceAtLeast(0L) else null,
        sellerPhone = row.optString("seller_phone", ""),
        sellerWhatsapp = row.optString("seller_whatsapp", ""),
        contactOptions = row.optStringList("contact_options").filter {
            it in setOf("blink_chat", "whatsapp", "phone")
        }.ifEmpty { com.blinkng.shared.MarketContactChannel.DEFAULT },
    )

    private fun parseConnectListing(row: JSONObject) = DesktopConnectListing(
        id = row.optString("id"),
        userId = row.optString("user_id"),
        listingType = row.optString("listing_type"),
        title = row.optString("title"),
        description = row.optString("description"),
        university = row.optNullableString("university"),
        department = row.optNullableString("department"),
        academicLevel = row.optNullableString("academic_level"),
        location = row.optNullableString("location"),
        tags = row.optStringList("tags"),
        createdAt = row.optString("created_at"),
        categorySlug = row.optNullableString("category_slug"),
    )

    private fun parseTimestampMillis(rawTimestamp: String?): Long {
        val raw = rawTimestamp?.trim().orEmpty()
        if (raw.isBlank() || raw.equals("null", ignoreCase = true)) return 0L
        return runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(raw).toInstant().toEpochMilli() }.getOrDefault(0L)
    }

    private fun isFutureTimestamp(rawTimestamp: String?): Boolean =
        parseTimestampMillis(rawTimestamp) > System.currentTimeMillis()

    private fun parseSettings(row: JSONObject) = DesktopUserSettings(
        theme = row.optString("theme").ifBlank { "system" },
        language = row.optString("language").ifBlank { "en" },
        pushNotificationsEnabled = row.optBoolean("push_notifs_enabled", true),
        emailNotificationsEnabled = row.optBoolean("email_notifs_enabled", true),
        dmPrivacy = row.optString("dm_privacy").ifBlank { "everyone" },
        privateAccount = row.optBoolean("private_account"),
        showOnlineStatus = row.optBoolean("show_online_status", true),
        readReceipts = row.optBoolean("read_receipts", true),
        autoplayVideos = row.optBoolean("autoplay_videos", true),
        dataSaver = row.optBoolean("data_saver"),
        reduceMotion = row.optBoolean("reduce_motion"),
    )

    private fun isConfirmedSessionExpiry(error: Throwable): Boolean {
        val apiError = error as? DesktopApiException ?: return false
        if (apiError.statusCode !in setOf(400, 401, 403)) return false
        val body = apiError.responseBody.lowercase()
        return body.contains("refresh_token_not_found") ||
            body.contains("invalid refresh token") ||
            (body.contains("refresh token") && body.contains("revoked")) ||
            body.contains("invalid_grant") ||
            body.contains("session_not_found")
    }

    private fun clearSession() {
        session = null
        profileCache.clear()
        sessionStore.clear()
    }

    private fun requireSession(): DesktopSession = session ?: throw IllegalStateException("Sign in to continue.")

    private fun ensureFreshSession() {
        val active = requireSession()
        if (active.expiresAtEpochSeconds - Instant.now().epochSecond > 90) return
        val refreshed = authPostBlocking(
            "/auth/v1/token?grant_type=refresh_token",
            JSONObject().put("refresh_token", active.refreshToken),
        )
        saveAuthResponseBlocking(refreshed, active.email)
    }

    private fun authPostBlocking(path: String, body: JSONObject): JSONObject {
        val request = Request.Builder()
            .url("$baseUrl$path")
            .header("apikey", anonKey)
            .header("Authorization", "Bearer $anonKey")
            .header("Accept", "application/json")
            .post(body.toString().toRequestBody(jsonMedia))
            .build()
        return execute(request).let(::JSONObject)
    }

    private suspend fun authPost(path: String, body: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        authPostBlocking(path, body)
    }

    private fun saveAuthResponseBlocking(response: JSONObject, fallbackEmail: String): DesktopSession {
        val token = response.optString("access_token")
        val refresh = response.optString("refresh_token")
        val user = response.optJSONObject("user") ?: JSONObject()
        val userId = user.optString("id")
        require(token.isNotBlank() && refresh.isNotBlank() && userId.isNotBlank()) { "Supabase did not return a complete session." }
        val result = DesktopSession(
            accessToken = token,
            refreshToken = refresh,
            userId = userId,
            email = user.optString("email").ifBlank { fallbackEmail },
            expiresAtEpochSeconds = response.optLong("expires_at", Instant.now().epochSecond + response.optLong("expires_in", 3600L)),
        )
        session = result
        sessionStore.save(result)
        return result
    }

    private fun saveAuthResponse(response: JSONObject, fallbackEmail: String) = saveAuthResponseBlocking(response, fallbackEmail)

    private fun authenticatedRequest(path: String): Request.Builder {
        ensureFreshSession()
        return Request.Builder()
            .url("$baseUrl$path")
            .header("apikey", anonKey)
            .header("Authorization", "Bearer ${requireSession().accessToken}")
            .header("Accept", "application/json")
    }

    private fun getArray(path: String): JSONArray {
        val text = execute(authenticatedRequest(path).get().build())
        return if (text.isBlank()) JSONArray() else JSONArray(text)
    }

    private fun postArray(path: String, body: JSONObject, prefer: String): JSONArray {
        val builder = authenticatedRequest(path)
            .header("Prefer", prefer)
            .post(body.toString().toRequestBody(jsonMedia))
        val text = execute(builder.build())
        return if (text.isBlank()) JSONArray() else if (text.trimStart().startsWith("[")) JSONArray(text) else JSONArray().put(JSONObject(text))
    }

    private fun postObject(path: String, body: JSONObject): Any {
        val text = execute(
            authenticatedRequest(path)
                .header("Prefer", "return=representation")
                .post(body.toString().toRequestBody(jsonMedia))
                .build(),
        )
        val trimmed = text.trim()
        return when {
            trimmed.startsWith("[") -> JSONArray(trimmed)
            trimmed.startsWith("{") -> JSONObject(trimmed)
            else -> JSONObject().put("value", trimmed)
        }
    }

    private fun rpcBoolean(result: Any): Boolean =
        when (result) {
            is JSONObject -> result.optString("value")
                .trim()
                .removeSurrounding("\"")
                .equals("true", ignoreCase = true)
            else -> false
        }

    private fun patch(path: String, body: JSONObject) {
        execute(
            authenticatedRequest(path)
                .header("Prefer", "return=minimal")
                .patch(body.toString().toRequestBody(jsonMedia))
                .build(),
        )
    }

    private fun delete(path: String) {
        execute(
            authenticatedRequest(path)
                .header("Prefer", "return=minimal")
                .delete()
                .build(),
        )
    }

    private fun execute(request: Request): String {
        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val message = runCatching {
                    val json = JSONObject(body)
                    json.optString("msg").ifBlank {
                        json.optString("message").ifBlank { json.optString("error_description").ifBlank { json.optString("error") } }
                    }
                }.getOrNull().orEmpty()
                throw DesktopApiException(
                    statusCode = response.code,
                    responseBody = body,
                    message = message.ifBlank { "Blinkng server request failed (${response.code})." },
                )
            }
            return body
        }
    }

    private fun parseQuery(raw: String): Map<String, String> = raw.split('&')
        .mapNotNull { part ->
            val pieces = part.split('=', limit = 2)
            if (pieces.isEmpty() || pieces[0].isBlank()) null
            else URLDecoder.decode(pieces[0], StandardCharsets.UTF_8) to URLDecoder.decode(pieces.getOrElse(1) { "" }, StandardCharsets.UTF_8)
        }
        .toMap()

    private fun encode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20")

    private fun escapeHtml(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    private fun JSONObject.optNullableString(key: String): String? = if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() && it != "null" }
    private fun JSONObject.optNullableInt(key: String): Int? = if (isNull(key) || !has(key)) null else optInt(key)
    private fun JSONObject.optNullableLong(key: String): Long? = if (isNull(key) || !has(key)) null else optLong(key)
    private fun JSONObject.optStringList(key: String): List<String> {
        val array = optJSONArray(key) ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotBlank) }
    }
    private fun JSONObject.optIntList(key: String): List<Int> {
        val array = optJSONArray(key) ?: return emptyList()
        return (0 until array.length()).map { array.optInt(it) }
    }
}
