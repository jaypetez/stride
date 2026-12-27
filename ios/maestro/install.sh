#!/usr/bin/env bash
# Installs the Maestro CLI for ios.yml and ios-e2e.yml, in a step of its own before any journey runs.
#
#   MAESTRO_VERSION=2.12.1 ios/maestro/install.sh
#
# The installer downloads from two hosts, and a Mac that cannot resolve one of them for a second must not turn a green
# test run red. So the download is tried up to 3 times; it counts only once `maestro --version` works. Nothing here runs
# a journey, and a journey that fails is never run again.
# On GitHub it also puts Maestro on the PATH of the steps after it.
set -euo pipefail

: "${MAESTRO_VERSION:?set MAESTRO_VERSION to the version to install}"
export MAESTRO_VERSION
bin="$HOME/.maestro/bin"
tries=3
pause="${MAESTRO_INSTALL_PAUSE_SEC:-15}"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

installed() {
  curl -fsSL --max-time 120 "https://get.maestro.mobile.dev" -o "$work/install.sh" &&
    bash "$work/install.sh" &&
    "$bin/maestro" --version
}

for try in $(seq 1 "$tries"); do
  if installed; then
    if [ -n "${GITHUB_PATH:-}" ]; then echo "$bin" >> "$GITHUB_PATH"; fi
    exit 0
  fi
  echo "Installing Maestro $MAESTRO_VERSION failed (try $try of $tries)." >&2
  if [ "$try" -lt "$tries" ]; then sleep "$pause"; fi
done

echo "::error::Maestro $MAESTRO_VERSION could not be installed in $tries tries. No journey has run: this is the download, not the app."
exit 1
