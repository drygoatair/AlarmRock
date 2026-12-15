package org.snrkl.pebblealarm.timer

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import org.snrkl.pebblealarm.App
import org.snrkl.pebblealarm.MainActivity
import org.snrkl.pebblealarm.R
import org.snrkl.pebblealarm.alarm.AlarmAudioFocus

/**
 * Keeps timers running and rings them when they expire.
 *
 * This exists because a timer must work with no Activity alive — most sharply for
 * AlarmClock.EXTRA_SKIP_UI, where Index 01 (or Assistant) asks for a timer and no UI is ever
 * shown. If countdown state lived in the Timer tab, such a timer would silently never fire, which
 * is the worst possible failure mode.
 *
 * The service does not tick. It reads the soonest expiry from [TimerRepository] and books one
 * exact AlarmManager alarm on the ELAPSED_REALTIME_WAKEUP timeline — the same monotonic clock the
 * timers themselves use, so a wall-clock change cannot make a timer fire early or late. Every
 * mutation calls [sync], which re-books that single alarm.
 */
class TimerService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Satisfy the foreground-service contract IMMEDIATELY, before any work.
        //
        // The system allows ~5s between startForegroundService() and startForeground() and kills
        // the process with ForegroundServiceDidNotStartInTimeException otherwise. The previous
        // order could miss it two ways: the "nothing to do" branch returned without ever calling
        // startForeground, and the repository's disk read ran first, so a cold or loaded process
        // could blow the deadline. Both were observed as crashes on device.
        startForeground(NOTIF_ID, placeholderNotification())

        TimerRepository.load(applicationContext)

        when (intent?.action) {
            ACTION_EXPIRE  -> handleExpiry()
            ACTION_DISMISS -> handleDismiss()
        }

        val running = TimerRepository.timers.value.count { it.state == TimerState.RUNNING }
        val firing  = TimerRepository.firing()

        if (running == 0 && firing.isEmpty()) {
            stopAlerting(applicationContext)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        // Alert before the remaining IPC, so nothing sits between the timer expiring and the user
        // hearing it.
        if (firing.isNotEmpty()) startRinging()

        // Whether we can launch the alert ourselves decides how it is surfaced — see
        // buildNotification.
        val canLaunchOurselves = App.ForegroundTracker.isForeground
        startForeground(NOTIF_ID, buildNotification(running, firing.size, canLaunchOurselves))
        if (firing.isNotEmpty() && canLaunchOurselves) showFullScreen()
        scheduleNextExpiry()
        return START_STICKY
    }

    /**
     * Minimal notification posted to meet the startForeground deadline.
     *
     * On screen for a few milliseconds at most: the real notification replaces it as soon as the
     * timer state has been read.
     */
    private fun placeholderNotification(): android.app.Notification =
        NotificationCompat.Builder(this, CHANNEL_RUNNING)
            .setSmallIcon(R.drawable.ic_tab_timer)
            .setContentTitle(getString(R.string.app_name))
            .setOngoing(true)
            .build()

    override fun onDestroy() {
        // The service can be torn down while still alerting (stopSelf, task removal, a restart).
        // An infinite vibration outlives the service object, so it must be cancelled here.
        stopAlerting(applicationContext)
        super.onDestroy()
    }

    // -------------------------------------------------------------------------
    // Expiry
    // -------------------------------------------------------------------------

    private fun handleExpiry() {
        val now = SystemClock.elapsedRealtime()
        // Report lateness explicitly: a gap between a timer expiring and the alert starting is
        // invisible in a log that only records that it fired.
        TimerRepository.timers.value
            .filter { it.hasElapsed(now) }
            .minOfOrNull { it.endsAtElapsed }
            ?.let { Log.i(TAG, "Expiry handled ${now - it}ms after due") }
        // Mark everything that has reached zero, not just the one we were woken for: several
        // timers can share an expiry instant, and a delayed wake-up can leave more than one due.
        TimerRepository.timers.value
            .filter { it.hasElapsed(now) }
            .forEach { TimerRepository.markExpired(applicationContext, it.id) }
    }

    private fun handleDismiss() {
        // Silence FIRST, then update state. If clearing the list threw, the user would still be
        // left with a ringing phone they cannot stop, which is the worst outcome here.
        stopAlerting(applicationContext)
        val dismissed = TimerRepository.dismissFiring(applicationContext)
        Log.i(TAG, "Dismissed $dismissed firing timer(s)")
    }

    /** Bring up the full-screen alert. Only called when the keyguard is open. */
    private fun showFullScreen() {
        startActivity(
            Intent(this, TimerFiringActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
    }

    private fun scheduleNextExpiry() {
        val am = getSystemService(AlarmManager::class.java)
        val pi = expiryPendingIntent(this)
        am.cancel(pi)
        val next = TimerRepository.nextExpiryElapsed() ?: return
        // setExactAndAllowWhileIdle so Doze cannot defer a timer the user is waiting on.
        am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, next, pi)
        Log.i(TAG, "Next timer expiry in ${next - SystemClock.elapsedRealtime()}ms")
    }

    // -------------------------------------------------------------------------
    // Alerting
    // -------------------------------------------------------------------------

    private fun startRinging() {
        if (alerting) return
        // Stop anything already going before starting — the alarm side had a bug (fixed in
        // v0.1.91) where reassigning this field orphaned a looping Ringtone forever.
        stopAlerting(applicationContext)

        // Vibrate first: it needs no I/O and starts instantly, whereas resolving and opening the
        // ringtone touches storage and the media stack, which on a cold-started process is the
        // slowest thing on this path. The user feels the timer immediately either way.
        alerting = true
        startVibration(applicationContext)

        // Earliest-created firing timer wins when several go off together, so which tone plays is
        // deterministic rather than a function of list order.
        // Ask playing media to pause for the tone; stopAlerting releases it so the media resumes.
        AlarmAudioFocus.acquire(applicationContext, AlarmAudioFocus.OWNER_TIMER)
        val chosen = TimerRepository.firingRingtoneUri(applicationContext)
        val uri = if (chosen.isNotBlank()) android.net.Uri.parse(chosen)
                  else RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        ringtone = RingtoneManager.getRingtone(applicationContext, uri)?.apply {
            audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isLooping = true
            play()
        }
    }

    // -------------------------------------------------------------------------
    // Notification
    // -------------------------------------------------------------------------

    /**
     * Two channels, deliberately.
     *
     * A single high-importance channel meant the ongoing "1 timer running" notice arrived as a
     * heads-up banner every time a timer was created — superfluous, since the user just set it.
     * The running notice is now LOW (quiet, no banner) and only the finished alert is HIGH.
     */
    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_RUNNING, "Running timers", NotificationManager.IMPORTANCE_LOW).apply {
                description = "The ongoing notice while timers count down"
                setSound(null, null)
                enableVibration(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_FIRING, "Timer finished", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Shown when a timer goes off"
                setSound(null, null)   // the service plays the alarm tone itself
                enableVibration(false) // and drives the vibration itself
            }
        )
    }

    /**
     * [canLaunchOurselves] selects how the alert reaches the user; the two paths must not both fire.
     *
     * We are in the foreground: the service launches TimerFiringActivity directly, so the
     * notification drops to the LOW channel — otherwise a heads-up banner lands on top of the very
     * screen it was meant to open.
     *
     * We are NOT in the foreground: a background activity start is blocked on Android 10+, so the
     * notification must carry the alert itself — HIGH channel plus a full-screen intent, which the
     * system turns into a full-screen alert when locked and a heads-up when not. Deciding this
     * from the keyguard instead of our own foreground state was the bug: with the screen on and
     * the app merely backgrounded, neither path fired and the alert was left sitting silently in
     * the drawer.
     */
    private fun buildNotification(running: Int, firing: Int, canLaunchOurselves: Boolean) : android.app.Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val text = when {
            firing > 0  -> resources.getQuantityString(R.plurals.timer_notif_firing, firing, firing)
            else        -> resources.getQuantityString(R.plurals.timer_notif_running, running, running)
        }
        val useHighImportance = firing > 0 && !canLaunchOurselves
        val builder = NotificationCompat.Builder(
            this, if (useHighImportance) CHANNEL_FIRING else CHANNEL_RUNNING
        )
            .setSmallIcon(R.drawable.ic_tab_timer)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_ALARM)

        if (firing > 0) {
            if (useHighImportance) builder.setFullScreenIntent(
                PendingIntent.getActivity(
                    this, 2, Intent(this, TimerFiringActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                ),
                true
            )
            builder.addAction(
                0, getString(R.string.timer_dismiss),
                PendingIntent.getService(
                    this, 1, Intent(this, TimerService::class.java).setAction(ACTION_DISMISS),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
        }
        return builder.build()
    }

    companion object {

        /**
         * Alerting resources are held process-wide, not per service instance.
         *
         * A looping Ringtone and an infinitely-repeating vibration both outlive the Service
         * object that started them. If they were instance fields, a service that had been
         * destroyed and recreated would hold nulls and be unable to silence the alert it had
         * started — leaving force-stop as the only way out.
         */
        private var ringtone: Ringtone? = null
        private var alerting = false

        private fun vibratorOf(context: Context): Vibrator =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java).defaultVibrator
            } else {
                @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)
            }

        private fun startVibration(context: Context) {
            // Repeat index 0 = repeat forever. Marked as an alarm so the system does not quietly
            // drop it while the app is in the background — which makes cancelling it mandatory.
            val pattern = longArrayOf(0, 400, 300, 400, 300)
            vibratorOf(context).vibrate(
                VibrationEffect.createWaveform(pattern, 0),
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
        }

        /**
         * Stop the tone and the vibration. Safe to call at any time, from any component.
         *
         * stop() is called unconditionally rather than gated on isPlaying: that flag is not
         * reliable across all Ringtone states, and failing to stop a looping alarm is far worse
         * than calling stop() on one that has already finished.
         */
        fun stopAlerting(context: Context) {
            runCatching { ringtone?.stop() }
            ringtone = null
            AlarmAudioFocus.release(context, AlarmAudioFocus.OWNER_TIMER)
            runCatching { vibratorOf(context).cancel() }
            alerting = false
        }

        private const val TAG        = "TimerService"
        private const val CHANNEL_RUNNING = "timers"
        private const val CHANNEL_FIRING  = "timers_firing"
        private const val NOTIF_ID   = 4201

        const val ACTION_EXPIRE  = "org.snrkl.pebblealarm.TIMER_EXPIRE"
        const val ACTION_DISMISS = "org.snrkl.pebblealarm.TIMER_DISMISS"

        /**
         * getForegroundService, not getService: the alarm fires while the app is in the
         * background, where a plain background service start is restricted and can be delayed or
         * refused outright. This starts it directly as the foreground service it immediately
         * becomes.
         */
        fun expiryPendingIntent(context: Context): PendingIntent =
            PendingIntent.getForegroundService(
                context, 0,
                Intent(context, TimerService::class.java).setAction(ACTION_EXPIRE),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

        /**
         * Bring the service in line with the current timer list. Safe to call after any mutation;
         * it starts the service when there is something to track and stops it when there is not.
         */
        fun sync(context: Context) {
            val intent = Intent(context, TimerService::class.java)
            val hasWork = TimerRepository.timers.value.any {
                it.state == TimerState.RUNNING || it.state == TimerState.EXPIRED
            }
            if (hasWork) {
                context.startForegroundService(intent)
            } else {
                // Let the service tidy up (cancel the alarm, drop the notification) and stop.
                context.startService(intent)
            }
        }

        /**
         * Dismiss every firing timer — the ACTION_DISMISS_TIMER path.
         *
         * Silences here and now rather than relying solely on the service receiving the intent:
         * if the service were not running, or the start were refused, the user would be left with
         * a phone they cannot quieten. The service start still follows, to clear the timer state
         * and tear the notification down.
         */
        fun dismiss(context: Context) {
            stopAlerting(context.applicationContext)
            context.startService(
                Intent(context, TimerService::class.java).setAction(ACTION_DISMISS)
            )
        }
    }
}
