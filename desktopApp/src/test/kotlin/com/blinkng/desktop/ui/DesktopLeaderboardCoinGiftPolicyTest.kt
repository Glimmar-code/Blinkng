package com.blinkng.desktop.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopLeaderboardCoinGiftPolicyTest {
    @Test
    fun rejectsUnknownAndSelfRecipients() {
        assertFalse(canSendDesktopLeaderboardGift("", "recipient-id", 20))
        assertFalse(canSendDesktopLeaderboardGift("sender-id", "", 20))
        assertFalse(canSendDesktopLeaderboardGift("same-id", "same-id", 20))
        assertFalse(canSendDesktopLeaderboardGift(" SAME-ID ", "same-id", 20))
    }

    @Test
    fun permitsOnlyTheSupportedGiftAmounts() {
        for (amount in listOf(20, 50, 100)) {
            assertTrue(canSendDesktopLeaderboardGift("sender-id", "recipient-id", amount))
        }
        for (amount in listOf(-1, 0, 1, 10, 25, 101, 1000)) {
            assertFalse(canSendDesktopLeaderboardGift("sender-id", "recipient-id", amount))
        }
    }
}
