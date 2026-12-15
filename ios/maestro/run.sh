#!/usr/bin/env bash
# Runs Maestro flows on an iOS simulator (IOS-070), for ios.yml and ios-e2e.yml.
#
#   ios/maestro/run.sh "<simulator name>" <path/to/Stride.app> [maestro test arguments...]
#
# Finds the named simulator on the newest runtime that has it, boots it (if it is
# not booted yet), installs the simulator build of the app and runs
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
xcrun simctl install "$udid" "$app"

if [ -n "${APPEARANCE:-}" ]; then
  xcrun simctl ui "$udid" appearance "$APPEARANCE"
  trap 'xcrun simctl ui "$udid" appearance light || true' EXIT
fi

maestro test --platform ios --device "$udid" "$@"
