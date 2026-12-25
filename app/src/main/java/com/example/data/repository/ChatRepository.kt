package com.example.data.repository

import com.example.data.models.ChatConversation
import com.example.data.models.ChatMessage
import com.example.data.models.ChatPrivacySettings
import com.example.data.models.MessageStatus
import com.example.data.supabase.SupabaseConfig
import com.example.data.supabase.MessageMediaService
import com.example.data.supabase.SupabaseService
import com.example.util.TimeFormatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * A direction-sensitive receipt for the actual latest server message. If status is null
 * the latest message was incoming; do not display the sender's ticks in that inbox row.
 */
data class LatestConversationReceipt(
    val conversationId: String,
    val messageId: String,
    val createdAt: String,
    val outgoingStatus: MessageStatus?
)

class ChatRepository(
    private val supabaseService: SupabaseService = SupabaseService()
) {
    private companion object {
        const val CONVERSATION_PAGE_SIZE = 100
        const val MAX_CONVERSATION_PAGES = 1000
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private data class ConversationPage(
        val items: List<ChatConversation>,
        val nextBeforeAt: String?,
        val nextBeforeId: String?,
        val hasMore: Boolean
    )

    suspend fun fetchChatPrivacySettings(): ChatPrivacySettings = withContext(Dispatchers.IO) {
        val token = SupabaseService.accessToken()?.takeIf { it.isNotBlank() }
            ?: return@withContext ChatPrivacySettings()
        runCatching {
            client.newCall(
                Request.Builder()
                    .url(
                        "${SupabaseConfig.url.trimEnd('/')}/rest/v1/user_chat_privacy" +
                            "?select=who_can_message,who_can_call,who_can_group_invite,show_online," +
                            "show_last_seen,send_read_receipts,show_typing,show_recording," +
                            "show_profile_photo_in_chat,allow_link_previews,notification_preview&limit=1"
                    )
                    .addHeader("apikey", SupabaseConfig.anonKey)
                    .addHeader("Authorization", "Bearer $token")
                    .addHeader("Accept", "application/json")
                    .get()
                    .build()
            ).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw IllegalStateException("Chat privacy could not be loaded (${response.code}).")
                val row = org.json.JSONArray(raw.ifBlank { "[]" }).optJSONObject(0)
                    ?: return@use ChatPrivacySettings()
                ChatPrivacySettings(
                    whoCanMessage = row.optString("who_can_message").ifBlank { "everyone" },
                    whoCanCall = row.optString("who_can_call").ifBlank { "everyone" },
                    whoCanGroupInvite = row.optString("who_can_group_invite").ifBlank { "everyone" },
                    showOnline = row.optBoolean("show_online", true),
                    showLastSeen = row.optBoolean("show_last_seen", true),
                    sendReadReceipts = row.optBoolean("send_read_receipts", true),
                    showTyping = row.optBoolean("show_typing", true),
                    showRecording = row.optBoolean("show_recording", true),
                    showProfilePhotoInChat = row.optBoolean("show_profile_photo_in_chat", true),
                    allowLinkPreviews = row.optBoolean("allow_link_previews", true),
                    notificationPreview = row.optString("notification_preview").ifBlank { "full" }
                )
            }
        }.getOrThrow()
    }

    suspend fun updateChatPrivacySettings(settings: ChatPrivacySettings): Boolean =
        booleanRpc(
            "update_chat_privacy",
            JSONObject()
                .put("p_who_can_message", settings.whoCanMessage)
                .put("p_who_can_call", settings.whoCanCall)
                .put("p_who_can_group_invite", settings.whoCanGroupInvite)
                .put("p_show_online", settings.showOnline)
                .put("p_show_last_seen", settings.showLastSeen)
                .put("p_send_read_receipts", settings.sendReadReceipts)
                .put("p_show_typing", settings.showTyping)
                .put("p_show_recording", settings.showRecording)
                .put("p_show_profile_photo_in_chat", settings.showProfilePhotoInChat)
                .put("p_allow_link_previews", settings.allowLinkPreviews)
                .put("p_notification_preview", settings.notificationPreview)
        )

    suspend fun fetchConversations(
        onFirstPage: suspend (List<ChatConversation>) -> Unit = {}
    ): List<ChatConversation> = withContext(Dispatchers.IO) {
        // Conversation summaries are account data, not cache data. Walk the full server
        // history so clearing local storage or returning years later can rebuild the list.
        val merged = LinkedHashMap<String, ChatConversation>()
        // Group RLS rows must override the legacy summary RPC's per-member
        // pseudodirect rows; only active participant IDs are considered.
        // Do not silently turn a failed group-membership request into an empty inbox.
        // Surface the failure so the caller can retain its cached conversations and retry.
        val groupConversations = fetchActiveGroupConversations()
        var beforeAt: String? = null
        var beforeId: String? = null
        var pageNumber = 0
        var firstPage: List<ChatConversation>? = null

        while (pageNumber < MAX_CONVERSATION_PAGES) {
            val page = fetchConversationPage(beforeAt, beforeId)
            page.items.forEach { conversation ->
                if (conversation.id.isNotBlank()) merged[conversation.id] = conversation
            }
            groupConversations.forEach { group -> merged[group.id] = group }
            pageNumber += 1
            if (pageNumber == 1) {
                // Display the first 100 conversations without waiting for years
                // of history to finish paging. Account-scoped cache remains intact.
                firstPage = applyConversationState(merged.values.toList())
                onFirstPage(firstPage!!)
            }

            val nextAt = page.nextBeforeAt
            val nextId = page.nextBeforeId
            if (!page.hasMore || nextAt.isNullOrBlank() || nextId.isNullOrBlank()) break
            if (nextAt == beforeAt && nextId == beforeId) break
            beforeAt = nextAt
            beforeId = nextId
        }

        if (pageNumber == 1) firstPage.orEmpty()
        else applyConversationState(merged.values.toList())
    }

    /**
     * The deployed get_conversation_summaries_page RPC produces one partner row
     * per group member and does not reliably return is_group. For group metadata,
     * use the RLS-protected tables and require our own *active* membership.
     * This is a read-only compatibility adapter; the SQL policy must additionally
     * prevent departed users from reading a group through direct PostgREST.
     */
    private suspend fun fetchActiveGroupConversations(): List<ChatConversation> {
        val owner = supabaseService.getCurrentUserId()
            ?.takeIf { runCatching { java.util.UUID.fromString(it) }.isSuccess }
            ?: return emptyList()

        suspend fun fetch(path: String): org.json.JSONArray {
            val token = SupabaseService.accessToken()
                ?: throw IllegalStateException("You must sign in to load group conversations.")
            val request = Request.Builder()
                .url("${SupabaseConfig.url.trimEnd('/')}/rest/v1/$path")
                .addHeader("apikey", SupabaseConfig.anonKey)
                .addHeader("Authorization", "Bearer $token")
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IllegalStateException(
                    "Group lookup failed (${response.code})."
                )
                return org.json.JSONArray(response.body?.string().orEmpty().ifBlank { "[]" })
            }
        }
        // PostgREST caps a single response; page until the server returns a short page.
        // Offset advances by the actual number received to avoid dropping memberships
        // when the account has more than 1,000 active conversations.
        val membershipRows = mutableListOf<org.json.JSONObject>()
        var membershipOffset = 0
        while (true) {
            val page = fetch(
                "conversation_participants?select=conversation_id" +
                    "&user_id=eq.$owner&left_at=is.null&order=conversation_id.asc" +
                    "&limit=1000&offset=$membershipOffset"
            )
            repeat(page.length()) { index ->
                page.optJSONObject(index)?.let(membershipRows::add)
            }
            if (page.length() < 1000) break
            membershipOffset += page.length()
        }
        val groupIds = membershipRows.mapNotNull { row ->
            row.optString("conversation_id")
                .takeIf { runCatching { java.util.UUID.fromString(it) }.isSuccess }
        }.distinct()
        if (groupIds.isEmpty()) return emptyList()

        val groups = buildList {
            groupIds.chunked(75).forEach { batch ->
                val rows = fetch(
                    "conversations?select=id,title,avatar_url,is_group,last_message_at" +
                        "&id=in.(${batch.joinToString(",")})&is_group=eq.true" +
                        "&order=last_message_at.desc.nullslast&limit=100"
                )
                repeat(rows.length()) { i ->
                    val row = rows.optJSONObject(i) ?: return@repeat
                    val id = row.optString("id").trim()
                    if (id !in batch) return@repeat
                    val at = row.optString("last_message_at")
                        .takeIf { it.isNotBlank() && it != "null" }.orEmpty()
                    add(
                        ChatConversation(
                            id = id,
                            partnerUsername = com.blinkng.shared.BlinkGroupRoute.key(id),
                            partnerName = row.optString("title")
                                .takeIf { it.isNotBlank() && it != "null" } ?: "Group chat",
                            partnerAvatar = row.optString("avatar_url").takeUnless { it == "null" }.orEmpty(),
                            lastMessageRawTime = at,
                            lastMessageTime = at.takeIf { it.isNotBlank() }
                                ?.let(::formatMessageTime).orEmpty(),
                            lastSeen = "Private group",
                            isGroup = true
                        )
                    )
                }
            }
        }
        return groups.distinctBy { it.id }
    }

    private suspend fun fetchConversationPage(beforeAt: String?, beforeId: String?): ConversationPage {
        val body = JSONObject().apply {
            put("p_limit", CONVERSATION_PAGE_SIZE)
            put("p_before", beforeAt ?: JSONObject.NULL)
            put("p_before_id", beforeId ?: JSONObject.NULL)
        }
        val raw = postAuthenticatedRpc("get_conversation_summaries_page", body)
        val array = org.json.JSONArray(if (raw.isBlank()) "[]" else raw)
        val items = buildList {
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                add(
                    ChatConversation(
                        id = o.optString("conversation_id"),
                        partnerUsername = o.optString("partner_username"),
                        partnerId = o.optString("partner_id"),
                        partnerName = o.optString("partner_name").ifBlank { o.optString("partner_username") },
                        partnerAvatar = o.optString("partner_avatar"),
                        isOnline = o.optBoolean("partner_online", false),
                        lastSeen = if (o.optBoolean("partner_online", false)) {
                            "Active now"
                        } else {
                            o.optString("partner_last_seen")
                                .takeIf { it.isNotBlank() && !it.equals("null", true) }
                                ?.let { TimeFormatters.presenceStatus(false, it) }
                                ?: "Last seen unavailable"
                        },
                        lastMessage = o.optString("last_message").takeUnless { it.equals("null", true) }.orEmpty(),
                        lastMessageTime = o.optString("last_message_at")
                            .takeIf { it.isNotBlank() && !it.equals("null", true) }
                            ?.let(::formatMessageTime)
                            .orEmpty(),
                        lastMessageRawTime = o.optString("last_message_at")
                            .takeUnless { it.equals("null", true) }
                            .orEmpty(),
                        unreadCount = o.optInt("unread_count", 0),
                        messages = mutableListOf()
                    )
                )
            }
        }
        val last = if (array.length() > 0) array.getJSONObject(array.length() - 1) else null
        return ConversationPage(
            items = items,
            nextBeforeAt = last?.optString("cursor_at")?.takeIf { it.isNotBlank() && !it.equals("null", true) },
            nextBeforeId = last?.optString("conversation_id")?.takeIf { it.isNotBlank() },
            hasMore = last?.optString("cursor_at")?.takeIf { it.isNotBlank() && !it.equals("null", true) } != null
        )
    }

    /**
     * Read just the newest message using the existing authenticated, membership-protected
     * pagination RPC. This is intentionally lightweight: no media downloads, message
     * action enrichment or full conversation hydration when browsing the inbox.
     *
     * Called lazily for visible inbox rows, never for every conversation at launch.
     */
    suspend fun fetchLatestConversationReceipt(conversationId: String): LatestConversationReceipt? =
        withContext(Dispatchers.IO) {
            if (!isServerUuid(conversationId)) return@withContext null
            val owner = supabaseService.getCurrentUserId().orEmpty()
            if (owner.isBlank()) return@withContext null
            val raw = postAuthenticatedRpc(
                "get_conversation_messages_page",
                JSONObject()
                    .put("p_conversation_id", conversationId)
                    .put("p_limit", 1)
                    .put("p_before", JSONObject.NULL)
                    .put("p_before_id", JSONObject.NULL)
            )
            val rows = org.json.JSONArray(if (raw.isBlank()) "[]" else raw)
            val latest = rows.optJSONObject(0) ?: return@withContext null
            val mine = latest.optString("sender_id") == owner
            val hasRead = latest.optBoolean("is_read", false) ||
                latest.optString("read_at").let { it.isNotBlank() && !it.equals("null", true) }
            val hasDelivered = latest.optString("delivered_at")
                .let { it.isNotBlank() && !it.equals("null", true) }
            LatestConversationReceipt(
                conversationId = conversationId,
                messageId = latest.optString("id"),
                createdAt = latest.optString("created_at"),
                outgoingStatus = if (!mine) null else when {
                    hasRead -> MessageStatus.READ
                    hasDelivered -> MessageStatus.DELIVERED
                    else -> MessageStatus.SENT
                }
            )
        }

    suspend fun fetchMessagePage(
        conversationId: String,
        beforeCreatedAt: String? = null,
        beforeId: String? = null,
        limit: Int = 50
    ): List<ChatMessage> = withContext(Dispatchers.IO) {
        if (conversationId.isBlank() || conversationId.startsWith("local_")) return@withContext emptyList()
        val uid = supabaseService.getCurrentUserId().orEmpty()
        val body = JSONObject().apply {
            put("p_conversation_id", conversationId)
            put("p_limit", limit.coerceIn(1, 100))
            put("p_before", beforeCreatedAt ?: JSONObject.NULL)
            put("p_before_id", beforeId ?: JSONObject.NULL)
        }
        val raw = postAuthenticatedRpc("get_conversation_messages_page", body)
        val array = org.json.JSONArray(if (raw.isBlank()) "[]" else raw)
        val baseMessages = buildList {
            for (i in array.length() - 1 downTo 0) {
                val o = array.getJSONObject(i)
                val mediaType = o.optString("message_type")
                val mediaUrl = o.optString("media_url").takeIf { it.isNotBlank() && it != "null" }
                add(
                    ChatMessage(
                        id = o.optString("id"),
                        conversationId = o.optString("conversation_id"),
                        senderId = o.optString("sender_id"),
                        text = o.optString("content"),
                        rawTimestamp = o.optString("created_at"),
                        timestamp = formatMessageTime(o.optString("created_at")),
                        isFromMe = o.optString("sender_id") == uid,
                        isRead = o.optBoolean("is_read", false),
                        status = when {
                            o.optBoolean("is_read", false) ||
                                o.optString("read_at").let { it.isNotBlank() && !it.equals("null", true) } -> MessageStatus.READ
                            o.optString("delivered_at").let { it.isNotBlank() && !it.equals("null", true) } -> MessageStatus.DELIVERED
                            else -> MessageStatus.SENT
                        },
                        isVoiceNote = mediaType.equals("voice", true),
                        attachedImageUrl = mediaUrl.takeIf {
                            mediaType.equals("image", true) && !o.optBoolean("image_view_once", false)
                        },
                        imageViewOnce = o.optBoolean("image_view_once", false),
                        imageAlbumId = o.optString("image_album_id").takeIf {
                            it.isNotBlank() && !it.equals("null", ignoreCase = true)
                        },
                        imageAlbumPosition = o.optInt("image_album_position", 0),
                        imageAlbumSize = o.optInt("image_album_size", 1),
                        imagePreviewUrl = o.optString("image_preview_url").takeIf {
                            it.isNotBlank() && !it.equals("null", ignoreCase = true)
                        },
                        attachedVideoUrl = mediaUrl.takeIf { mediaType.equals("video", true) },
                        attachedAudioUrl = mediaUrl.takeIf {
                            mediaType.equals("voice", true) || mediaType.equals("audio", true)
                        },
                        attachedDocumentUrl = mediaUrl.takeIf { mediaType.equals("document", true) },
                        attachmentName = o.optString("content").takeIf {
                            mediaType.equals("document", true) && it.isNotBlank()
                        },
                        messageType = mediaType.ifBlank { "text" },
                        forwardedFromMessageId = o.optString("forwarded_from_message_id")
                            .takeIf { it.isNotBlank() && !it.equals("null", true) },
                        isForwarded = o.optString("forwarded_from_message_id")
                            .let { it.isNotBlank() && !it.equals("null", true) },
                        replyToMessageId = o.optString("reply_to_message_id")
                            .takeIf { it.isNotBlank() && !it.equals("null", true) },
                        editedAt = o.optString("edited_at")
                            .takeIf { it.isNotBlank() && !it.equals("null", true) },
                        deletedForEveryone = o.optBoolean("deleted_for_everyone", false)
                    )
                )
            }
        }
        val visibleMessages = filterClearedMessages(conversationId, baseMessages)
        val privacyHydrated = MessageMediaService.hydrateViewOnceFlags(visibleMessages, conversationId)
        val albumHydrated = MessageMediaService.hydratePhotoAlbumMetadata(
            privacyHydrated, conversationId
        )
        enrichMessageActions(albumHydrated)
    }

    /**
     * Executes a Supabase RPC with the current account session and refreshes an expired
     * access token once. Fetch failures throw instead of pretending the server returned an
     * empty history, so callers can keep their existing Room cache intact.
     */
    private suspend fun postAuthenticatedRpc(name: String, body: JSONObject): String {
        var token = SupabaseService.accessToken()
            ?: throw IllegalStateException("No authenticated Supabase session is available.")

        fun request(currentToken: String): okhttp3.Response = client.newCall(
            Request.Builder()
                .url("${SupabaseConfig.url.trimEnd('/')}/rest/v1/rpc/$name")
                .addHeader("apikey", SupabaseConfig.anonKey)
                .addHeader("Authorization", "Bearer $currentToken")
                .addHeader("Content-Type", "application/json")
                .post(body.toString().toRequestBody(jsonMediaType))
                .build()
        ).execute()

        var response = request(token)
        if (response.code == 401) {
            response.close()
            if (!refreshSession()) throw IllegalStateException("Supabase session refresh failed.")
            token = SupabaseService.accessToken()
                ?: throw IllegalStateException("Supabase session refresh returned no access token.")
            response = request(token)
        }

        response.use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                val detail = runCatching { JSONObject(raw).optString("message") }.getOrDefault("")
                throw IllegalStateException(detail.ifBlank { "$name failed (${res.code})." })
            }
            return raw
        }
    }

    private fun formatMessageTime(value: String): String {
        if (value.isBlank()) return "Just now"
        return runCatching {
            java.time.OffsetDateTime.parse(value)
                .format(java.time.format.DateTimeFormatter.ofPattern("h:mm a"))
        }.getOrDefault("Recently")
    }

    /** Sends through auth.uid() on the server; retries once after refreshing an expired JWT. */
    // MESSAGING_RELIABILITY_AUDIT_V3: server-confirmed sends always return both IDs.
    suspend fun sendMessage(
        receiverUsername: String,
        text: String,
        replyToMessageId: String? = null,
        clientMessageId: String = java.util.UUID.randomUUID().toString()
    ): Result<ChatMessage> = withContext(Dispatchers.IO) {
        val receiver = receiverUsername.trim().removePrefix("@")
        val cleanText = text.trim()
        if (receiver.isBlank() || cleanText.isBlank()) {
            return@withContext Result.failure(Exception("Recipient and message are required."))
        }
        val uid = supabaseService.getCurrentUserId()
            ?: return@withContext Result.failure(Exception("Please sign in again."))

        val validReplyId = replyToMessageId
            ?.takeIf { id -> runCatching { java.util.UUID.fromString(id) }.isSuccess }

        suspend fun request(): okhttp3.Response {
            val token = SupabaseService.accessToken()
                ?: throw IllegalStateException("Your session has expired. Please sign in again.")
            val body = JSONObject().apply {
                put("p_receiver_username", receiver)
                put("p_content", cleanText)
                put("p_client_message_id", java.util.UUID.fromString(clientMessageId).toString())
                put("p_reply_to_message_id", validReplyId ?: JSONObject.NULL)
            }
            return client.newCall(
                Request.Builder()
                     .url("${SupabaseConfig.url.trimEnd('/')}/rest/v1/rpc/send_message_v3")
                    .addHeader("apikey", SupabaseConfig.anonKey)
                    .addHeader("Authorization", "Bearer $token")
                    .addHeader("Content-Type", "application/json")
                    .post(body.toString().toRequestBody(jsonMediaType))
                    .build()
            ).execute()
        }

        try {
            var response = request()
            if (response.code == 401) {
                response.close()
                if (!refreshSession()) {
                    return@withContext Result.failure(Exception("Your session expired. Please sign in again."))
                }
                response = request()
            }
            response.use { res ->
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    val message = runCatching { JSONObject(raw).optString("message") }.getOrNull()
                        .orEmpty().ifBlank { "Unable to send message (${res.code})." }
                    return@withContext Result.failure(Exception(message))
                }

                val rows = org.json.JSONArray(if (raw.isBlank()) "[]" else raw)
                if (rows.length() == 0) {
                    return@withContext Result.failure(Exception("Message was created but no server identity was returned."))
                }
                val row = rows.getJSONObject(0)
                val messageId = row.optString("message_id")
                val conversationId = row.optString("conversation_id")
                val createdAt = row.optString("created_at").takeIf {
                    it.isNotBlank() && !it.equals("null", true)
                } ?: Instant.now().toString()
                if (messageId.isBlank() || conversationId.isBlank()) {
                    return@withContext Result.failure(Exception("Message confirmation was incomplete."))
                }

                Result.success(
                    ChatMessage(
                        id = messageId,
                        conversationId = conversationId,
                        senderId = uid,
                        receiverUsername = receiver,
                        text = cleanText,
                        rawTimestamp = createdAt,
                        timestamp = formatMessageTime(createdAt),
                        isFromMe = true,
                        isRead = false,
                        status = MessageStatus.SENT,
                        replyToMessageId = validReplyId
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(Exception(e.message ?: "Unable to send message.", e))
        }
    }


    /**
     * Non-idempotent deployed RPC: NEVER blindly retry an ambiguous network
     * failure; the server may have committed the message already.
     * Sender must refresh history before initiating any intentional resend.
     */
    /**
     * Unlike send_group_message, this RPC binds a stable sender-owned UUID so
     * WorkManager may safely retry the exact message after ambiguous timeouts.
     */
    suspend fun sendGroupMessage(
        conversationId: String,
        content: String,
        clientMessageId: String = java.util.UUID.randomUUID().toString(),
        replyToMessageId: String? = null
    ): Result<ChatMessage> = withContext(Dispatchers.IO) {
        runCatching {
            require(isServerUuid(conversationId)) { "Invalid group conversation." }
            val owner = supabaseService.getCurrentUserId()
                ?: error("Sign in to send a group message.")
            val clean = content.trim()
            require(clean.isNotEmpty() && clean.length <= 5000) {
                "Messages must contain 1–5,000 characters."
            }
            val validReplyId = replyToMessageId?.takeIf { it.isNotBlank() }?.let { rawId ->
                runCatching { java.util.UUID.fromString(rawId).toString() }
                    .getOrElse { throw IllegalArgumentException("Invalid group reply target.") }
            }
            val raw = postAuthenticatedRpc(
                "blink_send_group_text_idempotent",
                JSONObject().put("p_conversation_id", conversationId)
                    .put("p_content", clean)
                    .put("p_client_message_id", java.util.UUID.fromString(clientMessageId).toString())
                    .put("p_reply_to_message_id", validReplyId ?: JSONObject.NULL)
            )
            val rows = org.json.JSONArray(raw.ifBlank { "[]" })
            require(rows.length() > 0) { "Group message response was empty." }
            val item = rows.getJSONObject(0)
            val id = item.optString("message_id")
            val serverConversationId = item.optString("conversation_id")
            require(isServerUuid(id) && serverConversationId == conversationId) {
                "Group message confirmation was incomplete."
            }
            val confirmedReplyId = item.optString("reply_to_message_id")
                .takeUnless { it.isBlank() || it.equals("null", ignoreCase = true) }
            require(confirmedReplyId == validReplyId) {
                "Group reply confirmation did not match the requested reply."
            }
            val createdAt = item.optString("created_at").ifBlank { Instant.now().toString() }
            ChatMessage(
                id = id,
                conversationId = conversationId,
                senderId = owner,
                receiverUsername = com.blinkng.shared.BlinkGroupRoute.key(conversationId),
                text = clean,
                rawTimestamp = createdAt,
                timestamp = formatMessageTime(createdAt),
                isFromMe = true,
                isRead = false,
                status = MessageStatus.SENT,
                replyToMessageId = confirmedReplyId
            )
        }
    }

    suspend fun triggerMessagePushBestEffort(messageId: String) = withContext(Dispatchers.IO) {
        if (messageId.isBlank()) return@withContext
        val currentToken = SupabaseService.accessToken()?.takeIf { it.isNotBlank() }
            ?: return@withContext
        runCatching { triggerMessagePush(messageId, currentToken) }
    }


    private data class MessageActionState(
        val reactions: Map<String, Int> = emptyMap(),
        val myReactions: Set<String> = emptySet(),
        val isStarred: Boolean = false,
        val isHidden: Boolean = false,
        val isPinned: Boolean = false
    )

    private data class ConversationUserState(
        val clearedAt: java.time.Instant? = null,
        val isMuted: Boolean = false
    )

    private data class InboxState(
        val isArchived: Boolean = false,
        val isPinned: Boolean = false,
        val markedUnread: Boolean = false,
        val requestStatus: String = "accepted"
    )

    private data class NotificationState(
        val mode: String = "all",
        val muteUntil: String? = null
    )

    private fun isServerUuid(value: String?): Boolean =
        !value.isNullOrBlank() && runCatching { java.util.UUID.fromString(value) }.isSuccess

    private suspend fun booleanRpc(name: String, body: JSONObject): Boolean =
        runCatching {
            postAuthenticatedRpc(name, body).trim().trim('"').equals("true", ignoreCase = true)
        }.getOrDefault(false)

    suspend fun setMessageReply(messageId: String, replyToMessageId: String?): Boolean {
        if (!isServerUuid(messageId)) return false
        if (replyToMessageId != null && !isServerUuid(replyToMessageId)) return false
        return booleanRpc(
            "set_message_reply",
            JSONObject().apply {
                put("p_message_id", messageId)
                put("p_reply_to_message_id", replyToMessageId ?: JSONObject.NULL)
            }
        )
    }

    suspend fun editMessage(messageId: String, content: String): Boolean {
        if (!isServerUuid(messageId) || content.isBlank()) return false
        return booleanRpc(
            "edit_message",
            JSONObject().put("p_message_id", messageId).put("p_content", content.trim())
        )
    }

    suspend fun deleteMessageForEveryone(messageId: String): Boolean {
        if (!isServerUuid(messageId)) return false
        return booleanRpc("delete_message_for_everyone", JSONObject().put("p_message_id", messageId))
    }

    suspend fun setMessageReaction(messageId: String, emoji: String, active: Boolean): Boolean {
        if (!isServerUuid(messageId) || emoji.isBlank()) return false
        return booleanRpc(
            "set_message_reaction",
            JSONObject().put("p_message_id", messageId).put("p_emoji", emoji).put("p_active", active)
        )
    }

    suspend fun setMessageStarred(messageId: String, starred: Boolean): Boolean {
        if (!isServerUuid(messageId)) return false
        return booleanRpc(
            "set_message_starred",
            JSONObject().put("p_message_id", messageId).put("p_starred", starred)
        )
    }

    suspend fun hideMessageForMe(messageId: String): Boolean {
        if (!isServerUuid(messageId)) return false
        return booleanRpc("hide_message_for_me", JSONObject().put("p_message_id", messageId))
    }

    suspend fun setMessagePinned(messageId: String, pinned: Boolean): Boolean {
        if (!isServerUuid(messageId)) return false
        return booleanRpc(
            "set_message_pinned",
            JSONObject().put("p_message_id", messageId).put("p_pinned", pinned)
        )
    }

    suspend fun reportMessage(messageId: String, reason: String): Boolean {
        if (!isServerUuid(messageId) || reason.isBlank()) return false
        return booleanRpc(
            "report_message",
            JSONObject().put("p_message_id", messageId).put("p_reason", reason.take(500))
        )
    }

    suspend fun clearConversationForMe(conversationId: String): Boolean {
        if (!isServerUuid(conversationId)) return false
        return booleanRpc(
            "clear_conversation_for_me",
            JSONObject().put("p_conversation_id", conversationId)
        )
    }

    suspend fun setConversationMuted(conversationId: String, muted: Boolean): Boolean {
        if (!isServerUuid(conversationId)) return false
        return booleanRpc(
            "set_conversation_muted",
            JSONObject().put("p_conversation_id", conversationId).put("p_muted", muted)
        )
    }

    suspend fun setConversationMutedUntil(conversationId: String, mutedUntil: String): Boolean {
        if (!isServerUuid(conversationId) || mutedUntil.isBlank()) return false
        return booleanRpc(
            "set_conversation_muted_until",
            JSONObject()
                .put("p_conversation_id", conversationId)
                .put("p_muted_until", mutedUntil)
        )
    }

    suspend fun updateConversationPresence(
        conversationId: String,
        deviceId: String,
        state: String,
        ttlSeconds: Int = 30
    ): Boolean {
        if (!isServerUuid(conversationId) || deviceId.isBlank()) return false
        val cleanState = state.lowercase().takeIf {
            it in setOf("online", "typing", "recording", "uploading")
        } ?: return false
        return booleanRpc(
            "upsert_conversation_presence",
            JSONObject()
                .put("p_conversation_id", conversationId)
                .put("p_device_id", deviceId.take(200))
                .put("p_state", cleanState)
                .put("p_ttl_seconds", ttlSeconds.coerceIn(5, 120))
        )
    }

    suspend fun reportConversation(conversationId: String, reason: String): Boolean {
        if (!isServerUuid(conversationId) || reason.isBlank()) return false
        return booleanRpc(
            "report_conversation",
            JSONObject().put("p_conversation_id", conversationId).put("p_reason", reason.take(500))
        )
    }

    private suspend fun setConversationInboxState(
        conversationId: String,
        archived: Boolean? = null,
        pinned: Boolean? = null,
        markedUnread: Boolean? = null
    ): Boolean {
        if (!isServerUuid(conversationId)) return false
        val body = JSONObject().put("p_conversation_id", conversationId)
        archived?.let { body.put("p_archived", it) }
        pinned?.let { body.put("p_pinned", it) }
        markedUnread?.let { body.put("p_marked_unread", it) }
        return booleanRpc("set_chat_inbox_state", body)
    }

    suspend fun setConversationArchived(conversationId: String, archived: Boolean): Boolean =
        setConversationInboxState(conversationId, archived = archived)

    suspend fun setConversationPinned(conversationId: String, pinned: Boolean): Boolean =
        setConversationInboxState(conversationId, pinned = pinned)

    suspend fun setConversationMarkedUnread(conversationId: String, unread: Boolean): Boolean =
        setConversationInboxState(conversationId, markedUnread = unread)

    suspend fun respondMessageRequest(conversationId: String, accept: Boolean): Boolean {
        if (!isServerUuid(conversationId)) return false
        return booleanRpc(
            "respond_direct_message_request",
            JSONObject()
                .put("p_conversation_id", conversationId)
                .put("p_accept", accept)
        )
    }

    suspend fun blockChatUser(username: String, blocked: Boolean = true): Boolean {
        val clean = username.trim().removePrefix("@")
        if (clean.isBlank()) return false
        return booleanRpc(
            "block_chat_user",
            JSONObject()
                .put("p_username", clean)
                .put("p_blocked", blocked)
        )
    }

    suspend fun forwardMessage(messageId: String, targetUsername: String): String? {
        if (!isServerUuid(messageId)) return null
        val cleanTarget = targetUsername.trim().removePrefix("@")
        if (cleanTarget.isBlank()) return null
        val raw = runCatching {
            postAuthenticatedRpc(
                "forward_chat_message",
                JSONObject()
                    .put("p_message_id", messageId)
                    .put("p_target_username", cleanTarget)
            )
        }.getOrNull() ?: return null
        return raw.trim().trim('"').takeIf(::isServerUuid)
    }

    suspend fun setConversationNotificationSettings(
        conversationId: String,
        mode: String,
        muteUntil: String? = null,
        previewMode: String = "inherit",
        vibrationEnabled: Boolean = true
    ): Boolean {
        if (!isServerUuid(conversationId)) return false
        val cleanMode = mode.lowercase().takeIf { it in setOf("all", "mentions", "none") }
            ?: return false
        val body = JSONObject()
            .put("p_conversation_id", conversationId)
            .put("p_notification_mode", cleanMode)
            .put("p_preview_mode", previewMode)
            .put("p_vibration_enabled", vibrationEnabled)
        body.put("p_mute_until", muteUntil ?: JSONObject.NULL)
        return booleanRpc("set_conversation_notification_settings", body)
    }

    private suspend fun enrichMessageActions(messages: List<ChatMessage>): List<ChatMessage> {
        val serverIds = messages.map { it.id }.filter(::isServerUuid)
        if (serverIds.isEmpty()) return messages
        val raw = runCatching {
            postAuthenticatedRpc(
                "get_message_action_state",
                JSONObject().put("p_message_ids", org.json.JSONArray(serverIds))
            )
        }.getOrNull() ?: return messages
        val array = runCatching { org.json.JSONArray(if (raw.isBlank()) "[]" else raw) }.getOrNull()
            ?: return messages
        val states = mutableMapOf<String, MessageActionState>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val messageId = o.optString("message_id")
            if (messageId.isBlank()) continue
            val reactionObject = o.optJSONObject("reactions") ?: JSONObject()
            val reactionCounts = buildMap<String, Int> {
                val keys = reactionObject.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    put(key, reactionObject.optInt(key, 0))
                }
            }.filterValues { it > 0 }
            val mineArray = o.optJSONArray("my_reactions")
            val mine = buildSet {
                if (mineArray != null) {
                    for (j in 0 until mineArray.length()) {
                        mineArray.optString(j).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
            }
            states[messageId] = MessageActionState(
                reactions = reactionCounts,
                myReactions = mine,
                isStarred = o.optBoolean("is_starred", false),
                isHidden = o.optBoolean("is_hidden", false),
                isPinned = o.optBoolean("is_pinned", false)
            )
        }
        return messages.mapNotNull { message ->
            val state = states[message.id] ?: return@mapNotNull message
            if (state.isHidden) null else message.copy(
                reactionCounts = state.reactions,
                myReactions = state.myReactions,
                isStarred = state.isStarred,
                isPinned = state.isPinned
            )
        }
    }

    private suspend fun fetchConversationStates(conversationIds: List<String>): Map<String, ConversationUserState> {
        val ids = conversationIds.filter(::isServerUuid)
        if (ids.isEmpty()) return emptyMap()
        val raw = runCatching {
            postAuthenticatedRpc(
                "get_my_conversation_state",
                JSONObject().put("p_conversation_ids", org.json.JSONArray(ids))
            )
        }.getOrNull() ?: return emptyMap()
        val array = runCatching { org.json.JSONArray(if (raw.isBlank()) "[]" else raw) }.getOrNull()
            ?: return emptyMap()
        return buildMap {
            for (i in 0 until array.length()) {
                val o = array.optJSONObject(i) ?: continue
                val id = o.optString("conversation_id")
                if (id.isBlank()) continue
                val cleared = o.optString("cleared_at")
                    .takeIf { it.isNotBlank() && !it.equals("null", true) }
                    ?.let { value ->
                        runCatching { java.time.OffsetDateTime.parse(value).toInstant() }.getOrNull()
                    }
                put(id, ConversationUserState(clearedAt = cleared, isMuted = o.optBoolean("is_muted", false)))
            }
        }
    }

    private suspend fun fetchInboxStates(conversationIds: List<String>): Map<String, InboxState> {
        val ids = conversationIds.filter(::isServerUuid)
        if (ids.isEmpty()) return emptyMap()
        val raw = runCatching {
            postAuthenticatedRpc(
                "get_chat_inbox_state",
                JSONObject().put("p_conversation_ids", org.json.JSONArray(ids))
            )
        }.getOrNull() ?: return emptyMap()
        val array = runCatching { org.json.JSONArray(if (raw.isBlank()) "[]" else raw) }.getOrNull()
            ?: return emptyMap()
        return buildMap {
            for (i in 0 until array.length()) {
                val o = array.optJSONObject(i) ?: continue
                val id = o.optString("conversation_id")
                if (id.isBlank()) continue
                put(
                    id,
                    InboxState(
                        isArchived = o.optBoolean("is_archived", false),
                        isPinned = o.optBoolean("is_pinned", false),
                        markedUnread = o.optBoolean("marked_unread", false),
                        requestStatus = o.optString("request_status").ifBlank { "accepted" }
                    )
                )
            }
        }
    }

    private suspend fun fetchNotificationStates(
        conversationIds: List<String>
    ): Map<String, NotificationState> {
        val ids = conversationIds.filter(::isServerUuid)
        if (ids.isEmpty()) return emptyMap()
        val raw = runCatching {
            postAuthenticatedRpc(
                "get_conversation_notification_settings",
                JSONObject().put("p_conversation_ids", org.json.JSONArray(ids))
            )
        }.getOrNull() ?: return emptyMap()
        val array = runCatching { org.json.JSONArray(if (raw.isBlank()) "[]" else raw) }.getOrNull()
            ?: return emptyMap()
        return buildMap {
            for (i in 0 until array.length()) {
                val o = array.optJSONObject(i) ?: continue
                val id = o.optString("conversation_id")
                if (id.isBlank()) continue
                put(
                    id,
                    NotificationState(
                        mode = o.optString("notification_mode").ifBlank { "all" },
                        muteUntil = o.optString("mute_until")
                            .takeIf { it.isNotBlank() && !it.equals("null", true) }
                    )
                )
            }
        }
    }

    private suspend fun applyConversationState(conversations: List<ChatConversation>): List<ChatConversation> {
        val conversationIds = conversations.map { it.id }
        val states = fetchConversationStates(conversationIds)
        val inboxStates = fetchInboxStates(conversationIds)
        val notificationStates = fetchNotificationStates(conversationIds)
        if (states.isEmpty() && inboxStates.isEmpty() && notificationStates.isEmpty()) return conversations

        return conversations.mapNotNull { conversation ->
            val state = states[conversation.id] ?: ConversationUserState()
            val inbox = inboxStates[conversation.id] ?: InboxState()
            val notifications = notificationStates[conversation.id] ?: NotificationState()
            val cleared = state.clearedAt
            val lastAt = conversation.lastMessageRawTime.takeIf { it.isNotBlank() }?.let { raw ->
                runCatching { java.time.OffsetDateTime.parse(raw).toInstant() }.getOrNull()
            }
            if (cleared != null && (lastAt == null || !lastAt.isAfter(cleared))) {
                null
            } else {
                conversation.copy(
                    isMuted = state.isMuted || notifications.mode == "none",
                    isArchived = inbox.isArchived,
                    isConversationPinned = inbox.isPinned,
                    isMarkedUnread = inbox.markedUnread,
                    inboxCategory = if (inbox.requestStatus == "pending") "requests" else "primary",
                    notificationMode = notifications.mode,
                    muteUntil = notifications.muteUntil
                )
            }
        }
    }

    private suspend fun filterClearedMessages(conversationId: String, messages: List<ChatMessage>): List<ChatMessage> {
        val cleared = fetchConversationStates(listOf(conversationId))[conversationId]?.clearedAt ?: return messages
        return messages.filter { message ->
            val created = message.rawTimestamp.takeIf { it.isNotBlank() }?.let { raw ->
                runCatching { java.time.OffsetDateTime.parse(raw).toInstant() }.getOrNull()
            }
            created == null || created.isAfter(cleared)
        }
    }

    private fun triggerMessagePush(messageId: String, accessToken: String) {
        if (messageId.isBlank() || accessToken.isBlank()) return
        val body = JSONObject()
            .put("message_id", messageId)
            .toString()
            .toRequestBody(jsonMediaType)
        client.newCall(
            Request.Builder()
                .url("${SupabaseConfig.url.trimEnd('/')}/functions/v1/send-push-notification")
                .addHeader("apikey", SupabaseConfig.anonKey)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .post(body)
                .build()
        ).execute().use { /* Message delivery succeeds even if push is unavailable. */ }
    }

    private suspend fun refreshSession(): Boolean = withContext(Dispatchers.IO) {
        val refreshToken = SupabaseService.refreshToken() ?: return@withContext false
        try {
            val body = "grant_type=refresh_token&refresh_token=${java.net.URLEncoder.encode(refreshToken, "UTF-8")}".toRequestBody("application/x-www-form-urlencoded".toMediaType())
            client.newCall(
                Request.Builder()
                    .url("${SupabaseConfig.url.trimEnd('/')}/auth/v1/token?grant_type=refresh_token")
                    .addHeader("apikey", SupabaseConfig.anonKey)
                    .addHeader("Content-Type", "application/x-www-form-urlencoded")
                    .post(body)
                    .build()
            ).execute().use { response ->
                if (!response.isSuccessful) return@withContext false
                val json = JSONObject(response.body?.string().orEmpty())
                val access = json.optString("access_token")
                val refresh = json.optString("refresh_token").ifBlank { refreshToken }
                if (access.isBlank()) return@withContext false
                SupabaseService.saveSession(access, refresh)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    suspend fun ackPendingDeliveries(): Int = withContext(Dispatchers.IO) {
        runCatching {
            postAuthenticatedRpc("ack_pending_message_deliveries", JSONObject())
                .trim().trim('"').toIntOrNull() ?: 0
        }.getOrDefault(0)
    }

    suspend fun markMessageDelivered(messageId: String): Boolean {
        val cleanId = messageId.trim()
        if (cleanId.isBlank() || cleanId.startsWith("temp_")) return false
        return callReceiptRpc(
            name = "ack_message_delivered",
            body = JSONObject().put("p_message_id", cleanId)
        )
    }

    suspend fun markConversationRead(partnerUsername: String): Boolean {
        val clean = partnerUsername.trim().removePrefix("@")
        if (clean.isBlank()) return false
        return callReceiptRpc(
            name = "mark_conversation_read",
            body = JSONObject().put("p_partner_username", clean)
        )
    }

    private suspend fun callReceiptRpc(name: String, body: JSONObject): Boolean = withContext(Dispatchers.IO) {
        try {
            var token = SupabaseService.accessToken() ?: return@withContext false

            fun request(currentToken: String): okhttp3.Response = client.newCall(
                Request.Builder()
                    .url("${SupabaseConfig.url.trimEnd('/')}/rest/v1/rpc/$name")
                    .addHeader("apikey", SupabaseConfig.anonKey)
                    .addHeader("Authorization", "Bearer $currentToken")
                    .addHeader("Content-Type", "application/json")
                    .post(body.toString().toRequestBody(jsonMediaType))
                    .build()
            ).execute()

            var response = request(token)
            if (response.code == 401) {
                response.close()
                if (!refreshSession()) return@withContext false
                token = SupabaseService.accessToken() ?: return@withContext false
                response = request(token)
            }
            response.use { it.isSuccessful }
        } catch (_: Exception) {
            false
        }
    }
}
