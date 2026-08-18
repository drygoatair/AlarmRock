package org.snrkl.pebblealarm.timer

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import org.snrkl.pebblealarm.databinding.ActivityTimerFiringBinding

/**
 * Full-screen alert shown when a timer goes off.
 *
 * A notification alone is not enough: with the screen off or locked the user gets a sound they
 * cannot see the source of, and nothing to press. This mirrors the alarm side's AlarmFiringActivity
 * — it shows over the keyguard and turns the screen on — so a firing timer is as answerable as a
 * firing alarm.
 *
 * It holds no timing state; the tone and vibration belong to [TimerService], which is also what
 * silences them. Closing this screen without dismissing therefore leaves the timer still firing,
 * which is deliberate: the notification remains, so the alert is never lost by accident.
 */
class TimerFiringActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTimerFiringBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        @Suppress("DEPRECATION")
        window.addFlags(
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
            WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
            WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
        )

        binding = ActivityTimerFiringBinding.inflate(layoutInflater)
        setContentView(binding.root)

        TimerRepository.load(applicationContext)
        render()

        binding.btnDismiss.setOnClickListener {
            // Silences and resets the firing timers; they stay in the list, ready to run again.
            TimerService.dismiss(applicationContext)
            TimerService.sync(applicationContext)
            finish()
        }

        binding.btnAddMinute.setOnClickListener {
            // Silence first, then give the timer another minute — this is "not yet", not "stop".
            TimerService.dismiss(applicationContext)
            TimerRepository.firing().forEach {
                TimerRepository.addTime(applicationContext, it.id, 60_000L)
                TimerRepository.resume(applicationContext, it.id)
            }
            TimerService.sync(applicationContext)
            finish()
        }
    }

    private fun render() {
        val firing = TimerRepository.firing()
        binding.firingLabel.text = when {
            firing.isEmpty()   -> ""
            firing.size == 1   -> firing.first().label.ifBlank {
                                      defaultTimerLabel(firing.first().durationMs)
                                  }
            // Several can expire together; naming one of them would be arbitrary.
            else               -> getString(
                                      org.snrkl.pebblealarm.R.string.timer_firing_multiple,
                                      firing.size
                                  )
        }
    }

    /** Nothing to dismiss means nothing to show. */
    override fun onResume() {
        super.onResume()
        TimerRepository.reload(applicationContext)
        if (TimerRepository.firing().isEmpty()) finish() else render()
    }
}
