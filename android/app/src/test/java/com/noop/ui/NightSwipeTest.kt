package com.noop.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class NightSwipeTest {
    @Test fun `swipe right goes to an older night, left to a newer one`() {
        assertEquals(3, NightSwipe.target(2, 100f, 72f, 10))
        assertEquals(1, NightSwipe.target(2, -100f, 72f, 10))
    }

    @Test fun `a short drag does nothing`() {
        assertEquals(2, NightSwipe.target(2, 50f, 72f, 10))
        assertEquals(2, NightSwipe.target(2, -71f, 72f, 10))
    }

    @Test fun `the offset stays inside the history`() {
        assertEquals(0, NightSwipe.target(0, -200f, 72f, 10))
        assertEquals(10, NightSwipe.target(10, 200f, 72f, 10))
        assertEquals(0, NightSwipe.target(0, 200f, 72f, 0))
    }
}
