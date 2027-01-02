package com.blinkng.shared

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlinkSearchIndexerWakeThrottleTest {
    @After
    fun resetGate() {
        BlinkSearchPhase3.resetIndexerWakeThrottleForTests()
    }

    @Test
    fun firstSearchWakesIndexersThenRepeatedOpensAreThrottled() {
        val first = 1_000_000L
        assertTrue(BlinkSearchPhase3.tryAcquireIndexerWake(first))
        assertFalse(BlinkSearchPhase3.tryAcquireIndexerWake(first + 5_000L))
        assertFalse(
            BlinkSearchPhase3.tryAcquireIndexerWake(
                first + BlinkSearchPhase3.INDEXER_WAKE_COOLDOWN_MS - 1L
            )
        )
        assertTrue(
            BlinkSearchPhase3.tryAcquireIndexerWake(
                first + BlinkSearchPhase3.INDEXER_WAKE_COOLDOWN_MS
            )
        )
    }

    @Test
    fun clockRollbackDoesNotLeaveIndexerWakePermanentlyBlocked() {
        assertTrue(BlinkSearchPhase3.tryAcquireIndexerWake(2_000_000L))
        assertTrue(BlinkSearchPhase3.tryAcquireIndexerWake(1_000_000L))
    }
}
