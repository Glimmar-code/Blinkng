package com.blinkng.desktop.data

import com.blinkng.shared.MarketContactPolicy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class DesktopMarketContactPhase1Test {
    @Test
    fun `phone dial normalization preserves explicit international prefix`() {
        assertEquals("08012345678", MarketContactPolicy.normalizePhoneForDial("080-1234-5678"))
        assertEquals("+442079460123", MarketContactPolicy.normalizePhoneForDial(" +44 20 7946 0123 "))
        assertEquals("", MarketContactPolicy.normalizePhoneForDial("123"))
    }

    @Test
    fun `queued contact analytics is dropped after the active buyer account changes`() = runBlocking {
        val activeSession = DesktopSession(
            accessToken = "current-account-token",
            refreshToken = "current-account-refresh",
            userId = "20000000-0000-4000-8000-000000000002",
            email = "current@example.test",
            expiresAtEpochSeconds = Long.MAX_VALUE,
        )
        val client = DesktopSupabaseClient(initialSession = activeSession)
        val recorded = client.recordMarketContact(
            itemId = "30000000-0000-4000-8000-000000000001",
            channel = "blink_chat",
            expectedUserId = "10000000-0000-4000-8000-000000000001",
        )
        assertFalse("A delayed tap must not be assigned to the new account", recorded)
    }
}
