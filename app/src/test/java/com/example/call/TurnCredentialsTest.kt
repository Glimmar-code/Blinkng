package com.example.call

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnCredentialsTest {
    private fun credentials(
        urls: List<String> = listOf("turn:relay.example.com:3478"),
        username: String = "expiry:user",
        credential: String = "temporary-token",
        expiresAtEpochSeconds: Long = System.currentTimeMillis() / 1000L + 600L
    ) = TurnCredentials(urls, username, credential, expiresAtEpochSeconds)

    @Test
    fun acceptsCompleteUnexpiredTurnCredentials() {
        assertTrue(credentials().isUsable)
    }

    @Test
    fun rejectsCredentialsThatAreExpiredOrNearExpiry() {
        val now = System.currentTimeMillis() / 1000L

        assertFalse(credentials(expiresAtEpochSeconds = now).isUsable)
        assertFalse(credentials(expiresAtEpochSeconds = now + 30L).isUsable)
        assertFalse(credentials(expiresAtEpochSeconds = now - 60L).isUsable)
    }

    @Test
    fun rejectsCredentialsWithoutAValidRelayUrlOrIdentity() {
        assertFalse(credentials(urls = listOf("stun:stun.example.com:3478")).isUsable)
        assertFalse(credentials(urls = emptyList()).isUsable)
        assertFalse(credentials(username = " ").isUsable)
        assertFalse(credentials(credential = "").isUsable)
    }
}
