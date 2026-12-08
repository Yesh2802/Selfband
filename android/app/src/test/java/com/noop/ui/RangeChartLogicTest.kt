package com.noop.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class RangeChartLogicTest {
    private val today = LocalDate.of(2026, 12, 8)

    @Test fun `window covers the days ending today, oldest first, gaps null`() {
        val w = RangeChartLogic.window(mapOf(today to 5.0, today.minusDays(2) to 3.0), 7, today)
        assertEquals(7, w.size)
        assertEquals(today.minusDays(6), w.first().first)
        assertEquals(today to 5.0, w.last())
        assertEquals(3.0, w[4].second)
        assertNull(w[5].second)
    }

    @Test fun `average skips missing days`() {
        val w = RangeChartLogic.window(mapOf(today to 6.0, today.minusDays(1) to 2.0), 30, today)
        assertEquals(4.0, RangeChartLogic.average(w)!!, 1e-9)
        assertNull(RangeChartLogic.average(RangeChartLogic.window(emptyMap(), 7, today)))
    }

    @Test fun `finger position maps to a bar and is clamped`() {
        assertEquals(0, RangeChartLogic.indexAt(0f, 700f, 7))
        assertEquals(3, RangeChartLogic.indexAt(350f, 700f, 7))
        assertEquals(6, RangeChartLogic.indexAt(699f, 700f, 7))
        assertEquals(6, RangeChartLogic.indexAt(900f, 700f, 7))
        assertEquals(0, RangeChartLogic.indexAt(-5f, 700f, 7))
    }
}
