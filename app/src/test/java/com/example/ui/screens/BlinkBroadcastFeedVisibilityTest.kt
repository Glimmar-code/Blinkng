package com.example.ui.screens

import com.blinkng.shared.broadcast.Broadcast
import com.blinkng.shared.broadcast.BroadcastStatus
import com.blinkng.shared.broadcast.BroadcastType
import java.time.Instant
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlinkBroadcastFeedVisibilityTest {
    private val now = Instant.parse("2026-12-22T12:00:00Z")

    private fun broadcast(
        type: BroadcastType = BroadcastType.ANNOUNCEMENT,
        status: BroadcastStatus = BroadcastStatus.LIVE,
        startsAt: Instant = now.minusSeconds(60),
        endsAt: Instant = now.plusSeconds(600),
        dismissed: Boolean = false,
        completed: Boolean = false,
        blocking: Boolean = false
    ) = Broadcast(
        id = "broadcast-1",
        type = type,
        title = "Campus update",
        body = "An update for students.",
        startsAt = startsAt,
        endsAt = endsAt,
        status = status,
        isDismissed = dismissed,
        completed = completed,
        isBlocking = blocking
    )

    @Test fun noBroadcastsLeavesNoFeedSection() {
        assertFalse(shouldShowBroadcastFeedSection(emptyList(), now))
    }

    @Test fun onlyLiveAnnouncementsAppearInTheFeed() {
        assertTrue(shouldShowBroadcastFeedSection(listOf(broadcast()), now))
        assertFalse(shouldShowBroadcastFeedSection(listOf(broadcast(dismissed = true)), now))
    }

    @Test fun activeCampaignAppearsButCompletedCampaignDoesNot() {
        assertTrue(shouldShowBroadcastFeedSection(
            listOf(broadcast(type = BroadcastType.CAMPAIGN)), now
        ))
        assertFalse(shouldShowBroadcastFeedSection(
            listOf(broadcast(type = BroadcastType.CAMPAIGN, completed = true)), now
        ))
    }

    @Test fun promosDoNotCreateAnEmptyAnnouncementsHeader() {
        assertFalse(shouldShowBroadcastFeedSection(
            listOf(broadcast(type = BroadcastType.PROMO)), now
        ))
    }

    @Test fun urgentAnnouncementsArePinnedAheadOfPriorityAndRecentItems() {
        val ordinary = broadcast().copy(id = "ordinary", priority = 100)
        val urgent = broadcast().copy(id = "urgent", isBlocking = true, priority = 1)
        val recent = broadcast().copy(id = "recent", priority = 10, startsAt = now)
        val dismissedUrgent = broadcast().copy(id = "dismissed", isBlocking = true, isDismissed = true)

        val ordered = orderAnnouncementBanners(listOf(ordinary, recent, dismissedUrgent, urgent))

        assertTrue(ordered.map { it.id } == listOf("urgent", "ordinary", "recent"))
    }

    @Test fun scheduledAndExpiredBroadcastsDoNotCreateFeedContent() {
        assertFalse(shouldShowBroadcastFeedSection(
            listOf(broadcast(status = BroadcastStatus.SCHEDULED)), now
        ))
        assertFalse(shouldShowBroadcastFeedSection(
            listOf(broadcast(startsAt = now.plusSeconds(60))), now
        ))
        assertFalse(shouldShowBroadcastFeedSection(
            listOf(broadcast(endsAt = now)), now
        ))
    }
}
