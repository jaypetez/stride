#!/usr/bin/env bash
# Runs Maestro flows on an iOS simulator (IOS-070), for ios.yml and ios-e2e.yml.
#
#   ios/maestro/run.sh "<simulator name>" <path/to/Stride.app> [maestro test arguments...]
#
# Finds the named simulator on the newest runtime that has it, boots it (if it is
# not booted yet), stops its push daemon, waits for it to settle, installs the simulator build of the app and runs
# `maestro test` on that device with the remaining arguments. With
# APPEARANCE=dark|light it sets the simulator's appearance first (the dark flow)
# and puts it back to light afterwards. Needs Xcode, Node and Maestro on PATH;
# never touches the network beyond what Maestro itself does.
set -euo pipefail

if [ "$#" -lt 2 ]; then
  echo "usage: $0 \"<simulator name>\" <Stride.app> [maestro test arguments...]" >&2
  exit 2
fi
name="$1"
app="$2"
shift 2

if [ ! -d "$app" ]; then
  echo "error: no app bundle at $app" >&2
  exit 1
fi

settle="$(dirname "$0")/../settle-simulator.sh"
udid=$("$settle" --boot-only "$name")
# The simulator's push daemon keeps a CI Mac so busy that taps and swipes stall (#1170). Stride has
# no push notifications, so stop it, before waiting for the simulator to settle.
xcrun simctl spawn "$udid" launchctl remove com.apple.apsd || true
"$settle" "$name" > /dev/null

xcrun simctl install "$udid" "$app"

if [ -n "${APPEARANCE:-}" ]; then
  xcrun simctl ui "$udid" appearance "$APPEARANCE"
  trap 'xcrun simctl ui "$udid" appearance light || true' EXIT
fi

maestro test --platform ios --device "$udid" "$@"
