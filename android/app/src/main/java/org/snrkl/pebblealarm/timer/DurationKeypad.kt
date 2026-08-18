package org.snrkl.pebblealarm.timer

import java.util.Locale

/**
 * Digit-entry model for a timer duration, free of Android types so it is unit-testable.
 *
 * Digits fill from the right, the way every clock app's timer keypad behaves: 5 is five seconds,
 * 130 is one minute thirty, 12345 is 1h 23m 45s. This is far quicker than a time-of-day picker
 * for the short durations timers actually use.
 */
class DurationKeypad {

    /** Raw digits, most significant first, capped at HHMMSS. */
    private val digits = ArrayDeque<Int>()

    val isEmpty: Boolean get() = digits.isEmpty()

    fun append(digit: Int) {
        if (digit !in 0..9) return
        // Leading zeros carry no meaning and would eat the six-digit budget.
        if (digits.isEmpty() && digit == 0) return
        if (digits.size >= MAX_DIGITS) return
        digits.addLast(digit)
    }

    fun backspace() {
        digits.removeLastOrNull()
    }

    fun clear() = digits.clear()

    /**
     * Total duration in milliseconds.
     *
     * Each pair of digits is a field, read from the right: seconds, then minutes, then hours.
     * Values like 90 seconds are accepted as typed and normalise on their own (90s = 1m 30s),
     * which is what a user typing "90" then start expects.
     */
    fun totalMs(): Long {
        val padded = List(MAX_DIGITS - digits.size) { 0 } + digits
        val hours   = padded[0] * 10 + padded[1]
        val minutes = padded[2] * 10 + padded[3]
        val seconds = padded[4] * 10 + padded[5]
        return (hours * 3600L + minutes * 60L + seconds) * 1000L
    }

    /** Display form "H MM SS" with the not-yet-typed leading fields dimmed by the caller. */
    fun display(): String {
        val padded = List(MAX_DIGITS - digits.size) { 0 } + digits
        return String.format(
            Locale.US, "%d%d:%d%d:%d%d",
            padded[0], padded[1], padded[2], padded[3], padded[4], padded[5]
        )
    }

    private companion object {
        /** HHMMSS. */
        const val MAX_DIGITS = 6
    }
}
