**Note:** Built 100% with AI. I used AI to build this for me, and people have since asked me to share it, so here it is....
# Alarm Rock for pebble watches.
📲 **[Get it on the Pebble app store](https://apps.repebble.com/07574105fbd2472e9055b82d)**

I was tired of not having a seamless integration between alarms and smart watches on Android. I discovered that unless you had a phone and watch of a matching brand, it seems alarms were either set on the watch or on the phone, and there was no way to control one from the other.

I got tired of  this, so I built me a better way: Pebble's openness means I can now set and manage my alarms on the Android app published here, and then control them at ringing time either on either my pebble watch, or on my phone.

The pebble watch app is colour, touch and sound enabled (tested on Pebble Time 2) and also made and tested on pebble 2 Duo (minus the touch, obviously)
## <img src="assets/screenshots/PebbleAlarmAppIcon_android_v0.2.png" height="80" alt="Android app icon"> Phone App Features 
- Create multiple alarms
	- Name each alarm and select from a range of alarm icons to show when it sounds
	- Select phone ringtone & vibration pattern (optional - watch only alarms fully supported)
	- Choose the alarm repeat interval from once, daily, weekly or... (drumroll) **fortnightly** (yay!)
	- Set custom snooze interval
	- Nominate watch behaviour:
		- Sound and Vibration pattern (optional - phone only alarms fully supported)
		- Optional watch pre-trigger at `T minus 1min` (more on this in a sec)
- Sync the alarms to your pebble, and see the sync status
- Remote open the Alarm Rock app on your pebble to enable sync
- Allows you to define MORE than the normal pebble 8x total alarms on the watch. 
	- When the alarms sound, the phone will automatically ensure to queue the NEXT 8x alarms
- Back up and restore: export your whole alarm list to a file, and import it later — handy when reinstalling or moving to a new phone


<img src="assets/screenshots/AlarmList_screenshot.png" width="200" alt="Phone — alarm list"> <img src="assets/screenshots/AlarmDetail_screenshot.png" width="200" alt="Phone — alarm detail">

## <img src="assets/screenshots/PebbleAlarmAppIcon_android_v0.2.png" height="80" alt="Android app icon"> Clock, Timer & Stopwatch

Alarm Rock is a full clock app on the phone, not just an alarm list. Four tabs: Alarm, Clock, Timer, Stopwatch.

### World clock
- Live local time and date, plus as many cities as you like
- Every row states the absolute offset **and** how it relates to you — `GMT+10 · Same time`, `GMT-7 · 17 hours behind`
- Half-hour and quarter-hour zones are shown in full (`GMT+5:30 · 4 hours 30 minutes behind`), never rounded to the nearest hour
- Sorted by GMT offset by default; drag to arrange them your way, and the **UTC** button puts them back
- Offsets are computed live, so daylight saving on either side is always accounted for

### Timers
- As many concurrent timers as you want, each named, each with its own icon and alert tone
- Type the duration on a keypad — digits fill from the right, so `130` is 1 min 30 sec
- Countdown ring empties anticlockwise as the time runs down
- `+ 1:00` to extend, and the amount is configurable
- Timers keep running with the app closed and fire with a full-screen alert; dismissing **keeps** the timer so you can run it again
- Works with the standard Android timer intents, so "set a timer for 5 minutes" from Assistant (or a smart ring) can land here

### Stopwatch
- Elapsed time to hundredths
- Splits with lap, split and total; fastest lap in green, slowest in red
- The split list appears once you take a split, grows, then scrolls — and only follows the newest split while you are actually looking at it

<img src="assets/screenshots/WorldClock_screenshot.png" width="200" alt="Phone — world clock"> <img src="assets/screenshots/Timers_screenshot.png" width="200" alt="Phone — timers"> <img src="assets/screenshots/Stopwatch_screenshot.png" width="200" alt="Phone — stopwatch">

## <img src="assets/screenshots/AlarmRock144.png" height="80" alt="Watch app icon"> Watch App Features
- List synced alarms
- Enable / disable individual alarms
- When alarms sound, select the action to take from: Snooze, Dismiss on both watch and phone, or acknowledge on the watch when using the `T minus 1min` option.

<img src="assets/screenshots/pebble_AlarmList_screenshot.png" width="200" alt="Watch — alarm list"> <img src="assets/screenshots/pebble_AlarmRinging_screenshot.png" width="200" alt="Watch — alarm ringing">

### T minus 1min option
When my morning wake up alarm goes, it can take me a REALLY long time to wake up to the ringtone on my phone, so I got into the habit of setting a separate vibrate only alarm on my watch to wake me up a little before the phone goes off. 

I used to manage these manually on separate apps, and this particular use case was the **whole reason** I build Alarm Rock. 

Now, for ANY alarm that I set, I can just toggle the `T minus 1min` option on the alarm, and I get a vibration and/or sound alert on my wrist 1min before the main alarm goes off... 

**Perfect!** 🍻

**Developer:** snrkl-labs
**Watch:** Pebble classic through Pebble Time 2
**Phone:** Android 10+ (de-Googled friendly, no Play Services)

📲 **[Download the current matched pair](https://github.com/snrkl-labs/AlarmRock/releases/tag/current)** · [All releases](https://github.com/snrkl-labs/AlarmRock/releases) · [Changelog](CHANGELOG.md)

- **Watch app** (`pebble/`) — a C app that shows your alarm list on the watch, pre-alerts your wrist a minute before the phone rings, and lets you snooze (UP) or dismiss (DOWN) straight from the watch.
- **Android companion** (`android/`) — a Kotlin app that owns your alarm data, fires the alarm, and keeps the watch in sync over Bluetooth (PebbleKit Android 2).

## Downloads

| What                          | Where                                                                                                                                              |
| ----------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------- |
| **Both apps, matched pair**   | [`releases/tag/current`](https://github.com/snrkl-labs/AlarmRock/releases/tag/current) — always the latest compatible `.apk` + `.pbw` in one place |
| **Phone app (auto-updating)** | [Obtainium](https://github.com/ImranR98/Obtainium): *Add App* → `https://github.com/snrkl-labs/AlarmRock`, then set *Filter Release Titles by Regular Expression* to `^Phone`           |
| **Watch app**                 | [Pebble app store](https://apps.repebble.com/07574105fbd2472e9055b82d), or the `.pbw` from any [`watch-v*` release](https://github.com/snrkl-labs/AlarmRock/releases)                |

The phone and watch apps version independently. Install a **compatible pair** — see the matrix below.
## Compatibility
Each app is released on its own cadence; a new row opens only when the phone↔watch
message protocol changes. Within a row, either app can be updated freely.

| Phone (Android)     | Watch (Pebble)     | Protocol                                                                    |
| ------------------- | ------------------ | --------------------------------------------------------------------------- |
| v0.1.91 – v0.1.105 | v0.6.2 – v0.6.4 | Retry-queue watch→phone commands; per-alarm watch sound + vibration pattern |
## Building
```bash
# Android companion (debug)
cd android && ./gradlew assembleDebug

# Pebble watch app
cd pebble && pebble clean && pebble build
```

`assembleRelease` produces an **unsigned** APK. "Shipping builds" are signed as a
separate, deliberate step with [`scripts/sign-release.sh`](scripts/sign-release.sh), which zipaligns and signs the unsigned APK, prompting for the keystore passphrase interactively — the release key stays on the build host and its passphrase is never stored in a file or environment variable.
## Architecture
The phone is the source of truth for alarm data. The watch displays and toggles
alarms and issues snooze/dismiss commands over AppMessage (Bluetooth). The watch has an optional pre-alert ~1 minute before each phone alarm using the Pebble Wakeup API, folding
snooze and phone-phase wakeups into its limited wakeup slots.
- **App UUID:** `9e5a9b60-6f18-4710-9e2c-f59f3ed2f9ab`
- **Android package:** `org.snrkl.pebblealarm`
## License
I believe in sharing alike. I used AI to build this. The AI that did was trained on LOTS of free open source code, so anything I build this way is release as free open source code  to any that want to use it. 

As such, Alarm Rock is original work released under the **GNU General Public License v3.0 or later** (GPL-3.0-or-later) — see [`LICENSE`](LICENSE). © snrkl-labs.
