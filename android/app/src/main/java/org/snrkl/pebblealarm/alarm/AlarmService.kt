package org.snrkl.pebblealarm.alarm

import android.app.Notification
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.snrkl.pebblealarm.MainActivity
import org.snrkl.pebblealarm.R
import org.snrkl.pebblealarm.data.Alarm
import org.snrkl.pebblealarm.data.AlarmRepository
import org.snrkl.pebblealarm.data.VibrationPattern
import org.snrkl.pebblealarm.pebble.PebbleSender

class AlarmService : Service() {

    companion object {
        private const val TAG = "AlarmService"
        private const val CHANNEL_ID = "alarm_channel"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_DISMISS = "org.snrkl.pebblealarm.ACTION_DISMISS"
        const val ACTION_SNOOZE  = "org.snrkl.pebblealarm.ACTION_SNOOZE"

        /**
         * True from the moment an alarm starts firing until it is dismissed or snoozed (from
         * the phone or the watch). AlarmFiringActivity checks this so it never lingers — or
         * newly appears — once the alarm it belongs to has stopped.
         */
        @Volatile
        var isRinging = false
            private set
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var ringtone: Ringtone? = null
    private var vibrator: Vibrator? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        Log.i(TAG, "onCreate")
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.i(TAG, "onStartCommand action=${intent?.action}")

        when (intent?.action) {
            ACTION_DISMISS -> {
                Log.i(TAG, "Dismiss")
                isRinging = false
                getSystemService(android.app.NotificationManager::class.java).cancel(NOTIFICATION_ID)
                AlarmFiringActivity.finishCurrent()
                // Independent scope: service scope is cancelled by stopSelf() before send completes.
                // applicationContext avoids ServiceConnectionLeaked — PK2 binds on the given context;
                // using the service context leaks the connection when onDestroy() fires first.
                val appCtx = applicationContext
                CoroutineScope(Dispatchers.IO).launch { PebbleSender.sendDismiss(appCtx) }
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SNOOZE -> {
                val alarmId = intent.getIntExtra("alarm_id", -1)
                Log.i(TAG, "Snooze alarm id=$alarmId")
                isRinging = false
                getSystemService(android.app.NotificationManager::class.java).cancel(NOTIFICATION_ID)
                AlarmFiringActivity.finishCurrent()
                val appCtx = applicationContext
                CoroutineScope(Dispatchers.IO).launch { PebbleSender.sendDismiss(appCtx) }
                scheduleSnooze(alarmId)
                return START_NOT_STICKY
            }
        }

        val alarmId = intent?.getIntExtra("alarm_id", -1) ?: -1
        Log.i(TAG, "Firing alarm id=$alarmId")
        isRinging = true

        startForeground(
            NOTIFICATION_ID,
            buildNotification("Alarm", alarmId, 9),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        )
        Log.i(TAG, "startForeground called")

        @Suppress("DEPRECATION")
        wakeLock = getSystemService(PowerManager::class.java).newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
            "PebbleAlarm:wakeup"
        ).also { it.acquire(10_000L) }
        Log.i(TAG, "WakeLock acquired")

        // Full-screen-intent only auto-launches the activity when the screen is locked.
        // When unlocked it's downgraded to a heads-up banner — so launch the activity
        // directly here (a foreground service may start an activity over other apps).
        // When locked, the setFullScreenIntent path handles it; launching again would risk
        // a duplicate, so we only do the explicit start when NOT locked.
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard != null && !keyguard.isKeyguardLocked) {
            Log.i(TAG, "Screen unlocked — launching AlarmFiringActivity directly")
            startActivity(Intent(this, AlarmFiringActivity::class.java).apply {
                putExtra("alarm_id", alarmId)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            })
        }

        scope.launch {
            val repo  = AlarmRepository(this@AlarmService)
            val alarm = if (alarmId != -1) repo.getById(alarmId) else null

            if (alarm?.soundEnabled != false) startRingtone(alarm?.ringtoneUri ?: "")
            if (alarm?.phoneVibrateEnabled != false) startVibration(alarm?.phoneVibratePattern ?: VibrationPattern.SHORT_PULSE)

            // Refresh the notification with the real label and snooze length. This must happen
            // BEFORE the watch round-trip below and only while still ringing: it used to run
            // after it, so a snooze/dismiss arriving during that (slow) send tore the service
            // down first and this then re-posted the notification from a dead service. Its
            // full-screen intent re-opened the alarm screen with nothing left to close it.
            // Posting on the main thread — where the dismiss and onDestroy run — rules out
            // interleaving with the teardown.
            if (alarm != null) {
                withContext(Dispatchers.Main) {
                    if (isRinging) {
                        getSystemService(NotificationManager::class.java)
                            .notify(NOTIFICATION_ID, buildNotification(
                                alarm.label.ifBlank { "Alarm" }, alarmId, alarm.snoozeDuration
                            ))
                    }
                }
            }

            /* Notify watch — show 2-button pre-alert (phone-phase: no Stop button).
             * Not gated on alarm.enabled: a Once alarm is switched off by AlarmReceiver the
             * moment it fires, which usually wins the race with this lookup. */
            if (alarm != null && alarm.watchVibrateEnabled) {
                val all   = repo.getAll()
                val index = all.indexOfFirst { it.id == alarmId }
                if (index >= 0) PebbleSender.sendPreAlert(applicationContext, index, phonePhase = true)
            }
        }

        return START_NOT_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.i(TAG, "onDestroy — stopping ringtone, vibrator, wakelock")
        isRinging = false
        scope.cancel()
        ringtone?.stop()
        ringtone = null
        AlarmAudioFocus.release(this, AlarmAudioFocus.OWNER_ALARM)   // lets paused media resume
        vibrator?.cancel()
        vibrator = null
        if (wakeLock?.isHeld == true) wakeLock?.release()
        wakeLock = null
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun scheduleSnooze(alarmId: Int) {
        CoroutineScope(Dispatchers.IO).launch {
            if (alarmId != -1) {
                val repo  = AlarmRepository(this@AlarmService)
                val alarm = repo.getById(alarmId)
                if (alarm != null) {
                    // A Once alarm self-disables when it fires; re-arm it so the snoozed
                    // re-fire isn't rejected by AlarmReceiver's !enabled guard. Recurring
                    // alarms are already enabled, so this is a no-op for them.
                    repo.setEnabled(alarmId, true)
                    AlarmScheduler.snooze(this@AlarmService, alarm)
                }
            }
            stopSelf()
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID, "Alarms", NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Alarm notifications"
            setSound(null, null)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(label: String, alarmId: Int = -1, snoozeDuration: Int = 9): Notification {
        val dismissIntent = Intent(this, AlarmService::class.java).apply { action = ACTION_DISMISS }
        val dismissPi = PendingIntent.getService(this, 0, dismissIntent, PendingIntent.FLAG_IMMUTABLE)

        val snoozeIntent = Intent(this, AlarmService::class.java).apply {
            action = ACTION_SNOOZE
            putExtra("alarm_id", alarmId)
        }
        // Per-alarm request code + UPDATE_CURRENT so the Snooze action always carries the
        // CURRENT alarm_id. With a fixed request code + IMMUTABLE and no UPDATE_CURRENT, the
        // first-ever snooze PendingIntent's extras were frozen, so the banner Snooze could
        // snooze the wrong alarm. This is the path used when full-screen isn't granted.
        val snoozePi = PendingIntent.getService(
            this,
            if (alarmId != -1) 100000 + alarmId else 1,
            snoozeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Use alarmId as request code so each alarm gets its own distinct PendingIntent.
        // FLAG_UPDATE_CURRENT ensures extras are refreshed if the intent already exists.
        val firingPi = PendingIntent.getActivity(
            this, if (alarmId != -1) alarmId else 0,
            Intent(this, AlarmFiringActivity::class.java).apply {
                putExtra("alarm_id", alarmId)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(label)
            .setContentText("Alarm is ringing")
            .setSmallIcon(R.drawable.ic_alarm)
            .setContentIntent(firingPi)
            .addAction(0, "Snooze $snoozeDuration min", snoozePi)
            .addAction(0, "Dismiss", dismissPi)
            .setFullScreenIntent(firingPi, true)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .build()
    }

    private fun startRingtone(ringtoneUri: String) {
        // Stop any ringtone already playing before replacing the reference — otherwise a second
        // firing (another alarm, or a snooze/re-fire while this one rings) orphans the old
        // Ringtone object, which keeps looping forever and survives dismiss (only the newest
        // reference gets stopped in onDestroy).
        ringtone?.stop()
        // Already dismissed/snoozed while the alarm was being looked up: starting now would leave
        // a tone (and held audio focus) behind with no service left to stop it.
        if (!isRinging) return
        // Ask playing media to pause for the alarm; released in onDestroy so it resumes after.
        AlarmAudioFocus.acquire(this, AlarmAudioFocus.OWNER_ALARM)
        val uri = if (ringtoneUri.isNotBlank()) Uri.parse(ringtoneUri)
                  else RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        ringtone = RingtoneManager.getRingtone(this, uri)
        ringtone?.audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        ringtone?.isLooping = true
        ringtone?.play()
        // Safety net: stop looping after 9 minutes max
        scope.launch {
            kotlinx.coroutines.delay(9 * 60 * 1000L)
            ringtone?.stop()
            AlarmAudioFocus.release(this@AlarmService, AlarmAudioFocus.OWNER_ALARM)
            Log.i(TAG, "Ringtone auto-stopped after 9 min")
        }
        Log.i(TAG, "Ringtone started (looping): $uri")
    }

    private fun startVibration(pattern: VibrationPattern) {
        vibrator?.cancel()   // stop any previous pattern before starting a new one
        vibrator = getSystemService(Vibrator::class.java)
        val timings = when (pattern) {
            VibrationPattern.SHORT_PULSE -> longArrayOf(0, 100, 100, 100, 100, 100, 300)
            VibrationPattern.DOUBLE_TAP  -> longArrayOf(0, 200, 100, 200, 500)
            VibrationPattern.LONG_BURST  -> longArrayOf(0, 800, 400)
            VibrationPattern.ESCALATING  -> longArrayOf(0, 100, 100, 200, 100, 400, 100, 800, 300)
        }
        vibrator?.vibrate(VibrationEffect.createWaveform(timings, 0))
        Log.i(TAG, "Vibration started: $pattern")
    }
}
