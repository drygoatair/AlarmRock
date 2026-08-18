package org.snrkl.pebblealarm.timer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimerFormatTest {

    @Test fun `remaining rounds up so the display reaches zero only when the timer fires`() {
        // 1ms left must not read 0:00 — the timer has not gone off yet.
        assertEquals("0:01", formatRemaining(1))
        assertEquals("0:01", formatRemaining(1_000))
        assertEquals("0:00", formatRemaining(0))
    }

    @Test fun `remaining formats minutes and hours`() {
        assertEquals("1:23", formatRemaining(83_000))
        assertEquals("10:00", formatRemaining(600_000))
        assertEquals("1:00:00", formatRemaining(3_600_000))
    }

    @Test fun `negative remaining floors at zero rather than showing a negative countdown`() {
        assertEquals("0:00", formatRemaining(-5_000))
    }

    @Test fun `default label matches the reference wording`() {
        assertEquals("1m 23s Timer", defaultTimerLabel(83_000))
        assertEquals("10m Timer", defaultTimerLabel(600_000))
        assertEquals("1h Timer", defaultTimerLabel(3_600_000))
    }
}

class TimerStateTest {

    private fun running(endsAt: Long, duration: Long = 60_000) = Timer(
        id = "t", label = "", durationMs = duration,
        state = TimerState.RUNNING, endsAtElapsed = endsAt
    )

    @Test fun `running timer counts down from its end instant`() {
        val t = running(endsAt = 10_000)
        assertEquals(10_000L, t.remainingAt(0))
        assertEquals(4_000L, t.remainingAt(6_000))
    }

    @Test fun `remaining never goes negative once the end instant has passed`() {
        assertEquals(0L, running(endsAt = 10_000).remainingAt(15_000))
    }

    @Test fun `paused timer ignores the clock entirely`() {
        val t = Timer(id = "t", label = "", durationMs = 60_000,
            state = TimerState.PAUSED, remainingMs = 25_000)
        assertEquals(25_000L, t.remainingAt(0))
        assertEquals(25_000L, t.remainingAt(999_999))
    }

    @Test fun `progress runs zero to one and clamps`() {
        val t = running(endsAt = 60_000, duration = 60_000)
        assertEquals(0f, t.progressAt(0), 0.001f)
        assertEquals(0.5f, t.progressAt(30_000), 0.001f)
        assertEquals(1f, t.progressAt(90_000), 0.001f)
    }

    @Test fun `zero-duration timer reports complete rather than dividing by zero`() {
        val t = running(endsAt = 0, duration = 0)
        assertEquals(1f, t.progressAt(0), 0.001f)
    }

    @Test fun `hasElapsed only fires for running timers at or past their end`() {
        assertTrue(running(endsAt = 10_000).hasElapsed(10_000))
        assertFalse(running(endsAt = 10_000).hasElapsed(9_999))
        val paused = Timer(id = "t", label = "", durationMs = 1, state = TimerState.PAUSED)
        assertFalse(paused.hasElapsed(999_999))
    }
}

class SetTimerIntentTest {

    @Test fun `valid length converts to milliseconds and trims the label`() {
        val r = parseSetTimer(83, "  Pasta  ") as SetTimerRequest.Valid
        assertEquals(83_000L, r.durationMs)
        assertEquals("Pasta", r.label)
    }

    @Test fun `missing message yields an empty label rather than null`() {
        val r = parseSetTimer(60, null) as SetTimerRequest.Valid
        assertEquals("", r.label)
    }

    @Test fun `zero or missing length is rejected, never silently defaulted`() {
        // A silently-invented duration is worse than a refusal: with EXTRA_SKIP_UI the user
        // would never see that a timer they did not ask for had been created.
        assertTrue(parseSetTimer(0, null) is SetTimerRequest.Invalid)
        assertTrue(parseSetTimer(-5, null) is SetTimerRequest.Invalid)
    }

    @Test fun `length beyond the documented 24h maximum is rejected, not clamped`() {
        assertTrue(parseSetTimer(86_401, null) is SetTimerRequest.Invalid)
        assertTrue(parseSetTimer(86_400, null) is SetTimerRequest.Valid)
    }

    @Test fun `one second is accepted as the documented minimum`() {
        val r = parseSetTimer(1, null) as SetTimerRequest.Valid
        assertEquals(1_000L, r.durationMs)
    }
}

class FiringToneTest {

    private fun timer(id: String, createdAt: Long, tone: String = "") = Timer(
        id = id, label = "", durationMs = 1000, state = TimerState.EXPIRED,
        createdAt = createdAt, ringtoneUri = tone
    )

    @Test fun `no firing timers falls back to the app default`() {
        assertEquals("app", chooseFiringTone(emptyList(), "app"))
    }

    @Test fun `a timer without its own tone uses the app default`() {
        assertEquals("app", chooseFiringTone(listOf(timer("a", 100)), "app"))
    }

    @Test fun `a timer's own tone overrides the app default`() {
        assertEquals("mine", chooseFiringTone(listOf(timer("a", 100, "mine")), "app"))
    }

    @Test fun `with several firing at once the earliest-created wins`() {
        // Deliberately listed newest-first so a naive "take the first" would pick wrongly.
        val firing = listOf(
            timer("new", 300, "newest"),
            timer("old", 100, "oldest"),
            timer("mid", 200, "middle")
        )
        assertEquals("oldest", chooseFiringTone(firing, "app"))
    }

    @Test fun `earliest wins even when it inherits the default`() {
        val firing = listOf(timer("new", 300, "newest"), timer("old", 100))
        assertEquals("app", chooseFiringTone(firing, "app"))
    }
}
