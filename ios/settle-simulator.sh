#!/usr/bin/env bash
# Boots an iOS simulator and waits for it to settle, for maestro/run.sh and ios.yml's test steps.
#
#   ios/settle-simulator.sh [--boot-only] "<simulator name>"
#
# --boot-only waits until the simulator has booted but not until its startup load has passed, for tests that touch
# nothing on screen (ios.yml's unit tests).
# Uses the named simulator on the newest runtime that has it. Prints its UDID on stdout, progress on stderr.
set -euo pipefail

boot_only=false
if [ "${1:-}" = "--boot-only" ]; then
  boot_only=true
  shift
fi
if [ "$#" -ne 1 ]; then
  echo "usage: $0 [--boot-only] \"<simulator name>\"" >&2
  exit 2
fi
name="$1"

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
echo "Simulator: $name ($udid)" >&2

xcrun simctl boot "$udid" 2>/dev/null || true
# Always wait for the boot itself: while a simulator boots, xcodebuild can fail to see any simulator at all and stop
# with "Unable to find a device matching the provided destination specifier" (run 51689792445, started seconds after the boot).
xcrun simctl bootstatus "$udid" -b >&2
if [ "$boot_only" = true ]; then
  echo "$udid"
  exit 0
fi
# A simulator that has just booted starts dozens of widgets and services at once. On
# CI's 3-core Macs that stalls it for most of a minute at a time: Maestro's driver quits
# when a screenshot times out, and an XCUITest touch can get lost. Wait (at most 8
# minutes) until three screenshots in a row are quick and the startup load has passed.
settle() {
  local deadline=$((SECONDS + 480)) quick=0 begin took load
  while [ "$quick" -lt 3 ] && [ "$SECONDS" -lt "$deadline" ]; do
    begin=$SECONDS
    xcrun simctl io "$udid" screenshot "${TMPDIR:-/tmp}/settle.png" >/dev/null 2>&1 || true
    took=$((SECONDS - begin))
    load=$(sysctl -n vm.loadavg | awk '{ print int($2) }')
    if [ "$took" -le 3 ] && [ "$load" -lt 150 ]; then quick=$((quick + 1)); else quick=0; fi
    echo "Settling: screenshot ${took}s, load ${load}" >&2
    sleep 5
  done
  if [ "$quick" -lt 3 ]; then echo "The simulator is still busy after 8 minutes; going on anyway." >&2; fi
}
settle

echo "$udid"
