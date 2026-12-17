package com.example.data.local

import com.example.util.safeString

import android.content.Context
import android.util.Log
import com.example.data.models.ActivityItem
import com.example.data.models.ChatConversation
import com.example.data.models.ChatMessage
import com.example.data.models.MessageStatus
import com.example.data.models.ConnectHubSnapshot
import com.example.data.models.FeedPost
import com.example.data.models.LeaderboardUser
import com.example.data.models.MarketItem
import com.example.data.models.Story
import com.example.data.models.UserProfile
import com.squareup.moshi.JsonAdapter
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class CachedAppSnapshot(
    val ownerUsername: String = "",
    val myProfile: UserProfile = UserProfile(),
    val posts: List<FeedPost> = emptyList(),
    val reels: List<FeedPost> = emptyList(),
    val profiles: List<UserProfile> = emptyList(),
    val conversations: List<ChatConversation> = emptyList(),
    val stories: List<Story> = emptyList(),
    val marketItems: List<MarketItem> = emptyList(),
    val leaderboardUsers: List<LeaderboardUser> = emptyList(),
    val gameLeaderboardUsers: List<LeaderboardUser> = emptyList(),
    val activities: List<ActivityItem> = emptyList(),
    val connectHub: ConnectHubSnapshot = ConnectHubSnapshot(),
    val mutedUsers: Set<String> = emptySet(),
    val blinkCoinBalance: Long = 0L,
    val cachedAt: Long = 0L
)

class OfflineContentStore(context: Context) {
    companion object {
        private const val TAG = "OfflineContentStore"
        private const val DEFAULT_CACHE_MAX_AGE_MS = 365L * 24L * 60L * 60L * 1000L
    }

    private val dao = BlinkDatabase.getInstance(context).cachedContentDao()
    private val codec = OfflineContentCodec()
    private val snapshotDirectory = context.noBackupFilesDir
    private val legacySnapshotFile = File(snapshotDirectory, "blink_main_snapshot.json")
    private val metadataPrefs = context.getSharedPreferences("blink_offline_cache_meta", Context.MODE_PRIVATE)
    private val ownerState = MutableStateFlow(
        metadataPrefs.safeString("owner_username", "").orEmpty().trim().lowercase()
    )
    private val maintenanceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        val legacyOwner = ownerState.value
        if (legacyOwner.isNotBlank()) {
            maintenanceScope.launch { dao.claimLegacyChatRows(legacyOwner) }
        }
    }

    fun cachedOwnerUsername(): String = ownerState.value.ifBlank {
        metadataPrefs.safeString("owner_username", "").orEmpty().trim().lowercase()
    }

    fun setActiveOwner(username: String) {
        val normalized = username.trim().removePrefix("@").lowercase()
        if (normalized.isBlank()) return
        val previous = ownerState.value
        metadataPrefs.edit().putString("owner_username", normalized).apply()
        ownerState.value = normalized
        // Only the first known owner adopts pre-v3 unscoped rows. Switching accounts never
        // reassigns another account's cache.
        if (previous.isBlank() || previous == normalized) {
            maintenanceScope.launch { dao.claimLegacyChatRows(normalized) }
        }
    }

    private fun rememberOwner(username: String) = setActiveOwner(username)

    private fun snapshotFileFor(ownerUsername: String): File {
        val safe = ownerUsername.lowercase().replace(Regex("[^a-z0-9._-]"), "_")
        return File(snapshotDirectory, "blink_main_snapshot_$safe.json")
    }

    val posts: Flow<List<FeedPost>> = dao.observePosts()
        .map { rows -> rows.mapNotNull { codec.decodePost(it.payloadJson) } }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)

    val reels: Flow<List<FeedPost>> = dao.observeReels()
        .map { rows -> rows.mapNotNull { codec.decodePost(it.payloadJson) } }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)

    val profiles: Flow<List<UserProfile>> = dao.observeProfiles()
        .map { rows -> rows.mapNotNull { codec.decodeProfile(it.payloadJson) } }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)

    val conversations: Flow<List<ChatConversation>> = ownerState
        .flatMapLatest { owner ->
            if (owner.isBlank()) {
                flowOf(emptyList())
            } else {
                combine(dao.observeConversations(owner), dao.observeMessages(owner)) { conversations, messages ->
                    val grouped = messages.groupBy { it.conversationId }
                    conversations.mapNotNull { row ->
                        val base = codec.decodeConversation(row.payloadJson) ?: return@mapNotNull null
                        val hydratedMessages = grouped[row.id]
                            .orEmpty()
                            .sortedBy { it.displayOrder }
                            .mapNotNull { codec.decodeMessage(it.payloadJson) }
                            .toMutableList()
                        base.copy(messages = hydratedMessages)
                    }
                }
            }
        }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)

    val pendingOutboxCount: Flow<Int> = ownerState
        .flatMapLatest { owner ->
            if (owner.isBlank()) flowOf(0) else dao.observePendingOutboxCount(owner)
        }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    suspend fun replaceFeed(posts: List<FeedPost>, reels: List<FeedPost>, ownerUsername: String = "") {
        rememberOwner(ownerUsername)
        val cachedAt = System.currentTimeMillis()
        val rows = buildList {
            posts.distinctBy { it.id }.forEachIndexed { index, post ->
                codec.encodePost(post)?.let { json ->
                    add(CachedPostEntity(post.id, false, index, json, cachedAt))
                }
            }
            reels.distinctBy { it.id }.forEachIndexed { index, reel ->
                codec.encodePost(reel)?.let { json ->
                    add(CachedPostEntity(reel.id, true, index, json, cachedAt))
                }
            }
        }
        dao.replaceFeed(rows)
    }

    suspend fun replaceProfiles(profiles: List<UserProfile>, ownerUsername: String = "") {
        rememberOwner(ownerUsername)
        val cachedAt = System.currentTimeMillis()
        val rows = profiles
            .filter { it.id.isNotBlank() || it.username.isNotBlank() }
            .distinctBy { it.id.ifBlank { it.username.lowercase() } }
            .mapIndexedNotNull { index, profile ->
                codec.encodeProfile(profile)?.let { json ->
                    CachedProfileEntity(
                        cacheKey = profile.id.ifBlank { profile.username.lowercase() },
                        username = profile.username.lowercase(),
                        displayOrder = index,
                        payloadJson = json,
                        cachedAt = cachedAt
                    )
                }
            }
        dao.replaceProfiles(rows)
    }

    // CHAT_CACHE_RECONCILIATION_V1: collapse a temporary local alias into the
    // server conversation for the same partner while preserving every cached message.
    private fun normalizeConversationsForCache(
        conversations: List<ChatConversation>
    ): List<ChatConversation> {
        if (conversations.size < 2) return conversations

        val grouped = LinkedHashMap<String, MutableList<ChatConversation>>()
        conversations.forEach { conversation ->
            val partnerKey = conversation.partnerUsername
                .trim().removePrefix("@").lowercase()
                .ifBlank { "id:${conversation.id}" }
            grouped.getOrPut(partnerKey) { mutableListOf() }.add(conversation)
        }

        return grouped.values.map { group ->
            val base = group.firstOrNull { !it.id.startsWith("local_") } ?: group.first()
            val mergedMessages = group
                .flatMap { it.messages }
                .distinctBy { message ->
                    message.id.ifBlank {
                        "${message.rawTimestamp}:${message.senderId}:${message.text}"
                    }
                }
                .sortedBy { it.rawTimestamp.ifBlank { it.timestamp } }
                .toMutableList()
            val newest = mergedMessages.lastOrNull()
            base.copy(
                lastMessage = newest?.text ?: base.lastMessage,
                lastMessageTime = newest?.timestamp ?: base.lastMessageTime,
                lastMessageRawTime = newest?.rawTimestamp ?: base.lastMessageRawTime,
                messages = mergedMessages
            )
        }
    }

    suspend fun replaceConversations(conversations: List<ChatConversation>, ownerUsername: String = "") {
        val owner = ownerUsername.trim().removePrefix("@").lowercase().ifBlank { cachedOwnerUsername() }
        if (owner.isBlank()) return
        rememberOwner(owner)
        val normalizedConversations = normalizeConversationsForCache(conversations)
        val cachedAt = System.currentTimeMillis()
        val conversationRows = normalizedConversations.distinctBy { it.id }.mapIndexedNotNull { index, conversation ->
            codec.encodeConversation(conversation.copy(messages = mutableListOf()))?.let { json ->
                CachedConversationEntity(
                    id = conversation.id,
                    ownerUsername = owner,
                    partnerUsername = conversation.partnerUsername.lowercase(),
                    displayOrder = index,
                    payloadJson = json,
                    cachedAt = cachedAt
                )
            }
        }
        val messageRows = normalizedConversations.flatMap { conversation ->
            conversation.messages.distinctBy { it.id }.mapIndexedNotNull { index, message ->
                val stableId = message.id.ifBlank { "${conversation.id}_${index}_${message.rawTimestamp}" }
                codec.encodeMessage(message)?.let { json ->
                    CachedMessageEntity(
                        id = stableId,
                        ownerUsername = owner,
                        conversationId = conversation.id,
                        displayOrder = index,
                        rawTimestamp = message.rawTimestamp,
                        payloadJson = json,
                        cachedAt = cachedAt
                    )
                }
            }
        }
        dao.replaceConversations(conversationRows, messageRows)
    }

    suspend fun upsertProfile(profile: UserProfile) {
        if (profile.id.isBlank() && profile.username.isBlank()) return
        val json = codec.encodeProfile(profile) ?: return
        dao.insertProfiles(
            listOf(
                CachedProfileEntity(
                    cacheKey = profile.id.ifBlank { profile.username.lowercase() },
                    username = profile.username.lowercase(),
                    displayOrder = 0,
                    payloadJson = json,
                    cachedAt = System.currentTimeMillis()
                )
            )
        )
    }

    /**
     * Persist the server acknowledgement into the account-scoped timeline before
     * removing its durable outbox row. If the process dies after the RPC succeeds,
     * the stable client UUID makes the retry idempotent and this cache write repeats.
     */
    suspend fun acknowledgeOutboxMessage(
        localId: String,
        receiverUsername: String,
        remote: ChatMessage
    ) {
        val owner = cachedOwnerUsername()
        if (owner.isBlank()) return
        val current = conversations.first()
        val canonicalId = remote.conversationId?.takeIf(String::isNotBlank)
            ?: current.firstOrNull { it.partnerUsername.equals(receiverUsername, true) }?.id
            ?: "local_${receiverUsername.trim().removePrefix("@").lowercase()}"
        val index = current.indexOfFirst {
            it.id == canonicalId || it.partnerUsername.equals(receiverUsername, true)
        }
        val base = current.getOrNull(index) ?: ChatConversation(
            id = canonicalId,
            partnerUsername = receiverUsername.trim().removePrefix("@"),
            partnerName = receiverUsername.trim().removePrefix("@"),
            partnerAvatar = "",
            isGroup = com.blinkng.shared.BlinkGroupRoute.conversationId(receiverUsername) != null
        )
        val confirmed = remote.copy(
            conversationId = canonicalId,
            receiverUsername = receiverUsername.trim().removePrefix("@"),
            isFromMe = true,
            status = MessageStatus.SENT
        )
        val mergedMessages = (base.messages.filterNot { it.id == localId || it.id == confirmed.id } +
            confirmed).sortedWith(compareBy<ChatMessage> { message ->
                runCatching { java.time.OffsetDateTime.parse(message.rawTimestamp).toInstant() }
                    .getOrNull() ?: java.time.Instant.EPOCH
            }.thenBy { it.id }).toMutableList()
        val newest = mergedMessages.lastOrNull() ?: confirmed
        val updated = base.copy(
            id = canonicalId,
            lastMessage = newest.text,
            lastMessageTime = newest.timestamp,
            lastMessageRawTime = newest.rawTimestamp,
            messages = mergedMessages,
            lastOutgoingStatus = if (newest.isFromMe) newest.status else base.lastOutgoingStatus,
            lastReceiptMessageId = if (newest.isFromMe) newest.id else base.lastReceiptMessageId
        )
        val next = current.filterNot { it.id == base.id || it.id == canonicalId } + updated
        replaceConversations(next, owner)
    }

    suspend fun enqueueMessage(
        localId: String, receiverUsername: String, content: String,
        replyToMessageId: String? = null
    ) {
        val owner = cachedOwnerUsername()
        if (owner.isBlank()) return
        dao.upsertOutbox(
            MessageOutboxEntity(
                localId = localId,
                ownerUsername = owner,
                receiverUsername = receiverUsername.trim(),
                content = content,
                createdAt = System.currentTimeMillis(),
                replyToMessageId = replyToMessageId?.takeIf(String::isNotBlank)
            )
        )
    }

    suspend fun pendingOutbox(limit: Int = 30): List<MessageOutboxEntity> {
        val owner = cachedOwnerUsername()
        if (owner.isBlank()) return emptyList()
        return dao.pendingOutbox(owner, System.currentTimeMillis(), limit.coerceIn(1, 100))
    }

    suspend fun markOutboxFailure(item: MessageOutboxEntity, error: String) {
        val nextAttempt = item.attemptCount + 1
        val delayMs = (5_000L * (1L shl nextAttempt.coerceAtMost(6))).coerceAtMost(30L * 60L * 1000L)
        dao.markOutboxFailure(
            ownerUsername = item.ownerUsername,
            localId = item.localId,
            attemptCount = nextAttempt,
            nextRetryAt = System.currentTimeMillis() + delayMs,
            error = error.take(400)
        )
    }

    suspend fun loadAppSnapshot(): CachedAppSnapshot? = withContext(Dispatchers.IO) {
        val owner = cachedOwnerUsername()
        if (owner.isBlank()) return@withContext null
        val accountFile = snapshotFileFor(owner)
        val source = when {
            accountFile.exists() -> accountFile
            legacySnapshotFile.exists() -> legacySnapshotFile
            else -> return@withContext null
        }
        val decoded = runCatching { codec.decodeAppSnapshot(source.readText()) }
            .onFailure { Log.w(TAG, "Unable to read cached app snapshot", it) }
            .getOrNull()
            ?: return@withContext null
        if (decoded.ownerUsername.isNotBlank() && !decoded.ownerUsername.equals(owner, true)) {
            return@withContext null
        }
        // One-time migration of the old single-account snapshot into the owner's file.
        if (source == legacySnapshotFile && !accountFile.exists()) {
            runCatching { accountFile.writeText(source.readText()) }
        }
        decoded
    }

    suspend fun saveAppSnapshot(snapshot: CachedAppSnapshot) = withContext(Dispatchers.IO) {
        val owner = snapshot.ownerUsername.trim().removePrefix("@").lowercase().ifBlank { cachedOwnerUsername() }
        if (owner.isBlank()) return@withContext
        val normalized = snapshot.copy(ownerUsername = owner, cachedAt = System.currentTimeMillis())
        val json = codec.encodeAppSnapshot(normalized) ?: return@withContext
        rememberOwner(owner)
        val snapshotFile = snapshotFileFor(owner)
        val temp = File(snapshotFile.parentFile, "${snapshotFile.name}.tmp")
        runCatching {
            temp.writeText(json)
            if (!temp.renameTo(snapshotFile)) {
                snapshotFile.writeText(json)
                temp.delete()
            }
        }.onFailure { Log.w(TAG, "Unable to save cached app snapshot", it) }
    }

    suspend fun markOutboxPermanent(localId: String, error: String) {
        val owner = cachedOwnerUsername()
        if (owner.isNotBlank()) dao.markOutboxPermanent(owner, localId, error.take(400))
    }

    suspend fun resetOutbox(localId: String) {
        val owner = cachedOwnerUsername()
        if (owner.isNotBlank()) dao.resetOutbox(owner, localId)
    }

    suspend fun deleteOutbox(localId: String) {
        val owner = cachedOwnerUsername()
        if (owner.isNotBlank()) dao.deleteOutbox(owner, localId)
    }
    suspend fun deletePost(postId: String) = dao.deletePost(postId)

    suspend fun pruneOldCaches(maxAgeMs: Long = DEFAULT_CACHE_MAX_AGE_MS) {
        val before = System.currentTimeMillis() - maxAgeMs.coerceAtLeast(60_000L)
        dao.prunePosts(before)
        dao.pruneProfiles(before)
        // Messages and conversation summaries intentionally have no age-based local TTL.
        // Logout does not destroy history; if Android storage is cleared, Supabase rebuilds it.
    }
}

internal class OfflineContentCodec {
    private val moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val postAdapter: JsonAdapter<FeedPost> = moshi.adapter(FeedPost::class.java)
    private val profileAdapter: JsonAdapter<UserProfile> = moshi.adapter(UserProfile::class.java)
    private val conversationAdapter: JsonAdapter<ChatConversation> = moshi.adapter(ChatConversation::class.java)
    private val messageAdapter: JsonAdapter<ChatMessage> = moshi.adapter(ChatMessage::class.java)
    private val appSnapshotAdapter: JsonAdapter<CachedAppSnapshot> = moshi.adapter(CachedAppSnapshot::class.java)

    fun encodePost(post: FeedPost): String? = runCatching { postAdapter.toJson(post) }
        .onFailure { Log.w("OfflineContentCodec", "Unable to encode cached post", it) }
        .getOrNull()

    fun decodePost(json: String): FeedPost? = runCatching { postAdapter.fromJson(json) }
        .onFailure { Log.w("OfflineContentCodec", "Ignoring an unreadable cached post", it) }
        .getOrNull()

    fun encodeProfile(profile: UserProfile): String? = runCatching { profileAdapter.toJson(profile) }
        .onFailure { Log.w("OfflineContentCodec", "Unable to encode cached profile", it) }
        .getOrNull()

    fun decodeProfile(json: String): UserProfile? = runCatching { profileAdapter.fromJson(json) }
        .onFailure { Log.w("OfflineContentCodec", "Ignoring an unreadable cached profile", it) }
        .getOrNull()

    fun encodeConversation(conversation: ChatConversation): String? =
        runCatching { conversationAdapter.toJson(conversation) }
            .onFailure { Log.w("OfflineContentCodec", "Unable to encode cached conversation", it) }
            .getOrNull()

    fun decodeConversation(json: String): ChatConversation? =
        runCatching { conversationAdapter.fromJson(json) }
            .onFailure { Log.w("OfflineContentCodec", "Ignoring an unreadable cached conversation", it) }
            .getOrNull()

    fun encodeMessage(message: ChatMessage): String? = runCatching { messageAdapter.toJson(message) }
        .onFailure { Log.w("OfflineContentCodec", "Unable to encode cached message", it) }
        .getOrNull()

    fun decodeMessage(json: String): ChatMessage? = runCatching { messageAdapter.fromJson(json) }
        .onFailure { Log.w("OfflineContentCodec", "Ignoring an unreadable cached message", it) }
        .getOrNull()

    fun encodeAppSnapshot(snapshot: CachedAppSnapshot): String? = runCatching { appSnapshotAdapter.toJson(snapshot) }
        .onFailure { Log.w("OfflineContentCodec", "Unable to encode app snapshot", it) }
        .getOrNull()

    fun decodeAppSnapshot(json: String): CachedAppSnapshot? = runCatching { appSnapshotAdapter.fromJson(json) }
        .onFailure { Log.w("OfflineContentCodec", "Ignoring an unreadable app snapshot", it) }
        .getOrNull()
}
