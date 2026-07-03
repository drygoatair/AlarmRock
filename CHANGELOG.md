# Changelog

All notable changes to Alarm Rock. The phone (Android) and watch (Pebble) apps
version independently — see the compatibility matrix in the [README](README.md).
Only publicly shipped versions are listed here.

## Phone (Android)

### v0.1.93
- Dark mode: the alarm name, time, "next fire" line, expanded editor, and edit dialog
  are now legible (they were dark-on-dark). Light mode is unchanged.
- The overflow (⋮) menu is now visible on the app bar (was a low-contrast grey).

### v0.1.92
- Export and import your alarms to a file (overflow menu → *Export / Import alarms*).
  Back up your alarm list, or restore it after reinstalling.

### v0.1.91
- Fix: the alarm could keep ringing after dismiss when a second alarm or a snooze
  re-fire started a new ringtone. The previous ringtone (and vibration) is now
  always stopped before a new one begins.

### v0.1.90
- Reliable watch→phone commands: snooze and dismiss issued from the watch are now
  delivered through a retry queue, so a momentarily busy Bluetooth link no longer
  drops them.

### v0.1.87
- The full-screen alarm now appears even when the phone is unlocked (previously
  only a heads-up banner showed in that case).

## Watch (Pebble)

### v0.6.3
- New app menu icon.

### v0.6.2
- Reliable watch→phone commands via an outbound retry queue.

### v0.6.1
- Fix: snoozing from the watch no longer re-fires the alarm immediately.

### v0.6.0
- Fix: watch snooze now re-triggers correctly. Snooze and phone-phase wakeups are
  folded into the watch's limited wakeup slots, so snoozes are no longer starved
  when many alarms are scheduled.
