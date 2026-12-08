package com.noop.ui

import com.noop.R
import com.noop.analytics.StrainScorer
import com.noop.data.HrSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EffortExplainTest {

    @Test fun `effort bands follow the day-strain edges on the 0-100 scale`() {
        assertEquals(EffortExplain.Band.RESTING, EffortExplain.band(0.0))
        assertEquals(EffortExplain.Band.RESTING, EffortExplain.band(4.7))
        assertEquals(EffortExplain.Band.LIGHT, EffortExplain.band(11.0))
        assertEquals(EffortExplain.Band.LIGHT, EffortExplain.band(47.6))
        assertEquals(EffortExplain.Band.MODERATE, EffortExplain.band(47.7))
        assertEquals(EffortExplain.Band.HARD, EffortExplain.band(70.0))
        assertEquals(EffortExplain.Band.ALL_OUT, EffortExplain.band(90.0))
    }

    @Test fun `recovery advice uses the same edges as the Today read`() {
        assertEquals(R.string.recovery_advice_low, EffortExplain.recoveryAdvice(36.0))
        assertEquals(R.string.recovery_advice_mid, EffortExplain.recoveryAdvice(50.0))
        assertEquals(R.string.recovery_advice_mid, EffortExplain.recoveryAdvice(69.9))
        assertEquals(R.string.recovery_advice_high, EffortExplain.recoveryAdvice(70.0))
    }

    private fun hr(bpm: List<Int>) = bpm.mapIndexed { i, b -> HrSample(deviceId = "d", ts = 1_000L + i, bpm = b) }

    @Test fun `raised minutes count only time at or above half the heart-rate reserve`() {
        // rest 60, max 190: half the reserve is 125 bpm. 600 s calm then 300 s at 140.
        val samples = hr(List(600) { 70 } + List(300) { 140 })
        assertEquals(5, EffortExplain.raisedMinutes(samples, 190.0, 60.0))
        assertEquals(0, EffortExplain.raisedMinutes(hr(List(900) { 70 }), 190.0, 60.0))
        assertNull(EffortExplain.raisedMinutes(hr(listOf(70)), 190.0, 60.0))
    }

    @Test fun `a few raised minutes already score in the low teens, which is Light`() {
        // Why a short burst reads ~11: the log scale is steep at the bottom.
        val samples = hr(List(600) { 70 } + List(120) { 135 })
        val live = EffortExplain.live(samples, 190.0, 60.0, StrainScorer.Method.EDWARDS, "male")
        assertEquals(2, live.raisedMinutes)
        assertEquals(EffortExplain.Band.LIGHT, EffortExplain.band(live.effort!!))
        assertEquals(12.36, live.effort!!, 0.05)
    }
}
