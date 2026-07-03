package org.snrkl.pebblealarm.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class PreAlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "org.snrkl.pebblealarm.ACTION_PRE_ALERT") return
        val alarmId = intent.getIntExtra("alarm_id", -1)
        if (alarmId == -1) return

        // BroadcastReceivers cannot bind to services (PK2 requires bindService).
        // Delegate to PreAlertService which runs in a proper Service context.
        context.startService(
            Intent(context, PreAlertService::class.java).apply {
                putExtra("alarm_id", alarmId)
            }
        )
    }
}
