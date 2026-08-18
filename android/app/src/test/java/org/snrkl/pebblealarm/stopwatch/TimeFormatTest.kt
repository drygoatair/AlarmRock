package org.snrkl.pebblealarm.stopwatch

import org.junit.Assert.assertEquals
import org.junit.Test

class TimeFormatTest {

    @Test fun `lap time under a minute`() {
        assertEquals("0 06.77", formatLapTime(6_770))
        assertEquals("0 01.49", formatLapTime(1_490))
    }

    @Test fun `lap time crosses a minute`() {
        assertEquals("1 00.00", formatLapTime(60_000))
        assertEquals("2 03.05", formatLapTime(123_050))
    }

    @Test fun `lap time widens past an hour rather than wrapping`() {
        assertEquals("1 00 00.00", formatLapTime(3_600_000))
    }

    @Test fun `elapsed major shows bare seconds under a minute`() {
        assertEquals("06", formatElapsedMajor(6_770))
        assertEquals("00", formatElapsedMajor(0))
    }

    @Test fun `elapsed major grows with magnitude`() {
        assertEquals("1:05", formatElapsedMajor(65_000))
        assertEquals("1:01:05", formatElapsedMajor(3_665_000))
    }

    @Test fun `hundredths truncate rather than round`() {
        // 6.779s must read 77, not 78 — a stopwatch that rounds up can show a time
        // that has not happened yet.
        assertEquals("77", formatElapsedHundredths(6_779))
        assertEquals("00", formatElapsedHundredths(1_000))
    }
}
