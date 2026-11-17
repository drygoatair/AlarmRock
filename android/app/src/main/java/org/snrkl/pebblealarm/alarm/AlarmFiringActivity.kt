package org.snrkl.pebblealarm.alarm

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.snrkl.pebblealarm.data.AlarmIcons
import org.snrkl.pebblealarm.data.AlarmRepository
import org.snrkl.pebblealarm.databinding.ActivityAlarmFiringBinding
import java.lang.ref.WeakReference

class AlarmFiringActivity : AppCompatActivity() {

    companion object {
        private var current: WeakReference<AlarmFiringActivity>? = null

        /** Called by AlarmService when it processes dismiss or snooze, so the activity
         *  closes even if the user acted via the notification rather than the screen. */
        fun finishCurrent() {
            current?.get()?.finish()
            current = null
        }
    }

    private lateinit var binding: ActivityAlarmFiringBinding
    private var alarmId: Int = -1

    // Original set time (today), used to show the present time and the red delta.
    private var setHour: Int = -1
    private var setMinute: Int = -1
    private val clockHandler = Handler(Looper.getMainLooper())
    private val clockTick = object : Runnable {
        override fun run() {
            updateNowAndDelta()
            clockHandler.postDelayed(this, 10_000L)
        }
    }

    private fun updateNowAndDelta() {
        val now = java.util.Calendar.getInstance()
        binding.textFiringNow.text =
            "Now ${String.format("%02d:%02d", now.get(java.util.Calendar.HOUR_OF_DAY), now.get(java.util.Calendar.MINUTE))}"
        if (setHour < 0) { binding.textFiringDelta.visibility = View.GONE; return }
        val target = (now.clone() as java.util.Calendar).apply {
            set(java.util.Calendar.HOUR_OF_DAY, setHour)
            set(java.util.Calendar.MINUTE, setMinute)
            set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }
        val deltaMin = ((now.timeInMillis - target.timeInMillis) / 60_000L).toInt()
        if (deltaMin >= 1) {
            val h = deltaMin / 60; val m = deltaMin % 60
            binding.textFiringDelta.text = if (h > 0) "+${h}h ${m}m" else "+$m min"
            binding.textFiringDelta.visibility = View.VISIBLE
        } else {
            binding.textFiringDelta.visibility = View.GONE
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // The alarm can be snoozed or dismissed (e.g. from the watch) while this screen is still
        // being launched — AlarmService.finishCurrent() then finds nothing to close and the
        // screen would appear afterwards with no alarm behind it. Never show in that case.
        if (!AlarmService.isRinging) {
            finish()
            return
        }
        current = WeakReference(this)

        // Modern API (27+): tell the system this activity may show over the lock screen
        setShowWhenLocked(true)
        setTurnScreenOn(true)

        // Also set deprecated window flags — GrapheneOS needs these to reliably
        // dismiss the keyguard and keep the screen on once it's awake.
        @Suppress("DEPRECATION")
        window.addFlags(
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
            WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
            WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
        )

        binding = ActivityAlarmFiringBinding.inflate(layoutInflater)
        setContentView(binding.root)

        alarmId = intent.getIntExtra("alarm_id", -1)

        // Enable marquee scrolling for long labels
        binding.textFiringLabel.isSelected = true

        // Load alarm time and label from repository.
        // Display alarm's scheduled time (not current time — phone fires 25s early).
        if (alarmId != -1) {
            lifecycleScope.launch {
                val alarm = AlarmRepository(this@AlarmFiringActivity).getById(alarmId)
                if (alarm != null) {
                    binding.textFiringTime.text = String.format("%02d:%02d", alarm.hour, alarm.minute)
                    setHour = alarm.hour; setMinute = alarm.minute
                    updateNowAndDelta()
                    val emoji = AlarmIcons.forIndex(alarm.iconIndex).emoji
                    val label = alarm.label
                    binding.textFiringLabel.text = if (label.isBlank()) emoji else "$emoji  $label"
                }
            }
        }

        setupSwipePill()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        current = WeakReference(this)
        alarmId = intent.getIntExtra("alarm_id", -1)
        if (alarmId != -1) {
            lifecycleScope.launch {
                val alarm = AlarmRepository(this@AlarmFiringActivity).getById(alarmId)
                if (alarm != null) {
                    binding.textFiringTime.text = String.format("%02d:%02d", alarm.hour, alarm.minute)
                    setHour = alarm.hour; setMinute = alarm.minute
                    updateNowAndDelta()
                    val emoji = AlarmIcons.forIndex(alarm.iconIndex).emoji
                    binding.textFiringLabel.text = if (alarm.label.isBlank()) emoji else "$emoji  ${alarm.label}"
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!AlarmService.isRinging) {   // stopped while we were not in front — nothing to show
            finish()
            return
        }
        updateNowAndDelta()
        clockHandler.removeCallbacks(clockTick)
        clockHandler.postDelayed(clockTick, 10_000L)
    }

    override fun onPause() {
        clockHandler.removeCallbacks(clockTick)
        super.onPause()
    }

    override fun onDestroy() {
        clockHandler.removeCallbacks(clockTick)
        if (current?.get() === this) current = null
        super.onDestroy()
    }

    // -------------------------------------------------------------------------
    // Swipe pill
    // -------------------------------------------------------------------------

    @SuppressLint("ClickableViewAccessibility")
    private fun setupSwipePill() {
        val thumb        = binding.viewSwipeThumb
        val THRESHOLD    = 0.4f
        val EDGE_PAD_DP  = 8

        var touchStartX      = 0f
        var thumbStartTransX = 0f

        thumb.setOnTouchListener { v, event ->
            val pill      = v.parent as View
            val edgePx    = EDGE_PAD_DP * resources.displayMetrics.density
            val maxTravel = (pill.width - v.width) / 2f - edgePx

            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    touchStartX      = event.rawX
                    thumbStartTransX = thumb.translationX
                    thumb.animate().cancel()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val newTx = (thumbStartTransX + event.rawX - touchStartX)
                        .coerceIn(-maxTravel, maxTravel)
                    thumb.translationX = newTx
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val progress = thumb.translationX / maxTravel
                    when {
                        progress >  THRESHOLD -> dismiss()
                        progress < -THRESHOLD -> snooze()
                        else -> springBack(thumb)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun springBack(thumb: View) {
        thumb.animate()
            .translationX(0f)
            .setDuration(300)
            .setInterpolator(OvershootInterpolator(1.5f))
            .start()
    }

    // -------------------------------------------------------------------------

    private fun dismiss() {
        startService(Intent(this, AlarmService::class.java).apply {
            action = AlarmService.ACTION_DISMISS
        })
        finish()
    }

    private fun snooze() {
        startService(Intent(this, AlarmService::class.java).apply {
            action = AlarmService.ACTION_SNOOZE
            putExtra("alarm_id", alarmId)
        })
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        dismiss()
    }
}
