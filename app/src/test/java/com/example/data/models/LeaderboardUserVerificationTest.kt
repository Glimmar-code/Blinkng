package com.example.data.models

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LeaderboardUserVerificationTest {
    private fun student(
        badge: VerificationBadge,
        expiresAt: Long
    ) = LeaderboardUser(
        rank = 1,
        username = "student",
        fullName = "Student",
        avatar = "",
        points = 100,
        faculty = "",
        university = "",
        level = "",
        verificationBadge = badge,
        verificationExpiresAtMillis = expiresAt,
        userId = "00000000-0000-4000-8000-000000000001"
    )

    @Test fun expiredBlueVerificationIsNotActive() {
        assertFalse(student(VerificationBadge.BLUE, 999L).hasActiveVerification(1_000L))
    }

    @Test fun currentBlueVerificationIsActive() {
        assertTrue(student(VerificationBadge.BLUE, 1_001L).hasActiveVerification(1_000L))
    }

    @Test fun serverExpiryStatusOverridesStaleLeaderboardBadgeSnapshot() {
        assertFalse(student(VerificationBadge.BLUE, 9_999L).copy(
            verificationActiveFromServer = false
        ).hasActiveVerification(1_000L))
        assertTrue(student(VerificationBadge.BLUE, 0L).copy(
            verificationActiveFromServer = true
        ).hasActiveVerification(1_000L))
    }

    @Test fun legacyGoldWithoutExpiryRemainsPermanent() {
        assertTrue(student(VerificationBadge.GOLD, 0L).hasActiveVerification(1_000L))
    }
}
