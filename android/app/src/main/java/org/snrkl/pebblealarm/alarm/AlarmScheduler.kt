package org.snrkl.pebblealarm.alarm

import android.app.AlarmManager
import android.app.AlarmManager.AlarmClockInfo
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import org.snrkl.pebblealarm.MainActivity
import org.snrkl.pebblealarm.data.Alarm
import org.snrkl.pebblealarm.data.RepeatFrequency
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

object AlarmScheduler {

    private const val TAG = "AlarmScheduler"
    private const val PRE_ALERT_OFFSET_MS  = 60_000L   // 1 minute before alarm TIME
    private const val EARLY_TRIGGER_OFFSET_MS = 15_000L // phone fires 15 s before alarm time

    // Fixed epoch for fortnightly parity — week 0 = Mon 1 Jan 2024 00:00:00 UTC.
    // MUST be a hardcoded UTC constant, NOT Calendar.getInstance() which is timezone-dependent.
    // Using Calendar here would shift the epoch by 1 hour when the device timezone changes,
    // potentially flipping which fortnight is "parity 0" for alarms near a week boundary.
    private const val FORTNIGHTLY_EPOCH_MS = 1704067200000L  // 2024-01-01 00:00:00 UTC

    private val fmt    = SimpleDateFormat("EEE dd MMM HH:mm:ss", Locale.getDefault())
    private val fmtUtc = SimpleDateFormat("EEE dd MMM HH:mm:ss", Locale.getDefault()).also {
        it.timeZone = java.util.TimeZone.getTimeZone("UTC")
    }

    /**
     * Schedule (or cancel) the alarm.
     * Phone fires [EARLY_TRIGGER_OFFSET_MS] before the alarm time.
     * Pre-alert fires [PRE_ALERT_OFFSET_MS] before the alarm time (independently of early trigger).
     * Returns the alarm's wall-clock time in millis, or null if not scheduled.
     */
    fun schedule(context: Context, alarm: Alarm): Long? {
        if (!alarm.enabled) {
            cancel(context, alarm)
            return null
        }
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        if (!alarmManager.canScheduleExactAlarms()) {
            Log.e(TAG, "Cannot schedule exact alarms — permission not granted. Alarm ${alarm.id} NOT scheduled.")
            return null
        }

        val alarmTimeMs = nextTriggerTime(alarm)

        // Watch-only alarm: phone makes no sound and no vibration. Don't fire the phone at
        // all — no AlarmService, screen wake, ringtone, vibration or notification. The watch
        // schedules its own wakeup from the synced alarm data and alerts independently.
        if (!alarm.soundEnabled && !alarm.phoneVibrateEnabled) {
            cancel(context, alarm)   // clear any previously-scheduled phone trigger
            Log.i(TAG, "Alarm ${alarm.id} '${alarm.label}' is watch-only (phone silent) — no phone trigger scheduled")
            return alarmTimeMs
        }

        val triggerAt   = alarmTimeMs - EARLY_TRIGGER_OFFSET_MS

        Log.i(TAG, "Scheduling alarm ${alarm.id} '${alarm.label}' → phone fires ${fmt.format(triggerAt)} [UTC ${fmtUtc.format(triggerAt)}], alarm time ${fmt.format(alarmTimeMs)} [UTC ${fmtUtc.format(alarmTimeMs)}] (${alarm.repeatFrequency}, activeDays=${alarm.activeDays}, parity=${alarm.fortnightlyParity})")

        try {
            alarmManager.setAlarmClock(
                AlarmClockInfo(triggerAt, showIntent(context)),
                alarmPendingIntent(context, alarm)
            )
            Log.i(TAG, "Main alarm set OK (setAlarmClock)")
        } catch (e: SecurityException) {
            Log.e(TAG, "setAlarmClock failed for alarm ${alarm.id}: ${e.message}")
            return null
        }

        // Pre-alert is relative to alarm TIME, not to the early trigger
        if (alarm.preAlertEnabled) {
            val preAt = alarmTimeMs - PRE_ALERT_OFFSET_MS
            if (preAt > System.currentTimeMillis()) {
                try {
                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP, preAt, preAlertPendingIntent(context, alarm)
                    )
                    Log.i(TAG, "Pre-alert set for ${fmt.format(preAt)} [UTC ${fmtUtc.format(preAt)}]")
                } catch (e: SecurityException) {
                    Log.e(TAG, "Pre-alert setExact failed: ${e.message}")
                }
            } else {
                Log.d(TAG, "Pre-alert skipped — trigger time already past")
            }
        }

        return alarmTimeMs   // caller uses this to show "Alarm set for HH:mm"
    }

    /**
     * Re-schedule to the next occurrence STRICTLY AFTER today's alarm time.
     * Use this when the user silences or dismisses from the watch pre-alert at T-1min,
     * so the rescheduled alarm doesn't fire again 15 s later today.
     */
    fun scheduleSkippingToday(context: Context, alarm: Alarm): Long? {
        if (!alarm.enabled) return null
        // ONCE alarms fire once — just cancel, don't reschedule
        if (alarm.repeatFrequency == RepeatFrequency.ONCE) {
            cancel(context, alarm)
            return null
        }
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        if (!alarmManager.canScheduleExactAlarms()) return null

        // Position "after" 30 s past the alarm time today → nextTriggerTime skips to next occurrence
        val afterToday = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, alarm.hour)
            set(Calendar.MINUTE, alarm.minute)
            set(Calendar.SECOND, 30)
            set(Calendar.MILLISECOND, 0)
        }
        val alarmTimeMs = nextTriggerTime(alarm, afterToday)
        val triggerAt   = alarmTimeMs - EARLY_TRIGGER_OFFSET_MS

        Log.i(TAG, "scheduleSkippingToday alarm ${alarm.id}: phone fires ${fmt.format(triggerAt)} [UTC ${fmtUtc.format(triggerAt)}], alarm time ${fmt.format(alarmTimeMs)} [UTC ${fmtUtc.format(alarmTimeMs)}]")

        try {
            alarmManager.setAlarmClock(
                AlarmClockInfo(triggerAt, showIntent(context)),
                alarmPendingIntent(context, alarm)
            )
        } catch (e: SecurityException) {
            Log.e(TAG, "scheduleSkippingToday setAlarmClock failed: ${e.message}")
            return null
        }

        if (alarm.preAlertEnabled) {
            val preAt = alarmTimeMs - PRE_ALERT_OFFSET_MS
            if (preAt > System.currentTimeMillis()) {
                try {
                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP, preAt, preAlertPendingIntent(context, alarm)
                    )
                } catch (e: SecurityException) {
                    Log.e(TAG, "scheduleSkippingToday pre-alert setExact failed: ${e.message}")
                }
            }
        }
        return alarmTimeMs
    }

    fun cancel(context: Context, alarm: Alarm) {
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        alarmManager.cancel(alarmPendingIntent(context, alarm))
        alarmManager.cancel(preAlertPendingIntent(context, alarm))
        Log.i(TAG, "Cancelled alarm ${alarm.id} '${alarm.label}'")
    }

    fun scheduleAll(context: Context, alarms: List<Alarm>) {
        alarms.forEach { schedule(context, it) }
    }

    /**
     * Schedule a snooze firing using per-alarm snoozeDuration.
     */
    fun snooze(context: Context, alarm: Alarm) {
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        if (!alarmManager.canScheduleExactAlarms()) {
            Log.e(TAG, "Cannot schedule exact alarms — snooze not set for alarm ${alarm.id}")
            return
        }
        val durationMs = alarm.snoozeDuration * 60 * 1000L
        val triggerAt  = System.currentTimeMillis() + durationMs
        Log.i(TAG, "Snoozing alarm ${alarm.id} '${alarm.label}' for ${alarm.snoozeDuration} min → ${fmt.format(triggerAt)}")
        try {
            alarmManager.setAlarmClock(
                AlarmClockInfo(triggerAt, showIntent(context)),
                alarmPendingIntent(context, alarm)
            )
        } catch (e: SecurityException) {
            Log.e(TAG, "Snooze setAlarmClock failed: ${e.message}")
        }
    }

    /**
     * Returns the next wall-clock time this alarm should fire, starting from [after].
     * Defaults to now.
     */
    fun nextTriggerTime(alarm: Alarm, after: Calendar = Calendar.getInstance()): Long {
        return when (alarm.repeatFrequency) {
            // ONCE respects activeDays — if Wed is selected the alarm fires on the next Wednesday,
            // not just the next occurrence of the time. Uses the same nextDayMatch logic as WEEKLY
            // (weekStride=1 so no fortnightly parity check).
            RepeatFrequency.ONCE        -> nextDayMatch(alarm.hour, alarm.minute, alarm.activeDays, after, 1)
            RepeatFrequency.WEEKLY      -> nextDayMatch(alarm.hour, alarm.minute, alarm.activeDays, after, 1)
            RepeatFrequency.FORTNIGHTLY -> nextDayMatch(alarm.hour, alarm.minute, alarm.activeDays, after, 2, alarm.fortnightlyParity)
        }
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    private fun baseCalendar(hour: Int, minute: Int): Calendar = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, hour)
        set(Calendar.MINUTE, minute)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }

    /**
     * Find the next calendar day (up to 28-day search window) that:
     * - has its bit set in [activeDays]
     * - is strictly after [after]
     * - for weekStride=2 (fortnightly): is in an "on" week relative to the fixed epoch
     */
    private fun nextDayMatch(hour: Int, minute: Int, activeDays: Int, after: Calendar, weekStride: Int, fortnightlyParity: Int = 0): Long {
        val days    = if (activeDays == 0) Alarm.ALL_DAYS else activeDays
        val trigger = baseCalendar(hour, minute)

        repeat(28) {
            val bit = calDayToBit(trigger.get(Calendar.DAY_OF_WEEK))
            if ((days and bit) != 0 && trigger > after) {
                if (weekStride == 1) return trigger.timeInMillis
                val weeksSinceEpoch = (trigger.timeInMillis - FORTNIGHTLY_EPOCH_MS) / (7L * 24 * 60 * 60 * 1000)
                if (weeksSinceEpoch % 2L == fortnightlyParity.toLong()) return trigger.timeInMillis
            }
            trigger.add(Calendar.DAY_OF_YEAR, 1)
        }
        return trigger.timeInMillis
    }

    /** Convert Calendar.DAY_OF_WEEK constant to activeDays bitmask bit. */
    private fun calDayToBit(calDay: Int): Int = when (calDay) {
        Calendar.MONDAY    -> Alarm.MON
        Calendar.TUESDAY   -> Alarm.TUE
        Calendar.WEDNESDAY -> Alarm.WED
        Calendar.THURSDAY  -> Alarm.THU
        Calendar.FRIDAY    -> Alarm.FRI
        Calendar.SATURDAY  -> Alarm.SAT
        Calendar.SUNDAY    -> Alarm.SUN
        else               -> 0
    }

    private fun alarmPendingIntent(context: Context, alarm: Alarm): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = "org.snrkl.pebblealarm.ACTION_ALARM_FIRE"
            putExtra("alarm_id", alarm.id)
        }
        return PendingIntent.getBroadcast(
            context, alarm.id, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** PendingIntent shown when the user taps the status bar alarm clock icon. */
    private fun showIntent(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

    private fun preAlertPendingIntent(context: Context, alarm: Alarm): PendingIntent {
        val intent = Intent(context, PreAlertReceiver::class.java).apply {
            action = "org.snrkl.pebblealarm.ACTION_PRE_ALERT"
            putExtra("alarm_id", alarm.id)
        }
        return PendingIntent.getBroadcast(
            context, alarm.id + 10000, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
