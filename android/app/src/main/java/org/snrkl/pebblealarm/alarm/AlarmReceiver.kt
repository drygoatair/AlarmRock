package org.snrkl.pebblealarm.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.snrkl.pebblealarm.data.AlarmRepository
import org.snrkl.pebblealarm.data.RepeatFrequency
import org.snrkl.pebblealarm.data.SyncStateRepository
import org.snrkl.pebblealarm.pebble.PebbleSender
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AlarmReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "AlarmReceiver"
        private val fmt = SimpleDateFormat("EEE dd MMM HH:mm:ss", Locale.getDefault())
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED               -> rescheduleAll(context)
            "android.intent.action.TIMEZONE_CHANGED"   -> handleTimezoneChanged(context)
            "org.snrkl.pebblealarm.ACTION_ALARM_FIRE"  -> fireAlarm(context, intent)
        }
    }

    private fun fireAlarm(context: Context, intent: Intent) {
        val alarmId = intent.getIntExtra("alarm_id", -1)
        Log.i(TAG, "FIRE received alarm_id=$alarmId at ${fmt.format(Date())}")
        if (alarmId == -1) return

        CoroutineScope(Dispatchers.IO).launch {
            val repo  = AlarmRepository(context)
            val alarm = repo.getById(alarmId) ?: run {
                Log.e(TAG, "Alarm id=$alarmId not found in repo")
                return@launch
            }
            Log.i(TAG, "Alarm details: label='${alarm.label}' freq=${alarm.repeatFrequency} activeDays=${alarm.activeDays} fortnightlyParity=${alarm.fortnightlyParity} enabled=${alarm.enabled} time=${alarm.hour}:${alarm.minute.toString().padStart(2,'0')}")

            if (!alarm.enabled) {
                Log.w(TAG, "Alarm id=$alarmId is disabled — cancelling stale intent, not firing")
                AlarmScheduler.cancel(context, alarm)
                return@launch
            }

            val serviceIntent = Intent(context, AlarmService::class.java).apply {
                putExtra("alarm_id", alarmId)
            }
            context.startForegroundService(serviceIntent)

            if (alarm.repeatFrequency == RepeatFrequency.ONCE) {
                // One-shot: disable so scheduleAll() on next launch doesn't reschedule it
                repo.setEnabled(alarm.id, false)
                AlarmScheduler.cancel(context, alarm)
            } else {
                // Recurring: schedule next occurrence, skipping today's time
                // (at fire time, now = alarmTime - 25s, so schedule() would find today
                //  again and create an infinite re-fire loop)
                AlarmScheduler.scheduleSkippingToday(context, alarm)
            }
        }
    }

    private fun rescheduleAll(context: Context) {
        CoroutineScope(Dispatchers.IO).launch {
            val alarms = AlarmRepository(context).getAll()
            Log.i(TAG, "BOOT rescheduleAll: ${alarms.size} alarms")
            alarms.forEach { a ->
                Log.i(TAG, "  BOOT alarm id=${a.id} '${a.label}' freq=${a.repeatFrequency} activeDays=${a.activeDays} enabled=${a.enabled}")
            }
            AlarmScheduler.scheduleAll(context, alarms)
        }
    }

    private fun handleTimezoneChanged(context: Context) {
        Log.i(TAG, "TIMEZONE_CHANGED — rescheduling all alarms and pushing to watch")
        CoroutineScope(Dispatchers.IO).launch {
            val alarms = AlarmRepository(context).getAll()
            AlarmScheduler.scheduleAll(context, alarms)
            // Mark unsynced so the next app open pushes updated wakeup times to the watch.
            // Also attempt an immediate push if the watch is already connected.
            SyncStateRepository.markUnsynced(context)
            val watch = PebbleSender.lastWatch
            if (watch != null) {
                PebbleSender.sendAlarmList(context, alarms, watch)
            }
        }
    }
}
