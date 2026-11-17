# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Overview

Alarm Rock is two independently versioned apps in one repo that talk over Bluetooth AppMessage:

- `android/` — Kotlin Android companion (package `org.snrkl.pebblealarm`, minSdk 29). Owns all alarm/timer/clock data, fires alarms, syncs to the watch via PebbleKit Android 2 (no Play Services).
- `pebble/` — single-file C watch app (`pebble/src/pebble-alarm.c`). Displays/toggles alarms, sends snooze/dismiss, and does the T−1min pre-alert via the Pebble Wakeup API.

The phone is the source of truth. App UUID: `9e5a9b60-6f18-4710-9e2c-f59f3ed2f9ab`.

## Commands

```bash
# Android (run from repo root or android/)
./gradlew -p android assembleDebug
./gradlew -p android testDebugUnitTest                      # all unit tests
./gradlew -p android testDebugUnitTest --tests '*TimerLogicTest'   # single test class
./gradlew -p android assembleRelease                        # UNSIGNED apk, by design

# Sign a shipping build (interactive: prompts for keystore passphrase; keystore is in gitignored keystore/)
scripts/sign-release.sh [unsigned.apk]

# Pebble watch app
cd pebble && pebble clean && pebble build
```

Unit tests are plain JVM tests of pure logic only (`TimeFormat`, `ClockFormat`, `TimerLogic`, `DurationKeypad`); there are no watch-side tests.

## Architecture notes

- **Phone↔watch protocol is defined twice and must be kept in lockstep**: message keys in `pebble/package.json` (`messageKeys`, order matters — Android side uses 10000+index) and [PebbleKeys.kt](android/app/src/main/java/org/snrkl/pebblealarm/pebble/PebbleKeys.kt) (keys + `CMD_*` values), plus the C handlers in `pebble-alarm.c`. Adding/changing a key or command touches all three.
- Android packages by feature: `alarm/` (AlarmManager scheduling, receivers, foreground services, firing activity), `pebble/` (sender + listener service for watch commands), `data/` (alarm model/stores/repositories), `timer/`, `clock/` (world clock), `stopwatch/`, `ui/` (fragments for the four tabs: Alarm, Clock, Timer, Stopwatch).
- The watch only holds a limited number of alarms/wakeup slots (8); the phone keeps the full list and re-queues the next 8 as alarms sound. The watch folds snooze and phone-phase wakeups into its limited wakeup slots.
- Timers implement the standard Android intents (`SET_TIMER`, `SHOW_TIMERS`, `DISMISS_TIMER`) via `TimerIntentActivity`.

## Versioning and releases

- Phone version lives in `android/app/build.gradle` (`versionCode` N ↔ `versionName` "0.1.N" — keep them in step); watch version in `pebble/package.json`.
- Versions are independent. [README.md](README.md) has a phone↔watch **compatibility matrix**; only add a new row when the message protocol changes, otherwise widen the existing range.
- [CHANGELOG.md](CHANGELOG.md) lists only publicly shipped versions, separated into Phone and Watch sections.
- Obtainium filters release titles with `^Phone`, so release titles for phone releases must start with "Phone".

## Repo conventions

- `CLAUDE.md`, `keystore/`, `*.env`, logs and `resume_instructions.txt` are gitignored (internal-only). Never commit signing material.
- License is GPL-3.0-or-later.
