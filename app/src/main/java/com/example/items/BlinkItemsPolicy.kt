package com.example.items

data class BlinkStepCounterState(
    val date: String,
    val base: Long,
    val lastRaw: Long,
    val offset: Long
)

data class BlinkStepCounterUpdate(
    val state: BlinkStepCounterState,
    val steps: Long
)

object BlinkItemsPolicy {
    /** Convert the device's boot-cumulative sensor value into a daily total. */
    fun updateStepCounter(
        date: String,
        cumulativeCounter: Long,
        previous: BlinkStepCounterState?,
        lastRecordedSteps: Long
    ): BlinkStepCounterUpdate {
        val raw = cumulativeCounter.coerceAtLeast(0L)
        val prior = previous
        val sameDay = prior?.date == date
        val sameBoot = prior != null && raw >= prior.lastRaw
        val consecutiveDay = prior?.let { old ->
            runCatching {
                java.time.temporal.ChronoUnit.DAYS.between(
                    java.time.LocalDate.parse(old.date), java.time.LocalDate.parse(date)
                ) == 1L
            }.getOrDefault(false)
        } ?: false

        val base: Long
        val offset: Long
        val steps: Long
        when {
            prior == null -> {
                base = raw
                offset = 0L
                steps = 0L
            }
            !sameDay && (!consecutiveDay || !sameBoot) -> {
                // A multi-day sampling gap or reboot across midnight cannot identify
                // which old steps happened today. Start a truthful new-day baseline.
                base = raw
                offset = 0L
                steps = 0L
            }
            !sameDay -> {
                // The latest prior-day sample is the best available midnight estimate.
                base = prior.lastRaw
                offset = 0L
                steps = (raw - base).coerceAtLeast(0L)
            }
            !sameBoot -> {
                // Reboot reset the hardware counter. Preserve today's saved total.
                base = raw
                offset = lastRecordedSteps.coerceAtLeast(0L)
                steps = offset
            }
            else -> {
                base = prior.base.coerceIn(0L, raw)
                offset = prior.offset.coerceAtLeast(0L)
                val delta = (raw - base).coerceAtLeast(0L)
                steps = if (Long.MAX_VALUE - offset < delta) Long.MAX_VALUE else offset + delta
            }
        }

        return BlinkStepCounterUpdate(
            state = BlinkStepCounterState(date, base, raw, offset),
            steps = steps
        )
    }

    /** Replace one date and retain only the latest [maxDays] dated snapshots. */
    fun updateStepHistory(
        existing: List<BlinkDailyStepSummary>,
        date: String,
        steps: Long,
        maxDays: Int = 30
    ): List<BlinkDailyStepSummary> {
        val currentDate = runCatching { java.time.LocalDate.parse(date) }.getOrNull()
            ?: return existing
        val retention = maxDays.coerceAtLeast(1)
        val oldest = currentDate.minusDays((retention - 1).toLong())
        val byDate = linkedMapOf<String, BlinkDailyStepSummary>()
        (existing + BlinkDailyStepSummary(date, steps.coerceAtLeast(0L))).forEach { item ->
            val itemDate = runCatching { java.time.LocalDate.parse(item.date) }.getOrNull() ?: return@forEach
            if (!itemDate.isBefore(oldest) && !itemDate.isAfter(currentDate)) {
                byDate[item.date] = item.copy(steps = item.steps.coerceAtLeast(0L))
            }
        }
        return byDate.values.sortedBy { it.date }
    }

    private val defaultMilestones = intArrayOf(1_000, 2_000, 3_000, 5_000, 7_500)

    fun nextReachedMilestone(
        steps: Long,
        lastNotifiedMilestone: Int,
        goal: Int
    ): Int? {
        val safeGoal = goal.coerceAtLeast(1_000)
        val candidates = (defaultMilestones.asList() + safeGoal)
            .distinct()
            .sorted()
        return candidates.lastOrNull { it > lastNotifiedMilestone && steps >= it }
    }

    fun currentDaySteps(snapshotDay: String, today: String, steps: Long): Long =
        if (snapshotDay == today) steps.coerceAtLeast(0L) else 0L

    fun isGoalMilestone(milestone: Int, goal: Int): Boolean = milestone == goal

    fun stepProgressPercent(steps: Long, goal: Int): Int =
        ((steps.coerceAtLeast(0L).toDouble() * 100.0) / goal.coerceAtLeast(1))
            .coerceIn(0.0, 100.0).toInt()

    fun isActiveWeatherAlert(endEpochSeconds: Long, nowEpochSeconds: Long): Boolean =
        endEpochSeconds <= 0L || endEpochSeconds > nowEpochSeconds

    /** Reuse a locally cached forecast only when it is fresh and for the same area. */
    fun canReuseWeatherCache(
        lastFetchedAtMillis: Long,
        nowMillis: Long,
        maxAgeMillis: Long,
        sameLocation: Boolean
    ): Boolean = sameLocation && lastFetchedAtMillis > 0L && maxAgeMillis > 0L &&
        nowMillis >= lastFetchedAtMillis && nowMillis - lastFetchedAtMillis < maxAgeMillis

    fun stepMessage(milestone: Int, goal: Int): Pair<String, String> = when {
        isGoalMilestone(milestone, goal) -> "Goal reached!" to "You reached ${formatSteps(milestone)} steps today. Great work."
        milestone >= 7_500 -> "Almost there" to "${formatSteps(milestone)} steps today. Keep it going."
        milestone >= 5_000 -> "Great progress" to "${formatSteps(milestone)} steps today. You're making strong progress."
        milestone >= 3_000 -> "Good progress" to "You've reached ${formatSteps(milestone)} steps today."
        milestone >= 2_000 -> "You're moving" to "${formatSteps(milestone)} steps already. Keep building on it."
        else -> "Nice start" to "You've reached ${formatSteps(milestone)} steps today. Keep it going."
    }

    fun weatherPriority(severity: String, urgency: String): Int {
        val severityScore = when (severity.lowercase()) {
            "extreme" -> 4
            "severe" -> 3
            "moderate" -> 2
            "minor" -> 1
            else -> 0
        }
        val urgencyScore = when (urgency.lowercase()) {
            "immediate" -> 3
            "expected" -> 2
            "future" -> 1
            else -> 0
        }
        return severityScore * 10 + urgencyScore
    }

    fun formatSteps(value: Int): String = "%,d".format(value)
}
