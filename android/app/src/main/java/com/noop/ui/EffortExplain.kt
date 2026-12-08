package com.noop.ui

import androidx.annotation.StringRes
import com.noop.R
import com.noop.analytics.StrainScorer
import com.noop.data.HrSample

/**
 * Selfband: plain-English meaning for the three daily scores, and today's live Effort with the minutes
 * behind it, so a number like "11" comes with "Light · 6 min with your heart rate raised".
 */
object EffortExplain {

    enum class Band(@StringRes val label: Int) {
        RESTING(R.string.effort_band_resting),
        LIGHT(R.string.effort_band_light),
        MODERATE(R.string.effort_band_moderate),
        HARD(R.string.effort_band_hard),
        ALL_OUT(R.string.effort_band_all_out),
    }

    /**
     * Effort (0–100) to a band. The edges are the familiar 0–21 day-strain bands (light under 10,
     * moderate 10–13, hard 14–17, all out 18+) carried onto 0–100 with the app's own conversion, plus a
     * "resting" band under 1 on the 0–21 scale.
     */
    fun band(effort: Double): Band = when {
        effort < StrainScorer.effortValueFromWhoopStrain(1.0) -> Band.RESTING
        effort < StrainScorer.effortValueFromWhoopStrain(10.0) -> Band.LIGHT
        effort < StrainScorer.effortValueFromWhoopStrain(14.0) -> Band.MODERATE
        effort < StrainScorer.effortValueFromWhoopStrain(18.0) -> Band.HARD
        else -> Band.ALL_OUT
    }

    /** Recovery (0–100) to a plain instruction for the day, on the same 50 / 70 edges as Today's read
     *  ("Low", "Steady", "Strong"), so the word under the ring and the card below it always agree. */
    @StringRes
    fun recoveryAdvice(recovery: Double): Int = when {
        recovery < 50.0 -> R.string.recovery_advice_low
        recovery < 70.0 -> R.string.recovery_advice_mid
        else -> R.string.recovery_advice_high
    }

    /** Today's live Effort plus the minutes that earned it. [effort] is null until there is enough HR. */
    data class Live(val effort: Double?, val raisedMinutes: Int?)

    /**
     * Whole minutes with the heart rate at or above half the heart-rate reserve: the minutes Effort
     * actually counts under the default method. Uses the scorer's own zone and per-sample duration rules,
     * so the minutes and the score come from the same samples the same way.
     */
    fun raisedMinutes(hr: List<HrSample>, maxHr: Double?, restingHr: Double): Int? {
        if (hr.size < 2) return null
        val effMax = maxHr ?: StrainScorer.defaultMaxHR().toDouble()
        if (effMax <= restingHr) return null
        val durations = StrainScorer.sampleDurationsMinutes(hr)
        val zones = StrainScorer.zoneMinutes(hr, restingHr, effMax - restingHr, durations)
        return kotlin.math.round(zones.drop(1).sum()).toInt()
    }

    /** Score [hr] the way Today does and count its raised minutes. */
    fun live(
        hr: List<HrSample>,
        maxHr: Double?,
        restingHr: Double,
        method: StrainScorer.Method,
        sex: String,
    ): Live = Live(
        effort = StrainScorer.strain(hr = hr, maxHR = maxHr, restingHR = restingHr, method = method, sex = sex),
        raisedMinutes = raisedMinutes(hr, maxHr, restingHr),
    )

    /** Max HR the way the daily pass resolves it: the manual override, else Tanaka from age. */
    fun maxHr(profile: ProfileStore): Double? =
        profile.hrMaxOverride.takeIf { it > 0 }?.toDouble()
            ?: if (profile.age > 0) StrainScorer.tanakaHRmax(profile.age.toDouble()) else null
}
