#!/usr/bin/env bash
# Runs Maestro flows on an iOS simulator (IOS-070), for ios.yml and ios-e2e.yml.
#
#   ios/maestro/run.sh "<simulator name>" <path/to/Stride.app> [maestro test arguments...]
#
# Finds the named simulator on the newest runtime that has it, boots it (if it is
# not booted yet), waits for it to settle, installs the simulator build of the app and runs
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

# The UDID of the available device called $name, on the newest runtime (runtime
# keys sort by version within a platform, e.g. ...SimRuntime.iOS-26-0).
udid=$(xcrun simctl list devices available -j | node -e '
  let input = "";
  process.stdin.on("data", (chunk) => { input += chunk; });
  process.stdin.on("end", () => {
    const devices = JSON.parse(input).devices;
    const ids = Object.keys(devices).sort().flatMap((runtime) =>
      devices[runtime].filter((device) => device.name === process.argv[1]).map((device) => device.udid));
    if (ids.length === 0) process.exit(1);
    console.log(ids[ids.length - 1]);
  });
' "$name") || {
  echo "error: no available simulator named \"$name\"" >&2
  xcrun simctl list devices available >&2
  exit 1
}
echo "Simulator: $name ($udid)"

xcrun simctl boot "$udid" 2>/dev/null || true
xcrun simctl bootstatus "$udid" -b
# A simulator that has just booted starts dozens of widgets and services at once. On
# CI's 3-core Macs that stalls it for most of a minute at a time, and Maestro's driver
# quits when a screenshot times out. Wait (at most 8 minutes) until three screenshots
# in a row are quick and the startup load has passed.
settle() {
  local deadline=$((SECONDS + 480)) quick=0 begin took load
  while [ "$quick" -lt 3 ] && [ "$SECONDS" -lt "$deadline" ]; do
    begin=$SECONDS
    xcrun simctl io "$udid" screenshot "${TMPDIR:-/tmp}/settle.png" >/dev/null 2>&1 || true
    took=$((SECONDS - begin))
    load=$(sysctl -n vm.loadavg | awk '{ print int($2) }')
    if [ "$took" -le 3 ] && [ "$load" -lt 150 ]; then quick=$((quick + 1)); else quick=0; fi
    echo "Settling: screenshot ${took}s, load ${load}"
    sleep 5
  done
  if [ "$quick" -lt 3 ]; then echo "The simulator is still busy after 8 minutes; running the flows anyway."; fi
}
settle

xcrun simctl install "$udid" "$app"

if [ -n "${APPEARANCE:-}" ]; then
  xcrun simctl ui "$udid" appearance "$APPEARANCE"
  trap 'xcrun simctl ui "$udid" appearance light || true' EXIT
fi

maestro test --platform ios --device "$udid" "$@"
