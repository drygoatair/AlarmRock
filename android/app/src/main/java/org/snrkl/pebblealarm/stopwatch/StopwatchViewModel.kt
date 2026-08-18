package org.snrkl.pebblealarm.stopwatch

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where a split sits against the others; drives the highlight colour. */
enum class LapRank { NONE, FASTEST, SLOWEST }

/**
 * One recorded split: [index] is 1-based, [total] is elapsed at the moment it was taken.
 *
 * [rank] is carried on the row rather than derived at bind time. Fastest/slowest are properties of
 * the WHOLE list, so a new split can change the standing of an older row — and with the rank held
 * outside the data, DiffUtil saw no change in that older row and never rebound it, leaving stale
 * colours (a lap that was briefly slowest stayed red forever, and the real fastest never turned
 * green). Putting it in the row makes the change visible to the diff.
 */
data class Lap(
    val index: Int,
    val split: Long,
    val total: Long,
    val rank: LapRank = LapRank.NONE
)

/**
 * Stopwatch state.
 *
 * Scoped to the activity, so switching to another tab and back does not disturb a running
 * stopwatch. The elapsed time is derived from monotonic anchors rather than accumulated from
 * UI ticks: [SystemClock.elapsedRealtime] is immune to wall-clock changes (timezone, NTP, the
 * user editing the clock) and stays correct no matter how irregularly the UI redraws.
 *
 * The view layer drives its own redraw cadence and asks for [elapsedMs] on demand; nothing here
 * ticks, so a backgrounded stopwatch costs nothing.
 */
class StopwatchViewModel : ViewModel() {

    /** elapsedRealtime at which the current run began; only meaningful while running. */
    private var startedAt = 0L

    /** Elapsed time banked by previous runs, i.e. everything before the current start. */
    private var accumulated = 0L

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _laps = MutableStateFlow<List<Lap>>(emptyList())
    val laps: StateFlow<List<Lap>> = _laps.asStateFlow()

    /** True once the stopwatch has been started at all — used to enable Reset/Lap. */
    val started: Boolean get() = _running.value || accumulated > 0L

    /** Total elapsed milliseconds, live. */
    fun elapsedMs(): Long =
        accumulated + if (_running.value) SystemClock.elapsedRealtime() - startedAt else 0L

    fun startOrPause() {
        if (_running.value) {
            accumulated = elapsedMs()
            _running.value = false
        } else {
            startedAt = SystemClock.elapsedRealtime()
            _running.value = true
        }
    }

    fun reset() {
        _running.value = false
        startedAt = 0L
        accumulated = 0L
        _laps.value = emptyList()
    }

    /**
     * Record a lap at the current elapsed time. The split is measured from the previous lap, so
     * the first lap's split equals its total. No-op when the stopwatch has never been started —
     * a lap on a zeroed stopwatch is meaningless.
     */
    fun lap() {
        if (!started) return
        val total = elapsedMs()
        val previousTotal = _laps.value.firstOrNull()?.total ?: 0L
        // Newest first, matching the reference design's top-down reading order.
        _laps.value = listOf(
            Lap(index = _laps.value.size + 1, split = total - previousTotal, total = total)
        ) + _laps.value
    }

}
