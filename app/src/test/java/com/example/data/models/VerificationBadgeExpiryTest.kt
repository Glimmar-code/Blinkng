package com.example.data.models

import org.junit.Assert.assertEquals
import org.junit.Test

class VerificationBadgeExpiryTest {
    private val now = 1_800_000_000_000L

    @Test
    fun blueBadgeIsActiveBeforeItsPurchasedExpiry() {
        assertEquals(
            VerificationBadge.BLUE,
            activeVerificationBadgeFor(
                VerificationBadge.BLUE,
                verificationExpiresAtMillis = now + 86_400_000L,
                verificationTier = "Standard",
                nowMillis = now
            )
        )
    }

    @Test
    fun blueBadgeIsRemovedAtOrAfterExpiry() {
        assertEquals(
            VerificationBadge.NONE,
            activeVerificationBadgeFor(
                VerificationBadge.BLUE,
                verificationExpiresAtMillis = now,
                verificationTier = "Standard",
                nowMillis = now
            )
        )
        assertEquals(
            VerificationBadge.NONE,
            activeVerificationBadgeFor(
                VerificationBadge.BLUE,
                verificationExpiresAtMillis = now - 1L,
                verificationTier = "Standard",
                nowMillis = now
            )
        )
    }

    @Test
    fun blueBadgeWithoutAnExpiryFailsClosed() {
        assertEquals(
            VerificationBadge.NONE,
            activeVerificationBadgeFor(
                VerificationBadge.BLUE,
                verificationExpiresAtMillis = 0L,
                verificationTier = "Standard",
                nowMillis = now
            )
        )
    }

    @Test
    fun permanentGoldRequiresExplicitGoldEntitlementAndNoExpiry() {
        assertEquals(
            VerificationBadge.GOLD,
            activeVerificationBadgeFor(
                VerificationBadge.GOLD,
                verificationExpiresAtMillis = 0L,
                verificationTier = "Gold",
                nowMillis = now
            )
        )
        assertEquals(
            VerificationBadge.NONE,
            activeVerificationBadgeFor(
                VerificationBadge.GOLD,
                verificationExpiresAtMillis = 0L,
                verificationTier = "Standard",
                nowMillis = now
            )
        )
    }

    @Test
    fun goldWithAnExpiryStopsBeingActiveWhenThatExpiryPasses() {
        assertEquals(
            VerificationBadge.GOLD,
            activeVerificationBadgeFor(
                VerificationBadge.GOLD,
                verificationExpiresAtMillis = now + 5_000L,
                verificationTier = "Gold",
                nowMillis = now
            )
        )
        assertEquals(
            VerificationBadge.NONE,
            activeVerificationBadgeFor(
                VerificationBadge.GOLD,
                verificationExpiresAtMillis = now - 1L,
                verificationTier = "Gold",
                nowMillis = now
            )
        )
    }

    @Test
    fun noneBadgeNeverBecomesVerifiedFromAnExpiryOrTierAlone() {
        assertEquals(
            VerificationBadge.NONE,
            activeVerificationBadgeFor(
                VerificationBadge.NONE,
                verificationExpiresAtMillis = now + 60_000L,
                verificationTier = "Gold",
                nowMillis = now
            )
        )
    }
}
