#!/usr/bin/env bash
# Resolves what a lane is about to download from Maven Central: the formatter, the unit tests' classpaths and
# Robolectric's Android jars. Maven Central sometimes answers 429 for what is not in the read-only caches. This runs no
# test, lint or detekt, and it tries again for that answer alone; nothing after it is retried.
# Usage: resolve.sh "<the lane's Gradle tasks>"
set -uo pipefail

gradle=(./android/gradlew -p android)
init="$PWD/.github/revamp/resolve-tests.init.gradle"
log="${RUNNER_TEMP:-/tmp}/resolve.log"
# The jar Robolectric runs SDK 36 on (StrideSdk.ROBOLECTRIC_SDK); its version belongs to Robolectric's own.
android_all=16-robolectric-13921718-2-i7

test_tasks() {
  local task all=no
  for task in $1; do
    case "$task" in
      -*) ;;
      :*:*[Tt]est* | :*:check | :*:kover* | :*:*Roborazzi*) echo "${task%:*}:resolveTestClasspaths" ;;
      :*) ;;
      check | *[Tt]est* | kover* | *Roborazzi*) all=yes ;;
    esac
  done
  [ "$all" = no ] || echo resolveTestClasspaths
}

robolectric() {
  local dir="$HOME/.m2/repository/org/robolectric/android-all-instrumented/$android_all" file
  local url="https://repo.maven.apache.org/maven2/org/robolectric/android-all-instrumented/$android_all"
  mkdir -p "$dir"
  for file in android-all-instrumented-$android_all.{pom.sha512,pom,jar.sha512,jar}; do
    [ -s "$dir/$file" ] || { curl -fsSL -o "$dir/$file.part" "$url/$file" && mv "$dir/$file.part" "$dir/$file"; } || return 1
  done
  echo "Robolectric's Android jar is there"
}

resolve() {
  "${gradle[@]}" spotlessApply --dry-run || return 1
  [ "${#tests[@]}" -gt 0 ] || return 0
  "${gradle[@]}" --no-configuration-cache -I "$init" "${tests[@]}" || return 1
  robolectric
}

mapfile -t tests < <(test_tasks "$1" | sort -u)
for pause in 60 120 240 0; do
  resolve 2>&1 | tee "$log" && exit 0
  grep -qE 'status code 429|error: 429|Too Many Requests' "$log" || exit 1
  [ "$pause" -gt 0 ] || break
  echo "Maven Central refused with 429; trying again in ${pause}s"
  sleep "$pause"
done
exit 1
