#!/usr/bin/env bash
# Fails when a page that nobody touches keeps drawing: an endless animation, a page stuck loading, or a state that
# never settles costs battery. Opens the loaded demo (debug build installed), then on each page waits 10 seconds,
# resets Android's frame counter, waits another 10 seconds and reads it.
# Run: android/maestro/idle-frames.sh   (needs adb, maestro and a device with animations on)
set -uo pipefail

app=org.stride.app.debug
flow="$(dirname "$0")/idle/open.yaml"
wait_sec=10
max_frames=10
failed=0

open_page() { maestro test -e PAGE="$1" "$flow" || { echo "::error::idle frames: could not open $1"; exit 1; }; }

frames_drawn() { adb shell dumpsys gfxinfo "$app" | tr -d '\r' | awk '/^Total frames rendered:/ { print $4; exit }'; }

# Another app's "isn't responding" would cover the page: show no new one, and close one from the emulator's start.
# app-faults.sh finds Stride's own in the log.
adb shell settings put global hide_error_dialogs 1
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS > /dev/null || true

open_page loaded
for page in today progress run coach; do
  open_page "$page"
  sleep "$wait_sec"
  # Opening the page drew frames, so a count of 0 here means that the counter does not work, not that nothing moved.
  opening="$(frames_drawn)"
  adb shell dumpsys gfxinfo "$app" reset > /dev/null
  sleep "$wait_sec"
  frames="$(frames_drawn)"
  echo "idle frames: $page drew ${opening:-nothing readable} while opening, then ${frames:-nothing readable} in ${wait_sec}s (at most $max_frames)"
  if ! [[ "$opening" =~ ^[1-9][0-9]*$ ]]; then
    echo "::error::idle frames: the counter saw nothing drawn while $page opened"
    failed=1
  fi
  if ! [[ "$frames" =~ ^[0-9]+$ ]]; then
    echo "::error::idle frames: no frame count for $page"
    failed=1
  elif (( frames > max_frames )); then
    echo "::error::idle frames: $page drew $frames frames in ${wait_sec}s while nobody touched it"
    failed=1
  fi
done
exit "$failed"
