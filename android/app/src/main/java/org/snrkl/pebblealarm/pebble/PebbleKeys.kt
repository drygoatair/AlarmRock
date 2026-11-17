package org.snrkl.pebblealarm.pebble

import java.util.UUID

object PebbleKeys {
    val APP_UUID: UUID = UUID.fromString("9e5a9b60-6f18-4710-9e2c-f59f3ed2f9ab")

    // Message keys — must match messageKeys array order in pebble/package.json (starts at 10000)
    val KEY_COMMAND: UInt       = 10000u
    val KEY_ALARM_INDEX: UInt   = 10001u
    val KEY_ALARM_HOUR: UInt    = 10002u
    val KEY_ALARM_MINUTE: UInt  = 10003u
    val KEY_ALARM_ENABLED: UInt = 10004u
    val KEY_ALARM_COUNT: UInt   = 10005u
    val KEY_ALARM_REPEAT: UInt  = 10006u
    val KEY_ALARM_LABEL: UInt   = 10007u
    val KEY_ALARM_DAYS: UInt    = 10008u   // activeDays bitmask: Mon=1,Tue=2,Wed=4,Thu=8,Fri=16,Sat=32,Sun=64
    val KEY_ALARM_FREQ: UInt    = 10009u   // RepeatFrequency ordinal: ONCE=0,WEEKLY=1,FORTNIGHTLY=2,MONTHLY=3
    val KEY_ALARM_ICON: UInt       = 10010u   // icon index 0–24 into AlarmIcons.ALL
    val KEY_ALARM_PARITY: UInt     = 10011u   // fortnightlyParity (0 or 1); 0 for non-fortnightly
    val KEY_ALARM_WATCH_VIBE: UInt = 10012u   // 1 = watch pre-alert enabled; 0 = phone-only alarm
    val KEY_ALARM_PHASE: UInt      = 10013u   // 0 = T−1min wakeup pre-alert; 1 = T−25s phone-firing pre-alert
    val KEY_ALARM_SNOOZE: UInt     = 10014u   // per-alarm snooze duration in minutes (watch snooze pre-alert timing)
    val KEY_ALARM_WATCH_SOUND: UInt = 10015u  // 1 = play Casio-style beep on the watch during the alarm
    val KEY_ALARM_WATCH_VIBE_PATTERN: UInt = 10016u  // VibrationPattern ordinal for the watch pre-alert vibe
    val KEY_ALARM_WATCH_STOP: UInt = 10017u   // 1 = watch may stop/silence the alarm (default); 0 = watch can only snooze

    // COMMAND values (sent as Int32)
    const val CMD_SYNC_REQUEST: Int  = 0   // Watch → Phone: send full alarm list
    const val CMD_ALARM_DATA: Int    = 1   // Phone → Watch: one alarm record
    const val CMD_TOGGLE: Int        = 2   // Watch → Phone: toggle alarm at KEY_ALARM_INDEX
    const val CMD_PRE_ALERT: Int     = 3   // Phone → Watch: vibrate now (1 min warning)
    const val CMD_ACK: Int           = 4   // Phone → Watch: toggle accepted
    const val CMD_SYNC_DONE: Int     = 5   // Phone → Watch: end of alarm list
    const val CMD_SNOOZE: Int        = 6   // Watch → Phone: snooze alarm at KEY_ALARM_INDEX for 9 min
    const val CMD_DISMISS: Int       = 7   // Watch → Phone: dismiss alarm at KEY_ALARM_INDEX
    const val CMD_SILENCE: Int       = 8   // Watch → Phone: silence + disable alarm at KEY_ALARM_INDEX
    const val CMD_SYNC_ACK: Int      = 9   // Watch → Phone: sync complete, changes confirmed

    // ALARM_REPEAT values (map to RepeatMode)
    const val REPEAT_WEEKDAY: Int = 0
    const val REPEAT_WEEKEND: Int = 1
    const val REPEAT_DAILY: Int   = 2
    const val REPEAT_ONCE: Int    = 3
}
