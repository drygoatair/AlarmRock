package org.snrkl.pebblealarm.timer

/**
 * Validation for AlarmClock.ACTION_SET_TIMER, kept free of Android types so it is covered by JVM
 * unit tests.
 *
 * The API's whole SET_TIMER surface is EXTRA_LENGTH (seconds), EXTRA_MESSAGE (label) and
 * EXTRA_SKIP_UI — there is nothing else a caller can send, so this is the complete contract.
 */

/** Android documents EXTRA_LENGTH as 1..86400 seconds (24 hours). */
const val TIMER_LENGTH_MIN_SECONDS = 1L
const val TIMER_LENGTH_MAX_SECONDS = 86_400L

sealed interface SetTimerRequest {
    data class Valid(val durationMs: Long, val label: String) : SetTimerRequest
    /** The caller sent a length outside the documented range, or none at all. */
    data class Invalid(val reason: String) : SetTimerRequest
}

/**
 * Interpret the extras of an ACTION_SET_TIMER intent.
 *
 * A missing or out-of-range length is rejected rather than clamped: silently creating a timer of
 * a duration nobody asked for is worse than declining and letting the caller retry, since the
 * request may have arrived with EXTRA_SKIP_UI and the user would never see the result.
 */
fun parseSetTimer(lengthSeconds: Int, message: String?): SetTimerRequest {
    val seconds = lengthSeconds.toLong()
    if (seconds < TIMER_LENGTH_MIN_SECONDS) {
        return SetTimerRequest.Invalid("length missing or below ${TIMER_LENGTH_MIN_SECONDS}s")
    }
    if (seconds > TIMER_LENGTH_MAX_SECONDS) {
        return SetTimerRequest.Invalid("length ${seconds}s exceeds ${TIMER_LENGTH_MAX_SECONDS}s")
    }
    return SetTimerRequest.Valid(
        durationMs = seconds * 1000L,
        label = message?.trim().orEmpty()
    )
}

/**
 * Which tone sounds when timers go off.
 *
 * With several expiring together the EARLIEST-CREATED timer wins (operator decision), so the alert
 * is deterministic instead of depending on list order. A timer with no tone of its own falls back
 * to the app default, and an empty result means "the system alarm tone".
 */
fun chooseFiringTone(firing: List<Timer>, appDefault: String): String {
    val earliest = firing.minByOrNull { it.createdAt } ?: return appDefault
    return earliest.ringtoneUri.ifBlank { appDefault }
}
