package org.snrkl.pebblealarm.alarm

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.snrkl.pebblealarm.data.AlarmRepository
import org.snrkl.pebblealarm.pebble.PebbleSender

/**
 * Started by PreAlertReceiver to send CMD_PRE_ALERT to the watch.
 * BroadcastReceivers cannot bind to services; this Service can.
 * Self-terminates after sending.
 */
class PreAlertService : Service() {

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val alarmId = intent?.getIntExtra("alarm_id", -1) ?: -1
        scope.launch {
            try {
                val repo  = AlarmRepository(this@PreAlertService)
                val all   = repo.getAll()
                val index = all.indexOfFirst { it.id == alarmId }
                val alarm = if (index != -1) all[index] else null
                Log.i("PreAlertService", "PRE-ALERT alarm_id=$alarmId index=$index label='${alarm?.label}' freq=${alarm?.repeatFrequency} activeDays=${alarm?.activeDays} enabled=${alarm?.enabled}")
                if (alarm?.enabled == true && alarm.watchVibrateEnabled) {
                    PebbleSender.sendPreAlert(this@PreAlertService, index)
                } else {
                    Log.d("PreAlertService", "Alarm $alarmId disabled or watchVibrateEnabled=false — skipping pre-alert")
                }
            } finally {
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
