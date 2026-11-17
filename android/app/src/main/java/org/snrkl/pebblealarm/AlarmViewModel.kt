package org.snrkl.pebblealarm

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import org.snrkl.pebblealarm.alarm.AlarmScheduler
import org.snrkl.pebblealarm.data.Alarm
import org.snrkl.pebblealarm.data.AlarmRepository
import org.snrkl.pebblealarm.data.AlarmStore
import org.snrkl.pebblealarm.data.SyncStateRepository
import org.snrkl.pebblealarm.pebble.PebbleSender

class AlarmViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = AlarmRepository(app)
    val alarms: StateFlow<List<Alarm>> = AlarmRepository.alarms
    val unsyncedChanges: StateFlow<Boolean> = SyncStateRepository.unsynced

    private var syncDebounceJob: Job? = null

    /** Emits trigger time millis after a successful save/toggle, for snackbar feedback. */
    private val _scheduledAt = MutableSharedFlow<Long>(extraBufferCapacity = 1)
    val scheduledAt = _scheduledAt.asSharedFlow()

    /** Emits the id of a newly inserted alarm so the UI can scroll to and expand it. */
    private val _newAlarmId = MutableSharedFlow<Int>(extraBufferCapacity = 1)
    val newAlarmId = _newAlarmId.asSharedFlow()

    /** Emits a human-readable sync status message for snackbar display. */
    private val _syncStatus = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val syncStatus = _syncStatus.asSharedFlow()

    /**
     * Emits true once on first launch after an APK upgrade, so MainActivity can show the
     * "open watch app" prompt and attempt to launch it automatically.
     */
    private val _upgradeDetected = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val upgradeDetected = _upgradeDetected.asSharedFlow()

    init {
        viewModelScope.launch {
            repo.load()
            SyncStateRepository.init(getApplication())
            // scheduleAll() is called inside checkForUpgrade() on upgrade/first-install only.
            // BOOT reschedule is handled by AlarmReceiver.rescheduleAll().
            // Do NOT call scheduleAll() unconditionally here: it runs on every app open and
            // can set alarm trigger times in the past (T-25s) if opened in the narrow
            // pre-alarm window, causing AlarmManager to fire immediately and re-schedule the
            // alarm for the wrong day.
            checkForUpgrade()
            // Retry sync if changes were made before the last session ended
            if (SyncStateRepository.unsynced.value) pushToWatch()
        }
    }

    fun addAlarm(alarm: Alarm) = viewModelScope.launch {
        val id = repo.insert(alarm)
        val triggerAt = AlarmScheduler.schedule(getApplication(), alarm.copy(id = id))
        if (triggerAt != null) _scheduledAt.tryEmit(triggerAt)
        _newAlarmId.tryEmit(id)
        SyncStateRepository.markUnsynced(getApplication())
        debouncedPushToWatch()
    }

    fun updateAlarm(alarm: Alarm) = viewModelScope.launch {
        // Re-enable on edit: if the user changed any field other than `enabled` on a
        // disabled alarm, re-arm it (editing a switched-off alarm means you want it back).
        // The enable/disable toggle itself is exempt — when only `enabled` differs we
        // respect the user's choice and leave it off.
        val existing = repo.getById(alarm.id)
        val toSave = if (existing != null && !alarm.enabled &&
                         existing.copy(enabled = alarm.enabled) != alarm) {
            alarm.copy(enabled = true)
        } else {
            alarm
        }
        repo.update(toSave)
        val triggerAt = AlarmScheduler.schedule(getApplication(), toSave)
        if (triggerAt != null) _scheduledAt.tryEmit(triggerAt)
        SyncStateRepository.markUnsynced(getApplication())
        debouncedPushToWatch()
    }

    fun deleteAlarm(alarm: Alarm) = viewModelScope.launch {
        repo.delete(alarm)
        AlarmScheduler.cancel(getApplication(), alarm)
        SyncStateRepository.markUnsynced(getApplication())
        debouncedPushToWatch()
    }

    fun duplicateAlarm(alarm: Alarm) = viewModelScope.launch {
        val copy = alarm.copy(
            id = 0,
            label = if (alarm.label.isBlank()) "" else "${alarm.label} (copy)"
        )
        val id = repo.insert(copy)
        AlarmScheduler.schedule(getApplication(), copy.copy(id = id))
        SyncStateRepository.markUnsynced(getApplication())
        debouncedPushToWatch()
    }

    fun toggleAlarm(alarm: Alarm) = viewModelScope.launch {
        val newEnabled = !alarm.enabled
        repo.setEnabled(alarm.id, newEnabled)
        AlarmScheduler.schedule(getApplication(), alarm.copy(enabled = newEnabled))
        SyncStateRepository.markUnsynced(getApplication())
        debouncedPushToWatch()
    }

    /** Manual sync triggered by the user — reports result via syncStatus. */
    fun syncNow() = viewModelScope.launch {
        val watch = PebbleSender.lastWatch
        if (watch == null) {
            _syncStatus.tryEmit("Watch not connected — open the app on your Pebble first")
            return@launch
        }
        val sent = PebbleSender.sendAlarmList(getApplication(), AlarmRepository.alarms.value, watch)
        _syncStatus.tryEmit(
            if (sent) "Synced ${AlarmRepository.alarms.value.size} alarm(s) to watch"
            else "Sync failed — open Alarm Rock on your Pebble and try again"
        )
    }

    // -------------------------------------------------------------------------
    // Backup export / import
    // -------------------------------------------------------------------------

    /** JSON backup of the current alarm list, for writing to a user-chosen file. */
    fun buildExportJson(): String = AlarmStore.exportToJson(AlarmRepository.alarms.value)

    /** Number of alarms currently held (used to phrase the import confirmation). */
    fun alarmCount(): Int = AlarmRepository.alarms.value.size

    /**
     * Replace all alarms with an imported set: cancel the outgoing schedules, persist the
     * imported list, reschedule, and re-sync the watch. Outcome is reported via syncStatus.
     */
    fun importAlarms(json: String) = viewModelScope.launch {
        val imported = try {
            AlarmStore.parseImport(json)
        } catch (e: Exception) {
            _syncStatus.tryEmit("Import failed: ${e.message ?: "invalid file"}")
            return@launch
        }
        val app: Application = getApplication()
        AlarmRepository.alarms.value.forEach { AlarmScheduler.cancel(app, it) }
        repo.replaceAll(imported)
        AlarmScheduler.scheduleAll(app, AlarmRepository.alarms.value)
        SyncStateRepository.markUnsynced(app)
        _syncStatus.tryEmit("Imported ${imported.size} alarm(s)")
        pushToWatch()
    }

    /** Attempt to launch the watch app (called from toolbar button or after upgrade prompt). */
    fun launchWatchApp() = viewModelScope.launch {
        val launched = PebbleSender.launchWatchApp(getApplication())
        _syncStatus.tryEmit(
            if (launched) "Opening Alarm Rock on watch…"
            else "Watch not connected — open Alarm Rock on your Pebble manually"
        )
    }

    // -------------------------------------------------------------------------

    /**
     * Compare stored versionCode to current build. On upgrade, persist the new code
     * and fire upgradeDetected so the UI can show the watch-sync prompt.
     */
    private fun checkForUpgrade() {
        val app: Application = getApplication()
        val prefs = app.getSharedPreferences("app_meta", Context.MODE_PRIVATE)
        val storedVersion = prefs.getInt("version_code", -1)
        val currentVersion = BuildConfig.VERSION_CODE

        if (storedVersion != -1 && storedVersion < currentVersion) {
            // Genuine upgrade — AlarmManager pending intents are wiped on APK reinstall,
            // so we must re-register them now.
            prefs.edit().putInt("version_code", currentVersion).apply()
            AlarmScheduler.scheduleAll(app, AlarmRepository.alarms.value)
            _upgradeDetected.tryEmit(Unit)
        } else if (storedVersion == -1) {
            // First install — schedule all alarms for the first time.
            prefs.edit().putInt("version_code", currentVersion).apply()
            AlarmScheduler.scheduleAll(app, AlarmRepository.alarms.value)
        }
        // storedVersion == currentVersion: same version, no-op — pending intents still valid.
    }

    /**
     * Debounced push: cancels any pending sync and schedules a new one 800 ms out.
     * Rapid edits (e.g. toggling multiple days in the alarm editor) collapse into a
     * single sync fired once the user pauses.
     */
    private fun debouncedPushToWatch() {
        syncDebounceJob?.cancel()
        syncDebounceJob = viewModelScope.launch {
            delay(800L)
            pushToWatch()
        }
    }

    /**
     * Push current alarm list to watch.
     * If the watch is not connected or the send fails, attempts to launch the watch app
     * so it connects and triggers a sync via CMD_SYNC_REQUEST.
     * The unsynced flag is only cleared when the watch responds with CMD_SYNC_ACK.
     */
    private suspend fun pushToWatch() {
        val watch = PebbleSender.lastWatch
        if (watch == null) {
            if (!PebbleSender.launchWatchApp(getApplication())) {
                _syncStatus.tryEmit("Watch not connected — open Alarm Rock on your Pebble to sync")
            }
            return
        }
        val sent = PebbleSender.sendAlarmList(getApplication(), AlarmRepository.alarms.value, watch)
        // markSynced() is deferred until CMD_SYNC_ACK arrives in PebbleListenerService.handleSyncAck()
        if (!sent) {
            if (!PebbleSender.launchWatchApp(getApplication())) {
                _syncStatus.tryEmit("Sync failed — open Alarm Rock on your Pebble to retry")
            }
        }
    }
}
