package org.snrkl.pebblealarm.data

enum class RepeatFrequency(val displayName: String) {
    ONCE("Once"),
    WEEKLY("Weekly"),
    FORTNIGHTLY("Fortnightly")
}

data class Alarm(
    val id: Int = 0,
    val label: String = "",
    val hour: Int,
    val minute: Int,
    val enabled: Boolean = true,

    // Day bitmask: Mon=1, Tue=2, Wed=4, Thu=8, Fri=16, Sat=32, Sun=64
    val activeDays: Int = MON or TUE or WED or THU or FRI or SAT or SUN,  // every day default
    val repeatFrequency: RepeatFrequency = RepeatFrequency.ONCE,   // new alarms default to Once

    val ringtoneUri: String = "",          // empty = system default alarm tone
    val soundEnabled: Boolean = true,

    val phoneVibrateEnabled: Boolean = true,
    val phoneVibratePattern: VibrationPattern = VibrationPattern.SHORT_PULSE,

    val watchVibrateEnabled: Boolean = true,
    val watchVibratePattern: VibrationPattern = VibrationPattern.SHORT_PULSE,
    val watchSoundEnabled: Boolean = false,   // Casio-style beep on the watch during the alarm
    val watchCanStop: Boolean = true,         // false = watch may only snooze; stopping is phone-only

    val snoozeDuration: Int = 9,           // minutes
    val preAlertEnabled: Boolean = true,
    val iconIndex: Int = 0,                // index into AlarmIcons.ALL (0 = alarm-clock)
    val fortnightlyParity: Int = 0         // 0 = fires on epoch-even weeks; 1 = epoch-odd weeks
) {
    fun displayTime(): String = "%02d:%02dhrs".format(hour, minute)

    companion object {
        const val MON = 1
        const val TUE = 2
        const val WED = 4
        const val THU = 8
        const val FRI = 16
        const val SAT = 32
        const val SUN = 64
        val ALL_DAYS = MON or TUE or WED or THU or FRI or SAT or SUN
    }
}
