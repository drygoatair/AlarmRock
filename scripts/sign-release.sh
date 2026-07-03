#!/usr/bin/env bash
set -euo pipefail

# sign-release.sh — deliberate shipping signature for Alarm Rock.
#
# Signs an UNSIGNED release APK (from `./gradlew assembleRelease`) with the
# Alarm Rock release key. Interactive run: the keystore stays on this host and
# the passphrase is typed at the prompt (hidden) and piped to apksigner over
# stdin — it never appears on the command line, in a process list, in an env
# var, or in any file.
#
# Usage:  scripts/sign-release.sh [unsigned.apk]
#   With no argument, the newest *-unsigned.apk under the release output dir is
#   used. Store password and key password must match (single prompt).

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
KEYSTORE="${ALARMROCK_KEYSTORE_PATH:-$REPO_ROOT/keystore/alarmrock-release.jks}"
ALIAS="${ALARMROCK_KEY_ALIAS:-alarmrock}"
RELEASE_DIR="$REPO_ROOT/android/app/build/outputs/apk/release"

# --- Safety checks ---
[[ -f "$KEYSTORE" ]] || { printf 'ERROR: keystore not found at %s\n' "$KEYSTORE" >&2; exit 1; }

# --- Locate Android build-tools (zipalign + apksigner), newest wins ---
BT=""
for base in "${ANDROID_SDK_ROOT:-}" "${ANDROID_HOME:-}" "$HOME/android-sdk" "$HOME/Android/Sdk"; do
    [[ -n "$base" && -d "$base/build-tools" ]] || continue
    BT="$(ls -d "$base"/build-tools/*/ 2>/dev/null | sort -V | tail -1)"
    [[ -n "$BT" ]] && break
done
[[ -n "$BT" ]] || { printf 'ERROR: Android build-tools not found (set ANDROID_SDK_ROOT)\n' >&2; exit 1; }

# --- Resolve the unsigned APK (argument, or newest in the release dir) ---
if [[ "${1:-}" ]]; then
    IN="$1"
else
    IN="$(ls -t "$RELEASE_DIR"/*-unsigned.apk 2>/dev/null | head -1 || true)"
fi
[[ -n "${IN:-}" && -f "$IN" ]] || {
    printf 'ERROR: no unsigned APK found. Build one first:\n' >&2
    printf '  ./gradlew -p android assembleRelease\n' >&2
    exit 1
}
if [[ "$IN" == *-unsigned.apk ]]; then OUT="${IN%-unsigned.apk}.apk"; else OUT="${IN%.apk}-signed.apk"; fi

# --- Confirm ---
printf '\n=== Alarm Rock — release signing ===\n\n'
printf '  Unsigned APK : %s\n' "$IN"
printf '  Signed APK   : %s\n' "$OUT"
printf '  Keystore     : %s  (alias: %s)\n\n' "$KEYSTORE" "$ALIAS"
read -rp "Sign this APK? [y/N] " confirm
[[ "${confirm,,}" == "y" ]] || { printf 'Aborted.\n'; exit 0; }

# --- Passphrase (hidden, piped to apksigner via stdin — never on the CLI) ---
read -rsp "Keystore passphrase (hidden): " passphrase
printf '\n'

ALIGNED="$(mktemp --suffix=.apk)"
trap 'rm -f "$ALIGNED"' EXIT

printf '\n'; printf '%s\n' '-> zipalign'
"${BT}zipalign" -f -p 4 "$IN" "$ALIGNED"

printf '%s\n' '-> signing'
if ! printf '%s\n' "$passphrase" | "${BT}apksigner" sign \
        --ks "$KEYSTORE" --ks-key-alias "$ALIAS" --ks-pass stdin \
        --out "$OUT" "$ALIGNED"; then
    unset passphrase
    printf 'ERROR: signing failed (wrong passphrase?).\n' >&2
    exit 1
fi
unset passphrase

printf '%s\n' '-> verifying'
"${BT}apksigner" verify --print-certs "$OUT" | grep -iE 'SHA-256|certificate DN' || true

printf '\n(expected cert SHA-256: 19:1F:AD:E7:3E:D7:54:71:1E:6D:74:F7:87:3D:4C:21:C1:A7:6D:F8:53:A5:8A:B7:E4:89:A5:BA:9B:88:C7:14)\n'
printf '\xE2\x9C\x93 signed APK: %s\n' "$OUT"
