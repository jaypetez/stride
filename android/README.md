# Stride for Android

The native Android app (Kotlin + Jetpack Compose). For the solo Garmin MVP it is
**local-only**: each user connects their own Garmin Personal API key and every
metric is computed on the device by `core:science`
([ADR 0010](../docs/adr/0010-solo-garmin-mvp.md), [ADR 0007](../docs/adr/0007-android-architecture.md)).

This is a standalone Gradle build — not part of the pnpm workspace.

## Requirements
- JDK 21 (`JAVA_HOME`), Android SDK with platform `android-37.0`. The `pnpm` commands below find the SDK in
  `ANDROID_HOME`, `ANDROID_SDK_ROOT`, `sdk.dir` in `android/local.properties`, or Android Studio's default
  install folder (`%LOCALAPPDATA%\Android\Sdk`, `~/Library/Android/sdk`, `~/Android/Sdk`). Raw `gradlew`
  calls need `ANDROID_HOME` or `local.properties`.
- Run every command from the repo root: the wrapper lives at `android/gradlew` (`android\gradlew.bat` on Windows).
- No secrets. Every test runs offline.

## Commands
| Command | What it does |
|---|---|
| `pnpm check:android` | The Android gate: `./android/gradlew -p android check` (skips if `android/` is absent). |
| `pnpm android:apk` | Debug APK in `android/app/build/outputs/apk/debug/` (`assembleDebug`, SDK found for you). |
| `pnpm gradle <tasks>` | Any Gradle task with the same SDK detection, e.g. `pnpm gradle :app:assembleRelease`. |
| `./android/gradlew -p android assembleDebug` | The same debug APK through the wrapper directly. |
| `./android/gradlew -p android testDebugUnitTest` | JVM + Robolectric unit tests. |
| `./android/gradlew -p android :core:science:test` | Pure-Kotlin science parity tests against `contracts/science-golden/`. On the JVM (`jvmTest`); the same `commonTest` runs on the iOS simulator as `:core:science:iosSimulatorArm64Test`, macOS only (CI's `ios-simulator` job). |
| `./android/gradlew -p android :core:shared:test` | The shared demo season, coach facts and number check (IOS-013), against the Kotlin-generated `demo-season.json` and `coach-facts.json` goldens; add `-PupdateGoldens=true` to `:core:shared:jvmTest` to rewrite them ([README](../contracts/science-golden/README.md)). Also runs on the iOS simulator as `:core:shared:iosSimulatorArm64Test`. |
| `./android/gradlew -p android verifyRoborazziDebug` | Screenshot tests against the committed baselines. |
| `./android/gradlew -p android recordRoborazziDebug` | Re-record baselines (read [screenshots.md](../docs/testing/screenshots.md) first). |
| `./android/gradlew -p android detekt spotlessCheck lintDebug` | Static analysis (Detekt + Compose rules, ktlint, Android Lint). |
| `./android/gradlew -p android checkHardcodedText` | Fails on user-facing text hard-coded in Kotlin UI code; strings belong in `res/values/strings.xml` (AUD-034). |
| `./android/gradlew -p android spotlessApply` | Auto-format Kotlin and `.kts`. |
| `./android/gradlew -p android koverHtmlReport` | Aggregated coverage report (threshold: 60% lines, see root `build.gradle.kts`). |
| `./android/gradlew -p android :app:assembleRelease` | R8-minified release APK (debug-signed without release secrets). CI builds it on every Android PR. |
| `./android/gradlew -p android :benchmarks:assemble` | Compile the Baseline Profile generator and the Macrobenchmarks (ANDF-011). CI does this on every Android PR. |
| `./android/gradlew -p android :app:generateBaselineProfile` | Regenerate `app/src/main/generated/baselineProfiles/baseline-prof.txt` on the `pixel6Api34` Gradle Managed Device (downloads the AOSP API 34 image and boots it; needs hardware acceleration). Commit the result. Runs nightly in `android-nightly.yml`. |
| `./android/gradlew -p android :benchmarks:pixel6Api34BenchmarkReleaseAndroidTest` | Macrobenchmarks: cold startup, and scrolling Today, Runs, a run, the plan week, a session and the race page, without and with the profile (the `Require` cases fail if profileinstaller did not install it). Nightly too. |
| `./android/gradlew -p android connectedDebugAndroidTest` | Instrumented tests on a running emulator/device (the SecretStore round trip on the real Keystore). |
| `maestro test android/maestro/ --exclude-tags=dark` | Offline Maestro flows on an emulator with the debug APK installed: demo smoke, plan, plan adapt (re-plan, undo, mark done, illness check-in), wipe, rotation/process death. |
| `android/maestro/idle-frames.sh` | Battery check on an emulator with the debug APK installed: opens the loaded demo and fails when Today, Progress, a run or the coach keeps drawing while nobody touches it. |
| `android/maestro/app-faults.sh <folder>` | After the flows: fails when Android logged a crash or an "isn't responding" of Stride, and saves the log to the folder. Needed because CI's emulator hides error dialogs, so that another app's cannot cover a flow. |
| `adb shell cmd uimode night yes && maestro test android/maestro/ --include-tags=dark` | The dark-mode flow (switch back with `night no`). |

`check` runs unit tests, Android Lint, Detekt, ktlint, `checkHardcodedText` and `koverVerify` (the 60%
aggregate plus per-module floors in `build-logic/.../CoverageFloors.kt`). CI adds
`-Proborazzi.test.verify=true` so the same test run also verifies screenshots, builds
`:app:assembleRelease`, and runs an emulator job (instrumented tests + the Maestro
smoke flow) on every Android PR. The other Maestro flows run nightly (`android-e2e.yml`).
PRs also compile `:benchmarks` and check the release APK carries the Baseline Profile
(`assets/dexopt/baseline.prof`); generating it and running the Macrobenchmarks needs an
emulator, so that happens nightly (`android-nightly.yml`), which uploads a changed profile
as an artifact to commit. `node scripts/baseline-profile.mjs` warns (in CI, as an
annotation) when the committed profile is the hand-written seed again or lacks one of the
main screens.

### Benchmark numbers
CI's emulator shares a virtual machine and draws without a GPU, so its numbers are noisy and
far slower than a phone. Compare only medians from the same run, or from builds measured side
by side on the same emulator; never quote them as what a user sees.

## Test tags: how journeys find things
The Maestro flows (`maestro/`) and the benchmark journeys (`benchmarks/`) tap and wait for
Stride's own controls by **test tag only**, never by the words on screen.

- Every control a journey could touch has a `Modifier.testTag("<screen>.<thing>")`: lower case,
  parts joined by dots, `camelCase` inside a part (`today.session`, `plan.edit.timeOff`). One
  thing of many ends in its number, date or wire name (`plan.week.3`). A few older tags use
  `-` or `_`; keep them, but do not add more.
- The tag goes on the control itself, not on its label. Never build it from translated text.
- Shared tags are constants in `core/ui/.../TestTags.kt`. Renaming one means changing the flows too.
- A dialog, sheet or menu is a window of its own and needs
  `Modifier.semantics { testTagsAsResourceId = true }`, as the app's root has.
- In a flow, `.*` in an id stands for anything (`plan.session.*actions`); a benchmark journey
  names ids through `tag(...)` and `tagMatching(...)`.

`node scripts/android-test-ids.mjs` (in `pnpm test:scripts`) fails on an id that no `testTag`
defines and on a selector by text. The list of all tags is
[TESTTAGS.md](../docs/design/revamp/TESTTAGS.md).

Text is allowed only for Android's own dialogs, which have no tags:

| System dialog | Text the flows use |
|---|---|
| "… isn't responding", which slow emulators show for the launcher | `.*isn't responding.*`, then the button `Wait` |

## Modules
```
app                     shell: Navigation 3 + adaptive navigation suite, Hilt root, manifest
core:model              domain models (Kotlin Multiplatform: jvm + iOS, ADR 0012)
core:common             dispatchers, application scope, clock, results (pure Kotlin + Hilt)
core:science            Kotlin port of packages/core science (Kotlin Multiplatform: jvm + iOS, parity-tested)
core:shared             demo season, coach FACTS builders, number check: shared with iOS (KMP, IOS-013)
core:navigation         route keys + StrideNavigator (the "api" half of each feature)
core:designsystem       StrideTheme (Night track palette), Inter/Barlow Condensed fonts, Phosphor icons, art, components
core:ui                 shared Compose helpers: insets, window size classes, formatting
core:testing            MainDispatcherRule, HiltTestRunner, fake clock, screenshot qualifiers
benchmarks              Baseline Profile generator + startup/scroll Macrobenchmarks (com.android.test, device only)
feature:*               screens; each contributes EntryProviderInstallers via Hilt @IntoSet
feature:widget          home-screen widgets (Glance): no screen, the app starts its WidgetUpdater
feature:debug           debug builds only: demo scenarios (You → Demo and debug), see ../docs/design/revamp/DEMO.md
```
Convention plugins live in `build-logic/convention` (`stride.android.application`,
`stride.android.library(.compose)`, `stride.android.feature`, `stride.android.hilt`,
`stride.android.room`, `stride.android.roborazzi`, `stride.android.test`, `stride.jvm.library`, `stride.kmp.library`). SDK levels
(compile 37, target 36, min 28) are set once in `StrideSdk.kt`; every version lives in
`gradle/libs.versions.toml`.

`stride.kmp.library` makes `core:model`, `core:science` and `core:shared` Kotlin Multiplatform
(ADR 0012, IOS-012/IOS-013): targets `jvm` (what the Android modules depend on, unchanged), `iosArm64` and
`iosSimulatorArm64`, with sources in `src/commonMain` and tests in `src/commonTest`
(`src/jvmTest` for JVM-only tests such as `JsNumberOracleTest`). The iOS targets build only
on macOS; Windows and Linux skip them (`kotlin.native.ignoreDisabledTargets=true` in
`gradle.properties`), so no Mac is needed for `pnpm check:android`. CI's macOS
`ios-simulator` job in `android.yml` runs the same tests, goldens included, on the iOS
simulator when `android/core/**`, the Gradle build or `contracts/science-golden/**` change.

## Brand (Night track)
The theme, fonts, icons, art and launcher icon come from the brand kit in `assets/brand/`
(RACE-001). Colours in `core/designsystem/.../theme/Color.kt` mirror `tokens.json` and are
checked by `ContrastTest`. The resources are generated, not hand-edited: after changing the
kit run `node scripts/brand-android.mjs` (vector drawables, fonts, launcher layers) and add
`--art` to re-render the Fluent Emoji PNGs (needs Playwright's Chromium). Use
`StrideIcon` (Phosphor) for new icons; Material icons are a fallback only. Dynamic colour
stays off unless the user turns it on in Settings.

## Navigation
Each feature contributes `EntryProviderInstaller`s (`EntryProviderScope<NavKey>.() -> Unit`)
with `@Provides @IntoSet` in an `ActivityRetainedComponent` module. The shell
(`app/.../ui/StrideApp.kt`) keeps one saveable back stack per top-level
destination, so tabs keep their state, and back stacks survive process death.
Screens navigate with `LocalNavigator.current.navigate(SomeRoute)`.

## Debug-only tools
Debug builds install **StrictMode** (thread + VM policies, `penaltyLog`) from
`app/src/debug/.../DebugTools.kt` and include **LeakCanary** as a
`debugImplementation`. Release builds use a no-op `DebugTools` and have neither:
`./android/gradlew -p android :app:dependencies --configuration releaseRuntimeClasspath | grep -i leakcanary` prints nothing.

## Running on a Raspberry Pi / arm64 Linux
Google ships `aapt2` only for x86_64 Linux. On arm64 hosts install
`qemu-user-static` plus `libc6-amd64-cross`/`libstdc++6-amd64-cross` and link the
x86_64 loader (`/lib64/ld-linux-x86-64.so.2`); builds then work, just slower.
Keep `org.gradle.workers.max=2` in `~/.gradle/gradle.properties` on 8 GB machines.
