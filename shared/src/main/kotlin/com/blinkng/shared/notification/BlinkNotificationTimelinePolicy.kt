package com.blinkng.shared.notification

import java.time.Instant
import java.time.OffsetDateTime

/** Stable cross-platform policy for mirrored activity and canonical notifications. */
object BlinkNotificationTimelinePolicy {
    /** Each source needs its own stable (created_at, id) cursor. */
    data class Cursor(val createdAt: String, val id: String)

    /**
     * PostgREST lexicographic cursor for order=created_at.desc,id.desc.
     * Equality on created_at prevents missing records with identical timestamps.
     */
    fun olderThanCursorFilter(cursor: Cursor, encode: (String) -> String): String {
        require(cursor.createdAt.isNotBlank() && cursor.id.isNotBlank())
        val time = encode(cursor.createdAt)
        val id = encode(cursor.id)
        return "&or=(created_at.lt.$time,and(created_at.eq.$time,id.lt.$id))"
    }

    // Chat activity must be visible alongside social, wallet and official notifications.
    fun belongsInActivityTimeline(targetType: String?): Boolean = true

    fun isOfficialMirror(
        legacyTargetType: String?,
        legacyEntityId: String?,
        canonicalIds: Set<String>
    ): Boolean = legacyTargetType.equals("notification", ignoreCase = true) &&
        !legacyEntityId.isNullOrBlank() && legacyEntityId in canonicalIds

    fun isSameSocialEvent(
        legacyActorId: String?,
        canonicalActorId: String?,
        legacyType: String?,
        canonicalType: String?,
        legacyCreatedAt: String,
        canonicalCreatedAt: String,
        legacyPostId: String?,
        canonicalPostId: String?,
        canonicalTargetType: String?
    ): Boolean {
        if (legacyActorId.isNullOrBlank() || legacyActorId != canonicalActorId) return false
        fun normalized(value: String?): String = when (value?.uppercase()) {
            "LIKES" -> "LIKE"
            "COMMENTS" -> "COMMENT"
            "BOOKMARK" -> "SAVE"
            else -> value?.uppercase().orEmpty()
        }
        val type = normalized(legacyType)
        if (type != normalized(canonicalType)) return false

        // Idempotent state events (like/follow/save) can be mirrored by two
        // tables with slightly different insert timestamps. Comment-like events
        // are repeatable, so a same-second match is not enough to deduplicate them.
        val sameEventTime = when (type) {
            "LIKE", "FOLLOW", "SAVE" -> sameTimestamp(legacyCreatedAt, canonicalCreatedAt, compareWholeSecond = true)
            else -> sameTimestamp(legacyCreatedAt, canonicalCreatedAt, compareWholeSecond = false)
        }
        if (!sameEventTime) return false
        if (legacyPostId != null && legacyPostId == canonicalPostId) return true
        return type == "FOLLOW" && legacyPostId == null && canonicalPostId == null &&
            canonicalTargetType.equals("profile", ignoreCase = true)
    }

    /** True only when a cached row belongs to a history source that failed this fetch. */
    fun shouldRetainCachedItem(
        isCanonicalNotification: Boolean,
        activitySourceUnavailable: Boolean,
        notificationSourceUnavailable: Boolean
    ): Boolean = if (isCanonicalNotification) {
        notificationSourceUnavailable
    } else {
        activitySourceUnavailable
    }

    /** Compare timestamps as instants when both are valid; retain a deterministic fallback for legacy values. */
    fun compareTimestamps(left: String, right: String): Int {
        val leftInstant = parseTimestamp(left)
        val rightInstant = parseTimestamp(right)
        return if (leftInstant != null && rightInstant != null) {
            leftInstant.compareTo(rightInstant)
        } else {
            left.trim().compareTo(right.trim())
        }
    }

    /** Stable event timestamp identity: equal instants normalize, distinct milliseconds stay distinct. */
    fun normalizedTimestampIdentity(rawTimestamp: String): String =
        parseTimestamp(rawTimestamp)?.toString() ?: rawTimestamp.trim()

    private fun parseTimestamp(value: String): Instant? {
        val clean = value.trim()
        if (clean.isBlank()) return null
        return runCatching { Instant.parse(clean) }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(clean).toInstant() }.getOrNull()
    }

    private fun sameTimestamp(left: String, right: String, compareWholeSecond: Boolean): Boolean {
        val leftInstant = parseTimestamp(left)
        val rightInstant = parseTimestamp(right)
        if (leftInstant != null && rightInstant != null) {
            return if (compareWholeSecond) {
                leftInstant.epochSecond == rightInstant.epochSecond
            } else {
                leftInstant == rightInstant
            }
        }

        return if (compareWholeSecond) {
            left.trim().take(19) == right.trim().take(19)
        } else {
            left.trim() == right.trim()
        }
    }
}
