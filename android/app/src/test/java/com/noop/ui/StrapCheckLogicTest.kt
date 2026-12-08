package com.noop.ui

import com.noop.ui.StrapCheckLogic.Check
import com.noop.ui.StrapCheckLogic.Match
import com.noop.ui.StrapCheckLogic.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StrapCheckLogicTest {

    private val now = 10_000_000L

    private fun input(
        connected: Boolean = true,
        bonded: Boolean = true,
        worn: Boolean = true,
        heartRate: Int? = 62,
        lastHrAtMs: Long? = now - 1_000,
        rr: List<Int> = listOf(960, 980, 970),
        battery: Double? = 80.0,
        charging: Boolean? = false,
        lastSyncAtMs: Long? = now - 5 * 60_000,
        lastSyncError: String? = null,
    ) = StrapCheckLogic.Input(
        connected, bonded, worn, heartRate, lastHrAtMs, rr, battery, charging, lastSyncAtMs, lastSyncError, now,
    )

    private fun status(i: StrapCheckLogic.Input, c: Check) =
        StrapCheckLogic.evaluate(i).single { it.check == c }.status

    @Test fun `healthy strap passes every check`() {
        val results = StrapCheckLogic.evaluate(input())
        assertTrue(results.all { it.status == Status.PASS })
        assertEquals(Status.PASS, StrapCheckLogic.overall(results))
        assertEquals(Check.entries.toList(), results.map { it.check })
    }

    @Test fun `disconnected strap fails only the link check, the rest wait, overall fails`() {
        val i = input(connected = false)
        assertEquals(Status.FAIL, status(i, Check.CONNECTED))
        assertEquals(Status.WAITING, status(i, Check.HEART_RATE))
        assertEquals(Status.WAITING, status(i, Check.BATTERY))
        assertEquals(Status.WAITING, status(i, Check.ON_WRIST))
        assertEquals(Status.FAIL, StrapCheckLogic.overall(StrapCheckLogic.evaluate(i)))
    }

    @Test fun `a stale heart rate frame fails, a missing one is still waiting`() {
        assertEquals(Status.FAIL, status(input(lastHrAtMs = now - 7_000), Check.HEART_RATE))
        assertEquals(Status.PASS, status(input(lastHrAtMs = now - 6_000), Check.HEART_RATE))
        assertEquals(Status.WAITING, status(input(heartRate = null, lastHrAtMs = null), Check.HEART_RATE))
    }

    @Test fun `off wrist and unbonded are warnings, not failures`() {
        assertEquals(Status.WARN, status(input(worn = false), Check.ON_WRIST))
        assertEquals(Status.WARN, status(input(bonded = false), Check.PAIRED))
        assertEquals(Status.WARN, StrapCheckLogic.overall(StrapCheckLogic.evaluate(input(worn = false))))
    }

    @Test fun `low battery warns unless charging`() {
        assertEquals(Status.WARN, status(input(battery = 15.0), Check.BATTERY))
        assertEquals(Status.PASS, status(input(battery = 15.0, charging = true), Check.BATTERY))
        assertEquals(Status.PASS, status(input(battery = 16.0), Check.BATTERY))
        assertEquals(Status.WAITING, status(input(battery = null), Check.BATTERY))
    }

    @Test fun `old sync or a sync error warns`() {
        assertEquals(Status.WARN, status(input(lastSyncAtMs = now - 3 * 60 * 60_000L), Check.SYNC))
        assertEquals(Status.WARN, status(input(lastSyncError = "timeout"), Check.SYNC))
        assertEquals(Status.WAITING, status(input(lastSyncAtMs = null), Check.SYNC))
    }

    @Test fun `beat data needs two clean intervals`() {
        assertEquals(Status.WAITING, status(input(rr = listOf(960)), Check.BEATS))
        assertEquals(Status.WAITING, status(input(rr = listOf(100, 5000)), Check.BEATS))
        assertEquals(Status.PASS, status(input(rr = listOf(960, 970)), Check.BEATS))
    }

    @Test fun `rmssd matches a hand computation and skips artefacts`() {
        // diffs 20, -10, 30 -> sqrt((400 + 100 + 900) / 3) = 21.602
        assertEquals(21.602, StrapCheckLogic.rmssd(listOf(1000, 1020, 1010, 1040))!!, 0.001)
        // the 600 ms jump is an artefact and is dropped: diffs 20, -10 -> sqrt(250) = 15.811
        assertEquals(15.811, StrapCheckLogic.rmssd(listOf(1000, 1020, 1010, 1610))!!, 0.001)
        assertNull(StrapCheckLogic.rmssd(listOf(1000, 1020)))
    }

    @Test fun `pulse comparison grades the difference`() {
        val strap = listOf(70, 72, 74) // mean 72
        assertEquals(Match.GOOD, StrapCheckLogic.comparePulse(18, strap)!!.match)  // 72 vs 72
        assertEquals(Match.GOOD, StrapCheckLogic.comparePulse(19, strap)!!.match)  // 76, 4 apart
        assertEquals(Match.CLOSE, StrapCheckLogic.comparePulse(20, strap)!!.match) // 80, 8 apart
        val off = StrapCheckLogic.comparePulse(25, strap)!!                         // 100, 28 apart
        assertEquals(Match.OFF, off.match)
        assertEquals(100, off.manualBpm)
        assertEquals(72, off.strapBpm)
        assertEquals(28, off.difference)
    }

    @Test fun `pulse comparison refuses missing or implausible input`() {
        assertNull(StrapCheckLogic.comparePulse(null, listOf(70)))
        assertNull(StrapCheckLogic.comparePulse(0, listOf(70)))
        assertNull(StrapCheckLogic.comparePulse(18, emptyList()))
        assertNull(StrapCheckLogic.comparePulse(80, listOf(70))) // 320 bpm is not a pulse
    }
}
