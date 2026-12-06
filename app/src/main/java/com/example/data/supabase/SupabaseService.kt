package com.example.data.supabase

import com.blinkng.shared.ProfileRankSnapshot
import com.blinkng.shared.ProfileVisitSettings
import com.blinkng.shared.ProfileVisitor
import com.blinkng.shared.ProfileVisitHistory
import com.blinkng.shared.ProfileContentMetrics
import com.blinkng.shared.ProfileVisibilityScope
import com.example.auth.AccountSessionStore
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
import com.example.data.models.SkillEndorsement
import com.example.data.models.AvailabilityStatus
import com.example.data.models.VerificationBadge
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

        private const val PREFS =
            "blink_supabase_session"

        private const val ACCESS_TOKEN =
            "access_token"

        private const val REFRESH_TOKEN =
            "refresh_token"

        private var appContext: Context? = null

        /**
         * Call once from BlinkApplication.onCreate()
         */
        fun initialize(context: Context) {
            appContext = context.applicationContext
        }

        /**
         * Save the real authenticated Supabase session.
         *
         * IMPORTANT:
         * These are the tokens returned by Supabase Auth.
         * Never put the anon key in here.
         */
        fun saveSession(
            accessToken: String?,
            refreshToken: String? = null
        ) {
            val context = appContext ?: return

            context
                .getSharedPreferences(
                    PREFS,
                    Context.MODE_PRIVATE
                )
                .edit()
                .apply {

                    if (!accessToken.isNullOrBlank()) {
                        putString(
                            ACCESS_TOKEN,
                            accessToken
                        )
                    }

                    if (!refreshToken.isNullOrBlank()) {
                        putString(
                            REFRESH_TOKEN,
                            refreshToken
                        )
                    }

                    apply()
                }
        }

        fun sessionSnapshot(): SessionSnapshot =
            SessionSnapshot(
                accessToken = accessToken(),
                refreshToken = refreshToken()
            )

        /**
         * Atomically replace the active auth pair. New sign-in/recovery attempts must not
         * inherit a refresh token from a different account when Supabase omits one.
         */
        fun replaceSession(accessToken: String?, refreshToken: String?) {
            BlinkWalletStore.clear()
            val context = appContext ?: return
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .clear()
                .apply {
                    accessToken?.takeIf { it.isNotBlank() }?.let { putString(ACCESS_TOKEN, it) }
                    refreshToken?.takeIf { it.isNotBlank() }?.let { putString(REFRESH_TOKEN, it) }
                    apply()
                }
        }

        /** Restore the exact session that existed before a transactional auth attempt. */
        fun restoreSessionSnapshot(snapshot: SessionSnapshot) {
            replaceSession(snapshot.accessToken, snapshot.refreshToken)
        }

        fun clearSession() {
            BlinkWalletStore.clear()
            appContext
                ?.getSharedPreferences(
                    PREFS,
                    Context.MODE_PRIVATE
                )
                ?.edit()
                ?.clear()
                ?.apply()
        }

        fun accessToken(): String? {
            return appContext
                ?.getSharedPreferences(
                    PREFS,
                    Context.MODE_PRIVATE
                )
                ?.getString(
                    ACCESS_TOKEN,
                    null
                )
        }

        fun refreshToken(): String? {
            return appContext
                ?.getSharedPreferences(
                    PREFS,
                    Context.MODE_PRIVATE
                )
                ?.getString(
                    REFRESH_TOKEN,
                    null
                )
        }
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
            val request = newRequestBuilder(
                "/rest/v1/rpc/search_profiles_page",
                authenticated = true
            )
                .addHeader("Content-Type", "application/json")
                .post(body.toString().toRequestBody(jsonMediaType))
                .build()

            executeRequest(request).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    Log.e(TAG, "PROFILE_SEARCH_PAGE failed status=${response.code} body=$raw")
                    return@withContext emptyList()
                }
                val array = JSONArray(if (raw.isBlank()) "[]" else raw)
                buildList {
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
                    put("is_verified", profile.verificationBadge != VerificationBadge.NONE)
                    put("verification_badge", profile.verificationBadge.name)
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
                        put("is_verified", profile.verificationBadge != VerificationBadge.NONE)
                        put("verification_badge", profile.verificationBadge.name)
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
            put("is_verified", profile.verificationBadge != VerificationBadge.NONE)
            put("verification_badge", profile.verificationBadge.name)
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

    private suspend fun recordFeedImpressions(items: JSONArray, sessionId: String) {
        val postIds = JSONArray()
        val reelIds = JSONArray()
        for (index in 0 until items.length()) {
            val item = items.optJSONObject(index) ?: continue
            val id = item.optString("id")
            if (!isValidUuid(id)) continue
            if (item.optBoolean("is_reel")) reelIds.put(id) else postIds.put(id)
        }
        suspend fun send(surface: String, ids: JSONArray) {
            if (ids.length() == 0) return
            runCatching {
                val body = JSONObject()
                    .put("p_surface", surface)
                    .put("p_post_ids", ids)
                    .put("p_session_id", sessionId)
                executeRequest(
                    newRequestBuilder("/rest/v1/rpc/record_feed_impressions", authenticated = true)
                        .addHeader("Content-Type", "application/json")
                        .addHeader("Cache-Control", "no-cache, no-store")
                        .post(body.toString().toRequestBody(jsonMediaType))
                        .build()
                ).use { response ->
                    if (!response.isSuccessful) {
                        Log.w(TAG, "FEED_IMPRESSIONS failed status=${response.code} body=${response.body?.string().orEmpty().take(300)}")
                    }
                }
            }.onFailure { Log.w(TAG, "FEED_IMPRESSIONS exception", it) }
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

            // get_for_you_feed_page was never deployed; the live backend exposes
            // get_ranked_feed_page(p_surface, p_limit, p_cursor_score,
            // p_cursor_created_at, p_cursor_id, p_as_of) returning
            // (item, ranking_score, ranking_reason, as_of) rows instead. Call the
            // function that actually exists, and keep pagination state client-side.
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
            // The backend doesn't echo a request seed; it only needs to be stable
            // for a single page fetch's impression-tracking session id.
            val pageRequestSeed = java.util.UUID.randomUUID().toString()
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
                    requestSeed = pageRequestSeed,
                    asOf = resolvedAsOf,
                    cursorScore = nextCursorScore,
                    cursorCreatedAt = nextCursorCreatedAt,
                    cursorPostId = nextCursorPostId
                )
            }
            recordFeedImpressions(
                items = items,
                sessionId = pageRequestSeed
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

        // The legacy get_public_profiles_by_ids RPC is not deployed everywhere.
        // Request only public author fields from the authenticated profiles table:
        // a missing enrichment RPC must never turn a populated feed into "no posts".
        val profiles = mutableMapOf<String, JSONObject>()
        if (userIds.isNotEmpty()) {
            // Profiles contain email, phone and other private data. Always use the
            // server's redacted author projection, never raw rows of other users.
            val authorBody = JSONObject().put("p_ids", JSONArray(userIds.toList()))
            val authorRows = executeRequest(
                newRequestBuilder("/rest/v1/rpc/get_public_profiles_by_ids", true)
                    .post(authorBody.toString().toRequestBody(jsonMediaType))
                    .build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException(
                        parseSupabaseError(raw, "Could not securely load post authors.")
                    )
                }
                JSONArray(raw.ifBlank { "[]" })
            }
            for (i in 0 until authorRows.length()) {
                val author = authorRows.getJSONObject(i)
                profiles[author.optString("id")] = author
            }
        }

        val liked = executeRequest(
            newRequestBuilder(
                "/rest/v1/post_likes?select=post_id&user_id=eq.${encodeValue(uid)}",
                true
            ).get().build()
        ).use { response ->
            val raw = response.body?.string().orEmpty()
            if (response.isSuccessful && raw.isNotBlank() && raw != "[]") {
                val array = JSONArray(raw)
                buildSet {
                    for (i in 0 until array.length()) {
                        array.getJSONObject(i).optString("post_id")
                            .takeIf { it.isNotBlank() }
                            ?.let { add(it) }
                    }
                }
            } else emptySet()
        }

        val bookmarked = executeRequest(
            newRequestBuilder(
                "/rest/v1/post_bookmarks?select=post_id&user_id=eq.${encodeValue(uid)}",
                true
            ).get().build()
        ).use { response ->
            val raw = response.body?.string().orEmpty()
            if (response.isSuccessful && raw.isNotBlank() && raw != "[]") {
                val array = JSONArray(raw)
                buildSet {
                    for (i in 0 until array.length()) {
                        array.getJSONObject(i).optString("post_id")
                            .takeIf { it.isNotBlank() }
                            ?.let { add(it) }
                    }
                }
            } else emptySet()
        }

        // One bounded aggregate RPC per feed page, never a per-card network call.
        // On older production schemas (before the verified migration is deployed),
        // leave the count unknown rather than displaying a fabricated zero.
        val saveCounts: Map<String, Int>? = runCatching {
            val pageIds = (0 until postsRaw.length())
                .mapNotNull { postsRaw.optJSONObject(it)?.cleanString("id")?.takeIf(::isValidUuid) }
                .distinct()
                .take(60)
            if (pageIds.isEmpty()) {
                emptyMap()
            } else {
                val request = newRequestBuilder(
                    "/rest/v1/rpc/get_visible_post_save_counts",
                    authenticated = true
                ).post(
                    JSONObject().put("p_post_ids", JSONArray(pageIds)).toString().toRequestBody(jsonMediaType)
                ).build()
                executeRequest(request).use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) throw IllegalStateException("Save count endpoint unavailable.")
                    val rows = JSONArray(body.ifBlank { "[]" })
                    buildMap {
                        for (i in 0 until rows.length()) {
                            val row = rows.optJSONObject(i) ?: continue
                            val postId = row.cleanString("post_id")
                            if (postId in pageIds) put(postId, row.optLong("save_count", 0L).coerceAtLeast(0L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                        }
                    }
                }
            }
        }.getOrNull()

        // Hydrate poll metadata so poll posts render as real polls in Home.
        val pollIds = buildSet {
            for (i in 0 until postsRaw.length()) {
                postsRaw.getJSONObject(i).cleanString("poll_id")
                    .takeIf { isValidUuid(it) }
                    ?.let { add(it) }
            }
        }
        val pollDataById = mutableMapOf<String, JSONObject>()
        if (pollIds.isNotEmpty()) {
            val pollRows = executeRequest(
                newRequestBuilder(
                    "/rest/v1/polls?id=in.(${pollIds.joinToString(",")})&select=id,question,expires_at,allows_multiple",
                    true
                ).get().build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (response.isSuccessful) JSONArray(if (raw.isBlank()) "[]" else raw) else JSONArray()
            }

            val optionRows = executeRequest(
                newRequestBuilder(
                    "/rest/v1/poll_options?poll_id=in.(${pollIds.joinToString(",")})&select=id,poll_id,option_text,position,vote_count&order=position.asc",
                    true
                ).get().build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (response.isSuccessful) JSONArray(if (raw.isBlank()) "[]" else raw) else JSONArray()
            }

            val myVotes = executeRequest(
                newRequestBuilder(
                    "/rest/v1/poll_votes?poll_id=in.(${pollIds.joinToString(",")})&user_id=eq.${encodeValue(uid)}&select=poll_id,option_id",
                    true
                ).get().build()
            ).use { response ->
                val raw = response.body?.string().orEmpty()
                if (response.isSuccessful) JSONArray(if (raw.isBlank()) "[]" else raw) else JSONArray()
            }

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
                pollDataById[pollId] = JSONObject().apply {
                    put("question", pollRow.cleanString("question"))
                    put("expires_at", pollRow.cleanString("expires_at"))
                    put("allows_multiple", pollRow.optBoolean("allows_multiple", false))
                    put("options", options)
                    put("total_votes", totalVotes)
                    put("has_voted", votedOptionByPoll.containsKey(pollId))
                }
            }
        }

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
