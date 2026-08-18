package org.snrkl.pebblealarm.clock

import java.util.Locale

/**
 * World-clock text formatting.
 *
 * Free of Android types so it is covered by JVM unit tests. Offsets are passed in as seconds
 * rather than being looked up here, so the tricky cases (half-hour zones, DST transitions) can be
 * exercised directly without depending on what the test machine's clock happens to say.
 */

/**
 * Describe a zone relative to local time, e.g. "9 hours behind", "5 hours 30 minutes ahead".
 *
 * Both arguments are UTC offsets in seconds *at the same instant*, so DST is already accounted
 * for by the caller — computing this from a zone's raw offset would be wrong for half the year.
 */
fun offsetDescription(localOffsetSeconds: Int, zoneOffsetSeconds: Int): String {
    val deltaSeconds = zoneOffsetSeconds - localOffsetSeconds
    if (deltaSeconds == 0) return "Same time"

    val ahead = deltaSeconds > 0
    val absSeconds = Math.abs(deltaSeconds)
    val hours = absSeconds / 3600
    val minutes = (absSeconds % 3600) / 60

    val magnitude = when {
        hours > 0 && minutes > 0 -> "${plural(hours, "hour")} ${plural(minutes, "minute")}"
        hours > 0                -> plural(hours, "hour")
        else                     -> plural(minutes, "minute")
    }
    return "$magnitude ${if (ahead) "ahead" else "behind"}"
}

private fun plural(value: Int, noun: String) = "$value $noun" + if (value == 1) "" else "s"

/**
 * Turn an IANA zone id into something readable: "America/New_York" -> "New York".
 *
 * The last segment is the city, and underscores stand in for spaces. Zones are shown by city
 * because that is what people recognise — nobody thinks of their colleague as being in
 * "Australia/Sydney".
 */
fun zoneDisplayName(zoneId: String): String =
    zoneId.substringAfterLast('/').replace('_', ' ')

/** The region a zone sits in, used as a subtitle when picking: "America/New_York" -> "America". */
fun zoneRegion(zoneId: String): String =
    if ('/' in zoneId) zoneId.substringBeforeLast('/').replace('_', ' ') else ""

/**
 * A zone's UTC offset in the form people quote it: "GMT+10", "GMT+5:30", "GMT-3:30", "GMT".
 *
 * Minutes are shown only when non-zero, since "GMT+10:00" reads as noise next to "GMT+10", but
 * they must never be dropped for the half-hour and three-quarter-hour zones.
 */
fun gmtOffsetLabel(offsetSeconds: Int): String {
    if (offsetSeconds == 0) return "GMT"
    val sign = if (offsetSeconds > 0) "+" else "-"
    val abs = Math.abs(offsetSeconds)
    val hours = abs / 3600
    val minutes = (abs % 3600) / 60
    return if (minutes == 0) "GMT$sign$hours"
           else String.format(Locale.US, "GMT%s%d:%02d", sign, hours, minutes)
}

/** Zero-padded 24-hour clock. */
fun formatClock(hour: Int, minute: Int): String =
    String.format(Locale.US, "%02d:%02d", hour, minute)

fun formatClockWithSeconds(hour: Int, minute: Int, second: Int): String =
    String.format(Locale.US, "%02d:%02d:%02d", hour, minute, second)
