package org.snrkl.pebblealarm.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

class AlarmRepository(private val context: Context) {

    companion object {
        // Shared across all instances so that PebbleListenerService and ViewModel
        // observe the same flow — watch-side toggles update the UI without a reload.
        private val _alarms = MutableStateFlow<List<Alarm>>(emptyList())
        val alarms: StateFlow<List<Alarm>> = _alarms.asStateFlow()
    }

    suspend fun load() = withContext(Dispatchers.IO) {
        _alarms.value = AlarmStore.load(context).byTime()
    }

    suspend fun getAll(): List<Alarm> = withContext(Dispatchers.IO) {
        AlarmStore.load(context).byTime()
    }

    suspend fun getById(id: Int): Alarm? = getAll().find { it.id == id }

    /** Replace the entire alarm list (used by import/restore), preserving imported ids. */
    suspend fun replaceAll(alarms: List<Alarm>) = withContext(Dispatchers.IO) {
        AlarmStore.save(context, alarms)
        _alarms.value = alarms.byTime()
    }

    suspend fun insert(alarm: Alarm): Int = withContext(Dispatchers.IO) {
        val list = AlarmStore.load(context).toMutableList()
        val newId = (list.maxOfOrNull { it.id } ?: 0) + 1
        val toSave = alarm.copy(id = newId)
        list.add(toSave)
        AlarmStore.save(context, list)
        _alarms.value = list.byTime()
        newId
    }

    suspend fun update(alarm: Alarm) = withContext(Dispatchers.IO) {
        val list = AlarmStore.load(context).map { if (it.id == alarm.id) alarm else it }
        AlarmStore.save(context, list)
        _alarms.value = list.byTime()
    }

    suspend fun delete(alarm: Alarm) = withContext(Dispatchers.IO) {
        val list = AlarmStore.load(context).filter { it.id != alarm.id }
        AlarmStore.save(context, list)
        _alarms.value = list.byTime()
    }

    suspend fun setEnabled(id: Int, enabled: Boolean) = withContext(Dispatchers.IO) {
        val list = AlarmStore.load(context).map { if (it.id == id) it.copy(enabled = enabled) else it }
        AlarmStore.save(context, list)
        _alarms.value = list.byTime()
    }

    private fun List<Alarm>.byTime() = sortedBy { it.hour * 60 + it.minute }
}
