package org.snrkl.pebblealarm.alarm

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.util.Log

/**
 * Holds transient audio focus while an alarm or timer tone is sounding, so media players pause
 * for the alarm and resume once it is silenced — the way other alarm apps and notification
 * sounds behave. Without a focus request Android lets the music keep playing underneath.
 *
 * Process-wide and owner-counted: an alarm and a timer can ring at the same time, and silencing
 * one must not hand focus back (resuming the music) while the other is still sounding. Focus is
 * requested when the first owner acquires and abandoned when the last one releases.
 *
 * Playback never depends on the outcome: if focus is refused (e.g. during a call) the tone still
 * plays — a missed alarm is far worse than one that overlaps other audio. For the same reason a
 * loss of focus to another app is only logged, never acted on.
 */
object AlarmAudioFocus {

    private const val TAG = "AlarmAudioFocus"

    const val OWNER_ALARM = "alarm"
    const val OWNER_TIMER = "timer"

    private val owners = mutableSetOf<String>()
    private var request: AudioFocusRequest? = null

    @Synchronized
    fun acquire(context: Context, owner: String) {
        if (!owners.add(owner) || request != null) return
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setOnAudioFocusChangeListener { change -> Log.i(TAG, "Focus change: $change") }
            .build()
        val result = runCatching { audioManager(context).requestAudioFocus(req) }
            .getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        // Keep the request even if it was refused: abandoning an ungranted request is harmless,
        // and it keeps acquire/release symmetric.
        request = req
        Log.i(TAG, "Focus requested by $owner, result=$result")
    }

    @Synchronized
    fun release(context: Context, owner: String) {
        if (!owners.remove(owner) || owners.isNotEmpty()) return
        val req = request ?: return
        request = null
        runCatching { audioManager(context).abandonAudioFocusRequest(req) }
        Log.i(TAG, "Focus abandoned (last owner: $owner)")
    }

    private fun audioManager(context: Context): AudioManager =
        context.applicationContext.getSystemService(AudioManager::class.java)
}
