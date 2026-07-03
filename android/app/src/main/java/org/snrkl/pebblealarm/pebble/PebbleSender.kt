package org.snrkl.pebblealarm.pebble

import android.content.Context
import android.util.Log
import io.rebble.pebblekit2.client.DefaultPebbleInfoRetriever
import io.rebble.pebblekit2.client.DefaultPebbleSender
import io.rebble.pebblekit2.common.model.PebbleDictionaryItem
import io.rebble.pebblekit2.common.model.WatchIdentifier
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.snrkl.pebblealarm.data.Alarm
import org.snrkl.pebblealarm.data.RepeatFrequency

object PebbleSender {
    private const val TAG = "PebbleSender"

    /** Last watch that sent us a message — used by pre-alert to route CMD_PRE_ALERT. */
    @Volatile
    var lastWatch: WatchIdentifier? = null

    /**
     * Send the full alarm list to the watch.
     * Returns true if all messages were sent without exception; false on any failure.
     * Note: true means bytes were delivered to the transport layer — confirmation that the
     * watch processed the sync only comes via CMD_SYNC_ACK.
     */
    suspend fun sendAlarmList(context: Context, alarms: List<Alarm>, watch: WatchIdentifier): Boolean {
        val sender = DefaultPebbleSender(context)
        return try {
            // Send count first
            sender.sendDataToPebble(
                PebbleKeys.APP_UUID,
                mapOf(
                    PebbleKeys.KEY_COMMAND     to PebbleDictionaryItem.Int32(PebbleKeys.CMD_ALARM_DATA),
                    PebbleKeys.KEY_ALARM_COUNT to PebbleDictionaryItem.Int32(alarms.size)
                ),
                listOf(watch)
            )

            // Send each alarm as an individual message
            alarms.forEachIndexed { index, alarm ->
                sender.sendDataToPebble(
                    PebbleKeys.APP_UUID,
                    mapOf(
                        PebbleKeys.KEY_COMMAND       to PebbleDictionaryItem.Int32(PebbleKeys.CMD_ALARM_DATA),
                        PebbleKeys.KEY_ALARM_INDEX   to PebbleDictionaryItem.Int32(index),
                        PebbleKeys.KEY_ALARM_HOUR    to PebbleDictionaryItem.Int32(alarm.hour),
                        PebbleKeys.KEY_ALARM_MINUTE  to PebbleDictionaryItem.Int32(alarm.minute),
                        PebbleKeys.KEY_ALARM_ENABLED to PebbleDictionaryItem.Int32(if (alarm.enabled) 1 else 0),
                        PebbleKeys.KEY_ALARM_REPEAT  to PebbleDictionaryItem.Int32(alarm.toWireRepeat()),
                        PebbleKeys.KEY_ALARM_LABEL   to PebbleDictionaryItem.String(alarm.label.take(19)),
                        PebbleKeys.KEY_ALARM_DAYS    to PebbleDictionaryItem.Int32(alarm.activeDays),
                        PebbleKeys.KEY_ALARM_FREQ    to PebbleDictionaryItem.Int32(alarm.repeatFrequency.ordinal),
                        PebbleKeys.KEY_ALARM_ICON       to PebbleDictionaryItem.Int32(alarm.iconIndex),
                        PebbleKeys.KEY_ALARM_PARITY     to PebbleDictionaryItem.Int32(alarm.fortnightlyParity),
                        PebbleKeys.KEY_ALARM_WATCH_VIBE to PebbleDictionaryItem.Int32(if (alarm.watchVibrateEnabled) 1 else 0),
                        PebbleKeys.KEY_ALARM_SNOOZE     to PebbleDictionaryItem.Int32(alarm.snoozeDuration),
                        PebbleKeys.KEY_ALARM_WATCH_SOUND to PebbleDictionaryItem.Int32(if (alarm.watchSoundEnabled) 1 else 0),
                        PebbleKeys.KEY_ALARM_WATCH_VIBE_PATTERN to PebbleDictionaryItem.Int32(alarm.watchVibratePattern.ordinal)
                    ),
                    listOf(watch)
                )
            }

            sender.sendDataToPebble(
                PebbleKeys.APP_UUID,
                mapOf(PebbleKeys.KEY_COMMAND to PebbleDictionaryItem.Int32(PebbleKeys.CMD_SYNC_DONE)),
                listOf(watch)
            )
            true
        } catch (e: Exception) {
            Log.e(TAG, "sendAlarmList failed", e)
            false
        } finally {
            safeClose(sender)
        }
    }

    suspend fun sendToggleAck(context: Context, index: Int, enabled: Boolean, watch: WatchIdentifier) {
        val sender = DefaultPebbleSender(context)
        try {
            sender.sendDataToPebble(
                PebbleKeys.APP_UUID,
                mapOf(
                    PebbleKeys.KEY_COMMAND       to PebbleDictionaryItem.Int32(PebbleKeys.CMD_ACK),
                    PebbleKeys.KEY_ALARM_INDEX   to PebbleDictionaryItem.Int32(index),
                    PebbleKeys.KEY_ALARM_ENABLED to PebbleDictionaryItem.Int32(if (enabled) 1 else 0)
                ),
                listOf(watch)
            )
        } finally {
            safeClose(sender)
        }
    }

    /** Launches the Alarm Rock watch app on the connected watch. Returns true if sent. */
    suspend fun launchWatchApp(context: Context): Boolean {
        val watch = lastWatch ?: run {
            // PebbleListenerService may not have populated lastWatch yet — query directly.
            Log.i(TAG, "launchWatchApp: lastWatch null, querying DefaultPebbleInfoRetriever")
            withTimeoutOrNull(1500L) {
                DefaultPebbleInfoRetriever(context).getConnectedWatches().first().firstOrNull()?.id
            }
        } ?: run {
            Log.w(TAG, "launchWatchApp: no connected watch found")
            return false
        }
        Log.i(TAG, "launchWatchApp: starting app on watch")
        val sender = DefaultPebbleSender(context)
        return try {
            sender.startAppOnTheWatch(PebbleKeys.APP_UUID, listOf(watch))
            Log.i(TAG, "launchWatchApp: startAppOnTheWatch sent")
            true
        } catch (e: Exception) {
            Log.e(TAG, "launchWatchApp failed", e)
            false
        } finally {
            safeClose(sender)
        }
    }

    suspend fun sendPreAlert(context: Context, alarmIndex: Int, phonePhase: Boolean = false) {
        val watch = lastWatch
        if (watch == null) {
            Log.w(TAG, "sendPreAlert: no known watch identifier — skipping")
            return
        }
        Log.i(TAG, "sendPreAlert: sending CMD_PRE_ALERT index=$alarmIndex phonePhase=$phonePhase")
        val sender = DefaultPebbleSender(context)
        try {
            sender.sendDataToPebble(
                PebbleKeys.APP_UUID,
                mapOf(
                    PebbleKeys.KEY_COMMAND     to PebbleDictionaryItem.Int32(PebbleKeys.CMD_PRE_ALERT),
                    PebbleKeys.KEY_ALARM_INDEX to PebbleDictionaryItem.Int32(alarmIndex),
                    PebbleKeys.KEY_ALARM_PHASE to PebbleDictionaryItem.Int32(if (phonePhase) 1 else 0)
                ),
                listOf(watch)
            )
            Log.i(TAG, "CMD_PRE_ALERT sent for index $alarmIndex")
        } catch (e: Exception) {
            Log.e(TAG, "sendPreAlert failed", e)
        } finally {
            safeClose(sender)
        }
    }

    suspend fun sendDismiss(context: Context) {
        val watch = lastWatch ?: return
        Log.i(TAG, "sendDismiss: sending CMD_DISMISS to watch")
        val sender = DefaultPebbleSender(context)
        try {
            sender.sendDataToPebble(
                PebbleKeys.APP_UUID,
                mapOf(PebbleKeys.KEY_COMMAND to PebbleDictionaryItem.Int32(PebbleKeys.CMD_DISMISS)),
                listOf(watch)
            )
        } catch (e: Exception) {
            Log.e(TAG, "sendDismiss failed", e)
        } finally {
            safeClose(sender)
        }
    }

    /**
     * Map new activeDays + repeatFrequency to the watch wire protocol values.
     * The Pebble C side only knows WEEKDAY / WEEKEND / DAILY / ONCE.
     */
    /**
     * PK2's DefaultPebbleSender.close() can throw IllegalArgumentException if the underlying
     * service was never fully bound (race condition). Swallow it so pre-alert / alarm list
     * sends don't crash the process.
     */
    private fun safeClose(sender: io.rebble.pebblekit2.client.DefaultPebbleSender) {
        try { sender.close() } catch (_: Exception) { /* PK2 close race — safe to ignore */ }
    }

    private fun Alarm.toWireRepeat(): Int {
        if (repeatFrequency == RepeatFrequency.ONCE) return PebbleKeys.REPEAT_ONCE
        val weekdayBits = Alarm.MON or Alarm.TUE or Alarm.WED or Alarm.THU or Alarm.FRI
        val weekendBits = Alarm.SAT or Alarm.SUN
        return when (activeDays) {
            weekdayBits         -> PebbleKeys.REPEAT_WEEKDAY
            weekendBits         -> PebbleKeys.REPEAT_WEEKEND
            Alarm.ALL_DAYS      -> PebbleKeys.REPEAT_DAILY
            else                -> PebbleKeys.REPEAT_DAILY   // best approximation
        }
    }
}
