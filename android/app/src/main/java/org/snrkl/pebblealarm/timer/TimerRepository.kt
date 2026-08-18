package org.snrkl.pebblealarm.timer

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * The single source of truth for timers.
 *
 * Deliberately independent of the Timer tab's UI: the tab, the foreground service and (later) the
 * AlarmClock intent handlers all mutate timers through here, so a timer created by Index 01 with
 * EXTRA_SKIP_UI is the same kind of object, in the same list, as one created by the FAB. That is
 * also the seam a future watch/ring sync would attach to — no sync is implemented now, but
 * nothing here assumes the phone is the only writer.
 *
 * Timers are never decremented in storage; a running timer is an end instant on the monotonic
 * elapsedRealtime timeline. Nothing has to tick for the remaining time to stay correct.
 */
object TimerRepository {

    private val _timers = MutableStateFlow<List<Timer>>(emptyList())
    val timers: StateFlow<List<Timer>> = _timers.asStateFlow()

    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        _timers.value = TimerStore.load(context)
        loaded = true
    }

    /** Force a re-read; used after an external process may have written the store. */
    fun reload(context: Context) {
        _timers.value = TimerStore.load(context)
        loaded = true
    }

    private fun commit(context: Context, list: List<Timer>) {
        _timers.value = list
        TimerStore.save(context, list)
    }

    fun get(id: String): Timer? = _timers.value.find { it.id == id }

    /**
     * Create a timer. [autoStart] is what an intent-created timer wants (fire and forget); the UI
     * uses it too so a new timer starts counting immediately, matching the reference design.
     */
    fun add(
        context: Context,
        durationMs: Long,
        label: String = "",
        autoStart: Boolean = true,
        colourIndex: Int = 0,
        ringtoneUri: String = "",
        iconIndex: Int = 0
    ): Timer {
        val now = SystemClock.elapsedRealtime()
        val timer = Timer(
            id = UUID.randomUUID().toString(),
            label = label,
            durationMs = durationMs,
            state = if (autoStart) TimerState.RUNNING else TimerState.PAUSED,
            endsAtElapsed = if (autoStart) now + durationMs else 0L,
            remainingMs = durationMs,
            colourIndex = colourIndex,
            createdAt = System.currentTimeMillis(),
            ringtoneUri = ringtoneUri,
            iconIndex = iconIndex
        )
        commit(context, _timers.value + timer)
        return timer
    }

    fun pause(context: Context, id: String) = mutate(context, id) { t ->
        if (t.state != TimerState.RUNNING) t
        else t.copy(
            state = TimerState.PAUSED,
            remainingMs = t.remainingAt(SystemClock.elapsedRealtime()),
            endsAtElapsed = 0L
        )
    }

    fun resume(context: Context, id: String) = mutate(context, id) { t ->
        if (t.state == TimerState.RUNNING) t
        else t.copy(
            state = TimerState.RUNNING,
            endsAtElapsed = SystemClock.elapsedRealtime() + t.remainingMs.coerceAtLeast(0L)
        )
    }

    fun toggle(context: Context, id: String) {
        val t = get(id) ?: return
        if (t.state == TimerState.RUNNING) pause(context, id) else resume(context, id)
    }

    /** Back to full duration, stopped. */
    fun reset(context: Context, id: String) = mutate(context, id) { t ->
        t.copy(state = TimerState.PAUSED, remainingMs = t.durationMs, endsAtElapsed = 0L)
    }

    /**
     * Extend a timer. A running timer's end instant moves out; a paused or already-expired one
     * gains remaining time — an expired timer becomes runnable again, which is what "+1:00" on a
     * timer that just went off should mean.
     */
    fun addTime(context: Context, id: String, deltaMs: Long) = mutate(context, id) { t ->
        when (t.state) {
            TimerState.RUNNING -> t.copy(
                endsAtElapsed = t.endsAtElapsed + deltaMs,
                durationMs = t.durationMs + deltaMs
            )
            else -> t.copy(
                state = TimerState.PAUSED,
                remainingMs = t.remainingAt(SystemClock.elapsedRealtime()) + deltaMs,
                durationMs = t.durationMs + deltaMs
            )
        }
    }

    /**
     * Edit a timer's duration, label and icon.
     *
     * Changing the duration resets the countdown — a timer that kept a stale remaining time after
     * its length changed would be showing a number that means nothing.
     */
    fun edit(context: Context, id: String, durationMs: Long, label: String, iconIndex: Int) =
        mutate(context, id) { t ->
            val durationChanged = durationMs != t.durationMs
            t.copy(
                durationMs = durationMs,
                label = label,
                iconIndex = iconIndex,
                state = if (durationChanged) TimerState.PAUSED else t.state,
                remainingMs = if (durationChanged) durationMs else t.remainingMs,
                endsAtElapsed = if (durationChanged) 0L else t.endsAtElapsed
            )
        }

    /** Change one timer's alert tone; empty restores "use the app default". */
    fun setRingtone(context: Context, id: String, uri: String) = mutate(context, id) { t ->
        t.copy(ringtoneUri = uri)
    }

    fun markExpired(context: Context, id: String) = mutate(context, id) { t ->
        t.copy(state = TimerState.EXPIRED, remainingMs = 0L, endsAtElapsed = 0L)
    }

    fun remove(context: Context, id: String) {
        commit(context, _timers.value.filterNot { it.id == id })
    }

    /** Every timer currently ringing — the set ACTION_DISMISS_TIMER acts on. */
    fun firing(): List<Timer> = _timers.value.filter { it.state == TimerState.EXPIRED }

    /**
     * Dismiss all currently-firing timers, returning how many were dismissed.
     *
     * Dismissing RESETS a timer to its full duration rather than removing it: a timer is a thing
     * the user set up and will very likely run again, so silencing it must not destroy it.
     * Deleting is a deliberate human action (swipe), never a side effect of an alert ending.
     *
     * Operator-decided semantics for ACTION_DISMISS_TIMER: the intent carries no timer identifier
     * (the AlarmClock API assumes one timer per app), so with several concurrent timers "stop the
     * timer" acts on everything actually ringing, and is a no-op when nothing is. A merely-running
     * timer is never touched this way.
     */
    fun dismissFiring(context: Context): Int {
        val firing = firing()
        if (firing.isEmpty()) return 0
        commit(context, _timers.value.map {
            if (it.state == TimerState.EXPIRED)
                it.copy(state = TimerState.PAUSED, remainingMs = it.durationMs, endsAtElapsed = 0L)
            else it
        })
        return firing.size
    }

    /**
     * The tone to sound for the current alert.
     *
     * With several timers expiring together the earliest one wins (operator decision), so the
     * alert is deterministic rather than depending on list order. Empty means the app default.
     */
    fun firingRingtoneUri(context: Context): String =
        chooseFiringTone(firing(), TimerSettings.defaultRingtoneUri(context))

    /** The soonest end instant among running timers, or null when nothing is counting down. */
    fun nextExpiryElapsed(): Long? =
        _timers.value.filter { it.state == TimerState.RUNNING }.minOfOrNull { it.endsAtElapsed }

    private inline fun mutate(context: Context, id: String, transform: (Timer) -> Timer) {
        val list = _timers.value.map { if (it.id == id) transform(it) else it }
        commit(context, list)
    }
}
