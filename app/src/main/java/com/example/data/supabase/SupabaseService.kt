package com.example.data.supabase

import com.blinkng.shared.ProfileRankSnapshot
import com.blinkng.shared.ProfileVisitSettings
import com.blinkng.shared.ProfileVisitor
import com.blinkng.shared.ProfileVisitHistory
import com.blinkng.shared.ProfileContentMetrics
import com.blinkng.shared.ProfileVisibilityScope
import com.example.auth.AccountSessionStore
import com.example.auth.EncryptedSupabaseSessionStore
import com.example.auth.SupabaseSessionRefresher
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.util.Log
import com.example.data.models.AchievementBadge
import com.example.data.models.ChatConversation
import com.example.data.models.ChatMessage
import com.example.data.models.MessageStatus
import com.example.data.models.ContactField
import com.example.data.models.FeedPost
import com.example.data.models.ProfileSurfaceContent
import com.example.data.models.LeaderboardUser
import com.example.data.models.CampusPeer
import com.example.data.models.RoommateApplicant
import com.example.data.models.StudyCircle
import com.example.data.models.MarketItem
import com.example.data.models.PollOption
import com.example.data.models.PostPoll
import com.example.data.models.SocialLinks
import com.example.data.models.Story
import com.example.data.models.UserProfile
import com.example.data.models.SellerApplicationDraft
import com.example.data.models.SkillEndorsement
import com.example.data.models.AvailabilityStatus
import com.example.data.models.VerificationBadge
import com.example.data.models.activeVerificationBadgeFor
import com.example.data.models.Comment
import com.example.data.models.CommentReply
import com.example.data.models.ActivityItem
import com.example.data.models.NotificationFilter
import com.example.data.models.GameActionResult
import com.example.data.models.ProfileConnectionKind
import com.example.data.models.ProfileFollowerPoint
import com.example.data.models.ProfileNotificationMode
import com.example.data.models.IdentityAvailability
import com.example.util.TimeFormatters
import com.blinkng.shared.BlinkActivityPulseDefaults
import com.blinkng.shared.BlinkActivityPulsePolicy
import com.example.util.safeString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit

class SupabaseService {

    data class SessionSnapshot(
        val accessToken: String?,
        val refreshToken: String?
    )

    companion object {
        private const val TAG = "SupabaseService"

        private var appContext: Context? = null

        fun initialize(context: Context) {
            val app = context.applicationContext
            appContext = app
            EncryptedSupabaseSessionStore.migrate(app)
        }

        fun saveSession(accessToken: String?, refreshToken: String? = null) {
            val context = appContext ?: return
            EncryptedSupabaseSessionStore.save(context, accessToken, refreshToken)
        }

        fun sessionSnapshot(): SessionSnapshot =
            SessionSnapshot(accessToken = accessToken(), refreshToken = refreshToken())

        fun replaceSession(accessToken: String?, refreshToken: String?) {
            BlinkWalletStore.clear()
            val context = appContext ?: return
            EncryptedSupabaseSessionStore.replace(context, accessToken, refreshToken)
        }

        fun restoreSessionSnapshot(snapshot: SessionSnapshot) {
            replaceSession(snapshot.accessToken, snapshot.refreshToken)
        }

        fun clearSession() {
            BlinkWalletStore.clear()
            appContext?.let { EncryptedSupabaseSessionStore.clear(it) }
        }

        fun accessToken(): String? =
            appContext?.let { EncryptedSupabaseSessionStore.accessToken(it) }

        fun refreshToken(): String? =
            appContext?.let { EncryptedSupabaseSessionStore.refreshToken(it) }
    }
    private val client =
        OkHttpClient.Builder()
            .connectTimeout(
                30,
                TimeUnit.SECONDS
            )
            .readTimeout(
                60,
                TimeUnit.SECONDS
            )
            .writeTimeout(
                60,
                TimeUnit.SECONDS
            )
            .build()

    private val jsonMediaType =
        "application/json; charset=utf-8".toMediaType()

    private val baseUrl =
        SupabaseConfig.url.trimEnd('/')

    private val anonKey =
        SupabaseConfig.anonKey

    /**
     * Records today's authenticated app activity and returns the canonical public
     * streak. The RPC is idempotent for the same UTC day and resets after a missed day.
     */
    suspend fun touchDailyStreak(): Int? = withContext(Dispatchers.IO) {
        try {
            val request = newRequestBuilder("/rest/v1/rpc/touch_daily_streak")
                .post("{}".toRequestBody(jsonMediaType))
                .build()

            executeRequest(request).use { response ->
                val body = response.body?.string().orEmpty().trim()
                if (!response.isSuccessful) {
                    Log.w(TAG, "DAILY_STREAK failed status=${response.code} body=$body")
                    return@withContext null
                }
                body.trim('\"').toIntOrNull()
            }
        } catch (e: Exception) {
            Log.w(TAG, "DAILY_STREAK exception", e)
            null
        }
    }

    /** Owner-only balance. RLS prevents another authenticated user from reading it. */
    suspend fun fetchMyBlinkCoinBalance(): Long = withContext(Dispatchers.IO) {
        try {
            val request = newRequestBuilder("/rest/v1/rpc/get_my_blink_coin_balance")
                .post("{}".toRequestBody(jsonMediaType))
                .build()

            executeRequest(request).use { response ->
                val body = response.body?.string().orEmpty().trim()
                if (!response.isSuccessful) {
                    Log.w(TAG, "BLINK_COIN_BALANCE failed status=${response.code} body=$body")
                    return@withContext 0L
                }
                body.trim('\"').toBigDecimalOrNull()?.toLong() ?: 0L
            }
        } catch (e: Exception) {
            Log.w(TAG, "BLINK_COIN_BALANCE exception", e)
            0L
        }
    }

    // ============================================================
    // HTTP
    // ============================================================

    /**
     * Builds a Supabase REST/Storage/Auth request.
     *
     * authenticated = true:
     *   Uses the current user's JWT when available.
     *
     * authenticated = false:
     *   Uses only the anon key.
     */
    private fun newRequestBuilder(
        endpoint: String,
        authenticated: Boolean = true
    ): Request.Builder {

        val fullUrl =
            if (endpoint.startsWith("http")) {
                endpoint
            } else {
                "$baseUrl$endpoint"
            }

        val builder =
            Request.Builder()
                .url(fullUrl)
                .addHeader(
                    "apikey",
                    anonKey
                )
                .addHeader(
                    "Accept",
                    "application/json"
                )
                
        if (authenticated) {
            builder.addHeader("X-Authenticated", "true")
        }

        val token =
            if (authenticated) {
                accessToken()
                    ?.takeIf { it.isNotBlank() }
                    ?: throw IllegalStateException("Authenticated Supabase request requires a real user JWT.")
            } else {
                anonKey
            }

        builder.addHeader(
            "Authorization",
            "Bearer $token"
        )

        return builder
    }

    
    private data class FeedPageHydration(
        val profiles: Map<String, JSONObject>,
        val liked: Set<String>,
        val bookmarked: Set<String>,
        val saveCounts: Map<String, Int>?,
        val pollDataById: Map<String, JSONObject>
    )

    private enum class SessionRefreshOutcome { REFRESHED, EXPIRED, TRANSIENT_FAILURE }

    private val refreshMutex = Mutex()
    private data class DiscoveryRequestState(
        val requestSeed: String,
        val asOf: String? = null,
        val cursorScore: String? = null,
        val cursorCreatedAt: String? = null,
        val cursorPostId: String? = null
    )
    private val discoveryCursorMutex = Mutex()
    private val discoveryRequests = mutableMapOf<String, DiscoveryRequestState>()

    private suspend fun executeRequest(request: Request): okhttp3.Response {
        val isAuthenticated = request.header("X-Authenticated") == "true"
        var activeRequest = request
        if (isAuthenticated) {
            activeRequest = request.newBuilder().removeHeader("X-Authenticated").build()
        }

        var response = withContext(Dispatchers.IO) { client.newCall(activeRequest).execute() }
        
        if (isAuthenticated && response.code == 401) {
            response.close()
            refreshMutex.withLock {
                val currentToken = activeRequest.header("Authorization")?.removePrefix("Bearer ") ?: ""
                val storedToken = accessToken() ?: ""
                
                if (storedToken != anonKey && storedToken != currentToken) {
                    // Token was refreshed by another thread
                    activeRequest = activeRequest.newBuilder()
                        .header("Authorization", "Bearer $storedToken")
                        .build()
                    response = withContext(Dispatchers.IO) { client.newCall(activeRequest).execute() }
                } else {
                    when (refreshSessionOutcome()) {
                        SessionRefreshOutcome.REFRESHED -> {
                            val refreshedToken = accessToken().orEmpty()
                            activeRequest = activeRequest.newBuilder()
                                .header("Authorization", "Bearer $refreshedToken")
                                .build()
                            response = withContext(Dispatchers.IO) { client.newCall(activeRequest).execute() }
                        }
                        SessionRefreshOutcome.EXPIRED -> {
                            clearSession()
                            throw java.io.IOException("Supabase session expired. Sign in again.")
                        }
                        SessionRefreshOutcome.TRANSIENT_FAILURE -> {
                            // Keep the saved refresh token. A timeout, 5xx, rate-limit, or
                            // temporary auth outage must never become an accidental logout.
                            throw java.io.IOException("Session refresh temporarily unavailable.")
                        }
                    }
                }
            }
        }
        return response
    }

    private fun requestJson(
        builder: Request.Builder
    ): Request {
        return builder.build()
    }

    // ============================================================
    // AUTHENTICATION
    // ============================================================

    suspend fun authenticateUser(
        emailOrUsername: String,
        password: String
    ): Result<UserProfile> =
        withContext(Dispatchers.IO) {

            try {

                val cleanInput =
                    emailOrUsername
                        .trim()
                        .lowercase(Locale.US)

                if (cleanInput.isBlank()) {
                    return@withContext Result.failure(
                        Exception("Email or username is required.")
                    )
                }

                val loginEmail =
                    if (cleanInput.contains("@")) {
                        cleanInput
                    } else {
                        /*
                         * IMPORTANT:
                         * If Blink supports username login through a custom
                         * username -> email lookup, that should happen here.
                         *
                         * This fallback is retained for compatibility with
                         * your existing project.
                         */
                        fetchProfileByUsername(cleanInput)?.email?.value?.trim()?.lowercase(Locale.US).orEmpty()
                    }

                if (loginEmail.isBlank()) {
                    return@withContext Result.failure(Exception("Username was not found in Supabase."))
                }

                val body =
                    JSONObject().apply {
                        put(
                            "email",
                            loginEmail
                        )
                        put(
                            "password",
                            password
                        )
                    }

                val request =
                    newRequestBuilder(
                        "/auth/v1/token?grant_type=password",
                        authenticated = false
                    )
                        .post(
                            body.toString()
                                .toRequestBody(
                                    jsonMediaType
                                )
                        )
                        .build()

                executeRequest(request).use { response ->

                    val responseBody =
                        response.body
                            ?.string()
                            .orEmpty()

                    if (!response.isSuccessful) {

                        Log.e(
                            TAG,
                            "AUTH_SIGN_IN failed " +
                                    "status=${response.code} " +
                                    "body=$responseBody"
                        )

                        return@withContext Result.failure(
                            Exception(
                                when (response.code) {
                                    402 -> "BLINK_SERVICE_RESTRICTED_HTTP_402"
                                    429 -> "Too many requests."
                                    in 500..599 -> "Authentication service temporarily unavailable."
                                    else -> parseSupabaseError(responseBody, "Invalid email or password.")
                                }
                            )
                        )
                    }

                    val auth =
                        JSONObject(
                            responseBody
                        )

                    val accessToken =
                        auth.optString(
                            "access_token",
                            ""
                        )

                    val refreshToken =
                        auth.optString(
                            "refresh_token",
                            ""
                        )

                    val user =
                        auth.optJSONObject(
                            "user"
                        )

                    if (
                        accessToken.isBlank() ||
                        user == null
                    ) {

                        return@withContext Result.failure(
                            Exception(
                                "Supabase did not return a valid authenticated session."
                            )
                        )
                    }

                    val previousSession = sessionSnapshot()
                    replaceSession(
                        accessToken = accessToken,
                        refreshToken = refreshToken.ifBlank { null }
                    )

                    val userId =
                        user.optString(
                            "id",
                            ""
                        )

                    val userEmail =
                        user.optString(
                            "email",
                            loginEmail
                        )

                    val metadata =
                        user.optJSONObject(
                            "user_metadata"
                        )

                    val username =
                        metadata
                            ?.optString(
                                "username",
                                ""
                            )
                            ?.trim()
                            ?.takeIf {
                                it.isNotBlank()
                            }
                            ?: userEmail
                                .substringBefore("@")
                                .lowercase(
                                    Locale.US
                                )
                                .replace(
                                    ".",
                                    "_"
                                )

                    val fullName =
                        metadata
                            ?.optString(
                                "full_name",
                                metadata.optString(
                                    "name",
                                    ""
                                )
                            )
                            ?.trim()
                            ?.takeIf {
                                it.isNotBlank()
                            }
                            ?: username

                    val profile = try {
                        ensureAuthenticatedProfile(
                            userId =
                                userId,
                            email =
                                userEmail,
                            username =
                                username,
                            fullName =
                                fullName,
                            faculty =
                                metadata
                                    ?.optString(
                                        "faculty",
                                        ""
                                    ),
                            university =
                                metadata
                                    ?.optString(
                                        "university",
                                        ""
                                    )
                        )
                    } catch (profileError: Exception) {
                        // Authentication is not committed until Blink's profile is usable.
                        restoreSessionSnapshot(previousSession)
                        throw profileError
                    }

                    Result.success(
                        profile
                    )
                }

            } catch (e: Exception) {

                Log.e(
                    TAG,
                    "AUTH_SIGN_IN exception",
                    e
                )

                Result.failure(
                    Exception(
                        e.message
                            ?: "Authentication failed."
                    )
                )
            }
        }

    /**
     * Creates a new user in Supabase Auth via /auth/v1/signup, saves the JWT session,
     * and initializes the user profile in the profiles table.
     */
    suspend fun signUpUser(
        email: String,
        password: String,
        username: String,
        fullName: String,
        faculty: String = "",
        university: String = "",
        referrerId: String? = null
    ): Result<UserProfile> =
        withContext(Dispatchers.IO) {
            try {
                val cleanEmail = email.trim().lowercase(Locale.US)
                if (cleanEmail.isBlank()) {
                    return@withContext Result.failure(Exception("Email address is required."))
                }
                val strongPassword = password.length >= 8 &&
                    password.any(Char::isLowerCase) &&
                    password.any(Char::isUpperCase) &&
                    password.any(Char::isDigit) &&
                    password.any { !it.isLetterOrDigit() && !it.isWhitespace() }
                if (!strongPassword) {
                    return@withContext Result.failure(
                        Exception("Use at least 8 characters with uppercase, lowercase, a number, and a symbol.")
                    )
                }
                val cleanUsername = username.trim().lowercase(Locale.US).replace("@", "").replace(" ", "_")
                val cleanFullName = fullName.trim().ifBlank { cleanUsername }

                val body = JSONObject().apply {
                    put("email", cleanEmail)
                    put("password", password)
                    put("data", JSONObject().apply {
                        put("username", cleanUsername)
                        put("full_name", cleanFullName)
                        put("name", cleanFullName)
                        put("faculty", faculty)
                        put("university", university)
                        referrerId?.takeIf {
                            runCatching { java.util.UUID.fromString(it) }.isSuccess
                        }?.let { put("blink_referrer_id", it) }
                    })
                }

                val request = newRequestBuilder(
                    "/auth/v1/signup",
                    authenticated = false
                )
                    .post(body.toString().toRequestBody(jsonMediaType))
                    .build()

                executeRequest(request).use { response ->
                    val responseBody = response.body?.string().orEmpty()

                    if (!response.isSuccessful) {
                        Log.e(TAG, "AUTH_SIGN_UP failed status=${response.code} body=$responseBody")
                        if (responseBody.contains("already registered", ignoreCase = true) ||
                            responseBody.contains("already exists", ignoreCase = true)
                        ) {
                            return@withContext authenticateUser(cleanEmail, password)
                        }

                        return@withContext Result.failure(
                            Exception(parseSupabaseError(responseBody, "Sign up failed."))
                        )
                    }

                    val json = JSONObject(responseBody)
                    val accessToken = json.optString("access_token", "")
                    val refreshToken = json.optString("refresh_token", "")
                    val userObj = json.optJSONObject("user") ?: json
                    val userId = userObj.optString("id", "")

                    if (userId.isBlank() || !isValidUuid(userId) || accessToken.isBlank()) {
                        return@withContext Result.failure(Exception("Supabase did not return a usable authenticated session."))
                    }

                    val previousSession = sessionSnapshot()
                    replaceSession(
                        accessToken = accessToken,
                        refreshToken = refreshToken.ifBlank { null }
                    )

                    val profile = try {
                        ensureAuthenticatedProfile(
                            userId = userId,
                            email = cleanEmail,
                            username = cleanUsername,
                            fullName = cleanFullName,
                            faculty = faculty,
                            university = university
                        )
                    } catch (profileError: Exception) {
                        // Do not strand the app on a half-created local login if profile
                        // initialization fails after Supabase has accepted the signup.
                        restoreSessionSnapshot(previousSession)
                        throw profileError
                    }

                    Result.success(profile)
                }
            } catch (e: Exception) {
                Log.e(TAG, "AUTH_SIGN_UP exception", e)
                Result.failure(Exception(e.message ?: "Sign up failed."))
            }
        }

    /**
     * Refreshes the current access token using Supabase's refresh token.
     *
     * Call this when a request returns HTTP 401, or at application/session
     * startup when you want to restore an expired access token.
     */
    suspend fun refreshSession(): Boolean =
        refreshSessionOutcome() == SessionRefreshOutcome.REFRESHED

    private suspend fun refreshSessionOutcome(): SessionRefreshOutcome =
        withContext(Dispatchers.IO) {
            val storedRefreshToken = refreshToken().orEmpty()
            if (storedRefreshToken.isBlank()) {
                return@withContext SessionRefreshOutcome.EXPIRED
            }

            try {
                val body = JSONObject()
                    .put("refresh_token", storedRefreshToken)
                    .toString()
                    .toRequestBody(jsonMediaType)

                val request = newRequestBuilder(
                    "/auth/v1/token?grant_type=refresh_token",
                    authenticated = false
                )
                    .post(body)
                    .build()

                executeRequest(request).use { response ->
                    val responseBody = response.body?.string().orEmpty()

                    if (!response.isSuccessful) {
                        val expired = SupabaseSessionRefresher.isExpiredRefreshResponse(
                            response.code,
                            responseBody
                        )
                        Log.e(
                            TAG,
                            "AUTH_REFRESH failed status=${response.code} expired=$expired body=$responseBody"
                        )
                        return@withContext if (expired) {
                            SessionRefreshOutcome.EXPIRED
                        } else {
                            SessionRefreshOutcome.TRANSIENT_FAILURE
                        }
                    }

                    val json = JSONObject(responseBody)
                    val newAccessToken = json.optString("access_token", "")
                    val newRefreshToken = json.optString("refresh_token", "")
                    if (newAccessToken.isBlank()) {
                        return@withContext SessionRefreshOutcome.TRANSIENT_FAILURE
                    }

                    saveSession(
                        accessToken = newAccessToken,
                        refreshToken = newRefreshToken.ifBlank { storedRefreshToken }
                    )

                    // Supabase rotates refresh tokens. Keep the encrypted recent-account
                    // copy aligned immediately instead of waiting for a later feed sync.
                    appContext?.let { context ->
                        runCatching { AccountSessionStore.syncCurrentTokens(context) }
                            .onFailure { Log.w(TAG, "Unable to sync rotated refresh token", it) }
                    }

                    SessionRefreshOutcome.REFRESHED
                }
            } catch (e: Exception) {
                Log.e(TAG, "AUTH_REFRESH exception", e)
                SessionRefreshOutcome.TRANSIENT_FAILURE
            }
        }

    /**
     * Restores the stored session.
     *
     * If no access token exists, tries the refresh token.
     */
    suspend fun restoreSession(): Boolean =
        withContext(Dispatchers.IO) {

            val access =
                accessToken()

            if (
                !access.isNullOrBlank()
            ) {

                // Check the JWT expiry when possible.
                val expiry =
                    jwtExpirationMillis(
                        access
                    )

                if (
                    expiry == null ||
                    expiry >
                    System.currentTimeMillis() +
                    30_000L
                ) {
                    return@withContext true
                }
            }

            refreshSession()
        }

    suspend fun recoverPassword(
        email: String
    ): Boolean =
        withContext(Dispatchers.IO) {

            try {

                val body =
                    JSONObject().apply {
                        put(
                            "email",
                            email
                                .trim()
                                .lowercase(
                                    Locale.US
                                )
                        )
                    }

                val request =
                    newRequestBuilder(
                        "/auth/v1/recover?redirect_to=${URLEncoder.encode("blink://auth/reset-password", StandardCharsets.UTF_8.name())}",
                        authenticated = false
                    )
                        .post(
                            body.toString()
                                .toRequestBody(
                                    jsonMediaType
                                )
                        )
                        .build()

                executeRequest(request).use { response ->

                    val responseBody =
                        response.body
                            ?.string()
                            .orEmpty()

                    if (!response.isSuccessful) {

                        Log.e(
                            TAG,
                            "AUTH_RECOVER failed " +
                                    "status=${response.code} " +
                                    "body=$responseBody"
                        )
                    }

                    response.isSuccessful ||
                            response.code == 429
                }

            } catch (e: Exception) {

                Log.e(
                    TAG,
                    "AUTH_RECOVER exception",
                    e
                )

                false
            }
        }

    fun signOut() {
        clearSession()
    }
    suspend fun revokeCurrentSupabaseSession() = withContext(Dispatchers.IO) {
        try {
            if (!accessToken().isNullOrBlank()) {
                val req = newRequestBuilder("/auth/v1/logout", authenticated = true).post("".toRequestBody(jsonMediaType)).build()
                executeRequest(req).use { response ->
                    if (!response.isSuccessful && response.code !in setOf(401, 403)) {
                        Log.w(TAG,"AUTH_LOGOUT failed status=${response.code} body=${response.body?.string().orEmpty()}")
                    }
                }
            }
        } finally { clearSession() }
    }


    // ============================================================
    // SESSION / CURRENT USER
    // ============================================================
    fun getCurrentUsername(): String? {
        val c=SupabaseService.appContext ?: return null
        return c.getSharedPreferences("blink_auth_prefs", Context.MODE_PRIVATE).safeString("username", null)
    }

fun getCurrentUserId(): String? {

        val token =
            accessToken()
                ?: return null

        return decodeJwtSubject(
            token
        )
    }
    fun isAuthenticated(): Boolean {
        val token=accessToken() ?: return false
        val uid=decodeJwtSubject(token) ?: return false
        val exp=jwtExpirationMillis(token) ?: return false
        return isValidUuid(uid) && exp > System.currentTimeMillis()
    }

    suspend fun checkServerStatus(): Boolean = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url("${SupabaseConfig.url.trimEnd('/')}/auth/v1/health")
                .addHeader("apikey", anonKey)
                .addHeader("Accept", "application/json")
                .get()
                .build()
            client.newCall(request).execute().use { response -> response.isSuccessful }
        } catch (e: Exception) {
            Log.e(TAG, "checkServerStatus failed", e)
            false
        }
    }

    suspend fun checkProfileIdentity(
        username: String,
        fullName: String,
        excludeCurrentUser: Boolean = false
    ): IdentityAvailability? = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject().apply {
                put("p_username", username.trim())
                put("p_full_name", fullName.trim())
                val excludedId = if (excludeCurrentUser) getCurrentUserId() else null
                put("p_exclude_id", excludedId ?: JSONObject.NULL)
            }
            executeRequest(
                newRequestBuilder(
                    "/rest/v1/rpc/check_profile_identity",
                    authenticated = isAuthenticated()
                ).post(body.toString().toRequestBody(jsonMediaType)).build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful || raw.isBlank()) return@withContext null
                val result = JSONObject(raw)
                IdentityAvailability(
                    usernameAvailable = result.optBoolean("username_available", false),
                    fullNameAvailable = result.optBoolean("full_name_available", false)
                )
            }
        } catch (error: Exception) {
            Log.w(TAG, "PROFILE_IDENTITY_CHECK failed", error)
            null
        }
    }

    suspend fun setMyPresence(online: Boolean): Boolean = withContext(Dispatchers.IO) {
        if (!isAuthenticated()) return@withContext false
        try {
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/set_my_presence", authenticated = true)
                    .post(
                        JSONObject()
                            .put("p_online", online)
                            .toString()
                            .toRequestBody(jsonMediaType)
                    )
                    .build()
            ).use { it.isSuccessful }
        } catch (error: Exception) {
            Log.w(TAG, "PRESENCE_UPDATE failed", error)
            false
        }
    }

    // ============================================================
    // PROFILE
    // ============================================================

    fun isValidUuid(str: String?): Boolean {
        if (str.isNullOrBlank() || str.length != 36) return false
        return try {
            UUID.fromString(str)
            true
        } catch (_: Exception) {
            false
        }
    }

    suspend fun ensureAuthenticatedProfile(
        userId: String,
        email: String,
        username: String,
        fullName: String,
        faculty: String? = null,
        university: String? = null
    ): UserProfile = withContext(Dispatchers.IO) {
        val uid = userId.takeIf { isValidUuid(it) } ?: getCurrentUserId()
            ?: throw IllegalStateException("No valid authenticated Supabase user ID.")
        fetchProfileById(uid)?.let { return@withContext it }
        val cleanUsername = username.trim().lowercase(Locale.US).replace(Regex("[^a-z0-9._-]"), "_")
        if (cleanUsername.isBlank()) throw IllegalStateException("Profile username is required.")
        val body = JSONObject().apply {
            put("id", uid); put("email", email.trim().lowercase(Locale.US));
            put("username", cleanUsername); put("full_name", fullName.trim().ifBlank { cleanUsername })
            faculty?.trim()?.takeIf { it.isNotBlank() }?.let { put("faculty", it) }
            university?.trim()?.takeIf { it.isNotBlank() }?.let { put("university", it) }
            put("updated_at", nowIso())
        }
        executeRequest(newRequestBuilder("/rest/v1/profiles", true)
            .addHeader("Prefer", "resolution=merge-duplicates,return=representation")
            .post(body.toString().toRequestBody(jsonMediaType)).build()).use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful || raw == "[]" || raw.isBlank()) {
                throw IllegalStateException(parseSupabaseError(raw, "Profile creation failed."))
            }
        }
        fetchProfileById(uid) ?: throw IllegalStateException("Profile was written but could not be read back.")
    }

    suspend fun getOrCreateGoogleProfile(
        userId: String,
        email: String,
        displayName: String? = null,
        avatarUrl: String? = null
    ): UserProfile =
        withContext(Dispatchers.IO) {

            val cleanEmail =
                email
                    .trim()
                    .lowercase(
                        Locale.US
                    )

            val existing =
                if (isValidUuid(userId)) {
                    fetchProfileById(userId)
                } else {
                    fetchProfileByEmail(cleanEmail)
                }

            if (existing != null) {

                return@withContext existing.copy(
                    email =
                        ContactField(
                            cleanEmail,
                            true
                        )
                )
            }

            val derivedUsername =
                cleanEmail
                    .substringBefore("@")
                    .replace(
                        ".",
                        "_"
                    )
                    .replace(
                        " ",
                        "_"
                    )
                    .lowercase(
                        Locale.US
                    )

            val name =
                displayName
                    ?.trim()
                    ?.takeIf {
                        it.isNotBlank()
                    }
                    ?: cleanEmail
                        .substringBefore("@")
                        .replace(
                            ".",
                            " "
                        )
                        .capitalizeWords()

            val profile =
                ensureAuthenticatedProfile(
                    userId =
                        userId,
                    email =
                        cleanEmail,
                    username =
                        derivedUsername,
                    fullName =
                        name
                )

            /*
             * If Google returned a profile photo, persist it into the
             * user's profile if one was not already present.
             */
            if (
                !avatarUrl.isNullOrBlank() &&
                profile.avatarUrl.isBlank()
            ) {

                val updated =
                    profile.copy(
                        avatarUrl =
                            avatarUrl
                    )

                updateProfile(
                    updated
                )

                return@withContext updated
            }

            profile
        }

    private suspend fun fetchProfileDetailRpc(identifier: String): UserProfile? {
        val clean = identifier.trim().removePrefix("@")
        if (clean.isBlank()) return null

        return try {
            val body = JSONObject().put("p_identifier", clean)
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/get_profile_detail", true)
                    .addHeader("Content-Type", "application/json")
                    .post(body.toString().toRequestBody(jsonMediaType))
                    .build()
            ).use { response ->
                val raw = response.body?.string().orEmpty().trim()
                if (!response.isSuccessful) {
                    if (response.code != 404 && !raw.contains("get_profile_detail", ignoreCase = true)) {
                        Log.w(TAG, "PROFILE_DETAIL_RPC failed status=${response.code} body=$raw")
                    }
                    return@use null
                }
                if (raw.isBlank() || raw == "null") return@use null
                val json = runCatching { JSONObject(raw) }.getOrNull() ?: return@use null
                parseUserProfile(json)
            }
        } catch (e: Exception) {
            Log.w(TAG, "PROFILE_DETAIL_RPC fallback identifier=$clean", e)
            null
        }
    }

    suspend fun fetchProfileById(
        userId: String
    ): UserProfile? =
        withContext(Dispatchers.IO) {

            try {

                if (
                    userId.isBlank()
                ) {
                    return@withContext null
                }

                // If not a valid UUID string (e.g. "user_me", "user_g_123", or username),
                // query by username/email instead of sending id=eq to Postgres.
                if (!isValidUuid(userId)) {
                    val cleanUser = userId.removePrefix("user_").trim()
                    if (cleanUser.isNotBlank() && cleanUser != "me") {
                        return@withContext fetchProfileByUsername(cleanUser) ?: fetchProfileByEmail(cleanUser)
                    }
                    return@withContext null
                }

                fetchProfileDetailRpc(userId)?.let {
                    return@withContext enrichProfileForDetail(it)
                }

                val encoded =
                    encodeValue(
                        userId
                    )

                val request =
                    newRequestBuilder(
                        "/rest/v1/profiles" +
                                "?id=eq.$encoded" +
                                "&select=*" +
                                "&limit=1"
                    )
                        .get()
                        .build()

                executeRequest(request).use { response ->

                    val body =
                        response.body
                            ?.string()
                            .orEmpty()

                    if (!response.isSuccessful) {
                        if (response.code != 401 && response.code != 404) {
                            Log.w(
                                TAG,
                                "PROFILE_FETCH_BY_ID status=${response.code} body=$body"
                            )
                        }
                        return@withContext null
                    }

                    if (
                        body.isBlank() ||
                        body == "[]"
                    ) {
                        return@withContext null
                    }

                    val array =
                        JSONArray(body)

                    if (
                        array.length() == 0
                    ) {
                        null
                    } else {
                        enrichProfileForDetail(
                            parseUserProfile(
                                array.getJSONObject(0)
                            )
                        )
                    }
                }

            } catch (e: Exception) {

                Log.e(
                    TAG,
                    "PROFILE_FETCH_BY_ID exception",
                    e
                )

                null
            }
        }

    suspend fun fetchProfileByEmail(
        email: String
    ): UserProfile? =
        withContext(Dispatchers.IO) {

            try {

                val cleanEmail =
                    email
                        .trim()
                        .lowercase(
                            Locale.US
                        )

                if (
                    cleanEmail.isBlank()
                ) {
                    return@withContext null
                }

                val encoded =
                    encodeValue(
                        cleanEmail
                    )

                val request =
                    newRequestBuilder(
                        "/rest/v1/profiles" +
                                "?email=eq.$encoded" +
                                "&select=*" +
                                "&limit=1"
                    )
                        .get()
                        .build()

                executeRequest(request).use { response ->

                    val body =
                        response.body
                            ?.string()
                            .orEmpty()

                    if (!response.isSuccessful) {
                        return@withContext null
                    }

                    if (
                        body.isBlank() ||
                        body == "[]"
                    ) {
                        return@withContext null
                    }

                    val array =
                        JSONArray(body)

                    if (
                        array.length() == 0
                    ) {
                        null
                    } else {
                        enrichProfileForDetail(
                            parseUserProfile(
                                array.getJSONObject(0)
                            )
                        )
                    }
                }

            } catch (e: Exception) {
                null
            }
        }

    suspend fun fetchProfileByUsername(
        username: String
    ): UserProfile? =
        withContext(Dispatchers.IO) {

            try {

                val cleanUsername =
                    username
                        .trim()
                        .removePrefix("@")
                        .lowercase(
                            Locale.US
                        )

                if (
                    cleanUsername.isBlank() ||
                    cleanUsername.equals("null", ignoreCase = true)
                ) {
                    return@withContext null
                }

                fetchProfileDetailRpc(cleanUsername)?.let {
                    return@withContext enrichProfileForDetail(it)
                }

                val encoded =
                    encodeValue(
                        cleanUsername
                    )

                val request =
                    newRequestBuilder(
                        "/rest/v1/profiles" +
                                "?username=eq.$encoded" +
                                "&select=*" +
                                "&limit=1"
                    )
                        .get()
                        .build()

                executeRequest(request).use { response ->

                    val body =
                        response.body
                            ?.string()
                            .orEmpty()

                    if (!response.isSuccessful) {

                        Log.e(
                            TAG,
                            "PROFILE_FETCH_BY_USERNAME failed " +
                                    "status=${response.code} " +
                                    "body=$body"
                        )

                        return@withContext null
                    }

                    if (
                        body.isBlank() ||
                        body == "[]"
                    ) {
                        return@withContext null
                    }

                    val array =
                        JSONArray(body)

                    if (
                        array.length() == 0
                    ) {
                        null
                    } else {
                        enrichProfileForDetail(
                            parseUserProfile(
                                array.getJSONObject(0)
                            )
                        )
                    }
                }

            } catch (e: Exception) {

                Log.e(
                    TAG,
                    "PROFILE_FETCH_BY_USERNAME exception",
                    e
                )

                null
            }
        }

    private suspend fun enrichProfileForDetail(profile: UserProfile): UserProfile {
        val ranked = enrichProfileWithLatestRanks(profile)
        return enrichOwnerProfileViews(ranked)
    }

    private suspend fun enrichOwnerProfileViews(profile: UserProfile): UserProfile {
        val currentUserId = getCurrentUserId() ?: return profile
        if (!profile.id.equals(currentUserId, ignoreCase = true)) return profile

        return try {
            val since = java.time.Instant.now()
                .minus(7, java.time.temporal.ChronoUnit.DAYS)
                .toString()
            val request = newRequestBuilder(
                "/rest/v1/profile_views" +
                    "?select=id" +
                    "&profile_id=eq.${encodeValue(profile.id)}" +
                    "&created_at=gte.${encodeValue(since)}" +
                    "&limit=1",
                authenticated = true
            )
                .addHeader("Prefer", "count=exact")
                .get()
                .build()

            executeRequest(request).use { response ->
                if (!response.isSuccessful) return@use profile
                val total = response.header("Content-Range")
                    ?.substringAfterLast("/")
                    ?.takeIf { it != "*" }
                    ?.toIntOrNull()
                    ?: return@use profile
                profile.copy(profileViewsThisWeek = total)
            }
        } catch (e: Exception) {
            Log.w(TAG, "PROFILE_VIEWS_LIVE exception user=${profile.username}", e)
            profile
        }
    }

    private suspend fun enrichProfileWithLatestRanks(profile: UserProfile): UserProfile {
        if (profile.id.isBlank() && profile.username.isBlank()) return profile

        return try {
            val filter = if (isValidUuid(profile.id)) {
                "user_id=eq.${encodeValue(profile.id)}"
            } else {
                val handle = profile.username.trim().removePrefix("@").lowercase(Locale.US)
                if (handle.isBlank()) return profile
                "handle=eq.${encodeValue(handle)}"
            }

            val request = newRequestBuilder(
                "/rest/v1/leaderboard_snapshots" +
                    "?select=world_rank,campus_rank,snapshot_at" +
                    "&$filter" +
                    "&order=snapshot_at.desc" +
                    "&limit=1",
                authenticated = true
            )
                .get()
                .build()

            executeRequest(request).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful || raw.isBlank() || raw == "[]") {
                    if (!response.isSuccessful && response.code != 401 && response.code != 404) {
                        Log.w(
                            TAG,
                            "PROFILE_RANK_FETCH status=${response.code} user=${profile.username}"
                        )
                    }
                    return@use profile
                }

                val rows = JSONArray(raw)
                if (rows.length() == 0) return@use profile

                val snapshot = rows.getJSONObject(0)
                val ranks = ProfileRankSnapshot(
                    worldRank = snapshot.optInt("world_rank", 0),
                    campusRank = snapshot.optInt("campus_rank", 0)
                ).resolvedAgainst(
                    existingWorldRank = profile.worldRank,
                    existingCampusRank = profile.campusRank
                )

                profile.copy(
                    worldRank = ranks.worldRank,
                    campusRank = ranks.campusRank
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "PROFILE_RANK_FETCH exception user=${profile.username}", e)
            profile
        }
    }

    /**
     * Uses the already deployed, authorization-checked 3–50 member group RPC.
     * The group inbox UI is intentionally held until group summary pagination
     * is tested separately; never create groups from an unverified screen.
     */
    suspend fun createGroupConversation(
        title: String,
        invitedUserIds: List<String>
    ): String? = withContext(Dispatchers.IO) {
        val creator = getCurrentUserId() ?: return@withContext null
        val cleanTitle = com.blinkng.shared.BlinkGroupCreationPolicy.normalizedTitle(title)
        val members = com.blinkng.shared.BlinkGroupCreationPolicy.normalizedMembers(creator, invitedUserIds)
        val body = JSONObject().put("p_title", cleanTitle)
            .put("p_member_ids", JSONArray(members))
        val request = newRequestBuilder("/rest/v1/rpc/create_group_conversation", true)
            .addHeader("Content-Type", "application/json")
            .post(body.toString().toRequestBody(jsonMediaType))
            .build()
        runCatching {
            executeRequest(request).use { response ->
                val raw = response.body?.string().orEmpty().trim().removeSurrounding("\"")
                if (!response.isSuccessful) {
                    Log.w(TAG, "GROUP_CREATE_REJECTED code=${response.code}")
                    return@use null
                }
                raw.takeIf { isValidUuid(it) }
            }
        }.getOrNull()
    }

    suspend fun searchProfiles(query: String): List<UserProfile> =
        searchProfilesPage(query = query, limit = 30)

    suspend fun searchProfilesPage(
        query: String,
        limit: Int = 30,
        afterUsername: String? = null,
        afterId: String? = null
    ): List<UserProfile> = withContext(Dispatchers.IO) {
        try {
            val cleanQuery = query.trim()
            if (cleanQuery.isBlank()) return@withContext emptyList()

            val body = JSONObject().apply {
                put("p_query", cleanQuery)
                put("p_limit", limit.coerceIn(1, 60))
                put("p_after_username", afterUsername ?: JSONObject.NULL)
                put("p_after_id", afterId ?: JSONObject.NULL)
            }
            suspend fun requestProfiles(rpc: String): JSONArray? {
                val request = newRequestBuilder(
                    "/rest/v1/rpc/$rpc",
                    authenticated = true
                )
                    .addHeader("Content-Type", "application/json")
                    .post(body.toString().toRequestBody(jsonMediaType))
                    .build()
                return executeRequest(request).use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        Log.w(TAG, "PROFILE_SEARCH_PAGE $rpc unavailable status=${response.code}")
                        null
                    } else JSONArray(if (raw.isBlank()) "[]" else raw)
                }
            }
            val array = requestProfiles("search_profiles_page_with_verification")
                ?: requestProfiles("search_profiles_page")
                ?: return@withContext emptyList()
            buildList {
                for (i in 0 until array.length()) {
                    parseUserProfile(array.getJSONObject(i)).let { profile ->
                        if (profile.username.isNotBlank() &&
                            !profile.username.equals("null", ignoreCase = true)
                        ) add(profile)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "PROFILE_SEARCH_PAGE exception", e)
            emptyList()
        }
    }

    suspend fun searchFeedPage(
        query: String,
        limit: Int = 30,
        beforeCreatedAt: String? = null,
        beforeId: String? = null
    ): List<FeedPost> =
        fetchFeedPage(
            limit = limit,
            beforeCreatedAt = beforeCreatedAt,
            beforeId = beforeId,
            feedType = "all",
            searchQuery = query
        )

    /**
     * Updates the existing profile by auth user ID.
     *
     * This is intentionally NOT:
     *
     * profiles?username=eq.username
     *
     * because username can change.
     */
    suspend fun updateProfile(profile: UserProfile): Boolean = withContext(Dispatchers.IO) {
        try {
            val uid = getCurrentUserId() ?: throw IllegalStateException("Not authenticated.")
            val year = profile.graduationYear.trim().toIntOrNull()

            fun profileBody(includePrivacy: Boolean): JSONObject = JSONObject().apply {
                put("full_name", profile.fullName.trim())
                put("username", profile.username.trim().lowercase(Locale.US))
                put("avatar_url", profile.avatarUrl)
                put("cover_photo_url", profile.coverPhotoUrl)
                put("profile_theme", com.blinkng.shared.BlinkProfileThemes.normalize(profile.profileTheme))
                put("professional_headline", profile.professionalHeadline)
                put("current_job_title", profile.currentJobTitle)
                put("bio", profile.bio)
                put("university", profile.university)
                profile.accountType.takeIf { it.isNotBlank() }?.let { put("account_type", it) }
                put("faculty", profile.faculty)
                put("department", profile.department)
                put("course_of_study", profile.courseOfStudy)
                put("academic_level", profile.academicLevel)
                if (year != null) put("graduation_year", year) else put("graduation_year", JSONObject.NULL)
                if (profile.gender.isNotBlank()) put("gender", profile.gender) else put("gender", JSONObject.NULL)
                put("interests", JSONArray(profile.interests))
                put("onboarding_completed", profile.onboardingCompleted)
                put("onboarding_step", profile.onboardingStep.coerceIn(0, 4))
                put("country_of_origin", profile.countryOfOrigin)
                put("current_city_state", profile.currentCityState)
                put("phone", profile.phone.value)
                put("whatsapp", profile.whatsapp.value)
                put("website", profile.links.website)
                put("linkedin", profile.links.linkedin)
                put("twitter", profile.links.twitter)
                put("instagram", profile.links.instagram)
                put("featured_link", profile.links.featuredLink)
                put("featured_link_label", profile.links.featuredLinkLabel)
                put("favorite_quote", profile.favoriteQuote)
                put("availability", profile.availability.label)
                put("relationship_status", profile.relationshipStatus)
                put("core_skills", JSONArray(profile.coreSkills))
                put("hobbies", JSONArray(profile.hobbies))
                put("languages", JSONArray(profile.languages))
                if (includePrivacy) {
                    put("email_visibility", profile.emailVisibility.name)
                    put("phone_visibility", profile.phoneVisibility.name)
                    put("whatsapp_visibility", profile.whatsappVisibility.name)
                    put("presence_visibility", profile.presenceVisibility.name)
                }
                put("updated_at", nowIso())
            }

            suspend fun send(body: JSONObject): Pair<Boolean, String> =
                executeRequest(
                    newRequestBuilder("/rest/v1/profiles?id=eq.${encodeValue(uid)}", true)
                        .addHeader("Prefer", "return=representation")
                        .patch(body.toString().toRequestBody(jsonMediaType))
                        .build()
                ).use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    (resp.isSuccessful && raw != "[]" && raw.isNotBlank()) to raw
                }

            val (savedWithPrivacy, firstRaw) = send(profileBody(includePrivacy = true))
            if (savedWithPrivacy) return@withContext true

            // Fail closed: falling back to a partial update can change contact
            // information without persisting the user's privacy preferences.
            // An outdated Supabase schema must be migrated first.
            Log.e(TAG, "PROFILE_UPDATE failed body=$firstRaw")
            false
        } catch (e: Exception) {
            Log.e(TAG, "PROFILE_UPDATE exception", e)
            false
        }
    }

    /**
     * Save a user-supplied (not SMS-verified) profile number. Do not use this
     * field as phone-ownership proof for contact discovery or authentication.
     * Update ONLY the signed-in owner's row; never send a stale whole profile.
     * New numbers stay private until the owner deliberately changes visibility.
     */
    suspend fun updateMyProfilePhone(rawPhone: String): Boolean = withContext(Dispatchers.IO) {
        val uid = getCurrentUserId()?.takeIf { it.isNotBlank() } ?: return@withContext false
        val cleanPhone = rawPhone.trim()
        val body = JSONObject()
            .put("phone", cleanPhone)
            .put("phone_visibility", "PRIVATE")
            .put("updated_at", nowIso())
        runCatching {
            executeRequest(
                newRequestBuilder("/rest/v1/profiles?id=eq.${encodeValue(uid)}", true)
                    .addHeader("Prefer", "return=representation")
                    .patch(body.toString().toRequestBody(jsonMediaType))
                    .build()
            ).use { response ->
                val responseBody = response.body?.string().orEmpty()
                response.isSuccessful && responseBody.isNotBlank() && responseBody != "[]"
            }
        }.getOrDefault(false)
    }

    /** Later onboarding steps must never re-send stale phone/profile fields. */
    suspend fun updateOnboardingProgress(
        step: Int,
        completed: Boolean,
        interests: List<String>? = null
    ): Boolean = withContext(Dispatchers.IO) {
        val uid = getCurrentUserId() ?: return@withContext false
        val body = JSONObject()
            .put("onboarding_step", step.coerceIn(0, 4))
            .put("onboarding_completed", completed)
            .put("updated_at", nowIso())
        interests?.let { body.put("interests", JSONArray(it)) }
        executeRequest(
            newRequestBuilder("/rest/v1/profiles?id=eq.${encodeValue(uid)}", true)
                .addHeader("Prefer", "return=representation")
                .patch(body.toString().toRequestBody(jsonMediaType))
                .build()
        ).use { response ->
            val raw = response.body?.string().orEmpty().trim()
            response.isSuccessful && raw.startsWith("[") && JSONArray(raw).length() == 1
        }
    }

    /** An unavailable lookup is an error, never evidence that a username is free. */
    suspend fun isOnboardingUsernameAvailable(username: String): Boolean = withContext(Dispatchers.IO) {
        executeRequest(
            newRequestBuilder("/rest/v1/rpc/is_blink_username_available", true)
                .post(JSONObject().put("p_username", username).toString().toRequestBody(jsonMediaType))
                .build()
        ).use { response ->
            val raw = response.body?.string().orEmpty().trim()
            check(response.isSuccessful && raw in setOf("true", "false")) {
                "Unable to check username. Check your connection and retry."
            }
            raw == "true"
        }
    }

    /** Read only the authenticated owner's private birthday; failures must not look like blank data. */
    suspend fun fetchMyPrivateBirthDate(): String = withContext(Dispatchers.IO) {
        val uid = getCurrentUserId() ?: error("Not authenticated.")
        executeRequest(
            newRequestBuilder(
                "/rest/v1/profile_private_details?user_id=eq.${encodeValue(uid)}&select=birth_date&limit=1",
                true
            ).get().build()
        ).use { response ->
            val raw = response.body?.string().orEmpty()
            check(response.isSuccessful) { "Unable to load your private birthday. Please retry." }
            JSONArray(raw).optJSONObject(0)?.cleanString("birth_date").orEmpty()
        }
    }

    suspend fun updatePrivateBirthDate(birthDate: String): Boolean = withContext(Dispatchers.IO) {
        val uid = getCurrentUserId()?.takeIf { it.isNotBlank() } ?: return@withContext false
        val clean = birthDate.trim()
        if (!com.blinkng.shared.discovery.BlinkBirthdayPolicy.isValid(clean)) return@withContext false
        val body = JSONObject()
            .put("user_id", uid)
            .put("birth_date", if (clean.isBlank()) JSONObject.NULL else clean)
            .put("updated_at", nowIso())

        runCatching {
            executeRequest(
                newRequestBuilder("/rest/v1/profile_private_details?on_conflict=user_id", true)
                    .addHeader("Prefer", "resolution=merge-duplicates,return=minimal")
                    .post(body.toString().toRequestBody(jsonMediaType))
                    .build()
            ).use { response -> response.isSuccessful }
        }.getOrElse {
            Log.e(TAG, "PRIVATE_BIRTH_DATE update failed", it)
            false
        }
    }

    // ============================================================
    // PROFILE MEDIA / STORAGE
    // ============================================================

    suspend fun uploadProfileMedia(
        userId: String,
        bytes: ByteArray,
        mimeType: String,
        type: ProfileMediaType
    ): String? =
        withContext(Dispatchers.IO) {

            try {

                if (
                    userId.isBlank()
                ) {
                    Log.e(
                        TAG,
                        "STORAGE_UPLOAD rejected: empty user ID"
                    )

                    return@withContext null
                }

                if (
                    bytes.isEmpty()
                ) {
                    Log.e(
                        TAG,
                        "STORAGE_UPLOAD rejected: empty byte array"
                    )

                    return@withContext null
                }

                val extension =
                    when {

                        mimeType.contains(
                            "png",
                            ignoreCase = true
                        ) ->
                            "png"

                        mimeType.contains(
                            "webp",
                            ignoreCase = true
                        ) ->
                            "webp"

                        mimeType.contains(
                            "heic",
                            ignoreCase = true
                        ) ->
                            "heic"

                        mimeType.contains(
                            "jpeg",
                            ignoreCase = true
                        ) ->
                            "jpg"

                        else ->
                            "jpg"
                    }

                val folder =
                    when (type) {

                        ProfileMediaType.AVATAR ->
                            "users/$userId/avatar"

                        ProfileMediaType.COVER ->
                            "users/$userId/cover"
                    }

                val path =
                    "$folder/${UUID.randomUUID()}.$extension"

                val request =
                    newRequestBuilder(
                        "/storage/v1/object/profile-media/$path",
                        authenticated = true
                    )
                        .addHeader(
                            "Content-Type",
                            mimeType
                        )
                        .addHeader(
                            "x-upsert",
                            "true"
                        )
                        .post(
                            bytes.toRequestBody(
                                mimeType.toMediaType()
                            )
                        )
                        .build()

                executeRequest(request).use { response ->

                    val body =
                        response.body
                            ?.string()
                            .orEmpty()

                    if (!response.isSuccessful) {

                        Log.e(
                            TAG,
                            "STORAGE_UPLOAD failed " +
                                    "status=${response.code} " +
                                    "path=$path " +
                                    "body=$body"
                        )

                        return@withContext null
                    }

                    /*
                     * This URL works if the profile-media bucket is PUBLIC.
                     *
                     * If your bucket is private, don't expose this URL.
                     * In that case we should generate a signed URL instead.
                     */
                    val publicUrl =
                        "$baseUrl/storage/v1/object/public/profile-media/$path"

                    Log.d(
                        TAG,
                        "STORAGE_UPLOAD success path=$path"
                    )

                    publicUrl
                }

            } catch (e: Exception) {

                Log.e(
                    TAG,
                    "STORAGE_UPLOAD exception",
                    e
                )

                null
            }
        }

    // ============================================================
    // FEED
    // ============================================================


    /**
     * Fast profile timeline: don't block the owner's actual posts behind liked/saved
     * collection hydration. The latter can take several requests and may time out.
     */
    suspend fun fetchProfilePostsOnly(profileId: String): List<FeedPost> = withContext(Dispatchers.IO) {
        require(isValidUuid(profileId)) { "Profile is required." }
        if (getCurrentUserId().isNullOrBlank()) throw IllegalStateException("Not authenticated.")
        val profile = fetchProfileById(profileId)
            ?: throw IllegalStateException("Could not load post author.")
        val posts = mutableListOf<FeedPost>()
        var offset = 0
        while (true) {
            val path = "/rest/v1/feed_posts?user_id=eq.${encodeValue(profileId)}" +
                "&is_active=eq.true&select=*&order=is_pinned.desc,created_at.desc,id.desc&limit=100&offset=$offset"
            val rows = executeRequest(newRequestBuilder(path, true).get().build()).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException(parseSupabaseError(raw, "Could not load profile posts."))
                }
                JSONArray(raw.ifBlank { "[]" })
            }
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val mapped = JSONObject(row.toString()).apply {
                    put("author", profile.fullName.ifBlank { profile.username })
                    put("author_name", profile.fullName.ifBlank { profile.username })
                    put("full_name", profile.fullName.ifBlank { profile.username })
                    put("author_avatar", profile.avatarUrl)
                    put("username", profile.username)
                    put("author_username", profile.username)
                    put("is_verified", profile.activeVerificationBadge() != VerificationBadge.NONE)
                    put("verification_badge", profile.verificationBadge.name)
                    put("verification_tier", profile.verificationTier)
                    put("verification_expires_at", profile.verificationExpiresAtMillis
                        .takeIf { it > 0L }?.let { java.time.Instant.ofEpochMilli(it).toString() } ?: JSONObject.NULL)
                }
                posts += parseFeedPost(mapped)
            }
            if (rows.length() < 100) break
            offset += rows.length()
        }
        posts
    }

    /**
     * Read profile content independently of the ranked feed. Private relations always
     * use the authenticated account, and pagination has no feed-window cutoff.
     */
    suspend fun fetchProfileSurfaceContent(
        profileId: String,
        postsOverride: List<FeedPost>? = null
    ): ProfileSurfaceContent = withContext(Dispatchers.IO) {
            require(isValidUuid(profileId)) { "Profile is required." }
            val ownerId = getCurrentUserId() ?: throw IllegalStateException("Not authenticated.")
            suspend fun allRows(path: String): List<JSONObject> {
                val output = mutableListOf<JSONObject>()
                var offset = 0
                while (true) {
                    val rows = executeRequest(
                        newRequestBuilder("$path&limit=100&offset=$offset", true).get().build()
                    ).use { response ->
                        val raw = response.body?.string().orEmpty()
                        if (!response.isSuccessful) throw IllegalStateException(parseSupabaseError(raw, "Could not load profile content."))
                        JSONArray(raw.ifBlank { "[]" })
                    }
                    for (i in 0 until rows.length()) rows.optJSONObject(i)?.let(output::add)
                    if (rows.length() < 100) break
                    offset += rows.length()
                }
                return output
            }
            suspend fun relationIds(table: String): List<String> =
                allRows("/rest/v1/$table?user_id=eq.${encodeValue(ownerId)}&select=post_id&order=created_at.desc,post_id.desc")
                    .map { it.cleanString("post_id") }.filter(::isValidUuid).distinct()
            val likedIds = relationIds("post_likes")
            val savedIds = relationIds("post_bookmarks")
            val likedSet = likedIds.toSet()
            val savedSet = savedIds.toSet()
            val profiles = mutableMapOf<String, UserProfile?>()
            suspend fun mapRows(rows: List<JSONObject>): List<FeedPost> {
                val output = mutableListOf<FeedPost>()
                for (row in rows) {
                    val userId = row.cleanString("user_id")
                    if (!profiles.containsKey(userId)) profiles[userId] = fetchProfileById(userId)
                    val profile = profiles[userId] ?: continue
                    val mapped = JSONObject(row.toString()).apply {
                        put("author", profile.fullName.ifBlank { profile.username })
                        put("author_name", profile.fullName.ifBlank { profile.username })
                        put("full_name", profile.fullName.ifBlank { profile.username })
                        put("author_avatar", profile.avatarUrl)
                        put("username", profile.username)
                        put("author_username", profile.username)
                        put("is_verified", profile.activeVerificationBadge() != VerificationBadge.NONE)
                        put("verification_badge", profile.verificationBadge.name)
                        put("verification_tier", profile.verificationTier)
                        put("verification_expires_at", profile.verificationExpiresAtMillis
                            .takeIf { it > 0L }?.let { java.time.Instant.ofEpochMilli(it).toString() } ?: JSONObject.NULL)
                    }
                    val id = row.cleanString("id")
                    output += parseFeedPost(mapped).copy(isLiked = id in likedSet, isBookmarked = id in savedSet)
                }
                return output
            }
            suspend fun relationContent(ids: List<String>): List<FeedPost> {
                val rows = mutableListOf<JSONObject>()
                for (chunk in ids.chunked(100)) {
                    rows += allRows("/rest/v1/feed_posts?id=in.(${chunk.joinToString(",")})&is_active=eq.true&select=*&order=created_at.desc,id.desc")
                }
                val byId = mapRows(rows).associateBy { it.id }
                return ids.mapNotNull { byId[it] }
            }
            // Reuse the posts already displayed by the fast profile request.
            // Only fetch the optional liked/saved relations in this second pass.
            val posts = postsOverride?.map { post ->
                post.copy(isLiked = post.id in likedSet, isBookmarked = post.id in savedSet)
            } ?: mapRows(allRows("/rest/v1/feed_posts?user_id=eq.${encodeValue(profileId)}&is_active=eq.true&select=*&order=is_pinned.desc,created_at.desc,id.desc"))
            if (profileId != ownerId) return@withContext ProfileSurfaceContent(posts)
            ProfileSurfaceContent(posts, relationContent(likedIds), relationContent(savedIds))
        }

    suspend fun fetchFeedPosts(): List<FeedPost> =
        // The ranked feed RPC is accessible and already enforces discovery rules.
        // The retired unranked get_feed_page RPC currently fails on private-schema
        // permissions, so it must not be used for generic feed retrieval.
        fetchFeedPage(limit = 40, feedType = "ranked_all")

    suspend fun fetchFeedPostById(postId: String): FeedPost? = withContext(Dispatchers.IO) {
        val cleanId = postId.trim()
        if (!isValidUuid(cleanId)) return@withContext null

        if (!isAuthenticated() && !refreshToken().isNullOrBlank()) {
            refreshSession()
        }
        val uid = getCurrentUserId() ?: return@withContext null

        val source = executeRequest(
            newRequestBuilder(
                "/rest/v1/feed_posts?id=eq.${encodeValue(cleanId)}&is_active=eq.true&select=*&limit=1",
                authenticated = true
            ).get().build()
        ).use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful || raw.isBlank() || raw == "[]") return@withContext null
            JSONArray(raw).optJSONObject(0) ?: return@withContext null
        }

        val profile = fetchProfileById(source.cleanString("user_id")) ?: return@withContext null
        val mapped = JSONObject(source.toString()).apply {
            put("author", profile.fullName.ifBlank { profile.username })
            put("author_name", profile.fullName.ifBlank { profile.username })
            put("full_name", profile.fullName.ifBlank { profile.username })
            put("author_avatar", profile.avatarUrl)
            put("username", profile.username)
            put("author_username", profile.username)
            put("is_verified", profile.activeVerificationBadge() != VerificationBadge.NONE)
            put("verification_badge", profile.verificationBadge.name)
            put("verification_tier", profile.verificationTier)
            put("verification_expires_at", profile.verificationExpiresAtMillis
                .takeIf { it > 0L }?.let { java.time.Instant.ofEpochMilli(it).toString() } ?: JSONObject.NULL)
        }

        val liked = executeRequest(
            newRequestBuilder(
                "/rest/v1/post_likes?post_id=eq.${encodeValue(cleanId)}&user_id=eq.${encodeValue(uid)}&select=post_id&limit=1",
                true
            ).get().build()
        ).use { response ->
            val raw = response.body?.string().orEmpty()
            response.isSuccessful && raw.isNotBlank() && raw != "[]"
        }

        val bookmarked = executeRequest(
            newRequestBuilder(
                "/rest/v1/post_bookmarks?post_id=eq.${encodeValue(cleanId)}&user_id=eq.${encodeValue(uid)}&select=post_id&limit=1",
                true
            ).get().build()
        ).use { response ->
            val raw = response.body?.string().orEmpty()
            response.isSuccessful && raw.isNotBlank() && raw != "[]"
        }

        parseFeedPost(mapped).copy(isLiked = liked, isBookmarked = bookmarked)
    }

    /**
     * Impression analytics are best-effort and must not sit on the feed's first-paint path.
     * Dispatch through OkHttp's async queue; a temporary telemetry failure never delays posts.
     */
    private fun recordFeedImpressions(items: JSONArray, sessionId: String) {
        val postIds = JSONArray()
        val reelIds = JSONArray()
        for (index in 0 until items.length()) {
            val item = items.optJSONObject(index) ?: continue
            val id = item.optString("id")
            if (!isValidUuid(id)) continue
            if (item.optBoolean("is_reel")) reelIds.put(id) else postIds.put(id)
        }

        fun send(surface: String, ids: JSONArray) {
            if (ids.length() == 0) return
            runCatching {
                val body = JSONObject()
                    .put("p_surface", surface)
                    .put("p_post_ids", ids)
                    .put("p_session_id", sessionId)
                val request = newRequestBuilder("/rest/v1/rpc/record_feed_impressions", authenticated = true)
                    .addHeader("Content-Type", "application/json")
                    .addHeader("Cache-Control", "no-cache, no-store")
                    .post(body.toString().toRequestBody(jsonMediaType))
                    .build()
                client.newCall(request).enqueue(object : okhttp3.Callback {
                    override fun onFailure(call: okhttp3.Call, error: java.io.IOException) {
                        Log.w(TAG, "FEED_IMPRESSIONS $surface delivery failed", error)
                    }

                    override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                        response.use {
                            if (!it.isSuccessful) {
                                Log.w(TAG, "FEED_IMPRESSIONS $surface failed status=${it.code}")
                            }
                        }
                    }
                })
            }.onFailure { Log.w(TAG, "FEED_IMPRESSIONS $surface queue failed", it) }
        }

        send("feed", postIds)
        send("reels", reelIds)
    }

    private suspend fun recordHashtagSearch(rawQuery: String) {
        val tag = rawQuery.trim().removePrefix("#").lowercase(Locale.US)
        if (!tag.matches(Regex("[a-z0-9_]{2,32}"))) return
        runCatching {
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/blink_record_tag_search", authenticated = true)
                    .addHeader("Content-Type", "application/json")
                    .post(JSONObject().put("p_tag", tag).toString().toRequestBody(jsonMediaType))
                    .build()
            ).use { response ->
                if (!response.isSuccessful) Log.w(TAG, "TAG_SEARCH_EVENT failed status=${response.code}")
            }
        }
    }

    suspend fun fetchFeedPage(
        limit: Int = 30,
        beforeCreatedAt: String? = null,
        beforeId: String? = null,
        feedType: String = "posts",
        searchQuery: String? = null
    ): List<FeedPost> = withContext(Dispatchers.IO) {
        var uid = getCurrentUserId()

        // Feed rows are authenticated/RLS-protected. Recover an expired access
        // token from the persisted refresh token before requesting the feed.
        if (!isAuthenticated() && !refreshToken().isNullOrBlank()) {
            if (refreshSession()) uid = getCurrentUserId()
        }
        if (uid.isNullOrBlank()) {
            throw IllegalStateException("No authenticated Supabase session is available for the feed.")
        }

        val normalizedFeedType = feedType
            .removePrefix("ranked_")
            .lowercase(Locale.US)
            .takeIf { it == "posts" || it == "reels" || it == "following" || it == "all" }
            ?: "posts"
        val useRankedDiscovery = searchQuery.isNullOrBlank() && feedType.startsWith("ranked_")
        if (!searchQuery.isNullOrBlank() && searchQuery.trim().startsWith("#")) {
            recordHashtagSearch(searchQuery)
        }
        val postsRaw: JSONArray = if (useRankedDiscovery) {
            val isInitialPage = beforeCreatedAt.isNullOrBlank() && beforeId.isNullOrBlank()
            val cursorKey = normalizedFeedType
            val requestState = discoveryCursorMutex.withLock {
                if (isInitialPage || discoveryRequests[cursorKey] == null) {
                    discoveryRequests[cursorKey] = DiscoveryRequestState(
                        requestSeed = java.util.UUID.randomUUID().toString()
                    )
                }
                discoveryRequests.getValue(cursorKey)
            }

            val rpcBody = JSONObject().apply {
                put("p_surface", normalizedFeedType)
                put("p_limit", limit.coerceIn(1, 60))
                put("p_cursor_score", requestState.cursorScore?.let {
                    runCatching { java.math.BigDecimal(it) }.getOrNull() ?: JSONObject.NULL
                } ?: JSONObject.NULL)
                put("p_cursor_created_at", requestState.cursorCreatedAt ?: JSONObject.NULL)
                put("p_cursor_id", requestState.cursorPostId ?: JSONObject.NULL)
                put("p_as_of", requestState.asOf ?: JSONObject.NULL)
            }

            val rankedRows = executeRequest(
                newRequestBuilder(
                    "/rest/v1/rpc/get_ranked_feed_page",
                    authenticated = true
                )
                    .addHeader("Content-Type", "application/json")
                    .addHeader("Cache-Control", "no-cache, no-store")
                    .addHeader("Pragma", "no-cache")
                    .post(rpcBody.toString().toRequestBody(jsonMediaType))
                    .build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException(
                        parseSupabaseError(raw, "Ranked discovery feed fetch failed.")
                    )
                }
                JSONArray(if (raw.isBlank()) "[]" else raw)
            }

            val items = JSONArray()
            var resolvedAsOf = requestState.asOf
            var resolvedSeed = requestState.requestSeed
            var nextCursorScore: String? = null
            var nextCursorCreatedAt: String? = null
            var nextCursorPostId: String? = null
            for (index in 0 until rankedRows.length()) {
                val ranked = rankedRows.optJSONObject(index) ?: continue
                val item = ranked.optJSONObject("item") ?: continue
                items.put(item)
                ranked.cleanString("as_of").takeIf { it.isNotBlank() }?.let { resolvedAsOf = it }
                ranked.opt("ranking_score")?.takeIf { it != JSONObject.NULL }?.toString()
                    ?.takeIf { it.isNotBlank() }?.let { nextCursorScore = it }
                item.cleanString("created_at").takeIf { it.isNotBlank() }?.let { nextCursorCreatedAt = it }
                item.cleanString("id").takeIf { isValidUuid(it) }?.let { nextCursorPostId = it }
            }

            discoveryCursorMutex.withLock {
                discoveryRequests[cursorKey] = DiscoveryRequestState(
                    requestSeed = resolvedSeed,
                    asOf = resolvedAsOf,
                    cursorScore = nextCursorScore,
                    cursorCreatedAt = nextCursorCreatedAt,
                    cursorPostId = nextCursorPostId
                )
            }
            recordFeedImpressions(
                items = items,
                sessionId = requestState.requestSeed
            )
            items
        } else {
            val rpcName = if (searchQuery.isNullOrBlank()) "get_feed_page" else "search_feed_page"
            val rpcBody = JSONObject().apply {
                put("p_limit", limit.coerceIn(1, 60))
                put("p_before", beforeCreatedAt ?: JSONObject.NULL)
                put("p_before_id", beforeId ?: JSONObject.NULL)
                if (searchQuery.isNullOrBlank()) {
                    put("p_feed_type", normalizedFeedType)
                } else {
                    put("p_query", searchQuery.trim())
                }
            }

            executeRequest(
                newRequestBuilder(
                    "/rest/v1/rpc/$rpcName",
                    authenticated = true
                )
                    .addHeader("Content-Type", "application/json")
                    .post(rpcBody.toString().toRequestBody(jsonMediaType))
                    .build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException(parseSupabaseError(raw, "Feed page fetch failed."))
                }
                JSONArray(if (raw.isBlank()) "[]" else raw)
            }
        }

        val userIds = buildSet {
            for (i in 0 until postsRaw.length()) {
                postsRaw.getJSONObject(i).optString("user_id")
                    .takeIf { isValidUuid(it) }
                    ?.let { add(it) }
            }
        }
        val pageIds = (0 until postsRaw.length())
            .mapNotNull { postsRaw.optJSONObject(it)?.cleanString("id")?.takeIf(::isValidUuid) }
            .distinct()
            .take(60)
        val pageIdFilter = pageIds.joinToString(",")
        val pollIds = buildSet {
            for (i in 0 until postsRaw.length()) {
                postsRaw.getJSONObject(i).cleanString("poll_id")
                    .takeIf { isValidUuid(it) }
                    ?.let { add(it) }
            }
        }

        // All page-scoped hydration reads are independent once the ranked rows
        // arrive. Run them together rather than serially blocking the first paint.
        val pageHydration = coroutineScope {
            val profilesRequest = async(Dispatchers.IO) {
                val profiles = mutableMapOf<String, JSONObject>()
                if (userIds.isNotEmpty()) {
                    // Profiles contain email, phone and other private data. Always use the
                    // server's redacted author projection, never raw rows of other users.
                    val authorBody = JSONObject().put("p_ids", JSONArray(userIds.toList()))
                    suspend fun fetchAuthorProjection(rpc: String): JSONArray? {
                        val request = newRequestBuilder("/rest/v1/rpc/$rpc", true)
                            .post(authorBody.toString().toRequestBody(jsonMediaType))
                            .build()
                        return executeRequest(request).use { response ->
                            val raw = response.body?.string().orEmpty()
                            if (!response.isSuccessful) {
                                Log.w(TAG, "Author projection $rpc unavailable status=${response.code}")
                                null
                            } else JSONArray(raw.ifBlank { "[]" })
                        }
                    }
                    val authorRows = fetchAuthorProjection("get_public_profiles_with_verification_by_ids")
                        ?: fetchAuthorProjection("get_public_profiles_by_ids")
                        ?: throw IllegalStateException("Could not securely load post authors.")
                    for (i in 0 until authorRows.length()) {
                        val author = authorRows.getJSONObject(i)
                        profiles[author.optString("id")] = author
                    }
                }
                profiles
            }

            val likedRequest = async(Dispatchers.IO) {
                if (pageIds.isEmpty()) return@async emptySet<String>()
                executeRequest(
                    newRequestBuilder(
                        "/rest/v1/post_likes?select=post_id&user_id=eq.${encodeValue(uid)}&post_id=in.(${pageIdFilter})&limit=${pageIds.size}",
                        true
                    ).get().build()
                ).use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (response.isSuccessful && raw.isNotBlank() && raw != "[]") {
                        val rows = JSONArray(raw)
                        buildSet {
                            for (i in 0 until rows.length()) {
                                rows.optJSONObject(i)?.cleanString("post_id")
                                    ?.takeIf { it.isNotBlank() }
                                    ?.let(::add)
                            }
                        }
                    } else emptySet()
                }
            }

            val bookmarkRequest = async(Dispatchers.IO) {
                if (pageIds.isEmpty()) return@async emptySet<String>()
                executeRequest(
                    newRequestBuilder(
                        "/rest/v1/post_bookmarks?select=post_id&user_id=eq.${encodeValue(uid)}&post_id=in.(${pageIdFilter})&limit=${pageIds.size}",
                        true
                    ).get().build()
                ).use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (response.isSuccessful && raw.isNotBlank() && raw != "[]") {
                        val rows = JSONArray(raw)
                        buildSet {
                            for (i in 0 until rows.length()) {
                                rows.optJSONObject(i)?.cleanString("post_id")
                                    ?.takeIf { it.isNotBlank() }
                                    ?.let(::add)
                            }
                        }
                    } else emptySet()
                }
            }

            val saveCountsRequest = async(Dispatchers.IO) {
                runCatching {
                    if (pageIds.isEmpty()) {
                        emptyMap()
                    } else {
                        val request = newRequestBuilder(
                            "/rest/v1/rpc/get_visible_post_save_counts",
                            authenticated = true
                        ).post(
                            JSONObject().put("p_post_ids", JSONArray(pageIds))
                                .toString().toRequestBody(jsonMediaType)
                        ).build()
                        executeRequest(request).use { response ->
                            val body = response.body?.string().orEmpty()
                            if (!response.isSuccessful) {
                                throw IllegalStateException("Save count endpoint unavailable.")
                            }
                            val rows = JSONArray(body.ifBlank { "[]" })
                            buildMap {
                                for (i in 0 until rows.length()) {
                                    val row = rows.optJSONObject(i) ?: continue
                                    val postId = row.cleanString("post_id")
                                    if (postId in pageIds) {
                                        put(
                                            postId,
                                            row.optLong("save_count", 0L)
                                                .coerceAtLeast(0L)
                                                .coerceAtMost(Int.MAX_VALUE.toLong())
                                                .toInt()
                                        )
                                    }
                                }
                            }
                        }
                    }
                }.getOrNull()
            }

            val pollDataRequest = async(Dispatchers.IO) {
                if (pollIds.isEmpty()) return@async emptyMap<String, JSONObject>()
                coroutineScope {
                    val pollFilter = pollIds.joinToString(",")
                    val pollRowsRequest = async {
                        executeRequest(
                            newRequestBuilder(
                                "/rest/v1/polls?id=in.(${pollFilter})&select=id,question,expires_at,allows_multiple",
                                true
                            ).get().build()
                        ).use { response ->
                            val raw = response.body?.string().orEmpty()
                            if (response.isSuccessful) JSONArray(raw.ifBlank { "[]" }) else JSONArray()
                        }
                    }
                    val optionRowsRequest = async {
                        executeRequest(
                            newRequestBuilder(
                                "/rest/v1/poll_options?poll_id=in.(${pollFilter})&select=id,poll_id,option_text,position,vote_count&order=position.asc",
                                true
                            ).get().build()
                        ).use { response ->
                            val raw = response.body?.string().orEmpty()
                            if (response.isSuccessful) JSONArray(raw.ifBlank { "[]" }) else JSONArray()
                        }
                    }
                    val myVotesRequest = async {
                        executeRequest(
                            newRequestBuilder(
                                "/rest/v1/poll_votes?poll_id=in.(${pollFilter})&user_id=eq.${encodeValue(uid)}&select=poll_id,option_id",
                                true
                            ).get().build()
                        ).use { response ->
                            val raw = response.body?.string().orEmpty()
                            if (response.isSuccessful) JSONArray(raw.ifBlank { "[]" }) else JSONArray()
                        }
                    }
                    val pollRows = pollRowsRequest.await()
                    val optionRows = optionRowsRequest.await()
                    val myVotes = myVotesRequest.await()

                    val votedOptionByPoll = mutableMapOf<String, String>()
                    for (i in 0 until myVotes.length()) {
                        val vote = myVotes.optJSONObject(i) ?: continue
                        val pollId = vote.cleanString("poll_id")
                        val optionId = vote.cleanString("option_id")
                        if (pollId.isNotBlank() && optionId.isNotBlank()) {
                            votedOptionByPoll[pollId] = optionId
                        }
                    }

                    val optionsByPoll = mutableMapOf<String, MutableList<JSONObject>>()
                    for (i in 0 until optionRows.length()) {
                        val option = optionRows.optJSONObject(i) ?: continue
                        val pollId = option.cleanString("poll_id")
                        if (pollId.isBlank()) continue
                        optionsByPoll.getOrPut(pollId) { mutableListOf() }.add(option)
                    }

                    buildMap {
                        for (i in 0 until pollRows.length()) {
                            val pollRow = pollRows.optJSONObject(i) ?: continue
                            val pollId = pollRow.cleanString("id")
                            if (pollId.isBlank()) continue
                            val options = JSONArray()
                            var totalVotes = 0
                            optionsByPoll[pollId].orEmpty().forEach { option ->
                                val votes = option.optInt("vote_count", 0)
                                totalVotes += votes
                                options.put(
                                    JSONObject().apply {
                                        put("id", option.cleanString("id"))
                                        put("text", option.cleanString("option_text"))
                                        put("votes", votes)
                                        put(
                                            "is_voted_by_me",
                                            votedOptionByPoll[pollId] == option.cleanString("id")
                                        )
                                    }
                                )
                            }
                            put(pollId, JSONObject().apply {
                                put("question", pollRow.cleanString("question"))
                                put("expires_at", pollRow.cleanString("expires_at"))
                                put("allows_multiple", pollRow.optBoolean("allows_multiple", false))
                                put("options", options)
                                put("total_votes", totalVotes)
                                put("has_voted", votedOptionByPoll.containsKey(pollId))
                            })
                        }
                    }
                }
            }

            FeedPageHydration(
                profiles = profilesRequest.await(),
                liked = likedRequest.await(),
                bookmarked = bookmarkRequest.await(),
                saveCounts = saveCountsRequest.await(),
                pollDataById = pollDataRequest.await()
            )
        }
        val profiles = pageHydration.profiles
        val liked = pageHydration.liked
        val bookmarked = pageHydration.bookmarked
        val saveCounts = pageHydration.saveCounts
        val pollDataById = pageHydration.pollDataById

        buildList {
            for (i in 0 until postsRaw.length()) {
                val source = postsRaw.getJSONObject(i)
                val profile = profiles[source.cleanString("user_id")] ?: continue
                val username = profile.cleanString("username")
                if (username.isBlank() || username.equals("null", true)) continue

                val fullName = profile.cleanString("full_name").ifBlank { username }
                val mapped = JSONObject(source.toString()).apply {
                    put("author", fullName)
                    put("author_name", fullName)
                    put("full_name", fullName)
                    put("author_avatar", profile.cleanString("avatar_url"))
                    put("username", username)
                    put("author_username", username)
                    // Unknown count is null until its safely aggregated backend is available.
                    put("saves_count", saveCounts?.get(source.cleanString("id")) ?: if (saveCounts != null) 0 else JSONObject.NULL)
                    put("is_verified", profile.optBoolean("is_verified"))
                    put("verification_badge", profile.cleanString("verification_badge"))
                    put("verification_tier", profile.cleanString("verification_tier"))
                    put("author_verification_tier", profile.cleanString("verification_tier"))
                    put("verification_expires_at", profile.cleanString("verification_expires_at"))
                    put("author_verification_expires_at", profile.cleanString("verification_expires_at"))
                    source.cleanString("poll_id")
                        .takeIf { it.isNotBlank() }
                        ?.let { pollId ->
                            pollDataById[pollId]?.let { put("poll_data", it) }
                        }
                }

                add(
                    parseFeedPost(mapped).copy(
                        isLiked = liked.contains(source.cleanString("id")),
                        isBookmarked = bookmarked.contains(source.cleanString("id"))
                    )
                )
            }
        }
    }

    /**
     * Creates a feed post using the authenticated Supabase user's ID.
     */
    suspend fun createFeedPost(
        author: String, authorAvatar: String, facultyTag: String, text: String, imageUrl: String?, videoUrl: String? = null,
        tags: List<String> = emptyList(), mentions: List<String> = emptyList(), poll: PostPoll? = null, isReel: Boolean = false,
        audience: String = "Everyone", category: String = "Campus Life", location: String? = null, linkUrl: String? = null,
        allowComments: Boolean = true, hideLikes: Boolean = false, isPinned: Boolean = false, isDisappearing: Boolean = false,
        audioTitle: String? = null, altText: String? = null, textStyle: String? = null,
        clientRequestId: String? = null
    ): FeedPost? = withContext(Dispatchers.IO) {
        try {
            require(!com.blinkng.shared.BlinkPostGrowthTips.disallowedFeedCategory(category)) {
                "Item sales belong in BLINK Market."
            }
            // The live feed_posts SELECT policy exposes active rows regardless of
            // audience. Never silently store "Only me" as a publicly readable post.
            require(!audience.equals("Only me", ignoreCase = true)) {
                "Only me posts are unavailable until protected server access is verified."
            }
            val uid = getCurrentUserId() ?: throw IllegalStateException("Not authenticated.")
            val cleanClientRequestId = clientRequestId
                ?.trim()
                ?.takeIf { isValidUuid(it) }

            suspend fun existingRowByRequestId(requestId: String): JSONObject? {
                val path = "/rest/v1/feed_posts" +
                    "?select=*&id=eq.$requestId&user_id=eq.$uid&limit=1"
                return executeRequest(newRequestBuilder(path, true).get().build()).use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (!response.isSuccessful || raw.isBlank() || raw == "[]") {
                        null
                    } else {
                        runCatching { JSONArray(raw).getJSONObject(0) }.getOrNull()
                    }
                }
            }

            suspend fun existingPollId(postId: String): String? {
                val path = "/rest/v1/polls?select=id&post_id=eq.$postId&limit=1"
                return executeRequest(newRequestBuilder(path, true).get().build()).use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (!response.isSuccessful || raw.isBlank() || raw == "[]") {
                        null
                    } else {
                        runCatching { JSONArray(raw).getJSONObject(0).optString("id") }
                            .getOrNull()
                            ?.takeIf { isValidUuid(it) }
                    }
                }
            }

            suspend fun existingPollOptions(pollId: String): Set<String> {
                val path = "/rest/v1/poll_options?select=option_text&poll_id=eq.$pollId"
                return executeRequest(newRequestBuilder(path, true).get().build()).use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (!response.isSuccessful || raw.isBlank() || raw == "[]") {
                        emptySet()
                    } else {
                        runCatching {
                            val array = JSONArray(raw)
                            buildSet {
                                for (index in 0 until array.length()) {
                                    array.optJSONObject(index)
                                        ?.optString("option_text")
                                        ?.trim()
                                        ?.takeIf { it.isNotBlank() }
                                        ?.lowercase(Locale.US)
                                        ?.let(::add)
                                }
                            }
                        }.getOrDefault(emptySet())
                    }
                }
            }

            val existingCreatedRow = if (cleanClientRequestId != null) {
                existingRowByRequestId(cleanClientRequestId)
            } else {
                null
            }

            val mentionIds = JSONArray()
            for (mention in mentions) {
                val mid = if (isValidUuid(mention)) mention else fetchProfileByUsername(mention.removePrefix("@"))?.id
                if (!mid.isNullOrBlank() && isValidUuid(mid)) mentionIds.put(mid)
            }
            val imageUrls = buildList {
                val raw = imageUrl?.trim().orEmpty()
                if (raw.isNotBlank()) {
                    if (raw.startsWith("[")) {
                        runCatching {
                            val array = JSONArray(raw)
                            for (index in 0 until array.length()) {
                                array.optString(index)
                                    .trim()
                                    .takeIf { it.isNotBlank() }
                                    ?.let { add(it) }
                            }
                        }.onFailure {
                            add(raw)
                        }
                    } else {
                        add(raw)
                    }
                }
            }

            val cleanVideoUrl = videoUrl?.trim()
                ?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
            val effectiveIsReel = !cleanVideoUrl.isNullOrBlank()

            val body = JSONObject().apply {
                put("user_id", uid)
                cleanClientRequestId?.let { put("id", it) }
                put(
                    "type",
                    when {
                        effectiveIsReel -> "reel"
                        imageUrls.isNotEmpty() -> "photo"
                        poll != null -> "poll"
                        else -> "text"
                    }
                )
                put("faculty", facultyTag.trim())
                put("text", text.trim())
                if (imageUrls.isNotEmpty()) {
                    put("image_url", imageUrls.first())
                    put("images", JSONArray(imageUrls))
                }
                cleanVideoUrl?.let { put("video_url", it) }
                put("tags", JSONArray(tags.filter { it.isNotBlank() }))
                put("mentions", mentionIds)
                put("is_reel", effectiveIsReel)
                put("audience", audience)
                put("category", category)
                location?.takeIf { it.isNotBlank() }?.let { put("location", it) }
                linkUrl?.takeIf { it.isNotBlank() }?.let { put("link_url", it) }
                put("allow_comments", allowComments)
                put("hide_likes", hideLikes)
                put("is_pinned", isPinned)
                put("is_disappearing", isDisappearing)
                audioTitle?.takeIf { it.isNotBlank() }?.let { put("audio_title", it) }
                altText?.takeIf { it.isNotBlank() }?.let { put("alt_text", it) }
                textStyle?.takeIf { it.isNotBlank() }?.let { style ->
                    put("gradient", JSONObject().put("key", style.trim().lowercase(Locale.US)))
                }
            }
            val created = existingCreatedRow ?: executeRequest(
                newRequestBuilder("/rest/v1/feed_posts", true)
                    .addHeader("Prefer", "return=representation")
                    .post(body.toString().toRequestBody(jsonMediaType))
                    .build()
            ).use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful || raw.isBlank() || raw == "[]") {
                    if (resp.code == 409 && cleanClientRequestId != null) {
                        existingRowByRequestId(cleanClientRequestId)?.let { existing ->
                            return@use existing
                        }
                    }
                    throw IllegalStateException(parseSupabaseError(raw, "Could not create post."))
                }
                JSONArray(raw).getJSONObject(0)
            }
            val postId = created.optString("id").takeIf { isValidUuid(it) } ?: throw IllegalStateException("Invalid post ID returned by Supabase.")
            if (poll != null) {
                val alreadyAttachedPollId = created.optString("poll_id")
                    .takeIf { isValidUuid(it) }

                val pollId = alreadyAttachedPollId
                    ?: existingPollId(postId)
                    ?: run {
                        val p = JSONObject().apply {
                            put("post_id", postId)
                            put("question", poll.question)
                            put("allows_multiple", false)
                            poll.expiresAtMillis?.let { expiry ->
                                require(expiry > System.currentTimeMillis()) { "Poll must expire in the future." }
                                put("expires_at", java.time.Instant.ofEpochMilli(expiry).toString())
                            }
                        }
                        executeRequest(
                            newRequestBuilder("/rest/v1/polls", true)
                                .addHeader("Prefer", "return=representation")
                                .post(p.toString().toRequestBody(jsonMediaType))
                                .build()
                        ).use { resp ->
                            val raw = resp.body?.string().orEmpty()
                            if (!resp.isSuccessful || raw.isBlank() || raw == "[]") {
                                throw IllegalStateException(
                                    parseSupabaseError(raw, "Could not create poll.")
                                )
                            }
                            JSONArray(raw).getJSONObject(0).optString("id")
                        }
                    }

                if (!isValidUuid(pollId)) {
                    throw IllegalStateException("Invalid poll ID returned by Supabase.")
                }

                val existingOptions = existingPollOptions(pollId).toMutableSet()
                for ((index, option) in poll.options.withIndex()) {
                    val cleanOption = option.text.trim()
                    val optionKey = cleanOption.lowercase(Locale.US)
                    if (cleanOption.isBlank() || optionKey in existingOptions) continue

                    val o = JSONObject().apply {
                        put("poll_id", pollId)
                        put("option_text", cleanOption)
                        put("position", index)
                    }
                    executeRequest(
                        newRequestBuilder("/rest/v1/poll_options", true)
                            .post(o.toString().toRequestBody(jsonMediaType))
                            .build()
                    ).use { resp ->
                        if (!resp.isSuccessful) {
                            throw IllegalStateException(
                                parseSupabaseError(
                                    resp.body?.string().orEmpty(),
                                    "Could not create poll option."
                                )
                            )
                        }
                    }
                    existingOptions += optionKey
                }

                if (alreadyAttachedPollId == null) {
                    executeRequest(
                        newRequestBuilder("/rest/v1/feed_posts?id=eq.$postId", true)
                            .patch(
                                JSONObject()
                                    .put("poll_id", pollId)
                                    .toString()
                                    .toRequestBody(jsonMediaType)
                            )
                            .build()
                    ).use { resp ->
                        if (!resp.isSuccessful) {
                            throw IllegalStateException(
                                parseSupabaseError(
                                    resp.body?.string().orEmpty(),
                                    "Could not attach poll."
                                )
                            )
                        }
                    }
                }
            }
            // A 201 + returned post row is a successful publish. Never re-fetch
            // the entire feed here: an unrelated feed/RPC timeout was incorrectly
            // reported as "The server did not save the post" after a real insert.
            val publishedRow = JSONObject(created.toString()).apply {
                put("author", author)
                put("author_name", author)
                put("full_name", author)
                put("username", author)
                put("author_username", author)
                put("author_avatar", authorAvatar)
            }
            parseFeedPost(publishedRow)
        } catch (e: Exception) { Log.e(TAG, "POST_CREATE exception", e); null }
    }
suspend fun uploadPostMedia(
        userId: String,
        bytes: ByteArray,
        mimeType: String,
        isVideo: Boolean
    ): String? =
        withContext(Dispatchers.IO) {

            try {

                if (
                    userId.isBlank() ||
                    bytes.isEmpty()
                ) {
                    return@withContext null
                }

                val extension =
                    when {

                        mimeType.contains(
                            "mp4",
                            true
                        ) ->
                            "mp4"

                        mimeType.contains(
                            "webm",
                            true
                        ) ->
                            "webm"

                        mimeType.contains(
                            "png",
                            true
                        ) ->
                            "png"

                        mimeType.contains(
                            "webp",
                            true
                        ) ->
                            "webp"

                        else ->
                            if (isVideo)
                                "mp4"
                            else
                                "jpg"
                    }

                val folder =
                    if (isVideo) {
                        "users/$userId/posts/videos"
                    } else {
                        "users/$userId/posts/images"
                    }

                val path =
                    "$folder/${UUID.randomUUID()}.$extension"

                val request =
                    newRequestBuilder(
                        "/storage/v1/object/post-media/$path",
                        authenticated = true
                    )
                        .addHeader(
                            "Content-Type",
                            mimeType
                        )
                        .addHeader(
                            "x-upsert",
                            "true"
                        )
                        .post(
                            bytes.toRequestBody(
                                mimeType.toMediaType()
                            )
                        )
                        .build()

                executeRequest(request).use { response ->

                    val body =
                        response.body
                            ?.string()
                            .orEmpty()

                    if (!response.isSuccessful) {

                        Log.e(
                            TAG,
                            "POST_MEDIA_UPLOAD failed " +
                                    "status=${response.code} " +
                                    "body=$body"
                        )

                        return@withContext null
                    }

                    "$baseUrl/storage/v1/object/public/post-media/$path"
                }

            } catch (e: Exception) {

                Log.e(
                    TAG,
                    "POST_MEDIA_UPLOAD exception",
                    e
                )

                null
            }
        }


    suspend fun uploadPostMediaUri(
        userId: String,
        uriString: String,
        mimeType: String,
        isVideo: Boolean,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): String? = withContext(Dispatchers.IO) {
        val context = appContext ?: return@withContext null
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return@withContext null
        val length = contentLength(context, uri)
        if (userId.isBlank() || length == 0L) return@withContext null

        if (length > 6L * 1024L * 1024L) {
            uploadPostMediaResumable(
                context = context,
                userId = userId,
                uri = uri,
                mimeType = mimeType,
                isVideo = isVideo,
                contentLength = length,
                onProgress = onProgress
            )
        } else {
            uploadPostMediaStreaming(
                context = context,
                userId = userId,
                uri = uri,
                mimeType = mimeType,
                isVideo = isVideo,
                contentLength = length,
                onProgress = onProgress
            )
        }
    }

    private fun contentLength(context: Context, uri: Uri): Long {
        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { descriptor ->
            if (descriptor.length >= 0L) return descriptor.length
        }
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(0) else -1L
            } ?: -1L
        }.getOrDefault(-1L)
    }

    private fun postMediaTarget(userId: String, mimeType: String, isVideo: Boolean): Pair<String, String> {
        val extension = when {
            mimeType.contains("mp4", true) -> "mp4"
            mimeType.contains("webm", true) -> "webm"
            mimeType.contains("png", true) -> "png"
            mimeType.contains("webp", true) -> "webp"
            mimeType.contains("gif", true) -> "gif"
            else -> if (isVideo) "mp4" else "jpg"
        }
        val folder = if (isVideo) "users/$userId/posts/videos" else "users/$userId/posts/images"
        val path = "$folder/" + UUID.randomUUID() + "." + extension
        return path to "$baseUrl/storage/v1/object/public/post-media/$path"
    }

    private suspend fun uploadPostMediaStreaming(
        context: Context,
        userId: String,
        uri: Uri,
        mimeType: String,
        isVideo: Boolean,
        contentLength: Long,
        onProgress: (Long, Long) -> Unit
    ): String? {
        val (path, publicUrl) = postMediaTarget(userId, mimeType, isVideo)
        val body = object : RequestBody() {
            override fun contentType() = mimeType.toMediaType()
            override fun contentLength(): Long = contentLength
            override fun writeTo(sink: BufferedSink) {
                val input = context.contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("Could not open selected media.")
                input.use {
                    val buffer = ByteArray(64 * 1024)
                    var uploaded = 0L
                    while (true) {
                        val read = it.read(buffer)
                        if (read < 0) break
                        if (read > 0) {
                            sink.write(buffer, 0, read)
                            uploaded += read
                            if (contentLength > 0L) {
                                onProgress(uploaded.coerceAtMost(contentLength), contentLength)
                            }
                        }
                    }
                }
            }
        }
        val request = newRequestBuilder(
            "/storage/v1/object/post-media/$path",
            authenticated = true
        )
            .addHeader("Content-Type", mimeType)
            .post(body)
            .build()

        return executeRequest(request).use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                Log.e(TAG, "POST_MEDIA_STREAM_UPLOAD failed status=" + response.code + " body=" + raw)
                null
            } else {
                publicUrl
            }
        }
    }

    private suspend fun uploadPostMediaResumable(
        context: Context,
        userId: String,
        uri: Uri,
        mimeType: String,
        isVideo: Boolean,
        contentLength: Long,
        onProgress: (Long, Long) -> Unit
    ): String? {
        if (contentLength <= 0L) {
            return uploadPostMediaStreaming(
                context,
                userId,
                uri,
                mimeType,
                isVideo,
                contentLength,
                onProgress
            )
        }

        val token = accessToken() ?: return null
        val (path, publicUrl) = postMediaTarget(userId, mimeType, isVideo)
        val storageBase = baseUrl
            .replace(".supabase.co", ".storage.supabase.co")
            .trimEnd('/')
        val endpoint = "$storageBase/storage/v1/upload/resumable"

        fun metadata(value: String): String =
            Base64.encodeToString(value.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)

        val createRequest = Request.Builder()
            .url(endpoint)
            .addHeader("apikey", anonKey)
            .addHeader("Authorization", "Bearer $token")
            .addHeader("Tus-Resumable", "1.0.0")
            .addHeader("Upload-Length", contentLength.toString())
            .addHeader(
                "Upload-Metadata",
                "bucketName " + metadata("post-media") + "," +
                    "objectName " + metadata(path) + "," +
                    "contentType " + metadata(mimeType) + "," +
                    "cacheControl " + metadata("3600")
            )
            .post(ByteArray(0).toRequestBody(null))
            .build()

        val location = executeRequest(createRequest).use { response ->
            if (!response.isSuccessful) {
                Log.e(
                    TAG,
                    "POST_MEDIA_TUS_CREATE failed status=" + response.code +
                        " body=" + response.body?.string().orEmpty()
                )
                return null
            }
            response.header("Location")?.takeIf { it.isNotBlank() } ?: return null
        }
        val uploadUrl = if (location.startsWith("http://") || location.startsWith("https://")) {
            location
        } else {
            storageBase + "/" + location.trimStart('/')
        }

        val chunkSize = 6 * 1024 * 1024
        val input = context.contentResolver.openInputStream(uri) ?: return null
        input.use { stream ->
            var offset = 0L
            val buffer = ByteArray(chunkSize)
            while (offset < contentLength) {
                val wanted = minOf(chunkSize.toLong(), contentLength - offset).toInt()
                var count = 0
                while (count < wanted) {
                    val read = stream.read(buffer, count, wanted - count)
                    if (read < 0) break
                    count += read
                }
                if (count <= 0) return null

                val patch = Request.Builder()
                    .url(uploadUrl)
                    .addHeader("apikey", anonKey)
                    .addHeader("Authorization", "Bearer $token")
                    .addHeader("Tus-Resumable", "1.0.0")
                    .addHeader("Upload-Offset", offset.toString())
                    .addHeader("Content-Type", "application/offset+octet-stream")
                    .patch(
                        buffer.copyOf(count)
                            .toRequestBody("application/offset+octet-stream".toMediaType())
                    )
                    .build()

                // A lost PATCH acknowledgement must not duplicate bytes or skip
                // part of a Reel. Ask TUS for the server's authoritative offset.
                val expected = offset + count
                var acknowledged = false
                for (attempt in 0 until 3) {
                    val resultOffset = try {
                        executeRequest(patch).use { response ->
                            if (response.isSuccessful) {
                                response.header("Upload-Offset")?.toLongOrNull()
                            } else null
                        }
                    } catch (_: java.io.IOException) { null }
                    if (resultOffset == expected) {
                        acknowledged = true
                        break
                    }

                    val serverOffset = try {
                        val head = Request.Builder()
                            .url(uploadUrl)
                            .addHeader("apikey", anonKey)
                            .addHeader("Authorization", "Bearer $token")
                            .addHeader("Tus-Resumable", "1.0.0")
                            .head()
                            .build()
                        executeRequest(head).use { response ->
                            if (response.isSuccessful) {
                                response.header("Upload-Offset")?.toLongOrNull()
                            } else null
                        }
                    } catch (_: java.io.IOException) { null }
                    if (serverOffset == expected) {
                        acknowledged = true
                        break
                    }
                    // Only resend when the entire chunk is still unacknowledged.
                    if (serverOffset != offset && serverOffset != null) return null
                    if (attempt < 2) kotlinx.coroutines.delay(250L * (attempt + 1))
                }
                if (!acknowledged) return null
                offset = expected
                onProgress(offset, contentLength)
            }
        }
        return publicUrl
    }

    // ============================================================
    // POST VIEW
    // ============================================================

    suspend fun recordPostView(
        postId: String,
        viewerUsername: String
    ): Int =
        withContext(Dispatchers.IO) {

            try {

                val json =
                    JSONObject().apply {

                        put(
                            "p_post_id",
                            postId
                        )

                        put(
                            "p_viewer_username",
                            viewerUsername
                        )
                    }

                val request =
                    newRequestBuilder(
                        "/rest/v1/rpc/record_post_view",
                        authenticated = true
                    )
                        .post(
                            json.toString()
                                .toRequestBody(
                                    jsonMediaType
                                )
                        )
                        .build()

                executeRequest(request).use { response ->

                    val body =
                        response.body
                            ?.string()
                            .orEmpty()

                    if (!response.isSuccessful) {

                        Log.e(
                            TAG,
                            "POST_VIEW failed " +
                                    "status=${response.code} " +
                                    "body=$body"
                        )

                        return@withContext 0
                    }

                    body.toIntOrNull()
                        ?: 1
                }

            } catch (e: Exception) {

                Log.e(
                    TAG,
                    "POST_VIEW exception",
                    e
                )

                0
            }
        }

    // ============================================================
    // POST LIKES & DELETION
    // ============================================================

    /**
     * Persists a post like/unlike action to both post_likes table (for user-specific state)
     * and updates like_count in feed_posts table using authenticated JWT headers.
     */
    
    suspend fun togglePostRepost(postId: String): Pair<Boolean, Int>? = withContext(Dispatchers.IO) {
        try {
            if (!isValidUuid(postId)) return@withContext null
            val body = JSONObject().apply { put("p_post_id", postId) }
            val raw = executeRequest(
                newRequestBuilder("/rest/v1/rpc/toggle_post_repost", true)
                    .addHeader("Content-Type", "application/json")
                    .post(body.toString().toRequestBody(jsonMediaType))
                    .build()
            ).use { resp ->
                val responseBody = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException(parseSupabaseError(responseBody, "Repost update failed."))
                }
                responseBody
            }
            val obj = JSONObject(raw.ifBlank { "{}" })
            obj.optBoolean("reposted", false) to obj.optInt("repostCount", 0)
        } catch (e: Exception) {
            Log.e(TAG, "togglePostRepost failed", e)
            null
        }
    }

    suspend fun togglePostBookmark(postId: String, bookmarked: Boolean): Boolean = withContext(Dispatchers.IO) {
        val uid=getCurrentUserId() ?: throw IllegalStateException("Not authenticated.")
        val request=if(bookmarked) newRequestBuilder("/rest/v1/post_bookmarks",true).addHeader("Prefer","resolution=merge-duplicates").post(JSONObject().apply{put("post_id",postId);put("user_id",uid)}.toString().toRequestBody(jsonMediaType)).build()
        else newRequestBuilder("/rest/v1/post_bookmarks?post_id=eq.${encodeValue(postId)}&user_id=eq.${encodeValue(uid)}",true).delete().build()
        executeRequest(request).use{resp->val raw=resp.body?.string().orEmpty();if(!resp.isSuccessful)throw IllegalStateException(parseSupabaseError(raw,"Bookmark update failed."));true}
    }
    suspend fun togglePostLike(postId: String, liked: Boolean, newLikeCount: Int): Boolean = withContext(Dispatchers.IO) {
        val uid=getCurrentUserId() ?: throw IllegalStateException("Not authenticated.")
        val request=if(liked) newRequestBuilder("/rest/v1/post_likes",true).addHeader("Prefer","resolution=merge-duplicates").post(JSONObject().apply{put("post_id",postId);put("user_id",uid)}.toString().toRequestBody(jsonMediaType)).build()
        else newRequestBuilder("/rest/v1/post_likes?post_id=eq.${encodeValue(postId)}&user_id=eq.${encodeValue(uid)}",true).delete().build()
        executeRequest(request).use{resp->val raw=resp.body?.string().orEmpty();if(!resp.isSuccessful)throw IllegalStateException(parseSupabaseError(raw,"Like update failed."))}
        executeRequest(newRequestBuilder("/rest/v1/feed_posts?id=eq.${encodeValue(postId)}&select=like_count",true).get().build()).use{resp->val raw=resp.body?.string().orEmpty();if(!resp.isSuccessful)throw IllegalStateException(parseSupabaseError(raw,"Like count refresh failed."))}
        true
    }

    suspend fun deleteFeedPost(postId: String): Boolean = withContext(Dispatchers.IO) {
        val uid = getCurrentUserId() ?: throw IllegalStateException("Not authenticated.")
        executeRequest(
            newRequestBuilder(
                "/rest/v1/feed_posts?id=eq.${encodeValue(postId)}&user_id=eq.${encodeValue(uid)}&select=id",
                true
            )
                .addHeader("Prefer", "return=representation")
                .delete()
                .build()
        ).use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException(parseSupabaseError(raw, "Post deletion failed."))
            }
            val deleted = runCatching { JSONArray(if (raw.isBlank()) "[]" else raw) }
                .getOrElse { JSONArray() }
            deleted.length() > 0
        }
    }


    // ============================================================

    // ============================================================
    // POLL & STORY HELPERS
    // ============================================================

    private suspend fun fetchUserStoryViews(username: String): Set<String> = withContext(Dispatchers.IO) {
        try {
            val req = newRequestBuilder(
                "/rest/v1/story_views?user_id=eq.${encodeValue(getCurrentUserId().orEmpty())}&select=story_id",
                authenticated = true
            ).get().build()
            executeRequest(req).use { resp ->
                if (!resp.isSuccessful) return@withContext emptySet()
                val body = resp.body?.string().orEmpty()
                if (body.isBlank() || body == "[]") return@withContext emptySet()
                val arr = JSONArray(body)
                val set = mutableSetOf<String>()
                for (i in 0 until arr.length()) {
                    val sid = arr.optJSONObject(i)?.optString("story_id", "")
                    if (!sid.isNullOrBlank()) set.add(sid)
                }
                set
            }
        } catch (e: Exception) {
            emptySet()
        }
    }

    private suspend fun fetchUserStoryLikes(username: String): Set<String> = withContext(Dispatchers.IO) {
        try {
            val req = newRequestBuilder(
                "/rest/v1/story_likes?user_id=eq.${getCurrentUserId()}&select=story_id",
                authenticated = true
            ).get().build()
            executeRequest(req).use { resp ->
                if (!resp.isSuccessful) return@withContext emptySet()
                val body = resp.body?.string().orEmpty()
                if (body.isBlank() || body == "[]") return@withContext emptySet()
                val arr = JSONArray(body)
                val set = mutableSetOf<String>()
                for (i in 0 until arr.length()) {
                    val sid = arr.optJSONObject(i)?.optString("story_id", "")
                    if (!sid.isNullOrBlank()) set.add(sid)
                }
                set
            }
        } catch (e: Exception) {
            emptySet()
        }
    }

    private suspend fun fetchUserPollVotes(username: String): Map<String, String> = withContext(Dispatchers.IO) {
        try {
            val req = newRequestBuilder(
                "/rest/v1/poll_votes?username=eq.${URLEncoder.encode(username, "UTF-8")}&select=post_id,option_id",
                authenticated = true
            ).get().build()
            executeRequest(req).use { resp ->
                if (!resp.isSuccessful) return@withContext emptyMap()
                val body = resp.body?.string().orEmpty()
                if (body.isBlank() || body == "[]") return@withContext emptyMap()
                val arr = JSONArray(body)
                val map = mutableMapOf<String, String>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val pid = obj.optString("post_id", "")
                    val optId = obj.optString("option_id", "")
                    if (pid.isNotBlank() && optId.isNotBlank()) {
                        map[pid] = optId
                    }
                }
                map
            }
        } catch (e: Exception) {
            emptyMap()
        }
    }


    // ============================================================
    // STORIES & POLLS
    // ============================================================
    suspend fun fetchStories(): List<Story> = withContext(Dispatchers.IO) {
        val uid = getCurrentUserId()
        val viewed = if (uid != null) {
            executeRequest(newRequestBuilder("/rest/v1/story_views?user_id=eq.${encodeValue(uid)}&select=story_id", true).get().build()).use { r ->
                val b = r.body?.string().orEmpty()
                if (r.isSuccessful && b.isNotBlank() && b != "[]") {
                    val a = JSONArray(b)
                    buildSet { for (i in 0 until a.length()) add(a.getJSONObject(i).optString("story_id")) }
                } else emptySet()
            }
        } else emptySet()
        val liked = if (uid != null) {
            executeRequest(newRequestBuilder("/rest/v1/story_likes?user_id=eq.${encodeValue(uid)}&select=story_id", true).get().build()).use { r ->
                val b = r.body?.string().orEmpty()
                if (r.isSuccessful && b.isNotBlank() && b != "[]") {
                    val a = JSONArray(b)
                    buildSet { for (i in 0 until a.length()) add(a.getJSONObject(i).optString("story_id")) }
                } else emptySet()
            }
        } else emptySet()
        val raw = executeRequest(newRequestBuilder("/rest/v1/stories?active=eq.true&order=created_at.desc&limit=50", uid != null).get().build()).use { r ->
            val b = r.body?.string().orEmpty()
            if (!r.isSuccessful) return@withContext emptyList()
            b
        }
        val arr = JSONArray(if (raw.isBlank()) "[]" else raw)
        val cache = mutableMapOf<String, UserProfile>()
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val sid = o.optString("id")
                val u = o.optString("user_id")
                val prof = if (u.isNotBlank()) fetchProfileById(u)?.also { cache[u] = it } else null
                add(
                    Story(
                        id = sid,
                        username = prof?.username ?: u,
                        avatar = prof?.avatarUrl.orEmpty(),
                        displayName = prof?.fullName.orEmpty(),
                        hasUnseen = !viewed.contains(sid),
                        isUser = (uid != null && u == uid),
                        storyImage = o.optString("image_url", o.optString("media_url", o.optString("video_url", ""))),
                        caption = o.optString("caption", o.optString("text", "")),
                        timeAgo = formatTimeAgo(o.optString("created_at")),
                        faculty = prof?.faculty.orEmpty(),
                        university = prof?.university.orEmpty(),
                        likesCount = o.optInt("likes_count", 0),
                        isLiked = liked.contains(sid),
                        verificationBadge = prof?.activeVerificationBadge() ?: VerificationBadge.NONE
                    )
                )
            }
        }
    }

    suspend fun uploadStoryMedia(userId: String, bytes: ByteArray, mimeType: String, isVideo: Boolean): String? = withContext(Dispatchers.IO) {
        if (userId.isBlank() || bytes.isEmpty()) return@withContext null
        try {
            val ext = when { isVideo && mimeType.contains("webm", true) -> "webm"; isVideo -> "mp4"; mimeType.contains("png", true) -> "png"; mimeType.contains("webp", true) -> "webp"; else -> "jpg" }
            val path = "$userId/${UUID.randomUUID()}.$ext"
            executeRequest(newRequestBuilder("/storage/v1/object/story-media/$path", true).addHeader("Content-Type", mimeType).post(bytes.toRequestBody(mimeType.toMediaType())).build()).use { response ->
                val raw=response.body?.string().orEmpty()
                if(!response.isSuccessful) throw IllegalStateException(parseSupabaseError(raw,"Story upload failed."))
            }
            "$baseUrl/storage/v1/object/public/story-media/$path"
        } catch (e: Exception) { Log.e(TAG,"uploadStoryMedia failed",e); null }
    }

    suspend fun createStory(story: Story, isVideo: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        try {
            val uid=getCurrentUserId() ?: throw IllegalStateException("Not authenticated.")
            val body=JSONObject().apply {
                put("id",story.id); put("user_id",uid); put("active",true); put("media_url",story.storyImage)
                put("media_type",if(isVideo)"video" else "image"); put("caption",story.caption)
                if(isVideo) put("video_url",story.storyImage) else put("image_url",story.storyImage)
                put("likes_count",0)
            }
            executeRequest(newRequestBuilder("/rest/v1/stories",true).addHeader("Prefer","return=minimal").post(body.toString().toRequestBody(jsonMediaType)).build()).use { response ->
                val raw=response.body?.string().orEmpty()
                if(!response.isSuccessful) throw IllegalStateException(parseSupabaseError(raw,"Story creation failed."))
                true
            }
        } catch(e:Exception){Log.e(TAG,"createStory exception",e);false}
    }

    suspend fun markStoryViewed(storyId: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val uid=getCurrentUserId() ?: throw IllegalStateException("Not authenticated.")
            val body=JSONObject().apply{put("story_id",storyId);put("user_id",uid)}
            executeRequest(newRequestBuilder("/rest/v1/story_views",true).addHeader("Prefer","resolution=merge-duplicates").post(body.toString().toRequestBody(jsonMediaType)).build()).use{r->val b=r.body?.string().orEmpty();if(!r.isSuccessful)throw IllegalStateException(parseSupabaseError(b,"Story view failed."));true}
        }catch(e:Exception){Log.e(TAG,"markStoryViewed exception",e);false}
    }

    suspend fun toggleStoryLike(storyId: String, nextLiked: Boolean, newCount: Int): Boolean = withContext(Dispatchers.IO) {
        val uid=getCurrentUserId() ?: throw IllegalStateException("Not authenticated.")
        val req=if(nextLiked)newRequestBuilder("/rest/v1/story_likes",true).addHeader("Prefer","resolution=merge-duplicates").post(JSONObject().apply{put("story_id",storyId);put("user_id",uid)}.toString().toRequestBody(jsonMediaType)).build()
        else newRequestBuilder("/rest/v1/story_likes?story_id=eq.${encodeValue(storyId)}&user_id=eq.${encodeValue(uid)}",true).delete().build()
        executeRequest(req).use{resp->val raw=resp.body?.string().orEmpty();if(!resp.isSuccessful)throw IllegalStateException(parseSupabaseError(raw,"Story like update failed."));true}
    }

    suspend fun reactToStory(storyId: String, emoji: String): Boolean = withContext(Dispatchers.IO) {
        val uid=getCurrentUserId() ?: throw IllegalStateException("Not authenticated.")
        val body=JSONObject().apply{put("story_id",storyId);put("user_id",uid);put("reaction_type",emoji)}
        executeRequest(newRequestBuilder("/rest/v1/story_reactions",true).addHeader("Prefer","resolution=merge-duplicates").post(body.toString().toRequestBody(jsonMediaType)).build()).use{resp->val raw=resp.body?.string().orEmpty();if(!resp.isSuccessful)throw IllegalStateException(parseSupabaseError(raw,"Story reaction failed."));true}
    }

    suspend fun replyToStory(storyId: String, recipientUsername: String, replyText: String): Boolean = withContext(Dispatchers.IO) {
        val uid=getCurrentUserId() ?: throw IllegalStateException("Not authenticated.")
        val body=JSONObject().apply{put("story_id",storyId);put("user_id",uid);put("content",replyText)}
        executeRequest(newRequestBuilder("/rest/v1/story_replies",true).post(body.toString().toRequestBody(jsonMediaType)).build()).use{resp->val raw=resp.body?.string().orEmpty();if(!resp.isSuccessful)throw IllegalStateException(parseSupabaseError(raw,"Story reply failed."));true}
    }

    suspend fun votePoll(postId: String, optionId: String, updatedPoll: PostPoll): Boolean = withContext(Dispatchers.IO) {
        val uid=getCurrentUserId() ?: throw IllegalStateException("Not authenticated.")
        val pollRaw=executeRequest(newRequestBuilder("/rest/v1/polls?post_id=eq.${encodeValue(postId)}&select=id,expires_at&limit=1",true).get().build()).use{resp->val raw=resp.body?.string().orEmpty();if(!resp.isSuccessful)throw IllegalStateException(parseSupabaseError(raw,"Poll lookup failed."));raw}
        val pollRow = JSONArray(pollRaw).optJSONObject(0)
            ?: throw IllegalStateException("Post has no poll.")
        val pollId = pollRow.optString("id")
        val expiry = pollRow.cleanString("expires_at")
            .takeIf { it.isNotBlank() }?.let(::parseTimestampMillis)
        if (expiry != null && System.currentTimeMillis() >= expiry) {
            throw IllegalStateException("This poll has closed.")
        }
        val exists=executeRequest(newRequestBuilder("/rest/v1/poll_votes?poll_id=eq.${encodeValue(pollId)}&user_id=eq.${encodeValue(uid)}&select=id",true).get().build()).use{resp->val raw=resp.body?.string().orEmpty();if(!resp.isSuccessful)throw IllegalStateException(parseSupabaseError(raw,"Vote lookup failed."));raw!="[]"}
        if(exists) throw IllegalStateException("You have already voted in this poll.")
        val body=JSONObject().apply{put("poll_id",pollId);put("option_id",optionId);put("user_id",uid)}
        executeRequest(newRequestBuilder("/rest/v1/poll_votes",true).addHeader("Prefer","return=minimal").post(body.toString().toRequestBody(jsonMediaType)).build()).use{resp->val raw=resp.body?.string().orEmpty();if(!resp.isSuccessful)throw IllegalStateException(parseSupabaseError(raw,"Poll vote failed."));true}
    }


    // ============================================================
    // PROFILES LIST
    // ============================================================

    suspend fun fetchProfiles(): List<UserProfile> =
        withContext(Dispatchers.IO) {
            try {
                val body = JSONObject().put("p_limit", 100)
                val request = newRequestBuilder(
                    "/rest/v1/rpc/get_profile_directory",
                    authenticated = true
                )
                    .addHeader("Content-Type", "application/json")
                    .post(body.toString().toRequestBody(jsonMediaType))
                    .build()

                executeRequest(request).use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (!response.isSuccessful || raw.isBlank() || raw == "[]") {
                        return@withContext emptyList()
                    }

                    val array = JSONArray(raw)
                    buildList<UserProfile> {
                        for (i in 0 until array.length()) {
                            parseUserProfile(array.getJSONObject(i)).let { profile ->
                                if (profile.username.isNotBlank() &&
                                    !profile.username.equals("null", ignoreCase = true)
                                ) add(profile)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "PROFILE_DIRECTORY failed", e)
                emptyList()
            }
        }

    // ============================================================
    // LEADERBOARD
    // ============================================================

    suspend fun fetchGameLeaderboard(): List<LeaderboardUser> = withContext(Dispatchers.IO) {
        try {
            val raw = executeRequest(
                newRequestBuilder("/rest/v1/game_rankings?select=*&order=score.desc,world_rank.asc&limit=50", true)
                    .get()
                    .build()
            ).use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) return@withContext emptyList()
                body
            }
            val arr = JSONArray(if (raw.isBlank()) "[]" else raw)
            buildList {
                for (i in 0 until arr.length()) {
                    add(parseLeaderboardUser(arr.getJSONObject(i), i + 1))
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Game ranking fetch failed", e)
            emptyList()
        }
    }


    suspend fun fetchActivityPulsePolicy(): BlinkActivityPulsePolicy = withContext(Dispatchers.IO) {
        val fallback = BlinkActivityPulseDefaults.policy
        try {
            executeRequest(
                newRequestBuilder(
                    "/rest/v1/blink_activity_pulse_config?select=*&id=eq.true&limit=1",
                    authenticated = true
                ).get().build()
            ).use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful || body.isBlank()) return@withContext fallback
                val row = JSONArray(body).optJSONObject(0) ?: return@withContext fallback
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
            }
        } catch (error: Exception) {
            Log.w(TAG, "ACTIVITY_PULSE_POLICY fallback", error)
            fallback
        }
    }

    suspend fun recordActivityPulseEvent(
        surface: String,
        eventType: String,
        realCount: Int,
        displayedValue: Int?,
        metadata: Map<String, String> = emptyMap(),
    ): Boolean = withContext(Dispatchers.IO) {
        if (!isAuthenticated()) return@withContext false
        try {
            val body = JSONObject()
                .put("p_surface", surface)
                .put("p_event_type", eventType)
                .put("p_real_count", realCount.coerceAtLeast(0))
                .put("p_displayed_value", displayedValue ?: JSONObject.NULL)
                .put(
                    "p_metadata",
                    JSONObject().apply {
                        metadata.forEach { (key, value) ->
                            if (key.isNotBlank()) put(key.take(80), value.take(240))
                        }
                    }
                )
            executeRequest(
                newRequestBuilder(
                    "/rest/v1/rpc/record_blink_activity_pulse_event",
                    authenticated = true
                )
                    .post(body.toString().toRequestBody(jsonMediaType))
                    .build()
            ).use { response ->
                response.isSuccessful
            }
        } catch (error: Exception) {
            Log.w(TAG, "ACTIVITY_PULSE_ANALYTICS skipped", error)
            false
        }
    }

    suspend fun fetchLeaderboard(): List<LeaderboardUser> = withContext(Dispatchers.IO) {
        try {
            val expiryAware = runCatching {
                executeRequest(
                    newRequestBuilder("/rest/v1/rpc/get_leaderboard_with_verification_expiry", true)
                        .addHeader("Content-Type", "application/json")
                        .post("{}".toRequestBody(jsonMediaType))
                        .build()
                ).use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) null else body
                }
            }.getOrNull()
            val raw = expiryAware ?: executeRequest(
                newRequestBuilder(
                    "/rest/v1/game_leaderboard?select=*&order=world_rank.asc&limit=50", true
                ).get().build()
            ).use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    Log.w(TAG, "Leaderboard HTTP status: " + response.code)
                    return@withContext emptyList()
                }
                body
            }
            val arr = JSONArray(if (raw.isBlank()) "[]" else raw)
            buildList { for (i in 0 until arr.length()) parseLeaderboardUser(arr.getJSONObject(i), i + 1)?.let { add(it) } }
        } catch (e: Exception) {
            Log.e(TAG, "Leaderboard fetch failed", e)
            emptyList()
        }
    }

    // ============================================================
    // MARKET
    // ============================================================

    suspend fun fetchMarketItems(
        limit: Int = 40,
        offset: Int = 0,
        query: String = "",
        category: String? = null,
        university: String? = null,
        minPrice: Long? = null,
        maxPrice: Long? = null,
        sort: String = "newest",
        savedOnly: Boolean = false,
        verifiedOnly: Boolean = false
    ): List<MarketItem> = withContext(Dispatchers.IO) {
        try {
            val safeLimit = limit.coerceIn(1, 60)
            val safeOffset = offset.coerceAtLeast(0)
            val order = com.blinkng.shared.MarketQueryPolicy.order(sort)
            val userId = if (savedOnly) getCurrentUserId() ?: return@withContext emptyList() else null

            // Recommended rankings are calculated on Supabase so pagination and
            // seller diversity remain consistent between Android and Windows.
            if (sort == "recommended" && !savedOnly && !verifiedOnly) {
                val payload = JSONObject()
                    .put("p_query", query.trim().take(80))
                    .put("p_university", university?.takeIf(String::isNotBlank) ?: JSONObject.NULL)
                    .put("p_category", category?.takeUnless { it.equals("All Categories", true) } ?: JSONObject.NULL)
                    .put("p_limit", safeLimit)
                    .put("p_offset", safeOffset)
                    .put("p_min_price", minPrice ?: JSONObject.NULL)
                    .put("p_max_price", maxPrice ?: JSONObject.NULL)
                val records = executeRequest(
                    newRequestBuilder("/rest/v1/rpc/discover_market_items_v2",true)
                        .post(payload.toString().toRequestBody(jsonMediaType)).build()
                ).use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (!response.isSuccessful) throw IllegalStateException(
                        parseSupabaseError(raw,"Recommended Market items could not be loaded.")
                    )
                    JSONArray(raw.ifBlank { "[]" })
                }
                val ranked = buildList {
                    for (i in 0 until records.length()) {
                        parseMarketItem(records.getJSONObject(i)).let(::add)
                    }
                }
                val saved = fetchMyMarketWishlistIds(ranked.map { it.id })
                return@withContext ranked.map { it.copy(isSaved=it.id in saved) }
            }

            val url = buildString {
                append("/rest/v1/market_items?select=")
                append(if (savedOnly) "*,marketplace_wishlist!inner(user_id)" else "*")
                append("&status=eq.active")
                append("&is_sold=eq.false")
                append("&seller_id=not.is.null")
                if (verifiedOnly) append("&seller_is_verified=eq.true")
                if (savedOnly) append("&marketplace_wishlist.user_id=eq.").append(encodeValue(userId.orEmpty()))
                category?.trim()?.takeIf { it.isNotBlank() && !it.equals("All Categories", true) }?.let {
                    append("&category=eq.").append(encodeValue(it))
                }
                university?.trim()?.takeIf(String::isNotBlank)?.let {
                    append("&university=eq.").append(encodeValue(it))
                }
                minPrice?.takeIf { it > 0L }?.let { append("&price=gte.").append(it) }
                maxPrice?.takeIf { it >= 0L }?.let { append("&price=lte.").append(it) }
                query.trim().takeIf(String::isNotBlank)?.let { q ->
                    val pattern = "*${q.take(80)}*"
                    val expression = "(title.ilike.$pattern,description.ilike.$pattern,category.ilike.$pattern,seller_name.ilike.$pattern,seller_username.ilike.$pattern,location.ilike.$pattern,university.ilike.$pattern)"
                    append("&or=").append(encodeValue(expression))
                }
                append("&order=").append(encodeValue(order))
                append("&offset=").append(safeOffset)
                append("&limit=").append(safeLimit)
            }

            val raw = executeRequest(
                newRequestBuilder(url, authenticated = true).get().build()
            ).use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException(parseSupabaseError(body, "Market listings could not be loaded."))
                }
                body
            }

            val array = JSONArray(if (raw.isBlank()) "[]" else raw)
            val parsed = buildList {
                for (i in 0 until array.length()) {
                    parseMarketItem(array.getJSONObject(i))?.let(::add)
                }
            }
            // The authenticated inner join already proves wishlist membership.
            // Do not clear saved badges if an unnecessary second request fails.
            val savedIds = if (savedOnly) parsed.mapTo(mutableSetOf()) { it.id }
                else fetchMyMarketWishlistIds(parsed.map { it.id })
            parsed.map { item -> item.copy(isSaved = item.id in savedIds) }
        } catch (e: Exception) {
            Log.e(TAG, "MARKET_FETCH exception", e)
            throw e
        }
    }

    suspend fun fetchMarketItemById(itemId: String): MarketItem? = withContext(Dispatchers.IO) {
        if (!isValidUuid(itemId)) return@withContext null
        try {
            executeRequest(
                newRequestBuilder(
                    "/rest/v1/market_items?select=*&id=eq.${encodeValue(itemId)}&limit=1",
                    authenticated = true
                ).get().build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException(parseSupabaseError(raw, "This Market listing could not be loaded."))
                }
                val array = JSONArray(if (raw.isBlank()) "[]" else raw)
                if (array.length() == 0) return@use null
                val item = parseMarketItem(array.getJSONObject(0))
                val saved = fetchMyMarketWishlistIds(listOf(item.id))
                item.copy(isSaved = item.id in saved)
            }
        } catch (e: Exception) {
            Log.w(TAG, "MARKET_FETCH_BY_ID exception", e)
            null
        }
    }

    /**
     * Profile listings are not sourced from the discovery Market feed window.
     * Query the seller's own active listings in stable, paginated batches instead.
     */
    suspend fun fetchProfileMarketItems(sellerId: String): List<MarketItem> = withContext(Dispatchers.IO) {
        require(isValidUuid(sellerId)) { "Seller profile is required." }
        if (getCurrentUserId() == null) throw IllegalStateException("Not authenticated.")
        val items = mutableListOf<MarketItem>()
        var offset = 0
        while (true) {
            val path = "/rest/v1/market_items?select=*" +
                "&seller_id=eq.${encodeValue(sellerId)}&status=eq.active" +
                "&order=created_at.desc,id.desc&limit=100&offset=$offset"
            val rows = executeRequest(newRequestBuilder(path, true).get().build()).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw IllegalStateException(
                    parseSupabaseError(raw, "Profile listings could not be loaded.")
                )
                JSONArray(raw.ifBlank { "[]" })
            }
            for (i in 0 until rows.length()) {
                parseMarketItem(rows.getJSONObject(i))?.let { item ->
                    items += item
                }
            }
            if (rows.length() < 100) break
            offset += rows.length()
        }
        // Profile listings can span more than 200 items; fetch saved IDs only
        // for the loaded results in bounded batches, without losing later saves.
        val wishlistIds = items.chunked(200).flatMap { chunk ->
            fetchMyMarketWishlistIds(chunk.map { it.id })
        }.toSet()
        items.map { item -> item.copy(isSaved = item.id in wishlistIds) }
    }

    suspend fun fetchMyMarketItems(limit: Int = 100): List<MarketItem> = withContext(Dispatchers.IO) {
        val uid = getCurrentUserId() ?: return@withContext emptyList()
        try {
            val request = newRequestBuilder(
                "/rest/v1/market_items?select=*&seller_id=eq.${encodeValue(uid)}&order=created_at.desc&limit=${limit.coerceIn(1,200)}",
                authenticated = true
            ).get().build()
            executeRequest(request).use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw IllegalStateException(parseSupabaseError(body, "Your listings could not be loaded."))
                val array = JSONArray(if (body.isBlank()) "[]" else body)
                val parsed = buildList {
                    for (i in 0 until array.length()) {
                        parseMarketItem(array.getJSONObject(i))?.let(::add)
                    }
                }
                val savedIds = fetchMyMarketWishlistIds(parsed.map { it.id })
                parsed.map { item -> item.copy(isSaved = item.id in savedIds) }
            }
        } catch (e: Exception) {
            Log.e(TAG, "MARKET_MINE exception", e)
            emptyList()
        }
    }

    // Fetch the saved state only for visible listings. This avoids silently
    // dropping items when a buyer has more than 1,000 saved listings.
    private suspend fun fetchMyMarketWishlistIds(itemIds: List<String>): Set<String> = withContext(Dispatchers.IO) {
        if (getCurrentUserId().isNullOrBlank()) return@withContext emptySet()
        val ids = itemIds.filter(::isValidUuid).distinct().take(200)
        if (ids.isEmpty()) return@withContext emptySet()
        runCatching {
            executeRequest(
                newRequestBuilder(
                    "/rest/v1/marketplace_wishlist?select=item_id&item_id=in.(${ids.joinToString(",")})&limit=200",
                    authenticated = true
                ).get().build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException(parseSupabaseError(raw, "Unable to retrieve saved listings."))
                }
                val arr = JSONArray(if (raw.isBlank()) "[]" else raw)
                buildSet {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.optString("item_id")?.takeIf(String::isNotBlank)?.let(::add)
                    }
                }
            }
        }.onFailure { Log.w(TAG, "MARKET_WISHLIST_LOOKUP exception", it) }.getOrDefault(emptySet())
    }


    suspend fun uploadMarketMedia(
        userId: String,
        bytes: ByteArray,
        mimeType: String
    ): String? = withContext(Dispatchers.IO) {
        if (userId.isBlank() || bytes.isEmpty() || bytes.size > 10 * 1024 * 1024) return@withContext null
        try {
            val normalizedMime = mimeType.ifBlank { "image/jpeg" }
            val extension = when {
                normalizedMime.contains("png", true) -> "png"
                normalizedMime.contains("webp", true) -> "webp"
                normalizedMime.contains("heic", true) -> "heic"
                normalizedMime.contains("heif", true) -> "heif"
                else -> "jpg"
            }
            val objectPath = "users/$userId/listings/${UUID.randomUUID()}.$extension"
            val request = newRequestBuilder(
                "/storage/v1/object/market-media/$objectPath",
                authenticated = true
            )
                .addHeader("Content-Type", normalizedMime)
                .addHeader("x-upsert", "false")
                .post(bytes.toRequestBody(normalizedMime.toMediaType()))
                .build()

            executeRequest(request).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException(parseSupabaseError(raw, "Listing photo upload failed."))
                }
            }
            "$baseUrl/storage/v1/object/public/market-media/$objectPath"
        } catch (e: Exception) {
            Log.e(TAG, "MARKET_MEDIA_UPLOAD exception", e)
            null
        }
    }

    /** Bounded video upload; keep the main APK independent of optional media. */
    suspend fun uploadMarketVideo(userId: String, bytes: ByteArray, mimeType: String): String? =
        withContext(Dispatchers.IO) {
            if (!isValidUuid(userId) || bytes.isEmpty() ||
                bytes.size > 25 * 1024 * 1024 ||
                mimeType !in setOf("video/mp4", "video/webm")
            ) return@withContext null
            runCatching {
                val ext = if (mimeType == "video/webm") "webm" else "mp4"
                val path = "users/$userId/listings/${UUID.randomUUID()}.$ext"
                val response = executeRequest(
                    newRequestBuilder("/storage/v1/object/market-video/$path",true)
                        .addHeader("Content-Type",mimeType)
                        .addHeader("x-upsert","false")
                        .post(bytes.toRequestBody(mimeType.toMediaType()))
                        .build()
                )
                response.use { reply ->
                    if (!reply.isSuccessful) {
                        throw IllegalStateException("Market video upload was rejected.")
                    }
                }
                "$baseUrl/storage/v1/object/public/market-video/$path"
            }.onFailure { Log.w(TAG,"MARKET_VIDEO_UPLOAD failed",it) }.getOrNull()
        }

    suspend fun deleteStagedMarketVideo(userId: String, url: String): Boolean =
        withContext(Dispatchers.IO) {
            val prefix = "$baseUrl/storage/v1/object/public/market-video/users/$userId/listings/"
            val name = url.removePrefix(prefix)
            if (!isValidUuid(userId) || !url.startsWith(prefix) ||
                !Regex("^[a-fA-F0-9-]{36}\\.(mp4|webm)$").matches(name)
            ) return@withContext false
            runCatching {
                executeRequest(
                    newRequestBuilder("/storage/v1/object/market-video/users/$userId/listings/$name",true)
                        .delete().build()
                ).use { it.isSuccessful }
            }.getOrDefault(false)
        }

    // Best-effort cleanup for photos uploaded during a listing attempt that failed.
    // Only delete objects in this authenticated user's own listings folder.
    suspend fun deleteStagedMarketMedia(userId: String, publicUrl: String): Boolean = withContext(Dispatchers.IO) {
        if (!isValidUuid(userId)) return@withContext false
        val prefix = "$baseUrl/storage/v1/object/public/market-media/users/$userId/listings/"
        if (!publicUrl.startsWith(prefix)) return@withContext false
        val filename = publicUrl.removePrefix(prefix)
        if (!Regex("^[0-9a-fA-F-]{36}\\.(jpg|jpeg|png|webp|heic|heif)$").matches(filename)) return@withContext false
        runCatching {
            executeRequest(
                newRequestBuilder(
                    "/storage/v1/object/market-media/users/$userId/listings/$filename",
                    authenticated = true
                ).delete().build()
            ).use { it.isSuccessful }
        }.getOrDefault(false)
    }

    suspend fun createMarketItem(item: MarketItem): Boolean = withContext(Dispatchers.IO) {
        try {
            val userId = getCurrentUserId() ?: return@withContext false
            val cleanImages = item.images.map(String::trim).filter(String::isNotBlank).distinct().take(8)
            if (cleanImages.isEmpty()) return@withContext false
            val allowedContactOptions = setOf(
                com.blinkng.shared.MarketContactChannel.BLINK_CHAT,
                com.blinkng.shared.MarketContactChannel.WHATSAPP,
                com.blinkng.shared.MarketContactChannel.PHONE
            )
            val contactOptions = item.contactOptions.distinct().filter(allowedContactOptions::contains)
                .ifEmpty { com.blinkng.shared.MarketContactPolicy.SELLER_DEFAULT }

            val json = JSONObject().apply {
                put("seller_id", userId)
                put("title", item.title.trim().take(120))
                put("price", item.price)
                put("category", item.category)
                put("condition", item.condition)
                put("description", item.description.trim().take(4000))
                put("image_url", cleanImages.first())
                put("image_urls", JSONArray(cleanImages))
                put("seller_username", item.sellerUsername)
                put("seller_name", item.sellerName)
                put("seller_avatar", item.sellerAvatar)
                put("seller_phone", item.sellerPhone.takeIf {
                    com.blinkng.shared.MarketContactChannel.PHONE in contactOptions
                }.orEmpty())
                put("seller_whatsapp", item.sellerWhatsapp.takeIf {
                    com.blinkng.shared.MarketContactChannel.WHATSAPP in contactOptions
                }.orEmpty())
                put("contact_options", JSONArray(contactOptions))
                put("university", item.university)
                put("location", item.location)
                put("quantity", item.quantity.coerceIn(1, 9999))
                put("currency", "NGN")
                put("status", "active")
                put("negotiable", item.isNegotiable)
                put("delivery_method", item.deliveryMethod)
                put("pickup_location", item.pickupLocation)
                item.videoUrl.takeIf(String::isNotBlank)?.let { put("video_url", it) }
                item.mediaDigest.takeIf { it.matches(Regex("^[a-f0-9]{64}$")) }?.let { put("media_digest", it) }
            }

            executeRequest(
                newRequestBuilder("/rest/v1/market_items", authenticated = true)
                    .addHeader("Prefer", "return=representation")
                    .post(json.toString().toRequestBody(jsonMediaType))
                    .build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    Log.e(TAG, "MARKET_CREATE failed: ${response.code} $raw")
                    return@use false
                }
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "MARKET_CREATE exception", e)
            false
        }
    }

    suspend fun toggleMarketWishlist(itemId: String): Boolean? = withContext(Dispatchers.IO) {
        if (!isValidUuid(itemId)) return@withContext null
        try {
            val body = JSONObject().put("p_item_id", itemId)
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/toggle_marketplace_wishlist", true)
                    .post(body.toString().toRequestBody(jsonMediaType)).build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw IllegalStateException(parseSupabaseError(raw, "Could not update saved listing."))
                raw.trim().trim('"').toBooleanStrictOrNull()
            }
        } catch (e: Exception) {
            Log.e(TAG, "MARKET_WISHLIST exception", e)
            null
        }
    }

    suspend fun recordMarketView(
        itemId: String,
        eventId: String = java.util.UUID.randomUUID().toString()
    ): Long? = withContext(Dispatchers.IO) {
        if (!isValidUuid(itemId) || !isValidUuid(eventId)) return@withContext null
        runCatching {
            val body = JSONObject()
                .put("p_item_id", itemId)
                .put("p_event_id", eventId)
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/record_marketplace_view", true)
                    .post(body.toString().toRequestBody(jsonMediaType)).build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw IllegalStateException(parseSupabaseError(raw, "Could not record listing view."))
                raw.trim().trim('"').toLongOrNull()
            }
        }.getOrNull()
    }

    /**
     * Records a buyer's contact-intent tap (Blink chat / WhatsApp / phone) against a
     * listing, via the `record_market_contact` RPC. The server ignores self-contact and
     * inactive listings and de-duplicates per buyer/listing/channel/day, so this is
     * safe to call on every tap.
     */
    suspend fun recordMarketContact(itemId: String, channel: String): Boolean = withContext(Dispatchers.IO) {
        if (!isValidUuid(itemId)) return@withContext false
        if (channel !in setOf(
                com.blinkng.shared.MarketContactChannel.BLINK_CHAT,
                com.blinkng.shared.MarketContactChannel.WHATSAPP,
                com.blinkng.shared.MarketContactChannel.PHONE
            )
        ) return@withContext false
        runCatching {
            val body = JSONObject()
                .put("p_item_id", itemId)
                .put("p_channel", channel)
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/record_market_contact", true)
                    .post(body.toString().toRequestBody(jsonMediaType)).build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw IllegalStateException(parseSupabaseError(raw, "Could not record contact."))
                raw.trim().trim('"').toBooleanStrictOrNull() ?: false
            }
        }.getOrDefault(false)
    }

    data class MarketContactStat(val channel: String, val contacts: Long, val uniqueBuyers: Long)

    /** Owner-only contact counts for the requested listing and time window. */
    suspend fun fetchMarketContactSummary(itemId: String, days: Int = 30): List<MarketContactStat>? =
        withContext(Dispatchers.IO) {
            if (!isValidUuid(itemId)) return@withContext null
            runCatching<List<MarketContactStat>?> {
                val body = JSONObject()
                    .put("p_item_id", itemId)
                    .put("p_days", days.coerceIn(1, 365))
                executeRequest(
                    newRequestBuilder("/rest/v1/rpc/market_contact_summary", true)
                        .post(body.toString().toRequestBody(jsonMediaType)).build()
                ).use { response ->
                    if (!response.isSuccessful) return@use null
                    val array = JSONArray(response.body?.string().orEmpty().ifBlank { "[]" })
                    buildList<MarketContactStat> {
                        for (i in 0 until array.length()) {
                            val row = array.optJSONObject(i) ?: continue
                            add(
                                MarketContactStat(
                                    channel = row.optString("channel", ""),
                                    contacts = row.optLong("contacts", 0L).coerceAtLeast(0L),
                                    uniqueBuyers = row.optLong("unique_buyers", 0L).coerceAtLeast(0L)
                                )
                            )
                        }
                    }
                }
            }.getOrNull()
        }

    suspend fun reportMarketItem(itemId: String, reason: String, details: String = ""): Boolean = withContext(Dispatchers.IO) {
        if (!isValidUuid(itemId) || reason.trim().length < 3) return@withContext false
        try {
            val body = JSONObject()
                .put("p_item_id", itemId)
                .put("p_reason", reason.trim())
                .put("p_details", details.trim().take(1000))
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/report_marketplace_item", true)
                    .post(body.toString().toRequestBody(jsonMediaType)).build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw IllegalStateException(parseSupabaseError(raw, "Report could not be submitted."))
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "MARKET_REPORT exception", e)
            false
        }
    }

    suspend fun updateMarketListingStatus(itemId: String, status: String): Boolean = withContext(Dispatchers.IO) {
        if (!isValidUuid(itemId)) return@withContext false
        try {
            val body = JSONObject().put("p_item_id", itemId).put("p_status", status.trim().lowercase(Locale.US))
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/update_marketplace_listing_status", true)
                    .post(body.toString().toRequestBody(jsonMediaType)).build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw IllegalStateException(parseSupabaseError(raw, "Listing status could not be updated."))
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "MARKET_STATUS exception", e)
            false
        }
    }

    suspend fun deleteMarketListing(itemId: String): Boolean = withContext(Dispatchers.IO) {
        if (!isValidUuid(itemId)) return@withContext false
        try {
            val body = JSONObject().put("p_item_id", itemId)
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/delete_marketplace_listing", true)
                    .post(body.toString().toRequestBody(jsonMediaType)).build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw IllegalStateException(parseSupabaseError(raw, "Listing could not be removed."))
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "MARKET_DELETE exception", e)
            false
        }
    }

    suspend fun createMarketplaceOrder(itemId: String, quantity: Int = 1): String? = withContext(Dispatchers.IO) {
        if (!isValidUuid(itemId)) return@withContext null
        try {
            val body = JSONObject()
                .put("p_item_id", itemId)
                .put("p_quantity", quantity.coerceIn(1,20))
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/create_marketplace_order", true)
                    .post(body.toString().toRequestBody(jsonMediaType)).build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw IllegalStateException(parseSupabaseError(raw, "Purchase request could not be created."))
                raw.trim().trim('"').takeIf { isValidUuid(it) }
            }
        } catch (e: Exception) {
            Log.e(TAG, "MARKET_ORDER_CREATE exception", e)
            null
        }
    }

    suspend fun updateMarketplaceOrderStatus(orderId: String, status: String): Boolean = withContext(Dispatchers.IO) {
        if (!isValidUuid(orderId)) return@withContext false
        try {
            val body = JSONObject()
                .put("p_order_id", orderId)
                .put("p_status", status.trim().lowercase(Locale.US))
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/update_marketplace_order_status", true)
                    .post(body.toString().toRequestBody(jsonMediaType)).build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw IllegalStateException(parseSupabaseError(raw, "Order status could not be updated."))
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "MARKET_ORDER_STATUS exception", e)
            false
        }
    }

    // ============================================================
    // MESSAGES
    // ============================================================
    suspend fun fetchMessages(): List<ChatConversation> = withContext(Dispatchers.IO) {
        val uid = getCurrentUserId() ?: return@withContext emptyList()
        val raw = executeRequest(newRequestBuilder("/rest/v1/messages?select=*&order=created_at.asc&limit=300", true).get().build()).use { r ->
            val b = r.body?.string().orEmpty()
            if (!r.isSuccessful) return@withContext emptyList()
            b
        }
        val arr = JSONArray(if (raw.isBlank()) "[]" else raw)
        val groups = mutableMapOf<String, MutableList<ChatMessage>>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val cid = o.optString("conversation_id")
            val sender = o.optString("sender_id")
            if (cid.isBlank() || sender.isBlank()) continue
            val isMine = sender == uid
            val msg = ChatMessage(
                id = o.optString("id"),
                senderId = sender,
                text = o.optString("content"),
                timestamp = formatTimeAgo(o.optString("created_at")),
                isFromMe = isMine,
                conversationId = cid,
                rawTimestamp = o.optString("created_at"),
                isRead = o.optBoolean("is_read", false),
                status = MessageStatus.SENT
            )
            groups.getOrPut(cid) { mutableListOf() }.add(msg)
        }
        groups.map { (cid, msgs) ->
            val sorted = msgs.sortedBy { it.rawTimestamp }
            val other = executeRequest(newRequestBuilder("/rest/v1/conversation_participants?conversation_id=eq.${encodeValue(cid)}&user_id=neq.${encodeValue(uid)}&select=user_id&limit=1", true).get().build()).use { r ->
                val b = r.body?.string().orEmpty()
                if (!r.isSuccessful || b == "[]" || b.isBlank()) "" else JSONArray(b).optJSONObject(0)?.optString("user_id").orEmpty()
            }
            val prof = other.takeIf { isValidUuid(it) }?.let { fetchProfileById(it) }
            val activeConversationBadge = prof?.activeVerificationBadge() ?: VerificationBadge.NONE
            ChatConversation(
                id = cid,
                partnerUsername = prof?.username ?: other,
                partnerId = other,
                partnerName = prof?.fullName ?: other,
                partnerAvatar = prof?.avatarUrl.orEmpty(),
                isOnline = prof?.onlineNow ?: false,
                lastMessage = sorted.lastOrNull()?.text.orEmpty(),
                lastMessageTime = sorted.lastOrNull()?.timestamp ?: ("Recent"),
                lastMessageRawTime = sorted.lastOrNull()?.rawTimestamp.orEmpty(),
                unreadCount = sorted.count { !it.isFromMe && !it.isRead },
                isVerified = activeConversationBadge != VerificationBadge.NONE,
                verificationBadge = activeConversationBadge,
                messages = sorted.toMutableList()
            )
        }
    }
    suspend fun sendMessage(receiverUsername: String, text: String): Result<ChatMessage> = withContext(Dispatchers.IO) {
        try {
            val uid=getCurrentUserId() ?: throw IllegalStateException("Not authenticated.")
            val target=fetchProfileByUsername(receiverUsername) ?: return@withContext Result.failure(Exception("Recipient not found."))
            if(target.id==uid) return@withContext Result.failure(Exception("Cannot message yourself."))
            val existingRaw=executeRequest(newRequestBuilder("/rest/v1/conversation_participants?user_id=eq.${encodeValue(uid)}&select=conversation_id",true).get().build()).use{r->val b=r.body?.string().orEmpty();if(!r.isSuccessful)throw IllegalStateException(parseSupabaseError(b,"Conversation lookup failed."));JSONArray(if(b.isBlank())"[]" else b)}
            var conversationId=""
            for(i in 0 until existingRaw.length()){ val cid=existingRaw.getJSONObject(i).optString("conversation_id"); val other=executeRequest(newRequestBuilder("/rest/v1/conversation_participants?conversation_id=eq.${encodeValue(cid)}&user_id=eq.${encodeValue(target.id)}&select=user_id&limit=1",true).get().build()).use{r->r.isSuccessful && r.body?.string().orEmpty()!="[]"}; if(other){conversationId=cid;break} }
            if(conversationId.isBlank()){ val cBody=JSONObject().apply{put("created_by",uid);put("is_group",false)}; val cRaw=executeRequest(newRequestBuilder("/rest/v1/conversations",true).addHeader("Prefer","return=representation").post(cBody.toString().toRequestBody(jsonMediaType)).build()).use{r->val b=r.body?.string().orEmpty();if(!r.isSuccessful||b=="[]")throw IllegalStateException(parseSupabaseError(b,"Conversation creation failed."));b}; conversationId=JSONArray(cRaw).getJSONObject(0).optString("id"); for(member in listOf(uid,target.id)){val mb=JSONObject().apply{put("conversation_id",conversationId);put("user_id",member)};executeRequest(newRequestBuilder("/rest/v1/conversation_participants",true).post(mb.toString().toRequestBody(jsonMediaType)).build()).use{r->if(!r.isSuccessful)throw IllegalStateException(parseSupabaseError(r.body?.string().orEmpty(),"Conversation membership failed."))}} }
            val mb=JSONObject().apply{put("conversation_id",conversationId);put("sender_id",uid);put("content",text.trim());put("is_read",false);put("created_at",nowIso());put("message_type","text")}; val raw=executeRequest(newRequestBuilder("/rest/v1/messages",true).addHeader("Prefer","return=representation").post(mb.toString().toRequestBody(jsonMediaType)).build()).use{r->val b=r.body?.string().orEmpty();if(!r.isSuccessful||b=="[]")throw IllegalStateException(parseSupabaseError(b,"Message send failed."));b}; val o=JSONArray(raw).getJSONObject(0); Result.success(ChatMessage(id=o.optString("id"),senderId=uid,text=o.optString("content"),timestamp=formatTimeAgo(o.optString("created_at")),isFromMe=true,conversationId=conversationId,rawTimestamp=o.optString("created_at"),isRead=false,status=MessageStatus.SENT))
        }catch(e:Exception){Log.e(TAG,"MESSAGE_SEND exception",e);Result.failure(e)}
    }

    private suspend fun updateConversationInSupabase(
        senderUsername: String,
        receiverUsername: String,
        lastMessageText: String,
        timestamp: String
    ) {
        try {
            val convoJson = JSONObject().apply {
                put("user1_username", senderUsername)
                put("user2_username", receiverUsername)
                put("last_message", lastMessageText)
                put("last_message_at", timestamp)
                put("updated_at", timestamp)
            }
            val request = newRequestBuilder("/rest/v1/conversations", authenticated = true)
                .addHeader("Prefer", "resolution=merge-duplicates")
                .post(convoJson.toString().toRequestBody(jsonMediaType))
                .build()
            executeRequest(request).use { }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to update conversation record", e)
        }
    }
    suspend fun markMessagesRead(partnerUsername: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val uid=getCurrentUserId() ?: throw IllegalStateException("Not authenticated.")
            val partner=fetchProfileByUsername(partnerUsername) ?: return@withContext false
            val cids=executeRequest(newRequestBuilder("/rest/v1/conversation_participants?user_id=eq.${encodeValue(uid)}&select=conversation_id",true).get().build()).use{r->val b=r.body?.string().orEmpty();if(!r.isSuccessful)throw IllegalStateException(parseSupabaseError(b,"Conversation lookup failed."));JSONArray(if(b.isBlank())"[]" else b)}
            for(i in 0 until cids.length()){ val cid=cids.getJSONObject(i).optString("conversation_id"); val partnerIn=executeRequest(newRequestBuilder("/rest/v1/conversation_participants?conversation_id=eq.${encodeValue(cid)}&user_id=eq.${encodeValue(partner.id)}&select=user_id&limit=1",true).get().build()).use{r->r.isSuccessful&&r.body?.string().orEmpty()!="[]"}; if(!partnerIn)continue; val body=JSONObject().put("is_read",true); executeRequest(newRequestBuilder("/rest/v1/messages?conversation_id=eq.${encodeValue(cid)}&sender_id=eq.${encodeValue(partner.id)}&is_read=eq.false",true).patch(body.toString().toRequestBody(jsonMediaType)).build()).use{r->if(!r.isSuccessful)return@withContext false} }
            true
        }catch(e:Exception){Log.e(TAG,"markMessagesRead failed",e);false}
    }

    // ============================================================
    // PARSERS
    // ============================================================


    private fun JSONObject.cleanString(key: String, fallback: String = ""): String {
        if (!has(key) || isNull(key)) return fallback
        val value = optString(key, fallback).trim()
        return if (value.equals("null", ignoreCase = true)) fallback else value
    }

    private fun parseFeedPost(obj: JSONObject): FeedPost {
        val authorUsername = obj.cleanString("username")
            .ifBlank { obj.cleanString("author_username") }
            .ifBlank { obj.cleanString("author_handle") }
            .removePrefix("@")
            .trim()
        val author = obj.cleanString("author_name")
            .ifBlank { obj.cleanString("full_name") }
            .ifBlank { obj.cleanString("author") }
            .ifBlank { authorUsername }

        val imagesList = mutableListOf<String>()
        obj.optJSONArray("images")?.let { array ->
            for (i in 0 until array.length()) {
                val url = array.optString(i, "").trim()
                if (url.isNotBlank() &&
                    !url.equals("null", ignoreCase = true) &&
                    !imagesList.contains(url)
                ) {
                    imagesList.add(url)
                }
            }
        }
        obj.cleanString("image_url")
            .ifBlank { obj.cleanString("media_url") }
            .takeIf { it.isNotBlank() }
            ?.let { if (!imagesList.contains(it)) imagesList.add(it) }

        val tagsList = mutableListOf<String>()
        obj.optJSONArray("tags")?.let { array ->
            for (i in 0 until array.length()) {
                val value = array.optString(i, "").trim()
                if (value.isNotBlank() && !value.equals("null", true)) tagsList.add(value)
            }
        }

        val mentionsList = mutableListOf<String>()
        obj.optJSONArray("mentions")?.let { array ->
            for (i in 0 until array.length()) {
                val value = array.optString(i, "").trim()
                if (value.isNotBlank() && !value.equals("null", true)) mentionsList.add(value)
            }
        }

        var poll: PostPoll? = null
        obj.optJSONObject("poll_data")?.let { pollObj ->
            val options = mutableListOf<PollOption>()
            pollObj.optJSONArray("options")?.let { optionsArray ->
                for (i in 0 until optionsArray.length()) {
                    val option = optionsArray.optJSONObject(i) ?: continue
                    val optionId = option.cleanString("id")
                    val optionText = option.cleanString("text")
                    if (optionId.isNotBlank() && optionText.isNotBlank()) {
                        options.add(
                            PollOption(
                                id = optionId,
                                text = optionText,
                                votes = option.optInt("votes", 0),
                                isVotedByMe = option.optBoolean("is_voted_by_me", false)
                            )
                        )
                    }
                }
            }
            val question = pollObj.cleanString("question")
            if (question.isNotBlank() && options.isNotEmpty()) {
                poll = PostPoll(
                    question = question,
                    options = options,
                    totalVotes = pollObj.optInt("total_votes", options.sumOf { it.votes }),
                    hasVoted = pollObj.optBoolean("has_voted", options.any { it.isVotedByMe }),
                    allowsMultiple = pollObj.optBoolean("allows_multiple", false),
                    expiresAtMillis = pollObj.cleanString("expires_at")
                        .takeIf { it.isNotBlank() }?.let(::parseTimestampMillis)
                )
            }
        }

        val parsedVideoUrl = obj.cleanString("video_url").takeIf { it.isNotBlank() }
        // Product rule: ANY video content belongs to Reels. Feed is text/photo/poll only.
        val parsedIsReel = !parsedVideoUrl.isNullOrBlank()

        val badgeStr = obj.cleanString("verification_badge").uppercase(Locale.US)
        val rawVerified = obj.optBoolean("is_verified", false) ||
            badgeStr == "BLUE" || badgeStr == "GOLD"
        val badge = when (badgeStr) {
            "GOLD" -> VerificationBadge.GOLD
            "BLUE" -> VerificationBadge.BLUE
            else -> if (rawVerified) VerificationBadge.BLUE else VerificationBadge.NONE
        }
        val authorVerificationTier = obj.cleanString("author_verification_tier")
            .ifBlank { obj.cleanString("verification_tier") }
        val authorVerificationExpiresAt = parseTimestampMillis(
            obj.cleanString("author_verification_expires_at")
                .ifBlank { obj.cleanString("verification_expires_at") }
        )
        val activeBadge = activeVerificationBadgeFor(
            badge, authorVerificationExpiresAt, authorVerificationTier
        )

        return FeedPost(
            id = obj.cleanString("id"),
            author = author,
            authorUsername = authorUsername.ifBlank { obj.cleanString("author").removePrefix("@").trim() },
            authorProfileId = obj.cleanString("user_id").ifBlank { obj.cleanString("author_id") }
                .ifBlank { obj.cleanString("creator_id") },
            authorAvatar = obj.cleanString("author_avatar").ifBlank { obj.cleanString("avatar_url") },
            facultyTag = obj.cleanString("faculty_tag").ifBlank { obj.cleanString("faculty") },
            isVerified = activeBadge != VerificationBadge.NONE,
            verificationBadge = badge,
            authorVerificationExpiresAtMillis = authorVerificationExpiresAt,
            authorVerificationTier = authorVerificationTier,
            timeAgo = obj.cleanString("created_at").takeIf { it.isNotBlank() }?.let(TimeFormatters::relativeOrDate)
                ?: obj.cleanString("time_ago", "Recently"),
            text = obj.cleanString("text").ifBlank { obj.cleanString("caption") },
            createdAt = obj.cleanString("created_at"),
            images = imagesList,
            tags = tagsList,
            mentions = mentionsList,
            poll = poll,
            likes = obj.optInt("likes_count", obj.optInt("like_count", obj.optInt("likes", 0))),
            isLiked = obj.optBoolean("is_liked", false),
            commentsCount = obj.optInt("comments_count", obj.optInt("comment_count", 0)),
            sharesCount = obj.optInt("shares_count", obj.optInt("share_count", 0)),
            repostsCount = obj.optInt("repost_count", obj.optInt("reposts_count", 0)),
            isRepostedByMe = obj.optBoolean("is_reposted_by_me", false),
            repostId = obj.cleanString("repost_id").takeIf { it.isNotBlank() },
            repostedById = obj.cleanString("reposted_by_id").takeIf { it.isNotBlank() },
            repostedByUsername = obj.cleanString("reposted_by_username").takeIf { it.isNotBlank() },
            viewsCount = obj.optInt("views_count", obj.optInt("view_count", 0)),
            savesCount = if (obj.has("saves_count") && !obj.isNull("saves_count"))
                obj.optInt("saves_count", 0).coerceAtLeast(0) else null,
            isBookmarked = obj.optBoolean("is_bookmarked", false),
            isReel = parsedIsReel,
            videoDuration = obj.cleanString("video_duration", "0:00"),
            videoUrl = parsedVideoUrl,
            audience = obj.cleanString("audience", "Everyone"),
            category = obj.cleanString("category", "Campus Life"),
            location = obj.cleanString("location").takeIf { it.isNotBlank() },
            linkUrl = obj.cleanString("link_url").takeIf { it.isNotBlank() },
            allowComments = obj.optBoolean("allow_comments", true),
            hideLikes = obj.optBoolean("hide_likes", false),
            isPinned = obj.optBoolean("is_pinned", false),
            isDisappearing = obj.optBoolean("is_disappearing", false),
            audioTitle = obj.cleanString("audio_title").takeIf { it.isNotBlank() },
            altText = obj.cleanString("alt_text").takeIf { it.isNotBlank() },
            textStyle = obj.optJSONObject("gradient")
                ?.cleanString("key")
                ?.takeIf { it.isNotBlank() },
            hasMore = if (obj.has("has_more") && !obj.isNull("has_more"))
                obj.optBoolean("has_more") else null
        )
    }

    private fun parseLeaderboardUser(obj: JSONObject, rank: Int = obj.optInt("rank", 0)): LeaderboardUser {
        val badgeStr = obj.cleanString("verification_badge").uppercase(Locale.US)
        val badge = when (badgeStr) {
            "GOLD" -> VerificationBadge.GOLD
            "BLUE" -> VerificationBadge.BLUE
            else -> VerificationBadge.NONE
        }
        return LeaderboardUser(
            rank = obj.optInt("world_rank", rank).takeIf { it > 0 } ?: rank,
            id = obj.cleanString("user_id").ifBlank { obj.cleanString("id") },
            username = obj.cleanString("username"),
            fullName = obj.cleanString("name").ifBlank { obj.cleanString("full_name") },
            avatar = obj.cleanString("avatar_url"),
            points = obj.optInt("score", obj.optInt("points", 0)),
            faculty = obj.cleanString("faculty"),
            university = obj.cleanString("university"),
            level = obj.cleanString("academic_level"),
            streakDays = obj.optInt("streak", 0),
            coins = obj.optInt("coins", 0),
            bestStreak = obj.optInt("best_streak", 0),
            verificationBadge = badge,
            verificationTier = obj.cleanString("verification_tier"),
            verificationExpiresAtMillis = parseTimestampMillis(obj.cleanString("verification_expires_at"))
        )
    }

    private fun parseMarketItem(obj: JSONObject): MarketItem {
        val imagesList = mutableListOf<String>()

        fun appendImages(array: JSONArray?) {
            if (array == null) return
            for (i in 0 until array.length()) {
                val url = array.optString(i, "").trim()
                if (url.isNotBlank() && url !in imagesList) imagesList.add(url)
            }
        }

        appendImages(obj.optJSONArray("image_urls"))
        if (imagesList.isEmpty()) appendImages(obj.optJSONArray("images"))
        if (imagesList.isEmpty()) {
            val image = obj.cleanString("image_url")
            if (image.isNotBlank()) imagesList.add(image)
        }

        val sellerIsVerified = obj.optBoolean("seller_is_verified", false) || obj.optString("verification_badge", "").equals("BLUE", ignoreCase = true) || obj.optString("verification_badge", "").equals("GOLD", ignoreCase = true)
        val badgeStr = obj.optString("verification_badge", "").uppercase(Locale.US)
        val badge = when (badgeStr) {
            "GOLD" -> VerificationBadge.GOLD
            "BLUE" -> VerificationBadge.BLUE
            else -> if (sellerIsVerified) VerificationBadge.BLUE else VerificationBadge.NONE
        }

        return MarketItem(
            id = obj.optString("id", ""),
            title = obj.optString("title", ""),
            price = obj.optLong("price", 0L),
            images = imagesList,
            sellerUsername = obj.optString("seller_username", ""),
            sellerAvatar = obj.optString("seller_avatar", ""),
            sellerName = obj.optString("seller_name", ""),
            sellerId = obj.optString("seller_id", ""),
            videoUrl = obj.cleanString("video_url"),
            mediaDigest = obj.cleanString("media_digest"),
            moderationState = obj.cleanString("moderation_state","approved"),
            sellerPhone = obj.optString("seller_phone", ""),
            sellerWhatsapp = obj.optString("seller_whatsapp", ""),
            contactOptions = obj.optJSONArray("contact_options")?.let { options ->
                buildList {
                    for (index in 0 until options.length()) {
                        options.optString(index).takeIf {
                            it in setOf(
                                com.blinkng.shared.MarketContactChannel.BLINK_CHAT,
                                com.blinkng.shared.MarketContactChannel.WHATSAPP,
                                com.blinkng.shared.MarketContactChannel.PHONE
                            )
                        }?.let(::add)
                    }
                }
            }?.ifEmpty { com.blinkng.shared.MarketContactChannel.DEFAULT }
                ?: com.blinkng.shared.MarketContactChannel.DEFAULT,
            sellerIsVerified = sellerIsVerified,
            verificationBadge = badge,
            sellerRating = obj.optDouble("seller_rating", 0.0),
            sellerReviewCount = obj.optInt("seller_review_count", 0),
            university = obj.optString("university", ""),
            location = obj.optString("location", ""),
            category = obj.optString("category", ""),
            condition = obj.optString("condition", ""),
            description = obj.optString("description", ""),
            postedTime = obj.cleanString("posted_time")
                .ifBlank { obj.cleanString("time_ago") }
                .ifBlank { formatTimeAgo(obj.cleanString("created_at")) },
            isFeatured = obj.optBoolean("is_featured", false),
            isSold = obj.optBoolean("is_sold", false),
            quantity = obj.optInt("quantity", 1).coerceAtLeast(0),
            currency = obj.cleanString("currency", "NGN"),
            status = obj.cleanString("status", if (obj.optBoolean("is_sold", false)) "sold" else "active"),
            isNegotiable = obj.optBoolean("negotiable", false),
            deliveryMethod = obj.cleanString("delivery_method", "meetup"),
            pickupLocation = obj.cleanString("pickup_location"),
            viewsCount = obj.optLong("views_count", 0L).coerceAtLeast(0L),
            savesCount = obj.optLong("saves_count", 0L).coerceAtLeast(0L),
            createdAt = obj.cleanString("created_at")
        )
    }

    private fun parseUserProfile(obj: JSONObject): UserProfile {
        val badge = when (obj.optString("verification_badge", "").uppercase(Locale.US)) {
            "GOLD" -> VerificationBadge.GOLD
            "BLUE" -> VerificationBadge.BLUE
            else -> VerificationBadge.NONE
        }

        val links = SocialLinks(
            website = obj.optString("website", ""),
            linkedin = obj.optString("linkedin", ""),
            twitter = obj.optString("twitter", ""),
            instagram = obj.optString("instagram", ""),
            featuredLink = obj.optString("featured_link", ""),
            featuredLinkLabel = obj.optString("featured_link_label", "")
        )

        val skills = mutableListOf<String>()
        obj.optJSONArray("core_skills")?.let { arr ->
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "")
                if (s.isNotBlank()) skills.add(s)
            }
        }
        
        val hobbiesList = mutableListOf<String>()
        obj.optJSONArray("hobbies")?.let { arr ->
            for (i in 0 until arr.length()) {
                val h = arr.optString(i, "")
                if (h.isNotBlank()) hobbiesList.add(h)
            }
        }
        
        val languagesList = mutableListOf<String>()
        obj.optJSONArray("languages")?.let { arr ->
            for (i in 0 until arr.length()) {
                val l = arr.optString(i, "")
                if (l.isNotBlank()) languagesList.add(l)
            }
        }

        val interestsList = mutableListOf<String>()
        obj.optJSONArray("interests")?.let { arr ->
            for (i in 0 until arr.length()) {
                val interest = arr.optString(i, "")
                if (interest.isNotBlank()) interestsList.add(interest)
            }
        }
        
        val endorsementsList = mutableListOf<SkillEndorsement>()
        obj.optJSONArray("skill_endorsements")?.let { arr ->
            for (i in 0 until arr.length()) {
                val seObj = arr.optJSONObject(i)
                if (seObj != null) {
                    endorsementsList.add(
                        SkillEndorsement(
                            skill = seObj.optString("skill", ""),
                            endorsements = seObj.optInt("endorsements", 0),
                            endorsedByMe = seObj.optBoolean("endorsed_by_me", false)
                        )
                    )
                }
            }
        }
        
        val badgesList = mutableListOf<AchievementBadge>()
        obj.optJSONArray("badges")?.let { arr ->
            for (i in 0 until arr.length()) {
                val bObj = arr.optJSONObject(i)
                if (bObj != null) {
                    badgesList.add(
                        AchievementBadge(
                            id = bObj.optString("id", ""),
                            title = bObj.optString("title", ""),
                            description = bObj.optString("description", ""),
                            iconName = bObj.optString("iconName", "trophy")
                        )
                    )
                }
            }
        }
        
        val availabilityStr = obj.cleanString("availability").ifBlank { obj.cleanString("custom_status") }
        val availabilityStatus = AvailabilityStatus.entries.firstOrNull {
            it.label.equals(availabilityStr, ignoreCase = true) ||
                it.name.equals(availabilityStr, ignoreCase = true)
        } ?: AvailabilityStatus.NONE

        val blinkVipUntil = obj.cleanString("blink_vip_until")
        val verifiedAtMillis = parseTimestampMillis(obj.cleanString("verified_at"))
            .takeIf { it > 0L }
            ?: obj.optLong("verified_at_millis", 0L)

        return UserProfile(
            id = obj.optString("id", ""),
            fullName = obj.cleanString("full_name").ifBlank { obj.cleanString("name") },
            username = obj.cleanString("username"),
            avatarUrl = obj.cleanString("avatar_url"),
            coverPhotoUrl = obj.cleanString("cover_photo").ifBlank { obj.cleanString("cover_photo_url").ifBlank { obj.cleanString("cover_url") } },
            profileTheme = com.blinkng.shared.BlinkProfileThemes.normalize(obj.cleanString("profile_theme")),
            verificationBadge = badge,
            isBlinkVip = obj.optBoolean(
                "is_blink_vip",
                obj.optBoolean("is_vip", false)
            ) || isFutureTimestamp(blinkVipUntil),
            blinkVipUntil = blinkVipUntil,
            professionalHeadline = obj.cleanString("professional_headline"),
            currentJobTitle = obj.cleanString("current_job_title"),
            university = obj.cleanString("university"),
            accountType = obj.cleanString("account_type"),
            faculty = obj.cleanString("faculty"),
            department = obj.cleanString("department"),
            courseOfStudy = obj.cleanString("course_of_study"),
            academicLevel = obj.cleanString("academic_level"),
            graduationYear = obj.cleanString("graduation_year"),
            gender = obj.cleanString("gender"),
            interests = interestsList,
            onboardingCompleted = obj.optBoolean("onboarding_completed", true),
            onboardingStep = obj.optInt(
                "onboarding_step",
                if (obj.optBoolean("onboarding_completed", true)) 4 else 0
            ).coerceIn(0, 4),
            bio = obj.cleanString("bio"),
            availability = availabilityStatus,
            countryOfOrigin = obj.cleanString("country_of_origin"),
            currentCityState = obj.cleanString("current_city_state"),
            email = ContactField(
                obj.cleanString("email"),
                ProfileVisibilityScope.fromWire(obj.cleanString("email_visibility")) == ProfileVisibilityScope.PUBLIC
            ),
            phone = ContactField(
                obj.cleanString("phone"),
                ProfileVisibilityScope.fromWire(obj.cleanString("phone_visibility")) == ProfileVisibilityScope.PUBLIC
            ),
            whatsapp = ContactField(
                obj.cleanString("whatsapp"),
                ProfileVisibilityScope.fromWire(obj.cleanString("whatsapp_visibility")) == ProfileVisibilityScope.PUBLIC
            ),
            emailVisibility = ProfileVisibilityScope.fromWire(obj.cleanString("email_visibility")),
            phoneVisibility = ProfileVisibilityScope.fromWire(obj.cleanString("phone_visibility")),
            whatsappVisibility = ProfileVisibilityScope.fromWire(obj.cleanString("whatsapp_visibility")),
            presenceVisibility = ProfileVisibilityScope.fromWire(obj.cleanString("presence_visibility").ifBlank { "PUBLIC" }),
            links = links,
            coreSkills = skills,
            skillEndorsements = endorsementsList,
            hobbies = hobbiesList,
            languages = languagesList,
            favoriteQuote = obj.cleanString("favorite_quote"),
            followerCount = obj.optInt("follower_count", 0),
            followingCount = obj.optInt("following_count", 0),
            profileViewsThisWeek = obj.optInt("profile_views_this_week", obj.optInt("profile_views", 0)),
            dailyStreak = obj.optInt("daily_streak", 0),
            worldRank = obj.optInt("world_rank", 0),
            campusRank = obj.optInt("campus_rank", 0),
            onlineNow = obj.optBoolean("online_now", obj.optBoolean("is_online", false)),
            relationshipStatus = obj.cleanString("relationship_status").ifBlank { "Single" },
            lastSeenAt = obj.cleanString("last_seen_at").ifBlank { obj.cleanString("last_seen") },
            verifiedAtMillis = verifiedAtMillis,
            verificationExpiresAtMillis = parseTimestampMillis(obj.cleanString("verification_expires_at")),
            verificationTier = obj.cleanString("verification_tier"),
            createdAt = obj.cleanString("created_at"),
            joinedLabel = obj.cleanString("joined_label"),
            isSellerActive = obj.optBoolean("is_seller_active", false),
            sellerStoreName = obj.cleanString("seller_store_name"),
            points = obj.optInt("points", 0),
            totalXp = obj.optLong("total_xp", 0L).coerceAtLeast(0L),
            xpLevel = obj.optInt("xp_level", 1).coerceIn(1, 100),
            badges = badgesList
        )
    }

        // ============================================================
    // PARSING / HELPERS
    // ============================================================

    private fun readStringArray(
        array: JSONArray?
    ): List<String> {

        if (
            array == null
        ) {
            return emptyList()
        }

        return buildList {

            for (
                i in 0 until array.length()
            ) {

                val value =
                    array.optString(
                        i,
                        ""
                    )

                if (
                    value.isNotBlank()
                ) {
                    add(
                        value
                    )
                }
            }
        }
    }

    private fun parseSupabaseError(
        body: String,
        fallback: String
    ): String {

        if (
            body.isBlank()
        ) {
            return fallback
        }

        return try {

            val json =
                JSONObject(
                    body
                )

            json.optString(
                "message",
                json.optString(
                    "msg",
                    json.optString(
                        "error_description",
                        json.optString(
                            "error",
                            fallback
                        )
                    )
                )
            ).ifBlank {
                fallback
            }

        } catch (
            _: Exception
        ) {

            fallback
        }
    }

    private fun decodeJwtSubject(
        token: String
    ): String? {

        return try {

            val parts =
                token.split(".")

            if (
                parts.size < 2
            ) {
                return null
            }

            val decoded =
                Base64.decode(
                    parts[1],
                    Base64.URL_SAFE or
                            Base64.NO_WRAP or
                            Base64.NO_PADDING
                )

            val payload =
                JSONObject(
                    String(
                        decoded,
                        StandardCharsets.UTF_8
                    )
                )

            payload
                .optString(
                    "sub",
                    ""
                )
                .ifBlank {
                    null
                }

        } catch (
            _: Exception
        ) {

            null
        }
    }

    private fun jwtExpirationMillis(
        token: String
    ): Long? {

        return try {

            val parts =
                token.split(".")

            if (
                parts.size < 2
            ) {
                return null
            }

            val decoded =
                Base64.decode(
                    parts[1],
                    Base64.URL_SAFE or
                            Base64.NO_WRAP or
                            Base64.NO_PADDING
                )

            val payload =
                JSONObject(
                    String(
                        decoded,
                        StandardCharsets.UTF_8
                    )
                )

            val exp =
                payload.optLong(
                    "exp",
                    0L
                )

            if (
                exp <= 0L
            ) {
                null
            } else {
                exp * 1000L
            }

        } catch (
            _: Exception
        ) {

            null
        }
    }

    private fun encodeValue(
        value: String
    ): String {

        return URLEncoder.encode(
            value,
            "UTF-8"
        )
    }

    private fun nowIso(): String {

        return SimpleDateFormat(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            Locale.US
        )
            .apply {
                timeZone =
                    TimeZone.getTimeZone(
                        "UTC"
                    )
            }
            .format(
                Date()
            )
    }

    private fun parseTimestampMillis(rawTimestamp: String): Long {
        val raw = rawTimestamp.trim()
        if (raw.isBlank() || raw.equals("null", ignoreCase = true)) return 0L

        return runCatching {
            java.time.Instant.parse(raw).toEpochMilli()
        }.getOrNull()
            ?: runCatching {
                java.time.OffsetDateTime.parse(raw).toInstant().toEpochMilli()
            }.getOrDefault(0L)
    }

    private fun isFutureTimestamp(rawTimestamp: String): Boolean =
        parseTimestampMillis(rawTimestamp) > System.currentTimeMillis()

    private fun formatTimeAgo(dateString: String): String =
        TimeFormatters.relativeOrDate(dateString)

    private fun commentVerificationBadge(row: JSONObject): VerificationBadge {
        return when (row.optString("verification_badge", "").uppercase(Locale.US)) {
            "GOLD" -> VerificationBadge.GOLD
            "BLUE" -> VerificationBadge.BLUE
            else -> VerificationBadge.NONE
        }
    }

    // COMMENTS
    // ============================================================
    suspend fun fetchComments(postId: String): List<Comment> = withContext(Dispatchers.IO) {
        if (!isValidUuid(postId)) return@withContext emptyList()
        getCurrentUserId() ?: throw IllegalStateException("Not authenticated.")

        val body = JSONObject().put("p_post_id", postId)
        val raw = executeRequest(
            newRequestBuilder("/rest/v1/rpc/get_post_comments", authenticated = true)
                .post(body.toString().toRequestBody(jsonMediaType))
                .build()
        ).use { response ->
            val responseBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException(
                    parseSupabaseError(responseBody, "Comments fetch failed.")
                )
            }
            responseBody
        }

        data class CommentRow(
            val id: String,
            val postId: String,
            val parentId: String?,
            val authorId: String,
            val username: String,
            val displayName: String,
            val avatar: String,
            val content: String,
            val time: String,
            val likes: Int,
            val isLiked: Boolean,
            val badge: VerificationBadge,
            val premiumStyleId: String?,
            val premiumStyleSource: String?,
        )

        val array = JSONArray(if (raw.isBlank()) "[]" else raw)
        val rows = buildList {
            for (index in 0 until array.length()) {
                val row = array.getJSONObject(index)
                val username = row.optString("username", "")
                    .removePrefix("@")
                    .trim()
                val displayName = row.optString("display_name", "")
                    .trim()
                    .ifBlank { username.ifBlank { "Blink user" } }
                add(
                    CommentRow(
                        id = row.optString("id", ""),
                        postId = row.optString("post_id", postId),
                        parentId = if (row.isNull("parent_comment_id")) {
                            null
                        } else {
                            row.optString("parent_comment_id", "").takeIf { it.isNotBlank() }
                        },
                        authorId = row.optString("author_id", ""),
                        username = username,
                        displayName = displayName,
                        avatar = row.optString("avatar_url", ""),
                        content = row.optString("content", ""),
                        time = formatTimeAgo(row.optString("created_at", "")),
                        likes = row.optInt("likes_count", 0),
                        isLiked = row.optBoolean("is_liked", false),
                        badge = commentVerificationBadge(row),
                        premiumStyleId = row.optString("premium_style_id", "")
                            .takeIf { it.isNotBlank() && it != "null" },
                        premiumStyleSource = row.optString("premium_style_source", "")
                            .takeIf { it.isNotBlank() && it != "null" },
                    )
                )
            }
        }

        val repliesByParent = rows
            .filter { it.parentId != null }
            .groupBy { it.parentId.orEmpty() }

        rows.filter { it.parentId == null }.map { row ->
            Comment(
                id = row.id,
                postId = row.postId,
                authorId = row.authorId,
                user = row.username,
                displayName = row.displayName,
                avatar = row.avatar,
                text = row.content,
                time = row.time,
                likes = row.likes,
                isLiked = row.isLiked,
                verificationBadge = row.badge,
                premiumStyleId = row.premiumStyleId,
                premiumStyleSource = row.premiumStyleSource,
                replies = repliesByParent[row.id].orEmpty().map { reply ->
                    CommentReply(
                        id = reply.id,
                        postId = reply.postId,
                        parentCommentId = row.id,
                        authorId = reply.authorId,
                        user = reply.username,
                        displayName = reply.displayName,
                        avatar = reply.avatar,
                        text = reply.content,
                        time = reply.time,
                        likes = reply.likes,
                        isLiked = reply.isLiked,
                        verificationBadge = reply.badge,
                        premiumStyleId = reply.premiumStyleId,
                        premiumStyleSource = reply.premiumStyleSource,
                    )
                }
            )
        }
    }

    suspend fun addComment(
        postId: String,
        text: String,
        parentCommentId: String?
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            if (!isValidUuid(postId)) return@withContext false
            if (parentCommentId != null && !isValidUuid(parentCommentId)) {
                return@withContext false
            }
            getCurrentUserId() ?: throw IllegalStateException("Not authenticated.")
            val cleanText = text.trim()
            if (cleanText.isEmpty() || cleanText.length > 2_000) return@withContext false

            val body = JSONObject().apply {
                put("p_post_id", postId)
                put("p_content", cleanText)
                put("p_parent_comment_id", parentCommentId ?: JSONObject.NULL)
            }
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/create_comment", authenticated = true)
                    .post(body.toString().toRequestBody(jsonMediaType))
                    .build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException(
                        parseSupabaseError(raw, "Comment creation failed.")
                    )
                }
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "addComment failed", e)
            false
        }
    }

    suspend fun toggleCommentLike(commentId: String, liked: Boolean): Boolean = withContext(Dispatchers.IO) {
        val uid=getCurrentUserId() ?: throw IllegalStateException("Not authenticated.")
        val request=if(liked)newRequestBuilder("/rest/v1/comment_likes",true).addHeader("Prefer","resolution=merge-duplicates").post(JSONObject().apply{put("comment_id",commentId);put("user_id",uid)}.toString().toRequestBody(jsonMediaType)).build()
        else newRequestBuilder("/rest/v1/comment_likes?comment_id=eq.${encodeValue(commentId)}&user_id=eq.${encodeValue(uid)}",true).delete().build()
        executeRequest(request).use{resp->val raw=resp.body?.string().orEmpty();if(!resp.isSuccessful)throw IllegalStateException(parseSupabaseError(raw,"Comment like update failed."))};true
    }

    suspend fun reportComment(commentId: String, reason: String): Boolean = withContext(Dispatchers.IO) {
        try {
            if (!isValidUuid(commentId)) return@withContext false
            val cleanReason = reason.trim()
            if (cleanReason.length !in 3..500) return@withContext false
            getCurrentUserId() ?: throw IllegalStateException("Not authenticated.")
            val body = JSONObject().apply {
                put("p_comment_id", commentId)
                put("p_reason", cleanReason)
            }
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/report_comment", authenticated = true)
                    .post(body.toString().toRequestBody(jsonMediaType))
                    .build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException(
                        parseSupabaseError(raw, "Comment report failed.")
                    )
                }
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "reportComment failed", e)
            false
        }
    }
    data class NotificationHistoryPage(
        val items: List<ActivityItem>,
        val activityCursor: com.blinkng.shared.notification.BlinkNotificationTimelinePolicy.Cursor?,
        val notificationCursor: com.blinkng.shared.notification.BlinkNotificationTimelinePolicy.Cursor?,
        val warning: String? = null,
        val notificationSourceUnavailable: Boolean = false,
        val activitySourceUnavailable: Boolean = false
    ) {
        val hasMore: Boolean get() = activityCursor != null || notificationCursor != null
    }

    suspend fun fetchActivities(): Result<List<ActivityItem>> =
        fetchActivitiesPage().map { it.items }

    suspend fun fetchActivitiesPage(
        activityBefore: com.blinkng.shared.notification.BlinkNotificationTimelinePolicy.Cursor? = null,
        notificationBefore: com.blinkng.shared.notification.BlinkNotificationTimelinePolicy.Cursor? = null,
        includeActivities: Boolean = true,
        includeNotifications: Boolean = true
    ): Result<NotificationHistoryPage> = withContext(Dispatchers.IO) {
        try {
            val uid = getCurrentUserId() ?: return@withContext Result.success(
                NotificationHistoryPage(emptyList(), null, null)
            )

            var activitySourceUnavailable = false
            var notificationSourceUnavailable = false
            suspend fun fetchArray(
                path: String,
                label: String,
                onUnavailable: () -> Unit
            ): JSONArray {
                return try {
                    val request = newRequestBuilder(path, authenticated = true).get().build()
                    executeRequest(request).use { response ->
                        val raw = response.body?.string().orEmpty()
                        if (!response.isSuccessful) {
                            throw IllegalStateException(parseSupabaseError(raw, "$label fetch failed."))
                        }
                        JSONArray(if (raw.isBlank()) "[]" else raw)
                    }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    onUnavailable()
                    Log.w(TAG, "$label fetch unavailable; continuing with remaining notification sources.", error)
                    JSONArray()
                }
            }

            val activityFilter = activityBefore?.let {
                com.blinkng.shared.notification.BlinkNotificationTimelinePolicy
                    .olderThanCursorFilter(it, ::encodeValue)
            }.orEmpty()
            val notificationFilter = notificationBefore?.let {
                com.blinkng.shared.notification.BlinkNotificationTimelinePolicy
                    .olderThanCursorFilter(it, ::encodeValue)
            }.orEmpty()
            val activityArray = if (includeActivities) fetchArray(
                "/rest/v1/activities?recipient_id=eq.${encodeValue(uid)}${activityFilter}&order=created_at.desc,id.desc&limit=100",
                "Activity"
            ) { activitySourceUnavailable = true } else JSONArray()
            val notificationArray = if (includeNotifications) fetchArray(
                "/rest/v1/notifications?user_id=eq.${encodeValue(uid)}&archived_at=is.null${notificationFilter}&order=created_at.desc,id.desc&limit=100",
                "Notification"
            ) { notificationSourceUnavailable = true } else JSONArray()

            val activityItems = buildList {
                for (i in 0 until activityArray.length()) {
                    val o = activityArray.getJSONObject(i)
                    val type = o.optString("activity_type")
                    add(
                        ActivityItem(
                            id = o.optString("id"),
                            user = o.optString("actor_id"),
                            avatar = "",
                            action = o.optString("message").ifBlank { type.replace('_', ' ') },
                            time = formatTimeAgo(o.optString("created_at")),
                            rawTimestamp = o.optString("created_at"),
                            isUnread = !o.optBoolean("is_read", false),
                            category = when (type.uppercase(Locale.US)) {
                                "LIKE", "LIKES", "BOOKMARK", "SAVE" -> NotificationFilter.LIKES
                                "COMMENT", "COMMENTS", "REPLY", "MENTION" -> NotificationFilter.COMMENTS
                                "MARKET", "ORDER", "MARKET_ORDER" -> NotificationFilter.MARKET
                                else -> NotificationFilter.ALL
                            },
                            targetPostId = o.optString("entity_id")
                                .takeIf { o.optString("entity_type").equals("post", true) },
                            targetMarketId = o.optString("entity_id")
                                .takeIf { o.optString("entity_type").equals("market", true) },
                            targetType = o.optString("entity_type").takeIf { it.isNotBlank() },
                            targetEntityId = o.optString("entity_id").takeIf { it.isNotBlank() },
                            targetResourceId = o.optString("entity_id").takeIf { it.isNotBlank() },
                            eventType = type
                        )
                    )
                }
            }

            val notificationItems = buildList {
                for (i in 0 until notificationArray.length()) {
                    val o = notificationArray.getJSONObject(i)
                    val id = o.optString("id")
                    if (id.isBlank()) continue

                    val type = o.optString("type").trim()
                    val text = o.optString("text")
                        .ifBlank { o.optString("title") }
                        .ifBlank { type.replace('_', ' ') }
                    val isMessage = type.equals("system", true) &&
                        text.contains("sent you a message", ignoreCase = true)
                    val postId = o.optString("post_id").takeIf { it.isNotBlank() }
                    val optionalTargetType = o.optString("target_type").takeIf { it.isNotBlank() }
                    val optionalTargetId = o.optString("target_id").takeIf { it.isNotBlank() }

                    add(
                        ActivityItem(
                            id = "notification:$id",
                            user = o.optString("actor_id"),
                            avatar = "",
                            action = text,
                            time = formatTimeAgo(o.optString("created_at")),
                            rawTimestamp = o.optString("created_at"),
                            isUnread = !o.optBoolean("is_read", false),
                            category = when (type.uppercase(Locale.US)) {
                                "LIKE", "REPOST", "SAVE" -> NotificationFilter.LIKES
                                "COMMENT", "REPLY", "MENTION" -> NotificationFilter.COMMENTS
                                "MARKET", "MARKET_ORDER", "ORDER" -> NotificationFilter.MARKET
                                else -> NotificationFilter.ALL
                            },
                            targetPostId = postId ?: optionalTargetId.takeIf {
                                optionalTargetType.equals("post", ignoreCase = true) ||
                                    optionalTargetType.equals("reel", ignoreCase = true)
                            },
                            targetMarketId = optionalTargetId.takeIf {
                                optionalTargetType.equals("market", ignoreCase = true)
                            },
                            targetType = when {
                                isMessage -> "CHAT"
                                !optionalTargetType.isNullOrBlank() -> optionalTargetType
                                postId != null -> "POST"
                                type.equals("follow", true) -> "PROFILE"
                                !type.equals("system", true) -> "PROFILE"
                                else -> "NOTIFICATION"
                            },
                            targetEntityId = id,
                            targetResourceId = optionalTargetId,
                            eventType = type,
                            previewText = o.optString("sub_text").takeIf { it.isNotBlank() },
                            actorIsVip = o.optBoolean("actor_is_vip", false),
                            vipPriority = o.optBoolean("vip_priority", false)
                        )
                    )
                }
            }

            // De-duplicate only matching canonical/legacy events. Previously, merely
            // having *any* canonical notification hid all legacy likes and comments.
            // Official announcements carry the exact shared notification id.
            val canonicalIds = notificationItems.mapNotNull { it.targetEntityId }.toHashSet()
            val legacyFallback = activityItems.filterNot { legacy ->
                val officialMirror = com.blinkng.shared.notification.BlinkNotificationTimelinePolicy
                    .isOfficialMirror(legacy.targetType, legacy.targetEntityId, canonicalIds)
                // Never infer an event type from its display text or hide unrelated history.
                val socialMirror = notificationItems.any { canonical ->
                    com.blinkng.shared.notification.BlinkNotificationTimelinePolicy.isSameSocialEvent(
                        legacy.user, canonical.user, legacy.eventType, canonical.eventType,
                        legacy.rawTimestamp, canonical.rawTimestamp,
                        legacy.targetPostId, canonical.targetPostId, canonical.targetType
                    )
                }
                officialMirror || socialMirror
            }
            val merged = (notificationItems + legacyFallback)
                .sortedWith { left, right ->
                    val byTime = com.blinkng.shared.notification.BlinkNotificationTimelinePolicy
                        .compareTimestamps(right.rawTimestamp, left.rawTimestamp)
                    if (byTime != 0) byTime else right.id.compareTo(left.id)
                }
                .distinctBy { it.id }
                // Each source fetches 100 rows. Retaining fewer than 200 would
                // discard fetched rows that pagination can never recover.
                .take(200)

            fun nextCursor(array: JSONArray): com.blinkng.shared.notification.BlinkNotificationTimelinePolicy.Cursor? {
                if (array.length() < 100) return null
                val last = array.optJSONObject(array.length() - 1) ?: return null
                val createdAt = last.optString("created_at")
                val id = last.optString("id")
                return if (createdAt.isBlank() || id.isBlank()) null
                else com.blinkng.shared.notification.BlinkNotificationTimelinePolicy.Cursor(createdAt, id)
            }
            Result.success(
                NotificationHistoryPage(
                    items = merged,
                    activityCursor = if (activitySourceUnavailable) null else nextCursor(activityArray),
                    notificationCursor = if (notificationSourceUnavailable) null else nextCursor(notificationArray),
                    warning = when {
                        activitySourceUnavailable && notificationSourceUnavailable ->
                            "Some activity and notification history couldn't be loaded. Showing saved items. Tap Refresh to retry."
                        activitySourceUnavailable ->
                            "Some activity history couldn't be loaded. Tap Refresh to retry."
                        notificationSourceUnavailable ->
                            "Some notifications couldn't be loaded. Tap Refresh to retry."
                        else -> null
                    },
                    notificationSourceUnavailable = notificationSourceUnavailable,
                    activitySourceUnavailable = activitySourceUnavailable
                )
            )
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.e(TAG, "fetchActivitiesPage exception", e)
            Result.failure(e)
        }
    }

    suspend fun recordActivity(
        recipientUsername: String,
        action: String,
        category: NotificationFilter = NotificationFilter.ALL,
        targetPostId: String? = null,
        targetMarketId: String? = null,
        targetUsername: String? = null,
        targetType: String? = null,
        previewText: String? = null
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            if (getCurrentUserId() == null) throw IllegalStateException("Not authenticated.")
            val rawEntity = targetPostId ?: targetMarketId
            val entityId = rawEntity?.takeIf { isValidUuid(it) }
            val entityType = targetType ?: when {
                targetPostId != null -> "POST"
                targetMarketId != null -> "MARKET"
                targetUsername != null -> "CHAT"
                else -> null
            }
            val body = JSONObject().apply {
                put("p_recipient_username", recipientUsername.removePrefix("@").trim())
                put("p_action", action.trim())
                put("p_category", category.name)
                if (!entityType.isNullOrBlank()) put("p_entity_type", entityType)
                if (entityId != null) put("p_entity_id", entityId)
            }
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/create_activity", true)
                    .post(body.toString().toRequestBody(jsonMediaType))
                    .build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException(parseSupabaseError(raw, "Activity creation failed."))
                }
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "recordActivity failed", e)
            false
        }
    }

    suspend fun archiveNotification(activityId: String): Boolean = withContext(Dispatchers.IO) {
        try {
            if (!activityId.startsWith("notification:")) return@withContext false
            val rowId = activityId.removePrefix("notification:")
            if (!Regex("(?i)^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$").matches(rowId)) {
                return@withContext false
            }
            val body = JSONObject().put("p_notification_id", rowId)
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/blink_archive_notification", true)
                    .post(body.toString().toRequestBody(jsonMediaType)).build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException(parseSupabaseError(raw, "Could not archive notification."))
                }
                raw.trim().trim('"').equals("true", ignoreCase = true)
            }
        } catch (e: Exception) {
            Log.e(TAG, "archiveNotification failed", e)
            false
        }
    }

    suspend fun restoreNotification(activityId: String): Boolean = withContext(Dispatchers.IO) {
        try {
            if (!activityId.startsWith("notification:")) return@withContext false
            val rowId = activityId.removePrefix("notification:")
            if (!Regex("(?i)^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$").matches(rowId)) {
                return@withContext false
            }
            val body = JSONObject().put("p_notification_id", rowId)
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/blink_restore_notification", true)
                    .post(body.toString().toRequestBody(jsonMediaType)).build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException(parseSupabaseError(raw, "Could not restore notification."))
                }
                raw.trim().trim('"').equals("true", ignoreCase = true)
            }
        } catch (e: Exception) {
            Log.e(TAG, "restoreNotification failed", e)
            false
        }
    }

    suspend fun markActivityRead(activityId: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val uid = getCurrentUserId() ?: throw IllegalStateException("Not authenticated.")
            val isNotification = activityId.startsWith("notification:")
            val rowId = activityId.removePrefix("notification:")
            if (rowId.isBlank()) return@withContext false

            val table = if (isNotification) "notifications" else "activities"
            val ownerField = if (isNotification) "user_id" else "recipient_id"
            val body = JSONObject().put("is_read", true)
            executeRequest(
                newRequestBuilder(
                    "/rest/v1/$table?id=eq.${encodeValue(rowId)}&$ownerField=eq.${encodeValue(uid)}",
                    true
                ).patch(body.toString().toRequestBody(jsonMediaType)).build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException(parseSupabaseError(raw, "Could not mark notification read."))
                }
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "markActivityRead failed", e)
            false
        }
    }

    suspend fun markActivityUnread(activityId: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val uid = getCurrentUserId() ?: throw IllegalStateException("Not authenticated.")
            val isNotification = activityId.startsWith("notification:")
            val rowId = activityId.removePrefix("notification:")
            if (rowId.isBlank()) return@withContext false

            val table = if (isNotification) "notifications" else "activities"
            val ownerField = if (isNotification) "user_id" else "recipient_id"
            val body = JSONObject().put("is_read", false)
            executeRequest(
                newRequestBuilder(
                    "/rest/v1/$table?id=eq.${encodeValue(rowId)}&$ownerField=eq.${encodeValue(uid)}",
                    true
                ).patch(body.toString().toRequestBody(jsonMediaType)).build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException(parseSupabaseError(raw, "Could not mark notification unread."))
                }
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "markActivityUnread failed", e)
            false
        }
    }

    suspend fun markAllActivitiesRead(): Boolean = withContext(Dispatchers.IO) {
        try {
            val uid = getCurrentUserId() ?: throw IllegalStateException("Not authenticated.")
            // New backend applies both tables atomically, with auth.uid() ownership and RLS.
            // Keep an older-server fallback until the versioned migration is deployed.
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/mark_all_my_notifications_read_atomic", true)
                    .post("{}".toRequestBody(jsonMediaType)).build()
            ).use { response ->
                if (response.isSuccessful) return@withContext true
                val raw = response.body?.string().orEmpty()
                if (!(response.code == 404 && raw.contains("PGRST202"))) {
                    throw IllegalStateException(parseSupabaseError(raw, "Could not mark all notifications read."))
                }
            }
            val body = JSONObject().put("is_read", true)
            val targets = listOf(
                "activities" to "recipient_id",
                "notifications" to "user_id"
            )

            for ((table, ownerField) in targets) {
                executeRequest(
                    newRequestBuilder(
                        "/rest/v1/$table?$ownerField=eq.${encodeValue(uid)}&is_read=eq.false",
                        true
                    ).patch(body.toString().toRequestBody(jsonMediaType)).build()
                ).use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        throw IllegalStateException(
                            parseSupabaseError(raw, "Could not mark all notifications read.")
                        )
                    }
                }
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "markAllActivitiesRead failed", e)
            false
        }
    }
    suspend fun recordSkillEndorsement(targetUsername:String,skillName:String,endorserUsername:String):Boolean=withContext(Dispatchers.IO){try{val actor=getCurrentUserId()?:throw IllegalStateException("Not authenticated.");val profile=fetchProfileByUsername(targetUsername.removePrefix("@"))?:return@withContext false;val skillsRaw=executeRequest(newRequestBuilder("/rest/v1/skills?normalized_name=eq.${encodeValue(skillName.trim().lowercase(Locale.US))}&select=id&limit=1",true).get().build()).use{r->val b=r.body?.string().orEmpty();if(!r.isSuccessful)throw IllegalStateException(parseSupabaseError(b,"Skill lookup failed."));b};val skillId=JSONArray(if(skillsRaw.isBlank())"[]" else skillsRaw).optJSONObject(0)?.optString("id")?:return@withContext false;val body=JSONObject().apply{put("skill_id",skillId);put("profile_user_id",profile.id);put("endorser_user_id",actor)};executeRequest(newRequestBuilder("/rest/v1/skill_endorsements",true).addHeader("Prefer","resolution=merge-duplicates").post(body.toString().toRequestBody(jsonMediaType)).build()).use{r->val b=r.body?.string().orEmpty();if(!r.isSuccessful)throw IllegalStateException(parseSupabaseError(b,"Skill endorsement failed."));true}}catch(e:Exception){Log.e(TAG,"recordSkillEndorsement failed",e);false}}

    suspend fun submitVerificationRequest(
        tier: String,
        paymentReference: String,
        amount: Int
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            if (getCurrentUserId() == null) throw IllegalStateException("Not authenticated.")
            val submitted = JSONObject().apply {
                put("payment_reference", paymentReference.trim())
                put("amount", amount)
                put("currency", "NGN")
                put("provider", "paystack")
                put("client_status", "unverified")
            }
            val body = JSONObject().apply {
                put("p_verification_type", tier.uppercase(Locale.US))
                put("p_submitted_data", submitted)
            }
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/submit_verification_request", true)
                    .post(body.toString().toRequestBody(jsonMediaType))
                    .build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException(parseSupabaseError(raw, "Verification request failed."))
                }
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "submitVerificationRequest failed", e)
            false
        }
    }

    suspend fun recordTriviaResult(questionId: String, correct: Boolean): GameActionResult? =
        withContext(Dispatchers.IO) {
            try {
                val body = JSONObject().apply {
                    put("p_question_id", questionId.trim())
                    put("p_correct", correct)
                }
                executeRequest(
                    newRequestBuilder("/rest/v1/rpc/record_trivia_result", true)
                        .post(body.toString().toRequestBody(jsonMediaType))
                        .build()
                ).use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        throw IllegalStateException(parseSupabaseError(raw, "Could not record trivia result."))
                    }
                    val obj = if (raw.trim().startsWith("[")) {
                        JSONArray(raw).optJSONObject(0) ?: JSONObject()
                    } else JSONObject(if (raw.isBlank()) "{}" else raw)
                    GameActionResult(
                        awardedScore = obj.optInt("awardedScore", 0),
                        awardedCoins = obj.optInt("awardedCoins", 0),
                        streak = obj.optInt("streak", 0),
                        bestStreak = obj.optInt("bestStreak", 0)
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "recordTriviaResult failed", e)
                null
            }
        }

    /** Save a draft or submit an entire seller application in one database transaction. */
    suspend fun saveMarketSellerApplication(draft: SellerApplicationDraft, submit: Boolean): JSONObject =
        withContext(Dispatchers.IO) {
            val payload = JSONObject()
                .put("p_store_name", draft.storeName)
                .put("p_kind", draft.sellerKind)
                .put("p_logo_url", draft.logoUrl.takeIf(String::isNotBlank) ?: JSONObject.NULL)
                .put("p_banner_url", draft.bannerUrl.takeIf(String::isNotBlank) ?: JSONObject.NULL)
                .put("p_description", draft.description)
                .put("p_state", draft.state)
                .put("p_city", draft.city)
                .put("p_university", draft.university)
                .put("p_pickup_location", draft.pickupLocation)
                .put("p_categories", JSONArray(draft.categories))
                .put("p_delivery", draft.offersDelivery)
                .put("p_pickup", draft.offersPickup)
                .put("p_delivery_areas", JSONArray(draft.deliveryAreas))
                .put("p_delivery_fee", draft.deliveryFee)
                .put("p_operating_hours", draft.operatingHours)
                .put("p_phone", draft.phone)
                .put("p_whatsapp", draft.whatsapp)
                .put("p_show_phone", draft.showPhone)
                .put("p_show_whatsapp", draft.showWhatsapp)
                .put("p_submit", submit)
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/save_market_seller_application", true)
                    .post(payload.toString().toRequestBody(jsonMediaType)).build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw IllegalStateException(
                    parseSupabaseError(raw, "Seller application could not be saved (HTTP ${response.code}).")
                )
                JSONObject(raw.ifBlank { "{}" })
            }
        }

    suspend fun getMyMarketSellerApplication(): JSONObject = withContext(Dispatchers.IO) {
        executeRequest(newRequestBuilder("/rest/v1/rpc/get_my_market_seller_application", true)
            .post("{}".toRequestBody(jsonMediaType)).build()).use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IllegalStateException(
                parseSupabaseError(raw, "Could not load your Market application.")
            )
            JSONObject(raw.ifBlank { "{}" })
        }
    }

    suspend fun requestMarketUniversityAddition(name: String, state: String, ownership: String): Boolean =
        withContext(Dispatchers.IO) {
            val payload = JSONObject().put("p_name", name.trim())
                .put("p_state", state.trim()).put("p_ownership", ownership.trim())
            executeRequest(newRequestBuilder("/rest/v1/rpc/request_market_university_addition", true)
                .post(payload.toString().toRequestBody(jsonMediaType)).build()).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw IllegalStateException(
                    parseSupabaseError(raw, "University request could not be sent.")
                )
                raw.trim().trim('"').equals("true", ignoreCase = true)
            }
        }

    suspend fun appealMarketSellerDecision(reason: String): Boolean = withContext(Dispatchers.IO) {
        val payload = JSONObject().put("p_reason", reason.trim())
        executeRequest(newRequestBuilder("/rest/v1/rpc/appeal_market_seller_decision", true)
            .post(payload.toString().toRequestBody(jsonMediaType)).build()).use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IllegalStateException(
                parseSupabaseError(raw, "Your seller appeal could not be sent.")
            )
            raw.trim().trim('"').equals("true", ignoreCase = true)
        }
    }

    suspend fun registerVerifiedMarketSeller(
        storeName: String,
        phone: String,
        whatsapp: String,
        state: String,
        city: String,
        university: String
    ): Boolean = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("p_store_name", storeName.trim())
            .put("p_phone", phone.trim())
            .put("p_whatsapp", whatsapp.trim())
            .put("p_state", state.trim())
            .put("p_city", city.trim())
            .put("p_university", university.trim())
        executeRequest(
            newRequestBuilder("/rest/v1/rpc/register_verified_market_seller", true)
                .post(body.toString().toRequestBody(jsonMediaType))
                .build()
        ).use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException(
                    parseSupabaseError(raw, "Seller registration failed (HTTP ${response.code}).")
                )
            }
            if (!raw.trim().trim('"').equals("true", ignoreCase = true)) {
                throw IllegalStateException("The server did not confirm seller registration. Please try again.")
            }
            true
        }
    }

    /** All seller actions use Supabase authentication; the server enforces authorization. */
    suspend fun completeMarketSellerProfile(
        kind: String,
        description: String,
        category: String,
        delivery: Boolean,
        pickup: Boolean
    ): Boolean = withContext(Dispatchers.IO) {
        val payload = JSONObject()
            .put("p_kind", kind)
            .put("p_description", description)
            .put("p_categories", JSONArray().put(category))
            .put("p_delivery", delivery)
            .put("p_pickup", pickup)
            .put("p_logo_url", JSONObject.NULL)
        executeRequest(
            newRequestBuilder("/rest/v1/rpc/complete_market_seller_profile", true)
                .post(payload.toString().toRequestBody(jsonMediaType)).build()
        ).use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException(
                    parseSupabaseError(raw, "Seller profile setup failed (HTTP ${response.code}).")
                )
            }
            if (raw.trim().trim('"') != "true") {
                throw IllegalStateException("The server did not confirm your seller profile. Please try again.")
            }
            true
        }
    }

    suspend fun requestMarketModerationReview(itemId: String, reason: String): Boolean =
        withContext(Dispatchers.IO) {
            if (!isValidUuid(itemId) || reason.trim().length !in 15..1000) {
                return@withContext false
            }
            runCatching {
                val payload = JSONObject()
                    .put("p_item", itemId)
                    .put("p_post", JSONObject.NULL)
                    .put("p_reason", reason.trim())
                executeRequest(
                    newRequestBuilder("/rest/v1/rpc/request_market_content_review",true)
                        .post(payload.toString().toRequestBody(jsonMediaType)).build()
                ).use { it.isSuccessful }
            }.getOrDefault(false)
        }

    suspend fun getMarketSellerDashboard(): JSONObject? = withContext(Dispatchers.IO) {
        runCatching {
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/get_my_market_dashboard", true)
                    .post("{}".toRequestBody(jsonMediaType)).build()
            ).use { response ->
                if (!response.isSuccessful) return@use null
                JSONObject(response.body?.string().orEmpty().ifBlank { "{}" })
            }
        }.getOrNull()
    }

    suspend fun getMarketSellerCard(sellerId: String): JSONObject? = withContext(Dispatchers.IO) {
        if (!isValidUuid(sellerId)) return@withContext null
        runCatching {
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/get_market_public_seller_card", true)
                    .post(JSONObject().put("p_user", sellerId).toString().toRequestBody(jsonMediaType)).build()
            ).use { response ->
                if (!response.isSuccessful) return@use null
                JSONObject(response.body?.string().orEmpty().ifBlank { "{}" })
            }
        }.getOrNull()
    }

    /** Fetch offers in bounded pages; the UI must not lose older actionable offers. */
    suspend fun fetchMyMarketOffers(offset: Int = 0, limit: Int = 25): JSONArray? = withContext(Dispatchers.IO) {
        runCatching {
            val userId = getCurrentUserId() ?: return@runCatching JSONArray()
            val safeOffset = offset.coerceAtLeast(0)
            val safeLimit = limit.coerceIn(1, 100)
            executeRequest(
                newRequestBuilder(
                    "/rest/v1/market_offers?select=id,item_id,buyer_id,seller_id,asking_price,proposed_price,status,message,created_at&or=(buyer_id.eq.$userId,seller_id.eq.$userId)&order=created_at.desc,id.desc&limit=$safeLimit&offset=$safeOffset",
                    true
                ).get().build()
            ).use { response ->
                if (!response.isSuccessful) return@use null
                JSONArray(response.body?.string().orEmpty().ifBlank { "[]" })
            }
        }.getOrNull()
    }

    suspend fun respondMarketOffer(
        offerId: String, action: String, counterAmount: Long? = null,
        message: String = ""
    ): Boolean = withContext(Dispatchers.IO) {
        if (!isValidUuid(offerId)) return@withContext false
        runCatching {
            val request = JSONObject()
                .put("p_offer",offerId)
                .put("p_action",action)
                .put("p_counter_amount",counterAmount ?: JSONObject.NULL)
                .put("p_note",message.take(500))
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/respond_market_offer",true)
                    .post(request.toString().toRequestBody(jsonMediaType)).build()
            ).use { response -> response.isSuccessful && response.body?.string().orEmpty().trim().trim('"')=="true" }
        }.getOrDefault(false)
    }

    suspend fun makeMarketOffer(itemId: String, amount: Long, message: String): Boolean =
        withContext(Dispatchers.IO) {
            if (!isValidUuid(itemId) || amount <= 0L) return@withContext false
            runCatching {
                val body = JSONObject().put("p_item", itemId)
                    .put("p_amount", amount).put("p_note", message.take(500))
                executeRequest(newRequestBuilder("/rest/v1/rpc/make_market_offer", true)
                    .post(body.toString().toRequestBody(jsonMediaType)).build()).use { it.isSuccessful }
            }.getOrDefault(false)
        }

    suspend fun fetchMyMarketOrders(): JSONArray? = withContext(Dispatchers.IO) {
        runCatching {
            val uid = getCurrentUserId() ?: return@runCatching JSONArray()
            executeRequest(
                newRequestBuilder(
                    "/rest/v1/marketplace_orders?select=id,item_id,buyer_id,seller_id,status,quantity,total_price,created_at&or=(buyer_id.eq.$uid,seller_id.eq.$uid)&order=created_at.desc&limit=60",
                    true
                ).get().build()
            ).use { response ->
                if (!response.isSuccessful) return@use null
                JSONArray(response.body?.string().orEmpty().ifBlank { "[]" })
            }
        }.getOrNull()
    }

    suspend fun openMarketDispute(orderId: String, reason: String, details: String): Boolean =
        withContext(Dispatchers.IO) {
            if (!isValidUuid(orderId) || reason.trim().length < 8) return@withContext false
            runCatching {
                val body = JSONObject().put("p_order", orderId)
                    .put("p_reason", reason.trim()).put("p_details", details.take(2000))
                executeRequest(newRequestBuilder("/rest/v1/rpc/open_market_dispute", true)
                    .post(body.toString().toRequestBody(jsonMediaType)).build()).use { it.isSuccessful }
            }.getOrDefault(false)
        }

    suspend fun confirmMarketAvailability(itemId: String): Boolean =
        withContext(Dispatchers.IO) {
            if (!isValidUuid(itemId)) return@withContext false
            runCatching {
                val body = JSONObject().put("p_item", itemId)
                executeRequest(newRequestBuilder("/rest/v1/rpc/confirm_market_listing_availability", true)
                    .post(body.toString().toRequestBody(jsonMediaType)).build()).use { it.isSuccessful }
            }.getOrDefault(false)
        }

    suspend fun fetchProfileFollowerHistory(
        profileId: String,
        days: Int = 30
    ): List<ProfileFollowerPoint> = withContext(Dispatchers.IO) {
        if (!isValidUuid(profileId)) return@withContext emptyList()
        try {
            val body = JSONObject()
                .put("p_profile_id", profileId)
                .put("p_days", days.coerceIn(1, 90))
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/get_profile_follower_history", true)
                    .post(body.toString().toRequestBody(jsonMediaType))
                    .build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) return@withContext emptyList()
                val array = JSONArray(if (raw.isBlank()) "[]" else raw)
                buildList {
                    for (i in 0 until array.length()) {
                        val item = array.optJSONObject(i) ?: continue
                        add(
                            ProfileFollowerPoint(
                                date = item.optString("snapshot_date"),
                                followerCount = item.optInt("follower_count", 0).coerceAtLeast(0)
                            )
                        )
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "fetchProfileFollowerHistory failed", e)
            emptyList()
        }
    }

    suspend fun fetchProfileConnections(
        profileId: String,
        kind: ProfileConnectionKind,
        limit: Int = 100,
        throwOnError: Boolean = false
    ): List<UserProfile> = withContext(Dispatchers.IO) {
        if (!isValidUuid(profileId)) return@withContext emptyList()
        try {
            val body = JSONObject()
                .put("p_profile_id", profileId)
                .put("p_kind", kind.name)
                .put("p_limit", limit.coerceIn(1, 200))
            suspend fun requestConnections(rpc: String): JSONArray? {
                val request = newRequestBuilder("/rest/v1/rpc/$rpc", true)
                    .post(body.toString().toRequestBody(jsonMediaType))
                    .build()
                return executeRequest(request).use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        Log.w(TAG, "Profile connections projection $rpc unavailable status=${response.code}")
                        null
                    } else JSONArray(if (raw.isBlank()) "[]" else raw)
                }
            }
            val array = requestConnections("get_profile_connections_with_verification")
                ?: requestConnections("get_profile_connections")
                ?: run {
                    if (throwOnError) throw IllegalStateException("Cannot load followers right now.")
                    return@withContext emptyList()
                }
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    parseUserProfile(item).takeIf { it.id.isNotBlank() }?.let(::add)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "fetchProfileConnections failed", e)
            if (throwOnError) throw e
            emptyList()
        }
    }

    suspend fun getProfileNotificationPreference(profileId: String): ProfileNotificationMode =
        withContext(Dispatchers.IO) {
            if (!isValidUuid(profileId)) return@withContext ProfileNotificationMode.OFF
            try {
                val body = JSONObject().put("p_profile_id", profileId)
                executeRequest(
                    newRequestBuilder("/rest/v1/rpc/get_profile_notification_preference", true)
                        .post(body.toString().toRequestBody(jsonMediaType))
                        .build()
                ).use { response ->
                    if (!response.isSuccessful) return@withContext ProfileNotificationMode.OFF
                    val raw = response.body?.string().orEmpty().trim().trim('"')
                    ProfileNotificationMode.fromWire(raw)
                }
            } catch (_: Exception) {
                ProfileNotificationMode.OFF
            }
        }

    suspend fun setProfileNotificationPreference(
        profileId: String,
        mode: ProfileNotificationMode
    ): Boolean = withContext(Dispatchers.IO) {
        if (!isValidUuid(profileId)) return@withContext false
        try {
            val body = JSONObject()
                .put("p_profile_id", profileId)
                .put("p_mode", mode.name)
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/set_profile_notification_preference", true)
                    .post(body.toString().toRequestBody(jsonMediaType))
                    .build()
            ).use { response ->
                response.body?.close()
                response.isSuccessful
            }
        } catch (e: Exception) {
            Log.w(TAG, "setProfileNotificationPreference failed", e)
            false
        }
    }

    suspend fun isProfileMuted(profileId: String): Boolean = withContext(Dispatchers.IO) {
        if (!isValidUuid(profileId)) return@withContext false
        val uid = getCurrentUserId() ?: return@withContext false
        try {
            val body = JSONObject().put("p_profile_id", profileId)
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/is_profile_muted", true)
                    .post(body.toString().toRequestBody(jsonMediaType))
                    .build()
            ).use { response ->
                val raw = response.body?.string().orEmpty().trim()
                if (response.isSuccessful) return@withContext raw.equals("true", true)
            }
        } catch (_: Exception) {
            // Fall through to the existing muted_users table for compatibility.
        }

        try {
            executeRequest(
                newRequestBuilder(
                    "/rest/v1/muted_users?user_id=eq.${encodeValue(uid)}&muted_id=eq.${encodeValue(profileId)}&select=id&limit=1",
                    true
                ).get().build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                response.isSuccessful && raw.isNotBlank() && raw != "[]"
            }
        } catch (_: Exception) {
            false
        }
    }

    suspend fun setProfileMuted(profileId: String, muted: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            if (!isValidUuid(profileId)) return@withContext false
            val uid = getCurrentUserId() ?: return@withContext false
            try {
                val body = JSONObject()
                    .put("p_profile_id", profileId)
                    .put("p_muted", muted)
                executeRequest(
                    newRequestBuilder("/rest/v1/rpc/set_profile_muted", true)
                        .post(body.toString().toRequestBody(jsonMediaType))
                        .build()
                ).use { response ->
                    response.body?.close()
                    if (response.isSuccessful) return@withContext true
                }
            } catch (_: Exception) {
                // Compatibility fallback below.
            }

            try {
                val request = if (muted) {
                    val body = JSONObject().put("user_id", uid).put("muted_id", profileId)
                    newRequestBuilder("/rest/v1/muted_users", true)
                        .addHeader("Prefer", "resolution=merge-duplicates")
                        .post(body.toString().toRequestBody(jsonMediaType))
                        .build()
                } else {
                    newRequestBuilder(
                        "/rest/v1/muted_users?user_id=eq.${encodeValue(uid)}&muted_id=eq.${encodeValue(profileId)}",
                        true
                    ).delete().build()
                }
                executeRequest(request).use { response ->
                    response.body?.close()
                    response.isSuccessful
                }
            } catch (e: Exception) {
                Log.w(TAG, "setProfileMuted fallback failed", e)
                false
            }
        }

    suspend fun reportUser(profileId: String, reason: String): Boolean = withContext(Dispatchers.IO) {
        if (!isValidUuid(profileId) || reason.trim().length < 3) return@withContext false
        try {
            val body = JSONObject().put("p_user_id", profileId).put("p_reason", reason.trim())
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/report_user", true)
                    .post(body.toString().toRequestBody(jsonMediaType))
                    .build()
            ).use { response ->
                response.body?.close()
                response.isSuccessful
            }
        } catch (e: Exception) {
            Log.w(TAG, "reportUser failed", e)
            false
        }
    }

    suspend fun blockUser(profileId: String): Boolean = withContext(Dispatchers.IO) {
        if (!isValidUuid(profileId)) return@withContext false
        try {
            val body = JSONObject().put("p_target_id", profileId)
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/block_user", true)
                    .post(body.toString().toRequestBody(jsonMediaType))
                    .build()
            ).use { response ->
                response.body?.close()
                response.isSuccessful
            }
        } catch (e: Exception) {
            Log.w(TAG, "blockUser failed", e)
            false
        }
    }

    suspend fun unblockUser(profileId: String): Boolean = withContext(Dispatchers.IO) {
        if (!isValidUuid(profileId)) return@withContext false
        try {
            val body = JSONObject().put("p_target_id", profileId)
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/unblock_user", true)
                    .post(body.toString().toRequestBody(jsonMediaType))
                    .build()
            ).use { response ->
                response.body?.close()
                response.isSuccessful
            }
        } catch (e: Exception) {
            Log.w(TAG, "unblockUser failed", e)
            false
        }
    }

    suspend fun setProfilePin(contentId: String, pinned: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            if (!isValidUuid(contentId)) return@withContext false
            try {
                val body = JSONObject()
                    .put("p_content_id", contentId)
                    .put("p_pinned", pinned)
                executeRequest(
                    newRequestBuilder("/rest/v1/rpc/set_profile_pin", true)
                        .post(body.toString().toRequestBody(jsonMediaType))
                        .build()
                ).use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        Log.w(TAG, "setProfilePin failed body=$raw")
                        return@withContext false
                    }
                    true
                }
            } catch (e: Exception) {
                Log.w(TAG, "setProfilePin failed", e)
                false
            }
        }

    suspend fun reportPost(postId: String, reason: String): Boolean = withContext(Dispatchers.IO) {
        try {
            if (!isValidUuid(postId)) return@withContext false
            val body = JSONObject().apply {
                put("p_post_id", postId)
                put("p_reason", reason.trim())
            }
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/report_post", true)
                    .post(body.toString().toRequestBody(jsonMediaType))
                    .build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException(parseSupabaseError(raw, "Report submission failed."))
                }
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "reportPost failed", e)
            false
        }
    }

    suspend fun muteUser(username: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val uid = getCurrentUserId() ?: throw IllegalStateException("Not authenticated.")
            val target = fetchProfileByUsername(username.removePrefix("@")) ?: return@withContext false
            if (target.id == uid) return@withContext false
            val body = JSONObject().apply {
                put("user_id", uid)
                put("muted_id", target.id)
            }
            executeRequest(
                newRequestBuilder("/rest/v1/muted_users", true)
                    .addHeader("Prefer", "resolution=merge-duplicates")
                    .post(body.toString().toRequestBody(jsonMediaType))
                    .build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException(parseSupabaseError(raw, "Mute failed."))
                }
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "muteUser failed", e)
            false
        }
    }

    suspend fun fetchMutedUsernames(): Set<String> = withContext(Dispatchers.IO) {
        try {
            val uid = getCurrentUserId() ?: return@withContext emptySet()
            val raw = executeRequest(
                newRequestBuilder("/rest/v1/muted_users?user_id=eq.${encodeValue(uid)}&select=muted_id", true)
                    .get().build()
            ).use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) return@withContext emptySet()
                body
            }
            val arr = JSONArray(if (raw.isBlank()) "[]" else raw)
            buildSet {
                for (i in 0 until arr.length()) {
                    val id = arr.optJSONObject(i)?.optString("muted_id").orEmpty()
                    if (isValidUuid(id)) {
                        fetchProfileById(id)?.username
                            ?.takeIf { it.isNotBlank() && !it.equals("null", true) }
                            ?.let { add(it.lowercase(Locale.US)) }
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "fetchMutedUsernames failed", e)
            emptySet()
        }
    }

    suspend fun sharePost(postId: String, shareType: String = "share"): Boolean =
        withContext(Dispatchers.IO) {
            try {
                if (!isValidUuid(postId)) return@withContext false
                val body = JSONObject().apply {
                    put("p_post_id", postId)
                    put("p_share_type", shareType)
                }
                executeRequest(
                    newRequestBuilder("/rest/v1/rpc/share_post", true)
                        .post(body.toString().toRequestBody(jsonMediaType))
                        .build()
                ).use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        throw IllegalStateException(parseSupabaseError(raw, "Share failed."))
                    }
                    true
                }
            } catch (e: Exception) {
                Log.e(TAG, "sharePost failed", e)
                false
            }
        }


    /** Updates the authenticated recovery session password. */
    suspend fun updatePassword(newPassword: String): Result<Unit> = withContext(Dispatchers.IO) {
        val strongPassword = newPassword.length >= 8 &&
            newPassword.any(Char::isLowerCase) &&
            newPassword.any(Char::isUpperCase) &&
            newPassword.any(Char::isDigit) &&
            newPassword.any { !it.isLetterOrDigit() && !it.isWhitespace() }
        if (!strongPassword) {
            return@withContext Result.failure(
                Exception("Use at least 8 characters with uppercase, lowercase, a number, and a symbol.")
            )
        }
        try {
            val body = JSONObject().put("password", newPassword)
            val request = newRequestBuilder("/auth/v1/user", authenticated = true)
                .put(body.toString().toRequestBody(jsonMediaType))
                .build()
            executeRequest(request).use { response ->
                val responseBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        Exception(parseSupabaseError(responseBody, "Unable to update password."))
                    )
                }
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Log.e(TAG, "AUTH_UPDATE_PASSWORD exception", e)
            Result.failure(Exception(e.message ?: "Unable to update password."))
        }
    }


    /**
     * Visitor history is entirely opt-in and owner-scoped in the backend.
     * Do not fall back to activity notifications if this migration is unavailable.
     * Server RPCs authoritatively enforce mutual consent, blocking and deletion.
     */
    private suspend fun profileVisitRpc(name: String, args: JSONObject = JSONObject()): JSONObject {
        check(isAuthenticated()) { "Sign in to manage profile visitor history." }
        return executeRequest(
            newRequestBuilder("/rest/v1/rpc/$name", authenticated = true)
                .post(args.toString().toRequestBody(jsonMediaType))
                .build()
        ).use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException("Private profile visitor history is not available right now.")
            }
            JSONObject(raw)
        }
    }

    suspend fun getMyProfileVisitSettings(): Result<ProfileVisitSettings> =
        withContext(Dispatchers.IO) {
            runCatching {
                val data = profileVisitRpc("get_my_profile_visit_settings")
                ProfileVisitSettings(
                    participate = data.optBoolean("participate", false),
                    notifyVisits = data.optBoolean("notify_visits", false)
                )
            }
        }

    suspend fun setMyProfileVisitSettings(
        participate: Boolean,
        notifyVisits: Boolean
    ): Result<ProfileVisitSettings> = withContext(Dispatchers.IO) {
        runCatching {
            val data = profileVisitRpc(
                "set_my_profile_visit_settings",
                JSONObject().put("p_participate", participate)
                    .put("p_notify_visits", participate && notifyVisits)
            )
            ProfileVisitSettings(
                participate = data.optBoolean("participate", false),
                notifyVisits = data.optBoolean("notify_visits", false)
            )
        }
    }

    suspend fun listMyProfileVisitors(): Result<ProfileVisitHistory> =
        withContext(Dispatchers.IO) {
            runCatching {
                val data = profileVisitRpc("list_my_profile_visitors")
                val visitors = data.optJSONArray("visitors") ?: JSONArray()
                val items = buildList {
                    for (index in 0 until visitors.length()) {
                        val item = visitors.optJSONObject(index) ?: continue
                        val id = item.optString("id")
                        val username = item.optString("username")
                        if (id.isBlank() || username.isBlank()) continue
                        add(ProfileVisitor(
                            id = id, username = username,
                            fullName = item.optString("full_name").ifBlank { username },
                            avatarUrl = item.optString("avatar_url"),
                            visitedAt = item.optString("last_visited_at")
                        ))
                    }
                }
                ProfileVisitHistory(
                    enabled = data.optBoolean("enabled", false),
                    seenThrough = data.optString("seen_through"),
                    visitors = items
                )
            }
        }

    suspend fun countMyNewProfileVisitors(): Int = withContext(Dispatchers.IO) {
        if (!isAuthenticated()) return@withContext 0
        runCatching {
            executeRequest(
                newRequestBuilder("/rest/v1/rpc/count_my_new_profile_visitors", true)
                    .post("{}".toRequestBody(jsonMediaType)).build()
            ).use { response ->
                if (!response.isSuccessful) return@use 0
                response.body?.string().orEmpty().trim().toIntOrNull()?.coerceAtLeast(0) ?: 0
            }
        }.getOrDefault(0)
    }

    suspend fun acknowledgeMyProfileVisitorsSeen(watermark: String): Boolean =
        withContext(Dispatchers.IO) {
            if (!isAuthenticated() || watermark.isBlank()) return@withContext false
            runCatching {
                executeRequest(
                    newRequestBuilder("/rest/v1/rpc/ack_my_profile_visitors_seen", true)
                        .post(JSONObject().put("p_seen_through", watermark).toString()
                            .toRequestBody(jsonMediaType)).build()
                ).use { response ->
                    response.isSuccessful &&
                        response.body?.string().orEmpty().trim() == "true"
                }
            }.getOrDefault(false)
        }

    /** Retrieves totals across all active content, not just the client's current page. */
    suspend fun getProfileContentMetrics(profileId: String): ProfileContentMetrics? =
        withContext(Dispatchers.IO) {
            if (!isAuthenticated() || !isValidUuid(profileId)) return@withContext null
            runCatching {
                executeRequest(
                    newRequestBuilder("/rest/v1/rpc/get_profile_content_metrics", true)
                        .post(JSONObject().put("p_profile_id", profileId).toString()
                            .toRequestBody(jsonMediaType)).build()
                ).use { response ->
                    if (!response.isSuccessful) return@use null
                    val data = JSONObject(response.body?.string().orEmpty())
                    ProfileContentMetrics(
                        posts = data.optLong("posts").coerceAtLeast(0L),
                        reels = data.optLong("reels").coerceAtLeast(0L),
                        views = data.optLong("views").coerceAtLeast(0L),
                        likes = data.optLong("likes").coerceAtLeast(0L),
                        comments = data.optLong("comments").coerceAtLeast(0L),
                        shares = data.optLong("shares").coerceAtLeast(0L)
                    )
                }
            }.getOrNull()
        }

    /** Records only if BOTH accounts previously consented, never for self visits. */
    suspend fun recordOptInProfileVisit(profileId: String): Boolean =
        withContext(Dispatchers.IO) {
            if (!isValidUuid(profileId) || !isAuthenticated() ||
                profileId == getCurrentUserId()) return@withContext false
            runCatching {
                executeRequest(
                    newRequestBuilder("/rest/v1/rpc/record_opt_in_profile_visit", true)
                        .post(JSONObject().put("p_profile_id", profileId)
                            .toString().toRequestBody(jsonMediaType))
                        .build()
                ).use { response ->
                    response.isSuccessful &&
                        response.body?.string().orEmpty().trim().equals("true", ignoreCase = true)
                }
            }.getOrDefault(false)
        }


}

enum class ProfileMediaType {
    AVATAR,
    COVER
}

private fun String.capitalizeWords(): String {
    return split(" ")
        .filter { it.isNotBlank() }
        .joinToString(" ") { word ->
            word.replaceFirstChar { char -> char.uppercase() }
        }
}
