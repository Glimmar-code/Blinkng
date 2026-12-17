package com.example.data.supabase

import android.util.Log
import com.example.data.models.ChatMessage
import com.example.data.models.MessageStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject

sealed class RealtimeEvent {
    data class MessageEvent(val eventType: String, val message: ChatMessage) : RealtimeEvent()
    data class MessageReactionEvent(val eventType: String, val messageId: String) : RealtimeEvent()
    data class ConversationEvent(val eventType: String, val conversationId: String, val lastMessage: String, val updatedAt: String) : RealtimeEvent()
    data class ConversationPresenceEvent(
        val eventType: String,
        val conversationId: String,
        val userId: String,
        val state: String,
        val expiresAt: String
    ) : RealtimeEvent()
    data class NotificationEvent(
        val eventType: String,
        val id: String,
        val userId: String,
        val actorId: String,
        val type: String,
        val text: String,
        val subText: String,
        val postId: String,
        val targetType: String,
        val targetId: String,
        val isRead: Boolean,
        val createdAt: String
    ) : RealtimeEvent()
    data class ActivityEvent(
        val eventType: String,
        val id: String,
        val recipientId: String,
        val actorId: String,
        val activityType: String,
        val entityType: String,
        val entityId: String,
        val message: String,
        val isRead: Boolean,
        val createdAt: String
    ) : RealtimeEvent()
    data class FeedPostEvent(val eventType: String, val postId: String) : RealtimeEvent()
    data class IncomingCallEvent(
        val eventType: String,
        val callId: String,
        val callerId: String,
        val calleeId: String,
        val callType: String,
        val conversationId: String
    ) : RealtimeEvent()
    data class ConnectHubEvent(val eventType: String, val table: String) : RealtimeEvent()
    data class WalletBalanceEvent(
        val eventType: String,
        val userId: String,
        val balance: Long,
        val updatedAt: String
    ) : RealtimeEvent()
}

class SupabaseRealtimeManager private constructor() {
    companion object {
        private const val TAG = "SupabaseRealtimeManager"
        @Volatile private var instance: SupabaseRealtimeManager? = null
        fun getInstance(): SupabaseRealtimeManager = instance ?: synchronized(this) { instance ?: SupabaseRealtimeManager().also { instance = it } }
    }
    private val client = OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).writeTimeout(10, TimeUnit.SECONDS).pingInterval(20, TimeUnit.SECONDS).build()
    private val scope = CoroutineScope(Dispatchers.IO + Job())
    private var webSocket: WebSocket? = null
    private val isConnected = AtomicBoolean(false)
    private val isConnecting = AtomicBoolean(false)
    // MESSAGING_RELIABILITY_AUDIT_V3: socket-open is not the same as a joined messages channel.
    private val _messagesSubscribed = MutableStateFlow(false)
    val messagesSubscribed: StateFlow<Boolean> = _messagesSubscribed.asStateFlow()
    private var lastAccessTokenSent: String = ""
    private val refCounter = AtomicInteger(1)
    private var heartbeatJob: Job? = null
    private var reconnectJob: Job? = null
    private var activeUsername = ""
    var activeUserId: String = ""
        private set
    private val _events = MutableSharedFlow<RealtimeEvent>(extraBufferCapacity = 128)
    // Bound pending events so a stalled collector cannot grow memory without limit.
    // Keep the newest events; missed chat history can be recovered through REST sync.
    private val eventQueue = Channel<RealtimeEvent>(
        capacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val events: SharedFlow<RealtimeEvent> = _events.asSharedFlow()

    init {
        // WebSocket callbacks must never lose a chat event just because collectors are busy.
        // A single queue consumer also preserves server event ordering.
        scope.launch {
            for (event in eventQueue) _events.emit(event)
        }
    }

    private fun publishEvent(event: RealtimeEvent) {
        if (eventQueue.trySend(event).isFailure) {
            Log.w(TAG, "Realtime event queue rejected ${event::class.simpleName}")
        }
    }

    fun connect(username: String, userId: String) {
        if (username.isBlank() && userId.isBlank()) return
        activeUsername = username; activeUserId = userId
        if (isConnected.get() || isConnecting.get()) return
        isConnecting.set(true); scope.launch { doConnect() }
    }
    private fun doConnect() {
        try {
            val baseUrl = SupabaseConfig.url.trimEnd('/')
            val wsUrl = if (baseUrl.startsWith("https://")) "wss://${baseUrl.substring(8)}/realtime/v1/websocket?apikey=${SupabaseConfig.anonKey}&v=1.0.0" else "ws://$baseUrl/realtime/v1/websocket?apikey=${SupabaseConfig.anonKey}&v=1.0.0"
            webSocket = client.newWebSocket(Request.Builder().url(wsUrl).build(), createListener())
        } catch (e: Exception) { Log.e(TAG, "Failed to initiate WebSocket connection", e); isConnecting.set(false); scheduleReconnect() }
    }
    private fun createListener() = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) { isConnected.set(true); isConnecting.set(false); _messagesSubscribed.value = false; lastAccessTokenSent = ""; startHeartbeat(); sendAccessToken(); subscribeToTables() }
        override fun onMessage(webSocket: WebSocket, text: String) = handleIncomingMessage(text)
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            handleDisconnected()
            scheduleReconnect()
        }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            handleDisconnected()
            scheduleReconnect()
        }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            Log.e(TAG, "WebSocket Failure: ${t.message}", t)
            handleDisconnected()
            scheduleReconnect()
        }
    }
    private fun setPresence(online: Boolean) {
        val uid = activeUserId
        if (uid.isBlank()) return
        scope.launch {
            try {
                val body = JSONObject().put("p_online", online)
                val request = Request.Builder().url("${SupabaseConfig.url.trimEnd('/')}/rest/v1/rpc/set_my_presence").addHeader("apikey", SupabaseConfig.anonKey).addHeader("Authorization", "Bearer ${SupabaseService.accessToken() ?: SupabaseConfig.anonKey}").addHeader("Content-Type", "application/json").post(okhttp3.RequestBody.create("application/json".toMediaType(), body.toString())).build()
                client.newCall(request).execute().use { response -> if (!response.isSuccessful) Log.w(TAG, "Presence update failed: ${response.code}") }
            } catch (e: Exception) { Log.w(TAG, "Presence update exception", e) }
        }
    }
    private fun startHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive && isConnected.get()) {
                delay(25_000L)
                // Refresh Realtime authorization whenever REST refreshes the Supabase JWT.
                sendAccessToken()
                webSocket?.send(
                    JSONObject().apply {
                        put("topic", "phoenix")
                        put("event", "heartbeat")
                        put("payload", JSONObject())
                        put("ref", "hb_${refCounter.getAndIncrement()}")
                    }.toString()
                )
            }
        }
    }
    private fun sendAccessToken() {
        val token = SupabaseService.accessToken()?.takeIf { it.isNotBlank() } ?: return
        if (token == lastAccessTokenSent) return
        val sent = webSocket?.send(
            JSONObject().apply {
                put("topic", "realtime")
                put("event", "access_token")
                put("payload", JSONObject().put("access_token", token))
                put("ref", refCounter.getAndIncrement().toString())
            }.toString()
        ) == true
        if (sent) lastAccessTokenSent = token
    }
    private val alwaysOnTables = listOf("messages","message_reactions","conversations","conversation_presence","notifications","activities","user_balances","calls")
    private val screenSubscriptionLock = Any()
    private val screenScopedTables = mutableSetOf<String>()

    fun subscribeToTables() {
        synchronized(screenSubscriptionLock) {
            alwaysOnTables.forEach { joinTable(it) }
            screenScopedTables.forEach { joinTable(it) }
        }
    }

    fun subscribeToScreenTable(table: String) {
        if (table in alwaysOnTables) return
        synchronized(screenSubscriptionLock) {
            if (screenScopedTables.add(table)) joinTable(table)
        }
    }

    fun unsubscribeFromScreenTable(table: String) {
        if (table in alwaysOnTables) return
        synchronized(screenSubscriptionLock) {
            if (screenScopedTables.remove(table)) {
                webSocket?.send(buildLeave(table))
            }
        }
    }

    private fun joinTable(table: String) {
        val join = JSONObject().apply {
            put("topic", "realtime:public:$table")
            put("event", "phx_join")
            put("payload", JSONObject().apply {
                put("config", JSONObject().apply {
                    put("postgres_changes", org.json.JSONArray().apply {
                        put(JSONObject().apply {
                            put("event", "*")
                            put("schema", "public")
                            put("table", table)
                        })
                    })
                })
            })
            put("ref", refCounter.getAndIncrement().toString())
        }
        webSocket?.send(join.toString())
    }

    private fun buildLeave(table: String) = JSONObject().apply {
        put("topic", "realtime:public:$table")
        put("event", "phx_leave")
        put("payload", JSONObject())
        put("ref", refCounter.getAndIncrement().toString())
    }.toString()
    private fun handleIncomingMessage(text: String) {
        try {
            val json = JSONObject(text)
            val event = json.optString("event")
            val topic = json.optString("topic")
            val payload = json.optJSONObject("payload") ?: JSONObject()

            if (event == "phx_reply" && topic == "realtime:public:messages") {
                val status = payload.optString("status").ifBlank {
                    payload.optJSONObject("response")?.optString("status").orEmpty()
                }
                if (status.equals("ok", true)) _messagesSubscribed.value = true
                if (status.equals("error", true)) _messagesSubscribed.value = false
                return
            }

            if (event == "system") {
                val status = payload.optString("status")
                val extension = payload.optString("extension")
                val message = payload.optString("message")
                val channel = payload.optString("channel").ifBlank { topic }
                val isMessageSubscription = channel.contains("messages", true) || topic.contains("messages", true)
                if (isMessageSubscription && extension.equals("postgres_changes", true)) {
                    when {
                        status.equals("ok", true) && message.contains("Subscribed", true) -> _messagesSubscribed.value = true
                        status.equals("error", true) -> _messagesSubscribed.value = false
                    }
                }
                return
            }

            if ((event == "phx_error" || event == "phx_close") && topic.contains("messages", true)) {
                _messagesSubscribed.value = false
                return
            }
            if (event != "postgres_changes") return

            val data = payload.optJSONObject("data") ?: return
            val type = data.optString("type")
            val table = data.optString("table")
            val record = data.optJSONObject("record") ?: data.optJSONObject("old_record") ?: JSONObject()

            when (table) {
                "messages" -> {
                    _messagesSubscribed.value = true
                    val senderId = record.optString("sender_id")
                    val senderUsername = record.optString("sender_username")
                    val createdAt = record.optString("created_at")
                    publishEvent(
                        RealtimeEvent.MessageEvent(
                            type,
                            ChatMessage(
                                id = record.optString("id"),
                                conversationId = record.optString("conversation_id"),
                                senderId = senderId.ifBlank { senderUsername },
                                senderUsername = senderUsername,
                                receiverId = record.optString("receiver_id").ifBlank { record.optString("receiver_username") },
                                receiverUsername = record.optString("receiver_username"),
                                text = record.optString("content", record.optString("text")),
                                rawTimestamp = createdAt,
                                timestamp = formatTimestamp(createdAt),
                                isFromMe = senderId == activeUserId || senderUsername.equals(activeUsername, true),
                                isRead = record.optBoolean("is_read", false),
                                status = when {
                                    record.optBoolean("is_read", false) || record.optString("read_at").let { it.isNotBlank() && !it.equals("null", true) } -> MessageStatus.READ
                                    record.optString("delivered_at").let { it.isNotBlank() && !it.equals("null", true) } -> MessageStatus.DELIVERED
                                    else -> MessageStatus.SENT
                                },
                                messageType = record.optString("message_type").ifBlank { "text" },
                                isVoiceNote = record.optString("message_type").equals("voice", true),
                                attachedImageUrl = record.optString("media_url")
                                    .takeIf { record.optString("message_type").equals("image", true) && it.isNotBlank() },
                                attachedVideoUrl = record.optString("media_url")
                                    .takeIf { record.optString("message_type").equals("video", true) && it.isNotBlank() },
                                attachedAudioUrl = record.optString("media_url")
                                    .takeIf {
                                        (record.optString("message_type").equals("audio", true) ||
                                            record.optString("message_type").equals("voice", true)) &&
                                            it.isNotBlank()
                                    },
                                attachedDocumentUrl = record.optString("media_url")
                                    .takeIf { record.optString("message_type").equals("document", true) && it.isNotBlank() },
                                forwardedFromMessageId = record.optString("forwarded_from_message_id")
                                    .takeIf { it.isNotBlank() && !it.equals("null", true) },
                                isForwarded = record.optString("forwarded_from_message_id")
                                    .let { it.isNotBlank() && !it.equals("null", true) }
                            )
                        )
                    )
                }
                "message_reactions" -> publishEvent(RealtimeEvent.MessageReactionEvent(type, record.optString("message_id")))
                "conversations" -> publishEvent(RealtimeEvent.ConversationEvent(type, record.optString("id"), record.optString("last_message"), record.optString("updated_at", record.optString("last_message_at"))))
                "conversation_presence" -> publishEvent(
                    RealtimeEvent.ConversationPresenceEvent(
                        eventType = type,
                        conversationId = record.optString("conversation_id"),
                        userId = record.optString("user_id"),
                        state = record.optString("state"),
                        expiresAt = record.optString("expires_at")
                    )
                )
                "notifications" -> {
                    if (type.equals("INSERT", ignoreCase = true)) {
                        publishEvent(
                            RealtimeEvent.NotificationEvent(
                                eventType = type,
                                id = record.optString("id"),
                                userId = record.optString("user_id"),
                                actorId = record.optString("actor_id"),
                                type = record.optString("type"),
                                text = record.optString("text").ifBlank { record.optString("title") },
                                subText = record.optString("sub_text").ifBlank { record.optString("body") },
                                postId = record.optString("post_id"),
                                targetType = record.optString("target_type"),
                                targetId = record.optString("target_id"),
                                isRead = record.optBoolean("is_read", false),
                                createdAt = record.optString("created_at")
                            )
                        )
                    }
                }
                "activities" -> {
                    if (type.equals("INSERT", ignoreCase = true)) {
                        publishEvent(
                            RealtimeEvent.ActivityEvent(
                                eventType = type,
                                id = record.optString("id"),
                                recipientId = record.optString("recipient_id"),
                                actorId = record.optString("actor_id"),
                                activityType = record.optString("activity_type"),
                                entityType = record.optString("entity_type"),
                                entityId = record.optString("entity_id"),
                                message = record.optString("message"),
                                isRead = record.optBoolean("is_read", false),
                                createdAt = record.optString("created_at")
                            )
                        )
                    }
                }
                "feed_posts" -> publishEvent(RealtimeEvent.FeedPostEvent(type, record.optString("id")))
                "user_balances" -> {
                    val userId = record.optString("user_id")
                    if (userId == activeUserId) {
                        val rawBalance = record.optString("spendable_coin_balance")
                        val balance = rawBalance.toBigDecimalOrNull()?.toLong()
                            ?: record.optLong("spendable_coin_balance", 0L)
                        publishEvent(
                            RealtimeEvent.WalletBalanceEvent(
                                eventType = type,
                                userId = userId,
                                balance = balance.coerceAtLeast(0L),
                                updatedAt = record.optString("updated_at")
                            )
                        )
                    }
                }
                "calls" -> {
                    val calleeId = record.optString("callee_id")
                    val status = record.optString("status")
                    if (calleeId == activeUserId && status.equals("ringing", true)) {
                        publishEvent(
                            RealtimeEvent.IncomingCallEvent(
                                eventType = type,
                                callId = record.optString("id"),
                                callerId = record.optString("caller_id"),
                                calleeId = calleeId,
                                callType = record.optString("call_type", "audio"),
                                conversationId = record.optString("conversation_id")
                            )
                        )
                    }
                }
                "roommate_profiles", "roommate_applications", "mentor_profiles", "mentor_requests",
                "reading_mate_profiles", "reading_mate_requests", "housing_agent_profiles",
                "housing_requests", "housing_request_applications", "game_challenges", "study_circles", "study_circle_members" ->
                    publishEvent(RealtimeEvent.ConnectHubEvent(type, table))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing realtime message", e)
        }
    }
    private fun handleDisconnected() {
        isConnected.set(false)
        isConnecting.set(false)
        _messagesSubscribed.value = false
        lastAccessTokenSent = ""
        heartbeatJob?.cancel()
    }
    private fun scheduleReconnect() {
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(5_000L)
            // User ID is the durable session identity; username may be unavailable while
            // profile data is loading or after a profile rename.
            if (!isConnected.get() && (activeUserId.isNotBlank() || activeUsername.isNotBlank())) {
                connect(activeUsername, activeUserId)
            }
        }
    }
    fun disconnect() { setPresence(false); activeUsername = ""; activeUserId = ""; heartbeatJob?.cancel(); reconnectJob?.cancel(); try { webSocket?.close(1000, "User logged out") } catch (_: Exception) {}; webSocket = null; isConnected.set(false); isConnecting.set(false); _messagesSubscribed.value = false; lastAccessTokenSent = "" }
    private fun nowIso(): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
    private fun formatTimestamp(value: String): String {
        if (value.isBlank()) return "Just now"
        return try {
            val normalized = value.trim().replace("Z", "+0000")
            val sdf = if (value.contains(".")) SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US) else SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US)
            sdf.timeZone = TimeZone.getTimeZone("UTC")
            SimpleDateFormat("h:mm a", Locale.US).format(sdf.parse(normalized) ?: Date())
        } catch (_: Exception) {
            "Just now"
        }
    }
}
