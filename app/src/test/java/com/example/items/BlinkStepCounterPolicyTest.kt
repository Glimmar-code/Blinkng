package com.example.items

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BlinkStepCounterPolicyTest {
    @Test
    fun firstSensorSampleEstablishesBaselineWithoutInventingSteps() {
        val update = BlinkItemsPolicy.updateStepCounter(
            date = "2026-12-22",
            cumulativeCounter = 12_400L,
            previous = null,
            lastRecordedSteps = 0L
        )

        assertEquals(0L, update.steps)
        assertEquals(12_400L, update.state.base)
        assertEquals(12_400L, update.state.lastRaw)
    }

    @Test
    fun sameDaySamplesAccumulateFromTheOriginalBaseline() {
        val first = BlinkItemsPolicy.updateStepCounter(
            "2026-12-22", 1_000L, null, 0L
        )
        val second = BlinkItemsPolicy.updateStepCounter(
            "2026-12-22", 1_275L, first.state, first.steps
        )
        val third = BlinkItemsPolicy.updateStepCounter(
            "2026-12-22", 1_640L, second.state, second.steps
        )

        assertEquals(275L, second.steps)
        assertEquals(640L, third.steps)
        assertEquals(1_000L, third.state.base)
    }

    @Test
    fun firstSampleOnNextDayUsesLatestPriorSampleAsMidnightEstimate() {
        val yesterday = BlinkItemsPolicy.updateStepCounter(
            "2026-12-21", 9_000L, null, 0L
        )
        val today = BlinkItemsPolicy.updateStepCounter(
            "2026-12-22", 9_045L, yesterday.state, yesterday.steps
        )

        assertEquals(45L, today.steps)
        assertEquals(9_000L, today.state.base)
    }

    @Test
    fun multipleDaySamplingGapStartsANewBaselineInsteadOfAssigningOldStepsToToday() {
        val prior = BlinkItemsPolicy.updateStepCounter(
            "2026-12-19", 3_000L, null, 0L
        )
        val later = BlinkItemsPolicy.updateStepCounter(
            "2026-12-22", 5_500L, prior.state, prior.steps
        )

        assertEquals(0L, later.steps)
        assertEquals(5_500L, later.state.base)
    }

    @Test
    fun rebootPreservesAlreadyRecordedStepsAndContinuesFromNewCounter() {
        val beforeReboot = BlinkStepCounterState(
            date = "2026-12-22",
            base = 1_000L,
            lastRaw = 5_000L,
            offset = 0L
        )
        val afterReboot = BlinkItemsPolicy.updateStepCounter(
            "2026-12-22", 8L, beforeReboot, 4_000L
        )
        val continued = BlinkItemsPolicy.updateStepCounter(
            "2026-12-22", 28L, afterReboot.state, afterReboot.steps
        )

        assertEquals(4_000L, afterReboot.steps)
        assertEquals(4_020L, continued.steps)
        assertEquals(8L, continued.state.base)
        assertEquals(4_000L, continued.state.offset)
    }

    @Test
    fun corruptedNegativeCounterAndSavedTotalsAreClamped() {
        val update = BlinkItemsPolicy.updateStepCounter(
            "2026-12-22",
            -99L,
            BlinkStepCounterState("2026-12-22", 100L, 200L, 0L),
            -500L
        )

        assertEquals(0L, update.steps)
        assertEquals(0L, update.state.lastRaw)
        assertTrue(update.state.offset >= 0L)
    }

    @Test
    fun dailyHistoryReplacesSameDateAndKeepsLatestRetentionWindow() {
        val original = listOf(
            BlinkDailyStepSummary("2026-11-01", 800L),
            BlinkDailyStepSummary("2026-12-20", 4_200L),
            BlinkDailyStepSummary("2026-12-21", 6_100L),
            BlinkDailyStepSummary("2026-12-22", 500L)
        )

        val updated = BlinkItemsPolicy.updateStepHistory(
            existing = original,
            date = "2026-12-22",
            steps = 7_500L,
            maxDays = 3
        )

        assertEquals(
            listOf("2026-12-20", "2026-12-21", "2026-12-22"),
            updated.map { it.date }
        )
        assertEquals(7_500L, updated.last().steps)
    }

    @Test
    fun dailyHistoryClampsNegativeStepsAndIgnoresInvalidDate() {
        val unchanged = BlinkItemsPolicy.updateStepHistory(
            listOf(BlinkDailyStepSummary("2026-12-21", 500L)),
            "not-a-date",
            1_000L
        )
        assertEquals(1, unchanged.size)

        val updated = BlinkItemsPolicy.updateStepHistory(
            unchanged, "2026-12-22", -100L
        )
        assertEquals(0L, updated.last().steps)
    }
}
