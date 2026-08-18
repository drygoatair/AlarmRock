package org.snrkl.pebblealarm.timer

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.AlarmClock
import android.util.Log
import android.widget.Toast
import org.snrkl.pebblealarm.MainActivity
import org.snrkl.pebblealarm.R

/**
 * Entry point for the system's standard timer intents.
 *
 * Registered for ACTION_SET_TIMER, ACTION_SHOW_TIMERS and ACTION_DISMISS_TIMER so Alarm Rock
 * appears as a provider option when the system, Assistant, or the Index 01 core app fires one.
 * It has no UI of its own: it does the work, optionally opens the Timer tab, and finishes.
 *
 * Everything routes through [TimerRepository], never a side path — a timer created here is the
 * same object, in the same list, as one created by the FAB. That is deliberate: it is what keeps
 * a future watch/ring sync from having two divergent notions of a timer.
 */
class TimerIntentActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TimerRepository.load(applicationContext)

        when (intent?.action) {
            AlarmClock.ACTION_SET_TIMER     -> handleSetTimer()
            AlarmClock.ACTION_SHOW_TIMERS   -> openTimerTab()
            AlarmClock.ACTION_DISMISS_TIMER -> handleDismissTimer()
            else -> Log.w(TAG, "Unhandled action: ${intent?.action}")
        }
        finish()
    }

    private fun handleSetTimer() {
        val lengthSeconds = intent.getIntExtra(AlarmClock.EXTRA_LENGTH, 0)
        val message       = intent.getStringExtra(AlarmClock.EXTRA_MESSAGE)
        // Absent means "show the UI" per the API; only an explicit true suppresses it.
        val skipUi        = intent.getBooleanExtra(AlarmClock.EXTRA_SKIP_UI, false)

        when (val request = parseSetTimer(lengthSeconds, message)) {
            is SetTimerRequest.Invalid -> {
                Log.w(TAG, "Rejected SET_TIMER: ${request.reason}")
                // With SKIP_UI the caller expects no interaction, so stay silent; otherwise say why.
                if (!skipUi) {
                    Toast.makeText(this, R.string.timer_intent_bad_length, Toast.LENGTH_LONG).show()
                    openTimerTab()
                }
            }
            is SetTimerRequest.Valid -> {
                TimerRepository.add(
                    context = applicationContext,
                    durationMs = request.durationMs,
                    label = request.label,
                    autoStart = true
                )
                // The service is what actually makes this fire. Starting it is not optional under
                // SKIP_UI: with no Activity alive there is nothing else to run the countdown.
                TimerService.sync(applicationContext)
                Log.i(TAG, "Created timer of ${request.durationMs}ms (skipUi=$skipUi)")
                if (!skipUi) openTimerTab()
            }
        }
    }

    /**
     * ACTION_DISMISS_TIMER carries no timer identifier — the AlarmClock API has no such extra,
     * because it assumes one timer per app. With concurrent timers the behaviour is therefore
     * ours to define; the operator's decision is: dismiss everything currently firing, and do
     * nothing at all when nothing is firing. A merely-running timer is never cancelled this way.
     */
    private fun handleDismissTimer() {
        val firing = TimerRepository.firing().size
        if (firing == 0) {
            // No timer is cancelled — that is the agreed semantics. Any residual tone or
            // vibration is still silenced, since sound with no timer behind it is a bug, and
            // leaving it playing would give the user nothing to press.
            TimerService.stopAlerting(applicationContext)
            Log.i(TAG, "DISMISS_TIMER with nothing firing — no timer cancelled")
            return
        }
        TimerService.dismiss(applicationContext)
        Log.i(TAG, "DISMISS_TIMER dismissed $firing firing timer(s)")
    }

    private fun openTimerTab() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_TIMER)
        )
    }

    private companion object {
        const val TAG = "TimerIntentActivity"
    }
}
