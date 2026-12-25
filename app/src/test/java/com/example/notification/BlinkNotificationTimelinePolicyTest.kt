package com.example.notification

import com.blinkng.shared.notification.BlinkNotificationTimelinePolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlinkNotificationTimelinePolicyTest {
    @Test fun allActivityTypesAppearInTheTimeline() {
        assertTrue(BlinkNotificationTimelinePolicy.belongsInActivityTimeline("CHAT"))
        assertTrue(BlinkNotificationTimelinePolicy.belongsInActivityTimeline("post"))
    }

    @Test fun officialNoticeMirrorUsesExactId() {
        assertTrue(BlinkNotificationTimelinePolicy.isOfficialMirror("notification", "id-1", setOf("id-1")))
        assertFalse(BlinkNotificationTimelinePolicy.isOfficialMirror("notification", "id-2", setOf("id-1")))
    }

    @Test fun eachSourceUsesAStableTimeAndIdCursor() {
        val newestSource = BlinkNotificationTimelinePolicy.Cursor(
            "2026-10-27T12:01:00Z", "00000000-0000-4000-8000-000000000090"
        )
        val olderSource = BlinkNotificationTimelinePolicy.Cursor(
            "2026-10-27T08:00:00Z", "00000000-0000-4000-8000-000000000020"
        )
        val newestPredicate = BlinkNotificationTimelinePolicy.olderThanCursorFilter(newestSource) { it }
        val olderPredicate = BlinkNotificationTimelinePolicy.olderThanCursorFilter(olderSource) { it }
        assertTrue(newestPredicate.contains("created_at.lt.2026-10-27T12:01:00Z"))
        assertTrue(newestPredicate.contains("id.lt.00000000-0000-4000-8000-000000000090"))
        assertTrue(olderPredicate.contains("created_at.lt.2026-10-27T08:00:00Z"))
        assertFalse(newestPredicate == olderPredicate)
    }

    @Test fun repeatableCommentEventsAreNotCollapsedBySameSecondTimestamp() {
        val first = BlinkNotificationTimelinePolicy.isSameSocialEvent(
            "author", "author", "COMMENT", "comment",
            "2026-10-27T12:34:56.111Z", "2026-10-27T12:34:56.222Z",
            "post-1", "post-1", "post"
        )
        assertFalse(first)
    }

    @Test fun exactCommentMirrorStillDeduplicates() {
        val mirrored = BlinkNotificationTimelinePolicy.isSameSocialEvent(
            "author", "author", "COMMENT", "comment",
            "2026-10-27T12:34:56.111Z", "2026-10-27T12:34:56.111Z",
            "post-1", "post-1", "post"
        )
        assertTrue(mirrored)
    }

    @Test fun idempotentLikeMirrorsAllowSmallTimestampDrift() {
        val mirrored = BlinkNotificationTimelinePolicy.isSameSocialEvent(
            "author", "author", "LIKES", "like",
            "2026-10-27T12:34:56.111Z", "2026-10-27T12:34:56.222Z",
            "post-1", "post-1", "post"
        )
        assertTrue(mirrored)
    }

    @Test fun socialMirrorRequiresSameActorPostTypeAndTime() {
        fun matches(actor: String, post: String) =
            BlinkNotificationTimelinePolicy.isSameSocialEvent(
                "author", actor, "LIKES", "like",
                "2026-10-27T12:34:56.111Z", "2026-10-27T12:34:56.222Z",
                "post-1", post, "post"
            )
        assertTrue(matches("author", "post-1"))
        assertFalse(matches("other", "post-1"))
        assertFalse(matches("author", "post-2"))
    }

    @Test
    fun cachedRowsAreRetainedOnlyForTheirUnavailableSource() {
        assertTrue(BlinkNotificationTimelinePolicy.shouldRetainCachedItem(
            isCanonicalNotification = true,
            activitySourceUnavailable = false,
            notificationSourceUnavailable = true
        ))
        assertTrue(BlinkNotificationTimelinePolicy.shouldRetainCachedItem(
            isCanonicalNotification = false,
            activitySourceUnavailable = true,
            notificationSourceUnavailable = false
        ))
        assertFalse(BlinkNotificationTimelinePolicy.shouldRetainCachedItem(
            isCanonicalNotification = true,
            activitySourceUnavailable = true,
            notificationSourceUnavailable = false
        ))
        assertFalse(BlinkNotificationTimelinePolicy.shouldRetainCachedItem(
            isCanonicalNotification = false,
            activitySourceUnavailable = false,
            notificationSourceUnavailable = true
        ))
    }

    @Test
    fun timelineOrderingComparesOffsetsAsInstants() {
        val earlier = "2026-12-25T10:30:00+01:00" // 09:30 UTC
        val later = "2026-12-25T10:00:00Z" // 10:00 UTC
        assertTrue(BlinkNotificationTimelinePolicy.compareTimestamps(earlier, later) < 0)
        assertTrue(BlinkNotificationTimelinePolicy.compareTimestamps(later, earlier) > 0)
        assertTrue(
            BlinkNotificationTimelinePolicy.compareTimestamps(
                "2026-12-25T10:00:00Z",
                "2026-12-25T11:00:00+01:00"
            ) == 0
        )
    }

    @Test fun realtimeTimestampIdentityPreservesSubsecondDifferences() {
        val firstComment = BlinkNotificationTimelinePolicy.normalizedTimestampIdentity(
            "2026-12-25T10:00:00.111Z"
        )
        val secondComment = BlinkNotificationTimelinePolicy.normalizedTimestampIdentity(
            "2026-12-25T10:00:00.222Z"
        )
        val sameInstantDifferentOffset = BlinkNotificationTimelinePolicy.normalizedTimestampIdentity(
            "2026-12-25T11:00:00.111+01:00"
        )
        assertFalse(firstComment == secondComment)
        assertTrue(firstComment == sameInstantDifferentOffset)
    }

    @Test fun mirroredEventsWithEquivalentTimezoneTimestampsDeduplicate() {
        assertTrue(
            BlinkNotificationTimelinePolicy.isSameSocialEvent(
                "author", "author", "LIKE", "LIKE",
                "2026-12-25T10:00:00.100Z", "2026-12-25T11:00:00.900+01:00",
                "post-1", "post-1", "post"
            )
        )
        assertTrue(
            BlinkNotificationTimelinePolicy.isSameSocialEvent(
                "author", "author", "COMMENT", "COMMENT",
                "2026-12-25T10:00:00.100Z", "2026-12-25T11:00:00.100+01:00",
                "post-1", "post-1", "post"
            )
        )
    }
}
