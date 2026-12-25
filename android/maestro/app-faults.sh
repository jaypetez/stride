#!/usr/bin/env bash
# Fails when Android logged a crash or an "isn't responding" (ANR) of Stride. The emulator hides error dialogs, so that
# one of another app cannot cover a flow; this keeps our own faults from being hidden with them.
# Run after the flows: android/maestro/app-faults.sh <folder for the logs>
set -uo pipefail

app=org.stride.app.debug
out="${1:?folder for the logs}"
mkdir -p "$out"

adb logcat -d -b events > "$out/logcat-events.txt" || { echo "::error::app faults: the event log could not be read"; exit 1; }
adb logcat -d -b crash > "$out/logcat-crash.txt" || { echo "::error::app faults: the crash log could not be read"; exit 1; }

# Stride was started, so its start is in the log; without it the log was cut and proves nothing.
if ! grep -qE "am_proc_start.*[[,]$app[],/]" "$out/logcat-events.txt"; then
  echo "::error::app faults: the event log does not show Stride starting"
  exit 1
fi
# am_crash and am_anr lines: [user, pid, process, ...]
faults="$(grep -E "am_(crash|anr)[^[]*\[[0-9]+,[0-9]+,$app[,:]" "$out/logcat-events.txt")"
if [ -n "$faults" ]; then
  echo "::error::app faults: Stride crashed or stopped responding"
  echo "$faults"
  grep -A 40 "Process: $app" "$out/logcat-crash.txt" | head -120
  exit 1
fi
echo "app faults: no crash and no ANR of $app"
