package org.snrkl.pebblealarm.stopwatch

import java.util.Locale

/**
 * Stopwatch time formatting.
 *
 * Kept free of Android types so it can be unit-tested on the JVM without an emulator.
 */

/** Lap-table form: "M SS.hh", widening to "H MM SS.hh" past an hour. */
fun formatLapTime(ms: Long): String {
    val totalHundredths = ms / 10
    val hundredths = totalHundredths % 100
    val totalSeconds = totalHundredths / 100
    val seconds = totalSeconds % 60
    val totalMinutes = totalSeconds / 60
    val minutes = totalMinutes % 60
    val hours = totalMinutes / 60
    return if (hours > 0) {
        String.format(Locale.US, "%d %02d %02d.%02d", hours, minutes, seconds, hundredths)
    } else {
        String.format(Locale.US, "%d %02d.%02d", minutes, seconds, hundredths)
    }
}

/**
 * The large dial readout, split so the hundredths can be rendered smaller.
 *
 * Under a minute this is just seconds ("06"), matching the reference design; past a minute it
 * grows to "M:SS" and then "H:MM:SS" so the display never silently wraps.
 */
fun formatElapsedMajor(ms: Long): String {
    val totalSeconds = ms / 1000
    val seconds = totalSeconds % 60
    val totalMinutes = totalSeconds / 60
    val minutes = totalMinutes % 60
    val hours = totalMinutes / 60
    return when {
        hours > 0   -> String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        minutes > 0 -> String.format(Locale.US, "%d:%02d", minutes, seconds)
        else        -> String.format(Locale.US, "%02d", seconds)
    }
}

/** Two-digit hundredths for the small trailing figures. */
fun formatElapsedHundredths(ms: Long): String =
    String.format(Locale.US, "%02d", (ms / 10) % 100)
