package org.snrkl.pebblealarm.timer

import java.util.Locale

/**
 * Timer text formatting. Free of Android types so it is covered by JVM unit tests.
 */

/**
 * Countdown readout: "M:SS" under an hour, "H:MM:SS" beyond.
 *
 * Rounds *up* to the next whole second, unlike the stopwatch which truncates. A countdown showing
 * "0:00" while a fraction of a second remains would look stuck; this way the display reaches zero
 * exactly when the timer fires.
 */
fun formatRemaining(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0L) + 999L) / 1000L
    val seconds = totalSeconds % 60
    val minutes = (totalSeconds / 60) % 60
    val hours = totalSeconds / 3600
    return if (hours > 0) String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
           else String.format(Locale.US, "%d:%02d", minutes, seconds)
}

/** Human duration for a default timer label, e.g. "1m 23s Timer" as in the reference design. */
fun defaultTimerLabel(durationMs: Long): String {
    val totalSeconds = durationMs / 1000L
    val seconds = totalSeconds % 60
    val minutes = (totalSeconds / 60) % 60
    val hours = totalSeconds / 3600
    val parts = buildList {
        if (hours > 0) add("${hours}h")
        if (minutes > 0) add("${minutes}m")
        if (seconds > 0) add("${seconds}s")
    }
    val spec = if (parts.isEmpty()) "0s" else parts.joinToString(" ")
    return "$spec Timer"
}
