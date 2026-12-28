#!/usr/bin/env bash
# swift-format and SwiftLint for the iOS app and the engine package, on Linux with Docker: ios.yml's `lint` job, which
# runs before any Mac is asked for. No Mac or Swift is needed to run it by hand.
#
#   ios/lint.sh          check; on a format mismatch it prints the patch and leaves the files as they were
#   ios/lint.sh --fix    apply swift-format, then check
#
# Both tools see what they see on a Mac: swift-format is the one in the Swift image, whose version is the pinned Xcode's
# (an Xcode upgrade changes both), and SwiftLint uses that image's SourceKit. Without a SourceKit it takes Swift 5.0 and
# leaves out every rule for a newer one without a word, and with a warning the rules that read the syntax from it. So the
# script first checks that it finds one violation of each kind in ios/lint-check.txt, and any warning of SwiftLint's own
# (a rule it skips, SourceKit missing, a rule or key the configuration names wrong) fails the lint.
set -euo pipefail

SWIFT_IMAGE="swift:6.3.3-noble@sha256:d537278870c89bf370127584b7953f11885b9255b64970e681f7473a7cebfbc6"
SWIFTLINT_VERSION="0.65.1"
SWIFTLINT_SHA256="caeed6f4a679c35539ffaf124f6c4ab4a8416917f7d8796279dc52b74026059d"

fix=false
case "${1:-}" in
  "") ;;
  --fix) fix=true ;;
  *) echo "usage: $0 [--fix]" >&2; exit 2 ;;
esac

ios=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

curl -fsSL --retry 3 -o "$work/swiftlint.zip" \
  "https://github.com/realm/SwiftLint/releases/download/$SWIFTLINT_VERSION/swiftlint_linux_amd64.zip"
echo "$SWIFTLINT_SHA256  $work/swiftlint.zip" | sha256sum -c -
# `swiftlint` and not `swiftlint-static`, which has no SourceKit.
unzip -q "$work/swiftlint.zip" swiftlint -d "$work"

mount=ro
if [ "$fix" = true ]; then mount=rw; fi
docker run --rm -i --platform linux/amd64 --network none --user "$(id -u):$(id -g)" -e HOME=/tmp -e FIX="$fix" \
  -e LINUX_SOURCEKIT_LIB_PATH=/usr/lib \
  -v "$ios:/ios:$mount" -v "$work/swiftlint:/usr/local/bin/swiftlint:ro" -w /ios "$SWIFT_IMAGE" bash -s <<'IN_IMAGE'
{ # Read to its end before it runs, so that no command below can read the rest of it as its input.
set -uo pipefail
status=0
sources=(Stride StrideWidgets StrideTests StrideUITests
  Packages/StrideEngine/Package.swift Packages/StrideEngine/Sources Packages/StrideEngine/Tests)
swift --version 2>&1
echo "swift-format $(swift format --version)"
echo "SwiftLint $(swiftlint version)"

# Fails when SwiftLint warns about itself: a violation's line starts with its file, these do not.
own_warnings() {
  if grep -E "^(warning|error): " "$1"; then
    echo "::error::SwiftLint did not run every rule as configured: see its warnings above."
    return 1
  fi
}

swiftlint lint --strict --no-cache --use-stdin < lint-check.txt > /tmp/check.log 2>&1
for rule in void_function_in_ternary statement_position vertical_whitespace_closing_braces; do
  if ! grep -q "($rule)" /tmp/check.log; then
    echo "::error::SwiftLint leaves out rules here: it does not find $rule in ios/lint-check.txt."
    status=1
  fi
done
own_warnings /tmp/check.log || status=1
if [ "$status" -ne 0 ]; then cat /tmp/check.log; exit 1; fi

if [ "$FIX" = true ]; then
  swift format format --in-place --recursive "${sources[@]}" || status=1
fi
# The patch, for whoever has no swift-format of their own.
formatted=$(mktemp -d)
cp -r --parents .swift-format "${sources[@]}" "$formatted"
(cd "$formatted" && swift format format --in-place --recursive "${sources[@]}") || status=1
for source in "${sources[@]}"; do
  diff -ru "$source" "$formatted/$source" | sed "s|$formatted/||" || status=1
done
if [ "$status" -ne 0 ]; then
  echo "::error::swift-format: run ios/lint.sh --fix, or 'git apply -p0 --directory=ios' the patch above."
fi
swift format lint --strict --recursive "${sources[@]}" || status=1
swiftlint lint --strict --no-cache > /tmp/lint.log 2>&1 || status=1
grep -v "^Linting '" /tmp/lint.log
own_warnings /tmp/lint.log || status=1
exit "$status"
}
IN_IMAGE
