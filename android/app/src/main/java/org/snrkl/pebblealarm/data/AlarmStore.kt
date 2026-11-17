package org.snrkl.pebblealarm.data

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

/**
 * Simple SharedPreferences-backed alarm store.
 * Serialises List<Alarm> as a JSON array — no annotation processor required.
 * Migrates old format (repeatMode/sound/vibrateMode) to new format on read.
 */
object AlarmStore {

    private const val TAG   = "AlarmStore"
    private const val PREFS = "pebble_alarms"
    private const val KEY   = "alarms_json"

    fun load(context: Context): List<Alarm> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val json  = prefs.getString(KEY, null) ?: return emptyList()
        return try {
            val arr = JSONArray(json)
            Log.i(TAG, "Loading ${arr.length()} alarms from SharedPreferences")
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                Log.d(TAG, "raw[$i]: $obj")
                val alarm = fromJson(obj)
                Log.i(TAG, "  alarm id=${alarm.id} '${alarm.label}' freq=${alarm.repeatFrequency} activeDays=${alarm.activeDays} enabled=${alarm.enabled} time=${alarm.hour}:${alarm.minute.toString().padStart(2,'0')} fortnightlyParity=${alarm.fortnightlyParity}")
                alarm
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun save(context: Context, alarms: List<Alarm>) {
        val arr = JSONArray()
        alarms.forEach { arr.put(toJson(it)) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, arr.toString()).apply()
    }

    // ------------------------------------------------------------------------
    // Backup export / import (share the same per-alarm JSON as the store above)
    // ------------------------------------------------------------------------

    private const val EXPORT_FORMAT  = "alarm-rock-alarms"
    private const val EXPORT_VERSION = 1

    /** Serialise alarms to a versioned JSON envelope suitable for saving to a file. */
    fun exportToJson(alarms: List<Alarm>): String {
        val arr = JSONArray()
        alarms.forEach { arr.put(toJson(it)) }
        return JSONObject().apply {
            put("format",  EXPORT_FORMAT)
            put("version", EXPORT_VERSION)
            put("count",   alarms.size)
            put("alarms",  arr)
        }.toString(2)
    }

    /**
     * Parse an exported backup. Accepts the versioned envelope, or a bare JSON array
     * (lenient, for hand-edited files). Throws IllegalArgumentException / JSONException
     * on anything unrecognised — callers surface the message to the user.
     */
    fun parseImport(json: String): List<Alarm> {
        val trimmed = json.trim()
        val arr: JSONArray = when {
            trimmed.startsWith("{") -> {
                val obj = JSONObject(trimmed)
                require(obj.optString("format") == EXPORT_FORMAT) { "Not an Alarm Rock backup file" }
                obj.optJSONArray("alarms") ?: throw IllegalArgumentException("Backup contains no alarms")
            }
            trimmed.startsWith("[") -> JSONArray(trimmed)
            else -> throw IllegalArgumentException("Unrecognised file format")
        }
        return (0 until arr.length()).map { fromJson(arr.getJSONObject(it)) }
    }

    private fun toJson(a: Alarm): JSONObject = JSONObject().apply {
        put("id",                   a.id)
        put("label",                a.label)
        put("hour",                 a.hour)
        put("minute",               a.minute)
        put("enabled",              a.enabled)
        put("activeDays",           a.activeDays)
        put("repeatFrequency",      a.repeatFrequency.name)
        put("ringtoneUri",          a.ringtoneUri)
        put("soundEnabled",         a.soundEnabled)
        put("phoneVibrateEnabled",  a.phoneVibrateEnabled)
        put("phoneVibratePattern",  a.phoneVibratePattern.name)
        put("watchVibrateEnabled",  a.watchVibrateEnabled)
        put("watchVibratePattern",  a.watchVibratePattern.name)
        put("watchSoundEnabled",    a.watchSoundEnabled)
        put("watchCanStop",         a.watchCanStop)
        put("snoozeDuration",       a.snoozeDuration)
        put("preAlert",             a.preAlertEnabled)
        put("iconIndex",            a.iconIndex)
        put("fortnightlyParity",    a.fortnightlyParity)
    }

    private fun fromJson(o: JSONObject): Alarm {
        // Migrate old repeatMode/sound/vibrateMode fields if present
        val activeDays: Int
        val repeatFrequency: RepeatFrequency
        if (o.has("repeatMode") && !o.has("activeDays")) {
            when (o.optString("repeatMode", "WEEKDAY")) {
                "WEEKDAY" -> { activeDays = Alarm.MON or Alarm.TUE or Alarm.WED or Alarm.THU or Alarm.FRI; repeatFrequency = RepeatFrequency.WEEKLY }
                "WEEKEND" -> { activeDays = Alarm.SAT or Alarm.SUN; repeatFrequency = RepeatFrequency.WEEKLY }
                "DAILY"   -> { activeDays = Alarm.ALL_DAYS; repeatFrequency = RepeatFrequency.WEEKLY }
                else      -> { activeDays = 0; repeatFrequency = RepeatFrequency.ONCE }
            }
        } else {
            activeDays = o.optInt("activeDays", Alarm.MON or Alarm.TUE or Alarm.WED or Alarm.THU or Alarm.FRI)
            repeatFrequency = safeEnum(o.optString("repeatFrequency"), RepeatFrequency.WEEKLY) { RepeatFrequency.valueOf(it) }
        }

        // Migrate old vibrateMode if present
        val soundEnabled: Boolean
        val phoneVibrateEnabled: Boolean
        if (o.has("vibrateMode") && !o.has("soundEnabled")) {
            when (o.optString("vibrateMode", "VIBRATE_AND_SOUND")) {
                "SOUND_ONLY"          -> { soundEnabled = true;  phoneVibrateEnabled = false }
                "VIBRATE_ONLY"        -> { soundEnabled = false; phoneVibrateEnabled = true  }
                else                  -> { soundEnabled = true;  phoneVibrateEnabled = true  }
            }
        } else {
            soundEnabled         = o.optBoolean("soundEnabled", true)
            phoneVibrateEnabled  = o.optBoolean("phoneVibrateEnabled", true)
        }

        val phoneVibratePattern = safeEnum(o.optString("phoneVibratePattern"), VibrationPattern.SHORT_PULSE) { VibrationPattern.valueOf(it) }
        val watchVibratePattern = safeEnum(o.optString("watchVibratePattern"), VibrationPattern.SHORT_PULSE) { VibrationPattern.valueOf(it) }

        if (activeDays == 0 && repeatFrequency != RepeatFrequency.ONCE) {
            Log.w(TAG, "STALE DATA: alarm id=${o.optInt("id")} '${o.optString("label")}' has activeDays=0 with freq=$repeatFrequency — scheduler will treat as ALL_DAYS")
        }

        return Alarm(
            id                   = o.getInt("id"),
            label                = o.optString("label", ""),
            hour                 = o.getInt("hour"),
            minute               = o.getInt("minute"),
            enabled              = o.getBoolean("enabled"),
            activeDays           = activeDays,
            repeatFrequency      = repeatFrequency,
            ringtoneUri          = o.optString("ringtoneUri", ""),
            soundEnabled         = soundEnabled,
            phoneVibrateEnabled  = phoneVibrateEnabled,
            phoneVibratePattern  = phoneVibratePattern,
            watchVibrateEnabled  = o.optBoolean("watchVibrateEnabled", true),
            watchVibratePattern  = watchVibratePattern,
            watchSoundEnabled    = o.optBoolean("watchSoundEnabled", false),
            watchCanStop         = o.optBoolean("watchCanStop", true),
            snoozeDuration       = o.optInt("snoozeDuration", 9),
            preAlertEnabled      = o.optBoolean("preAlert", true),
            iconIndex            = o.optInt("iconIndex", 0),
            fortnightlyParity    = o.optInt("fortnightlyParity", 0)
        )
    }

    private fun <T> safeEnum(name: String, default: T, valueOf: (String) -> T): T =
        try { if (name.isBlank()) default else valueOf(name) } catch (_: Exception) { default }
}
