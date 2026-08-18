package org.snrkl.pebblealarm.timer

import android.content.Context
import android.os.SystemClock
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

/**
 * SharedPreferences-backed timer store, serialising List<Timer> as a JSON array.
 *
 * Mirrors AlarmStore deliberately: hand-rolled org.json, no Room and no annotation processor
 * (this project avoids kapt).
 *
 * Reboot handling: a RUNNING timer's end instant sits on the elapsedRealtime timeline, which
 * resets to zero on reboot. Persisting the boot instant alongside it lets a load after reboot
 * detect that those end instants are meaningless and fall back to the timer's paused remainder,
 * rather than showing a wildly wrong countdown.
 */
object TimerStore {

    private const val TAG      = "TimerStore"
    private const val PREFS    = "pebble_timers"
    private const val KEY      = "timers_json"
    private const val KEY_BOOT = "boot_wall_ms"

    /** Wall-clock instant at which the current boot began; stable within a boot, changes across. */
    private fun bootWallMs(): Long = System.currentTimeMillis() - SystemClock.elapsedRealtime()

    fun load(context: Context): List<Timer> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val json  = prefs.getString(KEY, null) ?: return emptyList()

        // Allow a couple of seconds of slop: the two clocks are sampled separately, so the
        // computed boot instant jitters slightly even within one boot.
        val savedBoot = prefs.getLong(KEY_BOOT, 0L)
        val rebooted  = savedBoot == 0L || Math.abs(bootWallMs() - savedBoot) > 5_000L
        if (rebooted) Log.i(TAG, "Reboot detected — running timers fall back to their remainder")

        return try {
            val arr = JSONArray(json)
            (0 until arr.length()).map { i ->
                val t = fromJson(arr.getJSONObject(i))
                // After a reboot a RUNNING timer's end instant is nonsense; present it paused at
                // whatever it had left rather than counting down from a bogus anchor.
                if (rebooted && t.state == TimerState.RUNNING) {
                    t.copy(state = TimerState.PAUSED, endsAtElapsed = 0L)
                } else t
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not parse timers, starting empty: ${e.message}")
            emptyList()
        }
    }

    fun save(context: Context, timers: List<Timer>) {
        val arr = JSONArray()
        timers.forEach { arr.put(toJson(it)) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, arr.toString())
            .putLong(KEY_BOOT, bootWallMs())
            .apply()
    }

    private fun toJson(t: Timer) = JSONObject().apply {
        put("id", t.id)
        put("label", t.label)
        put("durationMs", t.durationMs)
        put("state", t.state.name)
        put("endsAtElapsed", t.endsAtElapsed)
        put("remainingMs", t.remainingMs)
        put("colourIndex", t.colourIndex)
        put("createdAt", t.createdAt)
        put("ringtoneUri", t.ringtoneUri)
        put("iconIndex", t.iconIndex)
    }

    private fun fromJson(o: JSONObject): Timer {
        val duration = o.optLong("durationMs", 0L)
        return Timer(
            id            = o.optString("id"),
            label         = o.optString("label", ""),
            durationMs    = duration,
            state         = runCatching { TimerState.valueOf(o.optString("state")) }
                                .getOrDefault(TimerState.PAUSED),
            endsAtElapsed = o.optLong("endsAtElapsed", 0L),
            remainingMs   = o.optLong("remainingMs", duration),
            colourIndex   = o.optInt("colourIndex", 0),
            createdAt     = o.optLong("createdAt", 0L),
            // Absent for timers written before per-timer tones existed; empty means "app default",
            // so those timers keep behaving exactly as they did.
            ringtoneUri   = o.optString("ringtoneUri", ""),
            iconIndex     = o.optInt("iconIndex", 0)
        )
    }
}
