package com.example.ui.screens

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LeaderboardCoinGiftPolicyTest {
    @Test
    fun cannotGiftAnUnknownProfileOrYourOwnAccount() {
        assertFalse(canSendLeaderboardGift("", "recipient-id", 20))
        assertFalse(canSendLeaderboardGift("sender-id", "", 20))
        assertFalse(canSendLeaderboardGift("same-id", "same-id", 20))
        assertFalse(canSendLeaderboardGift(" SAME-ID ", "same-id", 20))
    }

    @Test
    fun onlyTheSupportedGiftAmountsAreAccepted() {
        for (amount in listOf(20, 50, 100)) {
            assertTrue(canSendLeaderboardGift("sender-id", "recipient-id", amount))
        }
        for (amount in listOf(-1, 0, 1, 10, 25, 101, 1000)) {
            assertFalse(canSendLeaderboardGift("sender-id", "recipient-id", amount))
        }
    }
}
