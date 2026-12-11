# 0012. iOS app architecture: SwiftUI on the shared Kotlin engine

- Status: Accepted
- Date: 2026-12-10

## Context

The iPhone & iPad workstream (IOS, `tools/factory/src/backlog/ios.ts`)
wants an app with full parity with the Solo Garmin Android app
([ADR 0010](0010-solo-garmin-mvp.md)): sync, load and form, VDOT, races and
PRs, the Daniels plan with its adaptive re-plan, the VDOT chart, the methods
pages and the opt-in coach. About 40 issues build on one architecture, so it
is decided here, with evidence, before they start.

The forces:

- **Stride already has two science engines.** `packages/core` (TypeScript)
  serves the web, CLI, API and MCP surfaces. `android/core/science` +
  `android/core/model` (Kotlin, 46 files, about 17,600 lines) is a port of
  it, held to `contracts/science-golden/*.json` by the parity tests. A third
  port in Swift would add a third copy of every formula, plan rule,
  re-plan rule and JS-compatible number format, and a third place for them
  to drift.
- **Most of the Kotlin engine is already portable.** It is pure Kotlin plus
  kotlinx-serialization. About 15 of its 46 files touch JVM-only APIs: `java.time`
  (6 files), and `java.math.BigDecimal` / `java.lang.Math` (mostly through
  `util/Js.kt`, the JavaScript number semantics that make pace strings match
  TypeScript byte for byte).
- **ADR 0007** says a future iOS app would be native Swift and rules out a
  cross-platform UI layer. It does not rule out sharing the engine.
- **There is no Mac.** Development is on Windows. Kotlin/Native iOS targets
  and every Swift build link only on macOS, so every iOS claim must be proven
  on GitHub's macOS runners, never locally.
- **Apple's rules** (checked 2026-12-10): uploads need Xcode 26 and the iOS 26
  SDK; there is no APK-style sideloading for individuals; personal health
  data must not go to iCloud (App Review 5.1.3); a third-party AI needs
  explicit consent (5.1.2(i)).

## Decision

### 1. One engine per language, exactly two implementations (hard rule)

There are **exactly two** implementations of Stride's science and planning,
**never three**:

| Implementation | Serves | Role |
|---|---|---|
| `packages/core` (TypeScript) | web, CLI, API, MCP | **Source of truth.** `pnpm science:golden` writes `contracts/science-golden/*.json` from it. |
| `android/core/model` + `android/core/science` (Kotlin, becoming Kotlin Multiplatform) | **Android and iOS** | The phone engine. Must reproduce every golden. Compiled for JVM (Android) and iOS from the **same source files**. |

**Core logic must not be duplicated between Android and iOS.** Everything
below comes from the shared Kotlin engine, and Swift reaches it **only**
through the `StrideEngine` facade (IOS-014):

- every number: load, NGP, TRIMP, CTL/ATL/TSB, ACWR, ramp, zones, VDOT and
  its resolver and history, readiness, efficiency, best efforts, race
  detection, heat adjustment;
- every plan: the Daniels plan builder, caps, steps and step text, the
  guardrails, plan-to-run matching and progress, the re-plan, VDOT
  checkpoints, disruptions, the next-workout planner, `planToday`, ICS text;
- every pace ladder, race prediction, fused range and goal assessment;
- the demo season (IOS-013), the coach's fact builders and the number check
  that drops reply sentences with unknown numbers;
- the JavaScript-compatible number and date formatting in `util/Js.kt`
  (`toFixed`, `jsRound`, `jsString`, `DateKeys`): any number the app shows
  as text is formatted by the engine or passed through unchanged.

**Swift is UI, platform I/O and presentation only:** SwiftUI views and
navigation, GRDB storage, Keychain, `URLSession` calls to Garmin and
Anthropic, HealthKit, background tasks, notifications, localisation of
labels, and chart geometry (mapping engine values to points). Storage stays
dumb too: SQL queries load and save rows; aggregates such as weekly volume
or a 42-day load are computed by the engine, not in SQL.

If Swift needs a number the engine does not expose, the fix is a new engine
function (in TypeScript first if it is a science rule, then Kotlin, with a
golden), plus a facade entry, never Swift arithmetic. The same rule already
holds for Android's feature modules (AGENTS.md "Compute-in-code").

The TypeScript engine stays the source of truth: a science change lands in
`packages/core`, `pnpm science:golden` regenerates the goldens, and the
Kotlin engine follows. Kotlin-only shared code with no TypeScript twin (the
demo season, coach facts) gets a Kotlin-generated golden, documented in
`contracts/science-golden/README.md` (IOS-013).

### 2. How the rule is enforced

1. **Same goldens, same Kotlin, two platforms.** `core:model` and
   `core:science` become KMP modules (IOS-012) with targets `jvm`,
   `iosArm64` and `iosSimulatorArm64`. The golden tests move to `commonTest`
   and run on the JVM (Ubuntu CI) and on the iOS simulator (macOS CI)
   against the same `contracts/science-golden/*.json`. The spike already ran
   one `commonTest` on both (`jvmTest` and `iosSimulatorArm64Test`).
2. **Swift bridge tests.** The `StrideEngine` Swift package's tests call the
   facade with golden inputs and assert golden outputs (IOS-014), proving
   doubles, optionals, enums and dates survive the bridge. Every facade
   entry point has at least one bridge test.
3. **A cheap static guard in `pnpm check`** (`pnpm guard:ios`, IOS-015;
   runs on Windows and Ubuntu, no Mac, and in CI's lint job):
   `scripts/ios-engine-guard.mjs` scans `ios/**/*.swift` (skipping the
   facade package `ios/Packages/StrideEngine/` and build output; a missing
   `ios/` passes with a notice) and fails, with `file:line:col [rule]`, when
   - a file outside `ios/Packages/StrideEngine/` imports the raw
     Kotlin module (the binary target, e.g. `import StrideEngineKt`); app
     code may only `import StrideEngine` (the facade package);
   - app Swift contains science-shaped code: the engine's constants
     (`1609.344`, `42195`, the Daniels-Gilbert coefficients `0.000104`,
     `0.182258`), transcendental maths (`exp(`, `log(`, `pow(`, `sqrt(`)
     outside chart geometry files, or number formatting of engine values
     (`String(format:`, `.formatted(.number`, `NumberFormatter`); zone
     fractions and the CTL/ATL 42/7-day constants, and arithmetic between a
     literal and a science quantity (`vdot - 1`), count only on a line that
     names one (pace, VDOT, CTL, ATL, TSB, TRIMP, LTHR...), so layout numbers,
     opacity and animation durations never trip it;
   - each exception needs an inline `// engine-guard: allow <reason>`
     comment (on the line or a comment line directly above), so it shows up
     in review; a bare allow without a reason is itself a finding.

   It ships with `node --test` cases (`scripts/ios-engine-guard.test.mjs`: a
   failing fixture per rule, a clean one, the allow comment) like the other
   `scripts/*.test.mjs` gates. The guard is heuristic and prefers precision
   to recall; the bridge and golden tests are the proof, the guard is the
   tripwire. Its rules and constant table are documented in the script.
4. **Review rule.** A PR that adds maths to `ios/` is sent back to add an
   engine function. AGENTS.md gets this line when `ios/` lands (IOS-020).

### 3. UI: native SwiftUI, iOS and iPadOS 18 minimum

SwiftUI for iPhone and iPad (`NavigationSplitView` on iPad, `TabView` on
compact width). Swift 6 language mode. **Minimum OS: iOS/iPadOS 18.0.** It
keeps the Kotlin Swift export path open (which needs 18+), and gives
`@Observable`, Swift Testing, mature `NavigationSplitView` and scene
restoration. Builds use Xcode 26 and the iOS 26 SDK, as App Store Connect
requires.

### 4. Interop: Objective-C headers in a static XCFramework, behind a Swift facade

- Gradle builds a static `XCFramework` from the KMP engine
  (`assemble<Name>ReleaseXCFramework`, slices `ios-arm64` and
  `ios-arm64-simulator`). It is a CI artifact, never committed.
- A local Swift package `ios/Packages/StrideEngine` wraps it as a
  `binaryTarget` and exposes the facade: one entry point per thing the app
  needs (`paces(vdot:)`, `buildPlan`, `matchPlan`, `replan`, `predict`, `pmc`,
  demo season, coach facts), taking and returning plain Swift-friendly types.
- The Kotlin side of the facade lives in `iosMain` and only maps types: no
  `KotlinInt?` boxes (blank values are omitted or use plain optionals of
  Swift structs), lists as Swift arrays, `@Throws` on every entry point so a
  Kotlin `require` becomes a Swift `throws` instead of a crash.

### 5. Storage: GRDB (SQLite), iOS Data Protection, no backup

GRDB on SQLite, with the same tables as Room v4
(`android/core/database/schemas/4.json`) and a test that compares them
(IOS-024). Following [ADR 0011](0011-android-local-db-encryption.md): the
file is not encrypted by the app; it relies on iOS Data Protection
(`NSFileProtectionComplete`, or `completeUntilFirstUserAuthentication` if
background refresh needs it; IOS-024 chose
`completeUntilFirstUserAuthentication` for the background Garmin refresh, see
ADR 0011's iOS note) and is excluded from iCloud and device backup. Secrets go in the Keychain,
`kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly` (IOS-025).

### 6. Distribution: TestFlight

Apple Developer Program membership (IOS-002), signing secrets in a
protected `ios-release` environment (IOS-003), a tag-triggered TestFlight
upload. Friends install with TestFlight (builds expire after 90 days). A
public App Store listing is a later, human decision (IOS-085).

### 7. Pinning and upgrading Kotlin, Xcode and Swift

- **Kotlin:** one version for Android and iOS, from
  `android/gradle/libs.versions.toml` (`kotlin`, today 2.4.21). The KMP
  convention plugin reads the same catalog. Dependabot proposes bumps; a
  Kotlin bump PR must pass `pnpm check:android` (Ubuntu) **and** the `ios`
  workflow (macOS) before merge. The Kotlin/Native toolchain (`~/.konan`) is
  cached in CI keyed on the Kotlin version.
- **Xcode / Swift:** the Swift compiler is the one in the pinned Xcode. The
  `ios` workflow selects an exact Xcode (`sudo xcode-select -s
  /Applications/Xcode_<x.y>.app`) on a pinned runner image (`macos-26`, not
  `macos-latest`), and `ios/README.md` records both. `Package.swift` sets
  `swift-tools-version`; the app target sets Swift 6 mode. An Xcode upgrade
  is its own PR that changes the pinned path, the image and the README, and
  must keep the `ios` workflow green. Apple's yearly SDK minimum (each
  April) is the deadline for that PR.
- **Swift packages** (GRDB, swift-snapshot-testing) are pinned with exact
  versions and a committed `Package.resolved`.

## Options rejected

- **Pure Swift engine port.** A third implementation of about 17,600 lines,
  a third set of golden tests to keep green, and three places for the
  JS-compatible formatting to drift. It breaks the hard rule above.
- **Run the TypeScript engine in JavaScriptCore.** It would share the web's
  engine, but the phone-only shared code (demo season, coach facts, number
  check, Room-shaped progress) is Kotlin, the bridge is stringly typed JSON,
  and iOS and Android would then run different engines and could disagree.
- **Compose Multiplatform UI.** ADR 0007 rules out a cross-platform UI layer.
  iPad idioms (split views, Stage Manager, pointer, keyboard), VoiceOver and
  Dynamic Type are best native, and Compose on iOS would also pull the
  Android UI code into the iOS build.
- **Kotlin Swift export instead of Objective-C headers.** Better call sites
  (top-level functions as Swift functions, `Int?` as a Swift optional), but
  it is Beta, needs Kotlin 2.5.0 (Android is on 2.4.21, so adopting it means
  moving both apps to a new minor at once), and produces a generated Swift
  package of about 5,500 generated lines that exposes stdlib and
  kotlinx-serialization bridges as Swift modules. Its docs warn against linking it and
  ObjC interop into one target (two Kotlin runtimes). The facade hides most
  of the ObjC awkwardness anyway. **Revisit when Swift export is Stable**:
  the facade is the only Swift-facing API, so switching changes one package.
- **SKIE** (Touchlab's ObjC-interop enhancer). It improves sealed classes,
  enums and flows, but has lagged Kotlin releases by weeks, which would block
  the Kotlin bumps Android needs. The facade covers the same ground.
- **Room KMP.** Room now targets iOS, but Android's `core:database` carries
  Hilt wiring and Android-only migrations tests; making it multiplatform is a
  large change to a stable Android module, and Swift would reach DAOs,
  `suspend` functions and `Flow`s through ObjC interop. Storage is platform
  I/O, not core logic, so it need not be shared.
- **SQLDelight.** It would mean either rewriting Android's Room layer or
  keeping two schema definitions, and Swift would still call it through the
  Kotlin bridge. GRDB is native Swift, works with Swift concurrency and
  SwiftUI observation, and the schema stays in step through a test against
  Room's exported `4.json`.

## Evidence: the engine spike

The spike (IOS-001) copied `vdot/Daniels.kt`, the parts of `vdot/Vdot.kt` it
uses and a `kotlin.math`-only `jsRound` into a throwaway KMP Gradle build with
the repo's Kotlin (2.4.21) and kotlinx-serialization (1.13.0), built a static
XCFramework, and ran Swift XCTest cases on an iPhone simulator that call
`danielsPaces(50.0)` and compare it with the `"vdot 50"` case of
`contracts/science-golden/daniels-paces.json` (1e-6 relative, as
`Golden.kt`) and with Daniels' Table 5.2 splits (T 102/255/411 s,
I 94/235/281 s, R 44/66/88 s). A second job did the same through Kotlin
Swift export (Kotlin 2.5.0, `exportReleaseSwiftPackage`).

**Green run:** [actions/runs/48693629541](https://github.com/jaypetez/stride/actions/runs/48693629541)
(commit `d766812343f0c6c3530e3c7b958ccf5bd0509920`), on `macos-latest`
(macOS 26.7, Xcode 26.6, Swift 6.3.3, iPhone 17 Pro simulator, iOS 26.5).
Both jobs passed. Every compared value matched the golden **bit for bit**
(`|diff| = 0.0`), so Kotlin/Native's maths gives the same doubles as the JVM
and as TypeScript for this path.

| | A. ObjC headers + facade (chosen) | B. Swift export (Beta) |
|---|---|---|
| Kotlin version | 2.4.21 (the repo's) | 2.5.0 (required) |
| Kotlin build, cold runner (incl. Kotlin/Native toolchain download) | 124 s for `jvmTest` + `iosSimulatorArm64Test`, then 74 s for `assembleStrideEngineSpikeReleaseXCFramework` | 118 s for `exportReleaseSwiftPackage` |
| `xcodebuild test` on the simulator (cold, incl. simulator boot) | 203 s | 136 s |
| Whole job | 7 min 34 s | 4 min 48 s |
| Output | static XCFramework, 4.6 MB (2.2 MB `ios-arm64`, 2.1 MB simulator slice) | generated Swift package, 5.0 MB (a 2.3 MB static XCFramework per slice inside, plus generated Swift) |
| Generated interface | 2,350-line ObjC header | 5,457 lines of generated Swift, nine targets (Kotlin runtime, stdlib and kotlinx-serialization bridges) |
| Kotlin tests on the simulator | yes, the same `commonTest` on JVM and `iosSimulatorArm64` | not run (same Kotlin as A) |
| Swift tests | 4 passed: raw interop vs golden, facade vs golden, facade `throws` on NaN, call cost (1,101 facade calls in 36 ms) | 1 passed: raw API vs golden |

Findings that shape the facade:

- A Kotlin property named `zone` clashed with `NSObject.zone()`: Swift saw a
  function and the first Swift build failed. Facade types must avoid
  `NSObject` selector names (`zone`, `description`, `hash`, `copy`, `class`).
- Raw ObjC interop boxes nullable numbers (`KotlinInt?`, read with
  `.int32Value`) and hangs top-level functions off `<File>Kt` classes; the
  facade hides both. `@Throws` turns a Kotlin `require` into a Swift `throws`
  (proven with NaN); without it the app would crash.
- Swift export gives nicer raw call sites, but also exports
  kotlinx-serialization and stdlib bridges as Swift modules, and its package
  ships with `swift-tools-version: 5.9` while iOS 18 platforms need 6.0 in
  the consuming package.

Call-site ergonomics, as compiled in the spike:

```swift
// A. Objective-C headers, raw: top-level functions hang off a `<File>Kt` class,
// and a nullable Kotlin Int arrives boxed.
let p = DanielsKt.danielsPaces(vdot: 50.0)
let i1000: Int32? = p.splits.interval.m1000?.int32Value

// A. With the facade (the chosen shape): plain Swift, Kotlin errors become `throws`.
let paces = try StrideEngine.shared.paces(vdot: 50.0)   // [PaceRow], [SplitRow]

// B. Swift export: a Swift global function and a real optional.
let q = danielsPaces(vdot: 50.0)
let j1000: Int32? = q.splits.interval.m1000
```

The spike was throwaway code: it lived on the PR branch only and was removed,
with its workflow, before merge. The real engine move is IOS-010 to IOS-014.
It stays readable at commit `d766812343f0c6c3530e3c7b958ccf5bd0509920`
(`spike/ios-kmp/`, `spike/ios-kmp-swift-export/`,
`.github/workflows/ios-spike.yml`), which GitHub keeps with the PR.

## Consequences

- iOS and Android show the same numbers by construction, and the golden
  files prove web, Android and iOS agree. A science change is still written
  twice (TypeScript, then Kotlin), never three times.
- The KMP move (IOS-010, IOS-011, IOS-012) must leave Android byte-for-byte
  equivalent: no golden changes, Android checks green. `util/Js.kt` loses
  `BigDecimal` (IOS-011), which is the riskiest step and is proven by a
  million-case property test.
- Engine changes now need a macOS CI run as well as Ubuntu: `core/**` and
  `contracts/**` changes trigger the iOS simulator tests.
- Swift developers cannot "just add a quick calculation": they add an engine
  function and a facade entry. That is slower for small UI features and is
  the point.
- Swift sees the engine only through the facade, so moving to Swift export
  later, or changing the Kotlin internals, touches one package.
- The facade's Kotlin side (`iosMain`) is compiled only on macOS; Windows and
  Ubuntu builds skip the iOS targets (`kotlin.native.ignoreDisabledTargets`).
- Revisit this ADR if Swift export becomes Stable, if Apple's minimum SDK
  makes iOS 18 untenable, or if the engine moves server-side for group mode.
