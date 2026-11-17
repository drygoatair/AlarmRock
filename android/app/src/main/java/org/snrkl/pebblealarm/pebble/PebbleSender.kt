package org.snrkl.pebblealarm.pebble

import android.content.Context
import android.util.Log
import io.rebble.pebblekit2.client.DefaultPebbleInfoRetriever
import io.rebble.pebblekit2.client.DefaultPebbleSender
import io.rebble.pebblekit2.common.model.PebbleDictionaryItem
import io.rebble.pebblekit2.common.model.TransmissionResult
import io.rebble.pebblekit2.common.model.WatchIdentifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.snrkl.pebblealarm.data.Alarm
import org.snrkl.pebblealarm.data.RepeatFrequency

object PebbleSender {
    private const val TAG = "PebbleSender"

    /** Last watch that sent us a message — used by pre-alert to route CMD_PRE_ALERT. */
    @Volatile
    var lastWatch: WatchIdentifier? = null

    // An AppMessage only reaches the watch while Alarm Rock is the open app there; otherwise
    // the send comes back as a failed TransmissionResult (no exception is thrown).
    private const val SEND_ATTEMPTS        = 3      // per message, when the watch NACKs (busy)
    private const val SEND_RETRY_MS        = 150L
    private const val PRE_ALERT_RETRIES    = 6      // after asking the watch to open the app
    private const val PRE_ALERT_RETRY_MS   = 1000L

    /**
     * The watch to talk to. [lastWatch] is only filled in once PebbleListenerService has been
     * bound by the Pebble app; a process that AlarmManager started just to fire an alarm has
     * not seen it yet, so fall back to asking the Pebble app which watch is connected.
     */
    private suspend fun resolveWatch(context: Context): WatchIdentifier? {
        lastWatch?.let { return it }
        val found = withTimeoutOrNull(1500L) {
            DefaultPebbleInfoRetriever(context).getConnectedWatches().first().firstOrNull()?.id
        }
        if (found != null) lastWatch = found
        return found
    }

    /** Send one message and report whether the watch actually took it. */
    private suspend fun deliver(
        sender: DefaultPebbleSender,
        message: Map<UInt, PebbleDictionaryItem>,
        watch: WatchIdentifier
    ): TransmissionResult? =
        sender.sendDataToPebble(PebbleKeys.APP_UUID, message, listOf(watch))?.get(watch)

    /** [deliver], retrying while the watch NACKs (its inbox is momentarily busy). */
    private suspend fun deliverWithRetry(
        sender: DefaultPebbleSender,
        message: Map<UInt, PebbleDictionaryItem>,
        watch: WatchIdentifier
    ): Boolean {
        var result: TransmissionResult? = null
        for (attempt in 1..SEND_ATTEMPTS) {
            if (attempt > 1) delay(SEND_RETRY_MS)
            result = deliver(sender, message, watch)
            if (result is TransmissionResult.Success) return true
            if (result !is TransmissionResult.FailedWatchNacked) break   // retrying won't help
        }
        Log.w(TAG, "Message not delivered to watch: $result")
        return false
    }

    /**
     * Send the full alarm list to the watch.
     * Returns true only if the watch accepted every message; false as soon as one is not
     * delivered (watch app closed, watch disconnected, ...) so the caller can open the watch
     * app and let it request a fresh sync.
     * Note: confirmation that the watch processed and saved the sync only comes via CMD_SYNC_ACK.
     */
    suspend fun sendAlarmList(context: Context, alarms: List<Alarm>, watch: WatchIdentifier): Boolean {
        val sender = DefaultPebbleSender(context)
        try {
            // Send count first
            if (!deliverWithRetry(
                    sender,
                    mapOf(
                        PebbleKeys.KEY_COMMAND     to PebbleDictionaryItem.Int32(PebbleKeys.CMD_ALARM_DATA),
                        PebbleKeys.KEY_ALARM_COUNT to PebbleDictionaryItem.Int32(alarms.size)
                    ),
                    watch
                )
            ) return false

            // Send each alarm as an individual message
            alarms.forEachIndexed { index, alarm ->
                if (!deliverWithRetry(
                    sender,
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
                        PebbleKeys.KEY_ALARM_WATCH_VIBE_PATTERN to PebbleDictionaryItem.Int32(alarm.watchVibratePattern.ordinal),
                        PebbleKeys.KEY_ALARM_WATCH_STOP to PebbleDictionaryItem.Int32(if (alarm.watchCanStop) 1 else 0)
                    ),
                    watch
                )) return false
            }

            return deliverWithRetry(
                sender,
                mapOf(PebbleKeys.KEY_COMMAND to PebbleDictionaryItem.Int32(PebbleKeys.CMD_SYNC_DONE)),
                watch
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "sendAlarmList failed", e)
            return false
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
        val watch = resolveWatch(context) ?: run {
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

    /**
     * Tell the watch to alert for the alarm at [alarmIndex].
     *
     * The watch normally wakes itself for an alarm, but that depends on a wakeup it registered
     * the last time its app ran. This message is the safety net for when that wakeup is missing
     * or stale, so it has to get through even when the watch app is closed: if the first send is
     * not delivered, open the app on the watch and keep trying for a few seconds while it starts.
     */
    suspend fun sendPreAlert(context: Context, alarmIndex: Int, phonePhase: Boolean = false) {
        val watch = resolveWatch(context)
        if (watch == null) {
            Log.w(TAG, "sendPreAlert: no connected watch — skipping")
            return
        }
        Log.i(TAG, "sendPreAlert: sending CMD_PRE_ALERT index=$alarmIndex phonePhase=$phonePhase")
        val sender = DefaultPebbleSender(context)
        try {
            val message = mapOf(
                PebbleKeys.KEY_COMMAND     to PebbleDictionaryItem.Int32(PebbleKeys.CMD_PRE_ALERT),
                PebbleKeys.KEY_ALARM_INDEX to PebbleDictionaryItem.Int32(alarmIndex),
                PebbleKeys.KEY_ALARM_PHASE to PebbleDictionaryItem.Int32(if (phonePhase) 1 else 0)
            )
            var result = deliver(sender, message, watch)
            if (result !is TransmissionResult.Success &&
                result !is TransmissionResult.FailedWatchNotConnected &&
                result !is TransmissionResult.FailedNoPermissions
            ) {
                Log.w(TAG, "CMD_PRE_ALERT not delivered ($result) — opening watch app and retrying")
                sender.startAppOnTheWatch(PebbleKeys.APP_UUID, listOf(watch))
                var tries = 0
                while (result !is TransmissionResult.Success && tries++ < PRE_ALERT_RETRIES) {
                    delay(PRE_ALERT_RETRY_MS)
                    result = deliver(sender, message, watch)
                }
            }
            if (result is TransmissionResult.Success) {
                Log.i(TAG, "CMD_PRE_ALERT delivered for index $alarmIndex")
            } else {
                Log.w(TAG, "CMD_PRE_ALERT for index $alarmIndex NOT delivered: $result")
            }
        } catch (e: CancellationException) {
            throw e   // alarm was dismissed/snoozed meanwhile — the caller must stop, not carry on
        } catch (e: Exception) {
            Log.e(TAG, "sendPreAlert failed", e)
        } finally {
            safeClose(sender)
        }
    }

    suspend fun sendDismiss(context: Context) {
        val watch = resolveWatch(context) ?: return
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
