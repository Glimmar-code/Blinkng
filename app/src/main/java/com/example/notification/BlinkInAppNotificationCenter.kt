package com.example.notification

import android.os.SystemClock
import com.example.data.models.ActivityItem
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

enum class BlinkInAppNotificationDestination {
    CHAT,
    CHANNEL,
    POST,
    PROFILE,
    MARKET,
    DROPS,
    BOOST,
    ITEMS,
    CONTEST,
    NOTIFICATIONS
}

data class BlinkInAppNotification(
    val key: String,
    val notificationId: String = "",
    val title: String,
    val body: String,
    val destination: BlinkInAppNotificationDestination = BlinkInAppNotificationDestination.NOTIFICATIONS,
    val senderId: String = "",
    val senderUsername: String = "",
    val senderName: String = "",
    val senderAvatar: String = "",
    val conversationId: String = "",
    val isGroupConversation: Boolean = false,
    val conversationTitle: String = "",
    val postId: String? = null,
    val marketId: String? = null,
    val targetType: String? = null,
    val targetId: String? = null,
    val activity: ActivityItem? = null
)

/**
 * Process-local foreground notification bus.
 *
 * It intentionally has no replay: notifications received while Blink is in the background
 * belong to Android's notification tray and must not reappear as stale banners after resume.
 */
object BlinkInAppNotificationCenter {
    private const val FALLBACK_DEDUPE_WINDOW_MS = 15_000L
    private const val CANONICAL_DEDUPE_WINDOW_MS = 6 * 60 * 60 * 1_000L
    private const val SOCIAL_BURST_WINDOW_MS = 3_500L
    private const val MAX_RECENT_KEYS = 512

    private val mutableEvents = MutableSharedFlow<BlinkInAppNotification>(
        replay = 0,
        extraBufferCapacity = 64
    )
    val events = mutableEvents.asSharedFlow()

    private val recentKeys = LinkedHashMap<String, Long>()
    private val recentBurstKeys = LinkedHashMap<String, Long>()

    /**
     * Returns true when an active foreground host handled (or already handled) the event.
     * Callers can use that result to avoid showing a second Android heads-up alert.
     */
    fun publish(event: BlinkInAppNotification): Boolean {
        if (mutableEvents.subscriptionCount.value <= 0) return false

        val now = SystemClock.elapsedRealtime()
        val eventType = event.key.substringAfter("social:", "").substringBefore(':').lowercase()
        val burstTarget = event.postId ?: event.targetId ?: event.marketId
        val burstKey = when {
            eventType in setOf("like", "comment", "reply") && !burstTarget.isNullOrBlank() ->
                "social-burst:" + eventType + ":" + burstTarget
            eventType == "follow" -> "social-burst:follow"
            else -> ""
        }
        if (burstKey.isNotBlank()) {
            synchronized(recentBurstKeys) {
                val iterator = recentBurstKeys.entries.iterator()
                while (iterator.hasNext()) {
                    if (now - iterator.next().value > SOCIAL_BURST_WINDOW_MS) iterator.remove()
                }
                val previous = recentBurstKeys[burstKey]
                if (previous != null && now - previous <= SOCIAL_BURST_WINDOW_MS) {
                    return true
                }
                recentBurstKeys[burstKey] = now
            }
        }

        val canonicalKey = event.notificationId
            .trim()
            .takeIf { it.isNotBlank() }
            ?.let { "notification:$it" }
            ?: event.key.trim()
        if (canonicalKey.isNotBlank()) {
            val dedupeWindow = if (event.notificationId.isNotBlank()) {
                CANONICAL_DEDUPE_WINDOW_MS
            } else {
                FALLBACK_DEDUPE_WINDOW_MS
            }
            synchronized(recentKeys) {
                val iterator = recentKeys.entries.iterator()
                while (iterator.hasNext()) {
                    if (now - iterator.next().value > CANONICAL_DEDUPE_WINDOW_MS) iterator.remove()
                }

                val previous = recentKeys[canonicalKey]
                if (previous != null && now - previous <= dedupeWindow) {
                    return true
                }

                recentKeys[canonicalKey] = now
                while (recentKeys.size > MAX_RECENT_KEYS) {
                    val oldest = recentKeys.entries.iterator()
                    if (!oldest.hasNext()) break
                    oldest.next()
                    oldest.remove()
                }
            }
        }

        return mutableEvents.tryEmit(event)
    }
}
