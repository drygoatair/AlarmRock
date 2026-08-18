package org.snrkl.pebblealarm.clock

import android.content.Context
import org.json.JSONArray
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The user's chosen world clocks, in display order.
 *
 * Stores only IANA zone ids — never a cached offset. Offsets change (DST), so anything cached
 * would be wrong for part of the year; the display recomputes from the zone at render time.
 *
 * Same shape as AlarmStore/TimerStore: SharedPreferences + hand-rolled org.json, no Room.
 */
object WorldClockStore {

    private const val PREFS      = "pebble_world_clocks"
    private const val KEY        = "zone_ids"
    /** Set once the user drags a row, after which their arrangement is left alone. */
    private const val KEY_MANUAL = "manually_ordered"

    private val _zones = MutableStateFlow<List<String>>(emptyList())
    val zones: StateFlow<List<String>> = _zones.asStateFlow()

    /** True while the list is in GMT-offset order; false once the user has dragged a row. */
    private val _sortedByOffset = MutableStateFlow(true)
    val sortedByOffset: StateFlow<Boolean> = _sortedByOffset.asStateFlow()

    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        reload(context)
    }

    fun reload(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val json = prefs.getString(KEY, null)
        val list = if (json == null) emptyList() else try {
            val arr = JSONArray(json)
            (0 until arr.length()).map { arr.getString(it) }
        } catch (_: Exception) {
            emptyList()
        }
        // GMT-offset order is the default presentation, applied on every load so a list built
        // before this existed is tidied up too. Once the user drags a row we stop interfering.
        val manual = prefs.getBoolean(KEY_MANUAL, false)
        _zones.value = if (manual) list else sortedByOffset(list)
        _sortedByOffset.value = !manual
        loaded = true
    }

    /**
     * Add a city, inserted so the list stays ordered by UTC offset.
     *
     * Offset order is the useful default for a world clock — it reads west-to-east and puts
     * neighbouring zones together — but the order is stored explicitly rather than sorted on
     * every render, so a user's manual re-ordering survives (see [move]).
     */
    fun add(context: Context, zoneId: String) {
        if (zoneId in _zones.value) return          // adding the same city twice is meaningless
        val appended = _zones.value + zoneId
        // Respect a manual arrangement: a new city goes on the end rather than being sorted into
        // the middle of an order the user set deliberately.
        commit(context, if (isManual(context)) appended else sortedByOffset(appended))
    }

    /**
     * Re-order by drag. Marks the list as manually arranged, so later loads and additions stop
     * re-sorting it — a drag the app silently undoes is worse than no drag at all.
     */
    fun move(context: Context, from: Int, to: Int) {
        val list = _zones.value.toMutableList()
        if (from !in list.indices || to !in list.indices) return
        list.add(to, list.removeAt(from))
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_MANUAL, true).apply()
        _sortedByOffset.value = false
        commit(context, list)
    }

    /** Restore GMT-offset order, discarding any manual arrangement. */
    fun sortByOffset(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_MANUAL, false).apply()
        _sortedByOffset.value = true
        commit(context, sortedByOffset(_zones.value))
    }

    private fun isManual(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_MANUAL, false)

    private fun sortedByOffset(list: List<String>): List<String> {
        val now = java.time.Instant.now()
        return list.sortedWith(
            compareBy(
                { runCatching { java.time.ZoneId.of(it).rules.getOffset(now).totalSeconds }
                    .getOrDefault(0) },
                { zoneDisplayName(it) }
            )
        )
    }

    fun remove(context: Context, zoneId: String) {
        commit(context, _zones.value.filterNot { it == zoneId })
    }

    private fun commit(context: Context, list: List<String>) {
        _zones.value = list
        val arr = JSONArray()
        list.forEach { arr.put(it) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, arr.toString()).apply()
    }
}
