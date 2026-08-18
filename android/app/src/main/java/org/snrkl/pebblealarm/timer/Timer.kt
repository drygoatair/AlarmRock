package org.snrkl.pebblealarm.timer

enum class TimerState { RUNNING, PAUSED, EXPIRED }

/**
 * One countdown timer.
 *
 * The id is a UUID string rather than an incrementing int, deliberately: timers are expected to
 * gain an external write source later (watch, ring), and a locally-generated sequence number
 * cannot be reconciled across devices. Nothing here assumes the phone is the only writer.
 *
 * A running timer is stored as an *end instant* ([endsAtElapsed], on the monotonic
 * SystemClock.elapsedRealtime timeline) rather than a decrementing counter, so it stays exact
 * whether or not anything is ticking, and cannot be skewed by wall-clock changes. A paused timer
 * has no meaningful end instant and stores [remainingMs] instead.
 */
data class Timer(
    val id: String,
    val label: String,
    val durationMs: Long,
    val state: TimerState,
    /** Meaningful only while RUNNING. */
    val endsAtElapsed: Long = 0L,
    /** Meaningful while PAUSED or EXPIRED. */
    val remainingMs: Long = durationMs,
    val colourIndex: Int = 0,
    val createdAt: Long = 0L,
    /**
     * This timer's alert tone. Empty means "use the app default" rather than "silent", so
     * changing the default later still reaches timers that never overrode it — the same
     * convention the alarm side uses.
     */
    val ringtoneUri: String = "",
    /** Index into AlarmIcons.ALL — the same glyph set the alarm cards use. */
    val iconIndex: Int = 0
) {
    /** Remaining milliseconds, floored at zero. [nowElapsed] is SystemClock.elapsedRealtime. */
    fun remainingAt(nowElapsed: Long): Long = when (state) {
        TimerState.RUNNING -> (endsAtElapsed - nowElapsed).coerceAtLeast(0L)
        else               -> remainingMs.coerceAtLeast(0L)
    }

    /** Fraction elapsed, 0f..1f. */
    fun progressAt(nowElapsed: Long): Float {
        if (durationMs <= 0L) return 1f
        val done = durationMs - remainingAt(nowElapsed)
        return (done.toFloat() / durationMs).coerceIn(0f, 1f)
    }

    /** Fraction still to run, 0f..1f — what the countdown ring draws. */
    fun remainingFractionAt(nowElapsed: Long): Float {
        if (durationMs <= 0L) return 0f
        return (remainingAt(nowElapsed).toFloat() / durationMs).coerceIn(0f, 1f)
    }

    /** True when a RUNNING timer has reached zero but has not yet been marked EXPIRED. */
    fun hasElapsed(nowElapsed: Long): Boolean =
        state == TimerState.RUNNING && nowElapsed >= endsAtElapsed
}
