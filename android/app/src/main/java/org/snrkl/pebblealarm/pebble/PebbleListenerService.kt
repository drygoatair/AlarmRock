package org.snrkl.pebblealarm.pebble

import android.content.Intent
import android.util.Log
import io.rebble.pebblekit2.client.BasePebbleListenerService
import io.rebble.pebblekit2.client.DefaultPebbleInfoRetriever
import io.rebble.pebblekit2.common.model.PebbleDictionaryItem
import io.rebble.pebblekit2.common.model.ReceiveResult
import io.rebble.pebblekit2.common.model.WatchIdentifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.snrkl.pebblealarm.alarm.AlarmScheduler
import org.snrkl.pebblealarm.alarm.AlarmService
import org.snrkl.pebblealarm.data.AlarmRepository
import org.snrkl.pebblealarm.data.RepeatFrequency
import org.snrkl.pebblealarm.data.SyncStateRepository
import java.util.UUID

class PebbleListenerService : BasePebbleListenerService() {

    private val TAG = "PebbleListener"
    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    /** Timestamp of the last onAppOpened-triggered sync; used to suppress duplicate CMD_SYNC_REQUEST syncs. */
    @Volatile private var lastOnAppOpenedSyncMs = 0L

    override fun onCreate() {
        super.onCreate()
        // Proactively track connected watches via the Rebble ContentProvider flow.
        // This populates lastWatch as soon as the service starts — no need to wait
        // for the watch to send a message first.
        serviceScope.launch {
            DefaultPebbleInfoRetriever(applicationContext)
                .getConnectedWatches()
                .collect { watches ->
                    val first = watches.firstOrNull()
                    if (first != null) {
                        if (PebbleSender.lastWatch == null) {
                            Log.i(TAG, "Watch connected: ${first.name} (${first.platform})")
                        }
                        PebbleSender.lastWatch = first.id
                    } else {
                        if (PebbleSender.lastWatch != null) {
                            Log.i(TAG, "No watches connected — clearing lastWatch")
                        }
                        PebbleSender.lastWatch = null
                    }
                }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    override fun onAppOpened(watchappUUID: UUID, watch: WatchIdentifier) {
        if (watchappUUID != PebbleKeys.APP_UUID) return
        Log.i(TAG, "Pebble alarm app opened on watch — pushing alarm list immediately")
        PebbleSender.lastWatch = watch
        lastOnAppOpenedSyncMs = System.currentTimeMillis()
        serviceScope.launch {
            val alarms = AlarmRepository(applicationContext).getAll()
            PebbleSender.sendAlarmList(applicationContext, alarms, watch)
            // markSynced() is deferred until CMD_SYNC_ACK arrives in handleSyncAck()
        }
    }

    override fun onAppClosed(watchappUUID: UUID, watch: WatchIdentifier) {}

    override suspend fun onMessageReceived(
        watchappUUID: UUID,
        data: Map<UInt, PebbleDictionaryItem>,
        watch: WatchIdentifier
    ): ReceiveResult {
        if (watchappUUID != PebbleKeys.APP_UUID) return ReceiveResult.Unknown()

        // Track which watch is talking to us so pre-alert can route CMD_PRE_ALERT back.
        PebbleSender.lastWatch = watch

        val cmdItem = data[PebbleKeys.KEY_COMMAND]
        if (cmdItem !is PebbleDictionaryItem.Int32) return ReceiveResult.Nack

        return when (cmdItem.value) {
            PebbleKeys.CMD_SYNC_REQUEST -> handleSyncRequest(watch)
            PebbleKeys.CMD_SYNC_ACK     -> handleSyncAck()
            PebbleKeys.CMD_TOGGLE       -> handleToggle(data, watch)
            PebbleKeys.CMD_SNOOZE       -> handleSnooze(data)
            PebbleKeys.CMD_DISMISS      -> handleDismiss(data)
            PebbleKeys.CMD_SILENCE      -> handleSilence(data)
            else -> {
                Log.w(TAG, "Unknown command: ${cmdItem.value}")
                ReceiveResult.Nack
            }
        }
    }

    private suspend fun handleSyncRequest(watch: WatchIdentifier): ReceiveResult {
        // onAppOpened fires a sync immediately on app open; the watch also sends CMD_SYNC_REQUEST
        // at init — suppress the duplicate to avoid multiple wakeup_cancel_all() calls on the watch.
        if (System.currentTimeMillis() - lastOnAppOpenedSyncMs < 5_000L) {
            Log.i(TAG, "CMD_SYNC_REQUEST: suppressed — onAppOpened sync already in progress")
            return ReceiveResult.Ack
        }
        Log.i(TAG, "Sync requested by watch")
        val alarms = withContext(Dispatchers.IO) {
            AlarmRepository(applicationContext).getAll()
        }
        PebbleSender.sendAlarmList(applicationContext, alarms, watch)
        // markSynced() is deferred until CMD_SYNC_ACK arrives in handleSyncAck()
        return ReceiveResult.Ack
    }

    private fun handleSyncAck(): ReceiveResult {
        Log.i(TAG, "CMD_SYNC_ACK received — marking synced")
        SyncStateRepository.markSynced(applicationContext)
        return ReceiveResult.Ack
    }

    private suspend fun handleToggle(
        data: Map<UInt, PebbleDictionaryItem>,
        watch: WatchIdentifier
    ): ReceiveResult {
        val indexItem = data[PebbleKeys.KEY_ALARM_INDEX]
        if (indexItem !is PebbleDictionaryItem.Int32) return ReceiveResult.Nack
        val index = indexItem.value

        return withContext(Dispatchers.IO) {
            val repo = AlarmRepository(applicationContext)
            val alarms = repo.getAll()
            val alarm = alarms.getOrNull(index) ?: return@withContext ReceiveResult.Nack

            val newEnabled = !alarm.enabled
            repo.setEnabled(alarm.id, newEnabled)

            val updated = alarm.copy(enabled = newEnabled)
            AlarmScheduler.schedule(applicationContext, updated)

            PebbleSender.sendToggleAck(applicationContext, index, newEnabled, watch)
            Log.i(TAG, "Toggled alarm[$index] '${alarm.label}' → enabled=$newEnabled")
            ReceiveResult.Ack
        }
    }

    private suspend fun handleSnooze(data: Map<UInt, PebbleDictionaryItem>): ReceiveResult {
        val indexItem = data[PebbleKeys.KEY_ALARM_INDEX]
        if (indexItem !is PebbleDictionaryItem.Int32) return ReceiveResult.Nack
        val index = indexItem.value
        Log.i(TAG, "Snooze requested by watch for alarm[$index]")

        return withContext(Dispatchers.IO) {
            val repo = AlarmRepository(applicationContext)
            val alarm = repo.getAll().getOrNull(index)
                ?: return@withContext ReceiveResult.Nack
            // Re-arm a self-disabled Once alarm so the snoozed re-fire isn't blocked.
            repo.setEnabled(alarm.id, true)
            AlarmScheduler.snooze(applicationContext, alarm)
            // Stop AlarmService if it's already ringing (alarm may have fired before pre-alert)
            applicationContext.startService(
                Intent(applicationContext, AlarmService::class.java).apply {
                    action = AlarmService.ACTION_DISMISS
                }
            )
            Log.i(TAG, "Snoozed alarm[$index] '${alarm.label}' for 9 min")
            ReceiveResult.Ack
        }
    }

    private suspend fun handleSilence(data: Map<UInt, PebbleDictionaryItem>): ReceiveResult {
        val indexItem = data[PebbleKeys.KEY_ALARM_INDEX]
        if (indexItem !is PebbleDictionaryItem.Int32) return ReceiveResult.Nack
        val index = indexItem.value
        Log.i(TAG, "Silence requested by watch for alarm[$index]")

        return withContext(Dispatchers.IO) {
            val repo = AlarmRepository(applicationContext)
            val alarm = repo.getAll().getOrNull(index)
                ?: return@withContext ReceiveResult.Nack
            if (!alarm.watchCanStop) {
                Log.i(TAG, "Silence ignored for alarm[$index] '${alarm.label}' — watch may only snooze")
                return@withContext ReceiveResult.Ack
            }
            // Cancel this firing so the phone does not ring
            AlarmScheduler.cancel(applicationContext, alarm)
            // A silenced Once alarm is spent, exactly as if it had fired: disable it so the
            // list shows it off and a reboot / app start (scheduleAll) does not re-arm it.
            // The watch does the same locally when SELECT is pressed.
            if (alarm.repeatFrequency == RepeatFrequency.ONCE) {
                repo.setEnabled(alarm.id, false)
            }
            // Reschedule strictly skipping today — avoids re-firing 25 s later if alarm time
            // is still in the future when SELECT is pressed at T-1min
            AlarmScheduler.scheduleSkippingToday(applicationContext, alarm)
            applicationContext.startService(
                Intent(applicationContext, AlarmService::class.java).apply {
                    action = AlarmService.ACTION_DISMISS
                }
            )
            Log.i(TAG, "Silenced alarm[$index] '${alarm.label}' — skipping today, rescheduled for next occurrence")
            ReceiveResult.Ack
        }
    }

    private suspend fun handleDismiss(data: Map<UInt, PebbleDictionaryItem>): ReceiveResult {
        val indexItem = data[PebbleKeys.KEY_ALARM_INDEX]
        if (indexItem !is PebbleDictionaryItem.Int32) return ReceiveResult.Nack
        val index = indexItem.value
        Log.i(TAG, "Dismiss (DOWN) from watch for alarm[$index] — phone alarm left in place")

        val alarm = withContext(Dispatchers.IO) { AlarmRepository(applicationContext).getAll().getOrNull(index) }
        if (alarm != null && !alarm.watchCanStop) {
            Log.i(TAG, "Dismiss ignored for alarm[$index] '${alarm.label}' — watch may only snooze")
            return ReceiveResult.Ack
        }

        // DOWN = user acknowledged the pre-alert vibration; the pending phone alarm
        // fires as planned.  We only stop AlarmService here in case it already started
        // (race: phone fired in the 35 s window before DOWN arrived).
        // AlarmReceiver.fireAlarm() handles rescheduling when the alarm fires normally.
        applicationContext.startService(
            Intent(applicationContext, AlarmService::class.java).apply {
                action = AlarmService.ACTION_DISMISS
            }
        )
        return ReceiveResult.Ack
    }
}
