#!/usr/bin/env bash
# Builds the shared Kotlin engine as StrideEngineKt.xcframework and puts it where Package.swift's binary target
# expects it (Frameworks/, git-ignored). macOS only: Kotlin/Native links iOS frameworks only there (ADR 0012).
#
#   ios/Packages/StrideEngine/build-xcframework.sh
#
# Runs `assembleStrideEngineXCFramework` (android/core/shared: the release XCFramework, slices ios-arm64 and
# ios-arm64-simulator), adds the package's PrivacyInfo.xcprivacy to each framework, then prints the build time and the framework size; in GitHub Actions it also writes them
# to the job summary. Run it again after any change under android/core/.
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
root="$(cd "$here/../../.." && pwd)"
name=StrideEngineKt
built="$root/android/core/shared/build/XCFrameworks/release/$name.xcframework"

if [ "$(uname -s)" != "Darwin" ]; then
  echo "build-xcframework.sh: the iOS framework builds only on macOS (Kotlin/Native iOS targets)." >&2
  exit 1
fi

start=$(date +%s)
"$root/android/gradlew" -p "$root/android" :core:shared:assembleStrideEngineXCFramework --stacktrace
secs=$(( $(date +%s) - start ))

test -d "$built" || { echo "build-xcframework.sh: $built was not built" >&2; exit 1; }
rm -rf "$here/Frameworks/$name.xcframework"
mkdir -p "$here/Frameworks"
cp -R "$built" "$here/Frameworks/"

xcf="$here/Frameworks/$name.xcframework"
# Each framework carries the engine's privacy manifest, as Apple asks of SDK frameworks: Xcode copies the framework
# into the app, and the privacy report (scripts/ios-privacy-report.mjs --app) wants a manifest in every framework.
for fw in "$xcf"/*/"$name.framework"; do
  cp "$here/Sources/StrideEngine/PrivacyInfo.xcprivacy" "$fw/PrivacyInfo.xcprivacy"
done
header=$(find "$xcf" -path "*ios-arm64/*" -name "$name.h" | head -1)
{
  echo "### StrideEngineKt.xcframework"
  echo "- \`assembleStrideEngineXCFramework\`: ${secs}s"
  echo "- XCFramework size: $(du -sh "$xcf" | cut -f1)"
  for slice in "$xcf"/*/; do
    bin="$slice$name.framework/$name"
    [ -f "$bin" ] && echo "- $(basename "$slice") static library: $(du -h "$bin" | cut -f1)"
  done
  [ -n "$header" ] && echo "- Objective-C header: $(wc -l < "$header" | tr -d ' ') lines"
} | tee -a "${GITHUB_STEP_SUMMARY:-/dev/null}"
