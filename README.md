# Alarm Rock

Manage all your alarms from your Pebble. Set them once in the Android companion
app, then snooze or dismiss from your wrist — no phone needed at 6am.

**Developer:** snrkl-labs · **Watch:** Pebble classic through Pebble Time 2 · **Phone:** Android 10+ (de-Googled friendly, no Play Services)

📲 **[Download the current matched pair](https://github.com/snrkl-labs/AlarmRock/releases/tag/current)** · [All releases](https://github.com/snrkl-labs/AlarmRock/releases) · [Changelog](CHANGELOG.md)

Alarm Rock is two apps that work together:

- **Watch app** (`pebble/`) — a C app that shows your alarm list on the watch, pre-alerts your wrist a minute before the phone rings, and lets you snooze (UP) or dismiss (DOWN) straight from the watch.
- **Android companion** (`android/`) — a Kotlin app that owns your alarm data, fires the alarm, and keeps the watch in sync over Bluetooth (PebbleKit Android 2).

## Features

- Pre-alert on your wrist ~1 minute before the alarm sounds — a gentler signal before the phone rings
- Snooze or dismiss from the watch (UP = snooze, DOWN = dismiss), with reliable watch→phone command delivery
- View and enable/disable any alarm from the watch alarm list
- Per-alarm labels, icons, watch tone and vibration pattern
- Flexible repeat: once, weekly, fortnightly (this week / next week), monthly
- Watch-only alarms (vibrate the wrist without sounding the phone)
- Full-screen alarm on the phone, with configurable snooze length
- Works on de-Googled phones — no Google Play Services dependency

## Downloads

| What | Where |
|---|---|
| **Both apps, matched pair** | [`releases/tag/current`](https://github.com/snrkl-labs/AlarmRock/releases/tag/current) — always the latest compatible `.apk` + `.pbw` in one place |
| **Phone app (auto-updating)** | [Obtainium](https://github.com/ImranR98/Obtainium): *Add App* → `https://github.com/snrkl-labs/AlarmRock`, filter releases by `^phone-v` |
| **Watch app** | Pebble app store *(listing pending)*, or the `.pbw` from any [`watch-v*` release](https://github.com/snrkl-labs/AlarmRock/releases) |

The phone and watch apps version independently. Install a **compatible pair** — see the matrix below.

## Compatibility

Each app is released on its own cadence; a new row opens only when the phone↔watch
message protocol changes. Within a row, either app can be updated freely.

| Phone (Android) | Watch (Pebble) | Protocol |
|---|---|---|
| v0.1.91 – *current* | v0.6.2 – *current* | Retry-queue watch→phone commands; per-alarm watch sound + vibration pattern |

## Building

```bash
# Android companion (debug)
cd android && ./gradlew assembleDebug

# Pebble watch app
cd pebble && pebble clean && pebble build
```

`assembleRelease` produces an **unsigned** APK. Shipping builds are signed as a
separate, deliberate step with [`scripts/sign-release.sh`](scripts/sign-release.sh),
which zipaligns and signs the unsigned APK, prompting for the keystore passphrase
interactively — the release key stays on the build host and its passphrase is
never stored in a file or environment variable.

## Architecture

The phone is the source of truth for alarm data. The watch displays and toggles
alarms and issues snooze/dismiss commands over AppMessage (Bluetooth). The watch
pre-alerts ~1 minute before each phone alarm using the Pebble Wakeup API, folding
snooze and phone-phase wakeups into its limited wakeup slots.

- **App UUID:** `9e5a9b60-6f18-4710-9e2c-f59f3ed2f9ab`
- **Android package:** `org.snrkl.pebblealarm`

Built 100% with AI.

## License

Alarm Rock is original work released under the **GNU General Public License v3.0
or later** (GPL-3.0-or-later) — see [`LICENSE`](LICENSE). © snrkl-labs.
