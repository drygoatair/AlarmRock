package org.snrkl.pebblealarm.timer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DurationKeypadTest {

    private fun keypad(vararg digits: Int) = DurationKeypad().apply { digits.forEach { append(it) } }

    @Test fun `digits fill from the right`() {
        assertEquals(5_000L, keypad(5).totalMs())              // 5s
        assertEquals(90_000L, keypad(1, 3, 0).totalMs())       // 1m 30s
        assertEquals(5_025_000L, keypad(1, 2, 3, 4, 5).totalMs()) // 1h 23m 45s
    }

    @Test fun `display pads to HHMMSS`() {
        assertEquals("00:00:05", keypad(5).display())
        assertEquals("00:01:30", keypad(1, 3, 0).display())
        assertEquals("12:34:56", keypad(1, 2, 3, 4, 5, 6).display())
    }

    @Test fun `leading zeros are ignored so they do not eat the digit budget`() {
        val k = keypad(0, 0, 5)
        assertEquals(5_000L, k.totalMs())
    }

    @Test fun `entry stops at six digits rather than silently shifting`() {
        val k = keypad(1, 2, 3, 4, 5, 6)
        k.append(7)
        assertEquals("12:34:56", k.display())
    }

    @Test fun `backspace removes the most recent digit`() {
        val k = keypad(1, 3, 0)
        k.backspace()
        assertEquals(13_000L, k.totalMs())   // 13s
        k.clear()
        assertTrue(k.isEmpty)
        assertEquals(0L, k.totalMs())
    }

    @Test fun `out-of-range seconds are accepted as typed and normalise`() {
        // Typing 90 means "ninety seconds"; it must not be rejected or clamped to 59.
        assertEquals(90_000L, keypad(9, 0).totalMs())
    }
}
