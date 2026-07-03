package org.snrkl.pebblealarm.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Tracks whether there are alarm changes that have not yet been confirmed by the watch.
 * Persisted across process death so a kill between edit and sync doesn't lose the flag.
 * Cleared only when the watch sends CMD_SYNC_ACK.
 */
object SyncStateRepository {

    private const val PREFS       = "sync_state"
    private const val KEY_UNSYNCED = "unsynced_changes"

    private val _unsynced = MutableStateFlow(false)
    val unsynced: StateFlow<Boolean> = _unsynced.asStateFlow()

    /** Call once on app startup to restore persisted state into the StateFlow. */
    fun init(context: Context) {
        _unsynced.value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_UNSYNCED, false)
    }

    fun markUnsynced(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_UNSYNCED, true).apply()
        _unsynced.value = true
    }

    fun markSynced(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_UNSYNCED, false).apply()
        _unsynced.value = false
    }
}
