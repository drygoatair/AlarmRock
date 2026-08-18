package org.snrkl.pebblealarm.timer

import android.content.Context

/**
 * App-wide timer defaults.
 *
 * A new timer inherits these; each timer can then override its own tone, mirroring how alarms
 * work. Stored separately from the timer list so changing a default never rewrites timers — an
 * existing timer keeps whatever it was created with.
 */
object TimerSettings {

    private const val PREFS         = "pebble_timer_settings"
    private const val KEY_RINGTONE  = "default_ringtone_uri"
    private const val KEY_ADD_MS    = "default_add_ms"

    /** Matches the historical hardcoded "+1:00" button. */
    const val DEFAULT_ADD_MS = 60_000L

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Empty means "the system default alarm tone", the same convention Alarm uses. */
    fun defaultRingtoneUri(context: Context): String =
        prefs(context).getString(KEY_RINGTONE, "").orEmpty()

    fun setDefaultRingtoneUri(context: Context, uri: String) {
        prefs(context).edit().putString(KEY_RINGTONE, uri).apply()
    }

    /** How much the "+" button on a timer card adds. */
    fun addMs(context: Context): Long =
        prefs(context).getLong(KEY_ADD_MS, DEFAULT_ADD_MS).coerceAtLeast(1_000L)

    fun setAddMs(context: Context, ms: Long) {
        prefs(context).edit().putLong(KEY_ADD_MS, ms.coerceAtLeast(1_000L)).apply()
    }
}
