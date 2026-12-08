package com.noop.ui

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Selfband Strap Check: the pure rules behind the heartbeat tester. No Compose, no Android, so every
 * verdict the screen shows is pinned by a plain JVM test (StrapCheckLogicTest).
 */
internal object StrapCheckLogic {

    /** A heart-rate frame older than this means the stream has stalled. */
    const val HR_STALE_MS = 6_000L

    /** A sync older than this is worth flagging (the strap normally offloads several times an hour). */
    const val SYNC_STALE_MS = 2 * 60 * 60 * 1000L

    /** Battery at or under this is flagged. */
    const val BATTERY_LOW_PCT = 15.0

    /** How long the guided pulse count runs. The count is multiplied by 60 / this. */
    const val PULSE_WINDOW_S = 15

    enum class Status { PASS, WARN, FAIL, WAITING }

    enum class Check { CONNECTED, PAIRED, ON_WRIST, HEART_RATE, BEATS, BATTERY, SYNC }

    data class Result(val check: Check, val status: Status)

    /** Everything the checklist reads, gathered from LiveState plus the screen's own clock. */
    data class Input(
        val connected: Boolean,
        val bonded: Boolean,
        val worn: Boolean,
        val heartRate: Int?,
        /** Wall-clock millis of the last heart-rate frame, or null when none arrived this visit. */
        val lastHrAtMs: Long?,
        val rrRecent: List<Int>,
        val batteryPct: Double?,
        val charging: Boolean?,
        val lastSyncAtMs: Long?,
        val lastSyncError: String?,
        val nowMs: Long,
    )

    fun evaluate(i: Input): List<Result> {
        val connected = i.connected
        // Without a link only CONNECTED is the real fault; the checks behind it wait rather than also
        // turning red, so the one thing to fix stands out.
        fun needsLink(s: Status) = if (connected) s else Status.WAITING
        val hrFresh = i.heartRate != null && i.lastHrAtMs != null && i.nowMs - i.lastHrAtMs <= HR_STALE_MS
        return listOf(
            Result(Check.CONNECTED, if (connected) Status.PASS else Status.FAIL),
            Result(Check.PAIRED, needsLink(if (i.bonded) Status.PASS else Status.WARN)),
            Result(Check.ON_WRIST, needsLink(if (i.worn) Status.PASS else Status.WARN)),
            Result(
                Check.HEART_RATE,
                needsLink(
                    when {
                        hrFresh -> Status.PASS
                        i.lastHrAtMs == null -> Status.WAITING
                        else -> Status.FAIL
                    },
                ),
            ),
            Result(
                Check.BEATS,
                needsLink(if (cleanRr(i.rrRecent).size >= 2) Status.PASS else Status.WAITING),
            ),
            Result(
                Check.BATTERY,
                needsLink(
                    when {
                        i.batteryPct == null -> Status.WAITING
                        i.charging == true -> Status.PASS
                        i.batteryPct <= BATTERY_LOW_PCT -> Status.WARN
                        else -> Status.PASS
                    },
                ),
            ),
            Result(
                Check.SYNC,
                when {
                    i.lastSyncError != null -> Status.WARN
                    i.lastSyncAtMs == null -> if (connected) Status.WAITING else Status.FAIL
                    i.nowMs - i.lastSyncAtMs > SYNC_STALE_MS -> Status.WARN
                    else -> Status.PASS
                },
            ),
        )
    }

    /** The one-line verdict over the whole list: any failure wins, then any warning, then waiting. */
    fun overall(results: List<Result>): Status = when {
        results.any { it.status == Status.FAIL } -> Status.FAIL
        results.any { it.status == Status.WARN } -> Status.WARN
        results.any { it.status == Status.WAITING } -> Status.WAITING
        else -> Status.PASS
    }

    /** Beat-to-beat intervals inside a physiological range (30–200 bpm). */
    fun cleanRr(rr: List<Int>): List<Int> = rr.filter { it in 300..2000 }

    /**
     * RMSSD (ms) over the recent beat-to-beat intervals: the standard short-term HRV figure. Successive
     * differences over 200 ms are treated as artefacts (a missed or doubled beat) and skipped. Needs at
     * least three clean intervals; returns null otherwise.
     */
    fun rmssd(rr: List<Int>): Double? {
        val clean = cleanRr(rr)
        if (clean.size < 3) return null
        val diffs = clean.zipWithNext { a, b -> (b - a).toDouble() }.filter { abs(it) <= 200.0 }
        if (diffs.size < 2) return null
        return sqrt(diffs.sumOf { it * it } / diffs.size)
    }

    enum class Match { GOOD, CLOSE, OFF }

    data class PulseComparison(val manualBpm: Int, val strapBpm: Int, val difference: Int, val match: Match)

    /**
     * Compare a hand-counted pulse ([beatsCounted] over [PULSE_WINDOW_S] seconds) with the strap's mean
     * over the same window. Within 5 bpm is GOOD, within 10 is CLOSE (hand counts are coarse: one missed
     * beat in 15 s is 4 bpm), anything wider is OFF. Null when either side is missing or implausible.
     */
    fun comparePulse(beatsCounted: Int?, strapSamples: List<Int>): PulseComparison? {
        if (beatsCounted == null || beatsCounted <= 0) return null
        val strap = strapSamples.filter { it in 25..240 }
        if (strap.isEmpty()) return null
        val manual = beatsCounted * (60 / PULSE_WINDOW_S)
        if (manual !in 25..240) return null
        val strapMean = strap.average().roundToInt()
        val diff = abs(manual - strapMean)
        val match = when {
            diff <= 5 -> Match.GOOD
            diff <= 10 -> Match.CLOSE
            else -> Match.OFF
        }
        return PulseComparison(manual, strapMean, diff, match)
    }
}
