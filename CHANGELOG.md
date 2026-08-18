# Changelog

All notable changes to Alarm Rock. The phone (Android) and watch (Pebble) apps
version independently — see the compatibility matrix in the [README](README.md).
Only publicly shipped versions are listed here.

## Phone (Android)

### v0.1.105
Alarm Rock becomes a full clock app: three new tabs alongside Alarm.

**Clock**
- World clocks with live local time and date.
- Each row shows the absolute offset and how it relates to you —
  `GMT+10 · Same time`, `GMT-7 · 17 hours behind`.
- Half-hour and quarter-hour zones are reported in full
  (`GMT+5:30 · 4 hours 30 minutes behind`) rather than rounded to the nearest hour.
- Sorted by GMT offset by default; drag rows to arrange them yourself, and the
  **UTC** button restores offset order. The button shows which mode you are in.
- Offsets are computed live, so daylight saving on either side is always correct.

**Timer**
- Multiple concurrent named timers, each with its own icon and alert tone.
- Keypad entry: digits fill from the right, so `130` is 1 min 30 sec.
- Countdown ring starts full and empties anticlockwise.
- `+ 1:00` to extend; the amount is configurable, as is the default alert tone.
- Timers run with the app closed and fire a full-screen alert. Dismissing a timer
  **keeps** it, reset and ready to run again — only a swipe deletes one.
- Implements the standard Android timer intents (`SET_TIMER`, `SHOW_TIMERS`,
  `DISMISS_TIMER`), so "set a timer for five minutes" from Assistant or a smart
  ring can be handled here.

**Stopwatch**
- Elapsed time to hundredths, with lap / split / total.
- Fastest lap in green, slowest in red.
- The split list appears when you take your first split, grows to fill the space,
  then scrolls. It follows the newest split only while you are looking at the
  newest — scroll back through your splits and it leaves your position alone.

**Everywhere**
- Deleting is a swipe on every list — alarms, timers and world clocks alike.
- Dark mode support throughout the new screens.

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

### v0.6.4
- The backlight now flashes while an alarm is sounding, so the alarm can be read
  in the dark without flicking your wrist.
- If a notification covers the alarm, the alarm keeps sounding and vibrating and
  returns to the front as soon as the notification is dismissed. (Pebble OS draws
  notifications above every app and offers apps no way to sit above them, so the
  alarm cannot pre-empt a notification outright.)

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
