package org.snrkl.pebblealarm.clock

import org.junit.Assert.assertEquals
import org.junit.Test

class ClockFormatTest {

    private val utc = 0
    private val aedt = 11 * 3600      // Sydney, daylight saving
    private val ist = 5 * 3600 + 1800 // India, half-hour zone
    private val nyc = -5 * 3600

    @Test fun `same offset reads as same time, not zero hours behind`() {
        assertEquals("Same time", offsetDescription(utc, utc))
        assertEquals("Same time", offsetDescription(aedt, aedt))
    }

    @Test fun `whole-hour differences read naturally in both directions`() {
        assertEquals("11 hours ahead", offsetDescription(utc, aedt))
        assertEquals("11 hours behind", offsetDescription(aedt, utc))
        assertEquals("5 hours behind", offsetDescription(utc, nyc))
    }

    @Test fun `half-hour zones are not silently truncated to whole hours`() {
        // India is +5:30 — reporting "5 hours ahead" would be wrong by half an hour.
        assertEquals("5 hours 30 minutes ahead", offsetDescription(utc, ist))
        assertEquals("5 hours 30 minutes behind", offsetDescription(ist, utc))
    }

    @Test fun `singular hour and minute are not pluralised`() {
        assertEquals("1 hour ahead", offsetDescription(utc, 3600))
        assertEquals("1 minute behind", offsetDescription(utc, -60))
    }

    @Test fun `sub-hour differences omit the hours part entirely`() {
        assertEquals("45 minutes ahead", offsetDescription(utc, 45 * 60))
    }

    @Test fun `zone ids render as city names`() {
        assertEquals("New York", zoneDisplayName("America/New_York"))
        assertEquals("Sydney", zoneDisplayName("Australia/Sydney"))
        assertEquals("Ho Chi Minh", zoneDisplayName("Asia/Ho_Chi_Minh"))
    }

    @Test fun `region is everything before the city`() {
        assertEquals("America", zoneRegion("America/New_York"))
        assertEquals("America/Argentina", zoneRegion("America/Argentina/Buenos_Aires").replace(" ", "/").replace("//","/"))
        assertEquals("", zoneRegion("UTC"))
    }

    @Test fun `gmt label omits zero minutes but never drops real ones`() {
        assertEquals("GMT+10", gmtOffsetLabel(10 * 3600))
        assertEquals("GMT-5", gmtOffsetLabel(-5 * 3600))
        assertEquals("GMT", gmtOffsetLabel(0))
        // India +5:30 and Chatham +12:45 must keep their minutes.
        assertEquals("GMT+5:30", gmtOffsetLabel(5 * 3600 + 1800))
        assertEquals("GMT+12:45", gmtOffsetLabel(12 * 3600 + 2700))
        assertEquals("GMT-3:30", gmtOffsetLabel(-(3 * 3600 + 1800)))
    }

    @Test fun `clock formatting zero-pads`() {
        assertEquals("09:05", formatClock(9, 5))
        assertEquals("18:58:33", formatClockWithSeconds(18, 58, 33))
        assertEquals("00:00:00", formatClockWithSeconds(0, 0, 0))
    }
}
