import type { WorkstreamBacklog } from '../types.ts';
import { IOS_README } from './ios-readme.ts';

/**
 * iPhone & iPad · native SwiftUI on the shared Kotlin engine (scoped 2026-12-10).
 *
 * Goal: an iPhone and iPad app with feature parity with the Solo Garmin Android app (ADR 0010):
 * Garmin Personal API sync, load/form/VDOT, races and PRs, the Daniels plan with its adaptive
 * re-plan, the VDOT chart, the methods pages and the opt-in AI coach. Then the Apple-only
 * extras (Apple Health, Apple Watch workouts) and, once the cloud exists, Stride Groups.
 *
 * Recommended architecture (decided in IOS-001, which may overturn it with evidence):
 * - UI is native SwiftUI. ADR 0007 already rules out a cross-platform UI layer; iPad idioms
 *   (NavigationSplitView, resizable windows, pointer, keyboard) and VoiceOver are best native.
 * - The numbers are NOT ported a third time. `android/core/science` (46 files, about 17k lines,
 *   pure Kotlin + kotlinx-serialization) and `core:model` become Kotlin Multiplatform modules
 *   with jvm + iosArm64 + iosSimulatorArm64 targets, shipped to Xcode as an XCFramework. Only
 *   about 6 files touch JVM-only APIs (`java.time`, `BigDecimal` in `util/Js.kt`, `Math.*`).
 *   The same `contracts/science-golden/*.json` files then prove web, Android and iOS agree.
 * - Storage, sync, Keychain and screens are Swift. Android keeps Room, Hilt and WorkManager
 *   untouched: the KMP move must leave the Android app byte-for-byte equivalent.
 *
 * No Mac: development is on Windows. Swift is built and tested only on GitHub's macOS runners
 * (free on this public repo), so every iOS acceptance item is proven by the `ios` CI workflow,
 * never by a local claim. Kotlin iOS targets link only on macOS too.
 *
 * Distribution: Apple has no APK-style sideloading for individuals. Friends install through
 * TestFlight (Apple Developer Program, $99/yr; builds expire after 90 days). The App Store
 * listing is a later, human decision (IOS-085).
 *
 * Sources (checked 2026-12-10): Apple upcoming requirements (Xcode 26 / iOS 26 SDK minimum since
 * 2026-04-28), App Review Guidelines (5.1.2(i) third-party AI consent, 5.1.3 health data, 1.4.1
 * medical claims, 4.8 login services, 5.1.1(v) account deletion), TN3192 (resizable iPad scenes),
 * HealthKit on iPadOS 17+, Kotlin Swift export (Beta, iOS 18+), Room KMP, Maestro iOS simulators,
 * Garmin Personal API FAQ.
 */
const IOS_CI =
  'The `ios` GitHub Actions workflow (macOS runner) is green: Kotlin iOS tests, `xcodebuild test` on an iPhone and an iPad simulator, SwiftLint';
const NO_MAC =
  'Development is on Windows with no Mac: the PR proves every iOS claim with the `ios` CI run (link the run in the PR), never with a local build';
const ANDROID_SAFE =
  'Android is unaffected: `pnpm check:android` green and `pnpm science:golden --check` up to date; no golden file changes';
const SNAP =
  'Snapshot tests (swift-snapshot-testing) cover the screen on iPhone and iPad, light and dark, and the largest accessibility Dynamic Type size; baselines are recorded on CI (`record-snapshots` workflow input), never by hand';
const A11Y =
  'Every control has a VoiceOver label, hit targets are at least 44 pt, text scales with Dynamic Type, and the XCUITest `performAccessibilityAudit()` for the screen passes';
const PARITY_UI =
  'Shows the same numbers as Android for the demo season: values come from the shared engine, the SwiftUI view does no maths';
const COPY =
  'User-facing text lives in the String Catalog (`Localizable.xcstrings`), matches the Android copy where the feature exists there, and follows the house style (plain words, sentence case)';
const STRAVA_GARMIN_ATTR =
  'Garmin-sourced activities keep the Garmin attribution the Android app shows; nothing uses Strava orange (#FC5200) as a brand colour';

export const backlog: WorkstreamBacklog = {
  workstream: {
    key: 'IOS',
    title: 'iPhone & iPad',
    area: 'ios',
    description:
      'A native SwiftUI app for iPhone and iPad with full parity with the Solo Garmin Android app: Garmin Personal API sync, load, form and VDOT, races and PRs, the Daniels plan with its adaptive re-plan, the VDOT chart, the methods pages and the opt-in AI coach. The numbers come from the same Kotlin science engine, shared through Kotlin Multiplatform and held to the same golden files as web and Android. iPad gets real split-view layouts. Then Apple Health, Apple Watch workouts and, once the cloud exists, Stride Groups. Built and tested on GitHub macOS runners, so no Mac is needed; friends install through TestFlight.',
    readme: IOS_README,
  },
  epics: [
    {
      key: 'IOS-E1',
      title: 'Decisions & Apple accounts',
      phase: 'MVP',
      summary:
        'The architecture decision record (SwiftUI on a shared Kotlin Multiplatform engine, iOS/iPadOS 18, TestFlight) and the human-only Apple setup: Developer Program membership, App ID with HealthKit, signing for CI, App Store Connect record and test devices.',
    },
    {
      key: 'IOS-E2',
      title: 'Shared Kotlin engine',
      phase: 'MVP',
      summary:
        "Turn `core:model` and `core:science` into Kotlin Multiplatform modules (jvm + iOS) without changing Android, run the golden parity tests on an iOS simulator, move the demo season and the coach's fact builders into shared code, and ship the engine to Xcode as a Swift package with a Swift-friendly facade.",
    },
    {
      key: 'IOS-E3',
      title: 'App foundation',
      phase: 'MVP',
      summary:
        'The Xcode project (generated, so no `.pbxproj` merge conflicts), the `ios` CI workflow, the Night track design system generated from `assets/brand/tokens.json`, the iPhone tab bar and iPad sidebar shell, SQLite storage protected by iOS Data Protection, Keychain secrets, the privacy manifest, demo mode and snapshot tests.',
    },
    {
      key: 'IOS-E4',
      title: 'Garmin sync & data',
      phase: 'MVP',
      summary:
        "Runs and wellness flow in from the user's own Garmin Personal API key, the same way Android does it: token exchange, activities, FIT laps and streams, resting HR, background refresh, then the shared engine recomputes load, best efforts, races and plan progress. FIT files can also be imported from the Files app.",
    },
    {
      key: 'IOS-E5',
      title: 'Screens: parity with Android',
      phase: 'MVP',
      summary:
        'Every Android screen on iPhone: onboarding with PAR-Q, Connect Garmin, Today, Runs with activity detail and route, Races and PRs, Fitness (PMC, ACWR, resting HR, calendar heatmap, VDOT chart), the Plan (builder, season strip, pace ladder, adaptive week, check-in, methods pages, calendar export), the AI coach with explicit consent, and Settings.',
    },
    {
      key: 'IOS-E6',
      title: 'iPad & accessibility',
      phase: 'MVP',
      summary:
        "iPad is not a stretched iPhone: list-detail split views, a multi-column Fitness board, resizable windows and Stage Manager, pointer and keyboard shortcuts. Plus a full accessibility pass: VoiceOver, Dynamic Type, audio graphs for charts, Reduce Motion, and Apple's automated accessibility audit in CI.",
    },
    {
      key: 'IOS-E7',
      title: 'Quality gates',
      phase: 'MVP',
      summary:
        'Maestro end-to-end flows on the iOS simulator (the same journeys as `android/maestro`), coverage thresholds, and the iOS jobs wired into the required CI gate once they are stable.',
    },
    {
      key: 'IOS-E8',
      title: 'TestFlight release',
      phase: 'MVP',
      summary:
        'A tag-triggered workflow that signs, archives and uploads to TestFlight; versioning alongside the web and Android release; the privacy policy, App Privacy answers, export compliance, review notes and screenshots; and a friend install guide.',
    },
    {
      key: 'IOS-E9',
      title: 'Apple Health & Apple Watch',
      phase: 'Next',
      summary:
        'The Apple-only wins: read Apple Watch runs (with route and heart rate) and resting HR from Apple Health, send Daniels structured workouts to the Watch with WorkoutKit so intervals run with pace alerts, a Today widget, and a Siri / Shortcuts answer to "what\'s my run today?".',
    },
    {
      key: 'IOS-E10',
      title: 'Stride Groups on iOS',
      phase: 'P1',
      summary:
        'When the Cloudflare backend lands, iOS joins the groups: Sign in with Apple next to Google (App Review 4.8), groups and universal-link invites, the feed with comments and reactions, chat, push through APNs, and in-app account deletion (5.1.1(v)). Each issue waits for its cloud counterpart.',
    },
    {
      key: 'IOS-E11',
      title: 'Morning report on iPhone and iPad',
      phase: 'MVP',
      summary:
        "The iOS side of MVP-E7: ask iOS to sync from a chosen morning time, and notify when last night's sleep is in with the shared morning report.",
    },
  ],
  issues: [
    // ── IOS-E1 Decisions & Apple accounts ──────────────────────────────────────────────────
    {
      key: 'IOS-001',
      epic: 'IOS-E1',
      title: 'Decide the iOS architecture in ADR 0012, with a working engine spike',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'spike',
      agent: true,
      context: `**Why.** Everything else in this workstream assumes one architecture; write it down with evidence before 40 issues build on it. ADR 0007 says a future iOS app would be native Swift and rules out a cross-platform UI layer. It does not rule out sharing the *engine*: \`android/core/science\` is about 17k lines of pure Kotlin, and porting it a third time (after TypeScript and Kotlin) would triple the parity work.

**Recommendation to test:** SwiftUI UI; \`core:model\` + \`core:science\` as Kotlin Multiplatform modules; Objective-C-header interop packaged as an XCFramework in a Swift package, with a thin Swift-friendly facade (Swift export is still Beta and needs Kotlin 2.5+; SKIE has lagged Kotlin releases by weeks); iOS/iPadOS 18 minimum; GRDB (SQLite) for storage relying on iOS Data Protection, matching ADR 0011's "unencrypted at rest, kept on the device" stance; TestFlight distribution.

**Spike.** On a branch, convert a copy of \`core:science\`'s \`vdot/Daniels.kt\` path (with its \`java.time\` and \`util/Js.kt\` dependencies stubbed) to KMP and call \`danielsPaces(50.0)\` from a Swift test on a macOS runner. Record build time, framework size and the Swift call-site ergonomics for both interop options.`,
      acceptance: [
        '`docs/adr/0012-ios-app-architecture.md` records the decision, the options rejected (pure Swift engine port, Compose Multiplatform UI, Swift export vs ObjC interop, SQLDelight vs Room KMP vs GRDB) and why, in the format of ADRs 0010 and 0011.',
        'It states the minimum OS, the interop choice, the storage choice, the distribution route, and how Kotlin and Swift versions are pinned and upgraded.',
        'A spike workflow run on a macOS runner shows Swift calling the Kotlin `danielsPaces(50.0)` and getting the Table 5.2 values; the run is linked in the ADR.',
        'ADR 0007 gets a one-line pointer to ADR 0012; `docs/adr/README.md` (or the index) lists it.',
        NO_MAC,
      ],
      testPlan: [
        '`pnpm check` passes (docs only on main); the spike workflow run is green and linked.',
      ],
      files: ['docs/adr/0012-ios-app-architecture.md', 'docs/adr/0007-*.md'],
    },
    {
      key: 'IOS-002',
      epic: 'IOS-E1',
      title: 'Enroll in the Apple Developer Program and register the app ID',
      phase: 'MVP',
      priority: 'high',
      size: 'S',
      type: 'task',
      agent: false,
      context: `**Human-only.** Apple requires a paid membership ($99/yr) for TestFlight, HealthKit and any install on a friend's device. Individuals cannot get the fee waiver (nonprofit, education and government entities only). Enrollment needs two-factor authentication and identity verification.

Register the bundle ID \`org.stride.app\` (the same as Android) with the **HealthKit** capability (and HealthKit background delivery for IOS-090). Decide whether to enroll as an individual or an organization: the seller name shown on TestFlight is yours either way.`,
      acceptance: [
        'Apple Developer Program membership is active; renewal date noted in the maintainer calendar.',
        'App ID `org.stride.app` exists with HealthKit (and background delivery) enabled.',
        'The Team ID is recorded in `docs/release/ios-signing.md` (it is not a secret).',
      ],
      testPlan: ['Maintainer confirms in the issue; IOS-003 can start.'],
      files: ['docs/release/ios-signing.md'],
    },
    {
      key: 'IOS-003',
      epic: 'IOS-E1',
      title: 'Create CI signing and the App Store Connect record',
      phase: 'MVP',
      priority: 'high',
      size: 'S',
      type: 'task',
      agent: false,
      context: `**Human-only.** CI must sign and upload without a Mac. Create an **App Store Connect API key** (Team key, App Manager role), an **Apple Distribution certificate** and an **App Store provisioning profile** for \`org.stride.app\`, and store them as secrets in a protected GitHub environment named \`ios-release\` (the repo is public: required reviewers on that environment, never repository-level secrets). Create the app record in App Store Connect (name, primary language, SKU) and answer the age-rating questionnaire.

This mirrors GOV-015 (the Android keystore): losing the signing identity does not strand users on iOS the way it does on Android, but the API key must never be committed.`,
      acceptance: [
        'GitHub environment `ios-release` has required reviewers and holds `ASC_KEY_ID`, `ASC_ISSUER_ID`, `ASC_KEY_P8_B64`, `IOS_DIST_CERT_P12_B64`, `IOS_DIST_CERT_PASSWORD` and `IOS_PROFILE_B64`.',
        'The App Store Connect app record exists for `org.stride.app` with the age rating answered.',
        '`docs/release/ios-signing.md` lists each secret, who can rotate it, and the expiry dates of the certificate and profile.',
      ],
      testPlan: ['IOS-080 dry run reaches the signing step with these secrets.'],
      files: ['docs/release/ios-signing.md'],
      dependsOn: ['IOS-002'],
    },
    {
      key: 'IOS-004',
      epic: 'IOS-E1',
      title: 'Register test iPhones and iPads and set up TestFlight testers',
      phase: 'MVP',
      priority: 'medium',
      size: 'XS',
      type: 'task',
      agent: false,
      context: `**Human-only.** You need at least one real iPhone and one iPad on iOS/iPadOS 18 or later: HealthKit, background refresh and Keychain behaviour cannot be fully tested on a simulator, and there is no Mac to run one locally anyway. Add the maintainer as an internal TestFlight tester and create an external tester group ("Friends") for the people who use the Android APK today.`,
      acceptance: [
        'One iPhone and one iPad on iOS/iPadOS 18+ have TestFlight installed and are signed in as internal testers.',
        'An external TestFlight group "Friends" exists (empty until IOS-083).',
      ],
      testPlan: ['Maintainer confirms in the issue.'],
      dependsOn: ['IOS-003'],
    },

    // ── IOS-E2 Shared Kotlin engine ────────────────────────────────────────────────────────
    {
      key: 'IOS-010',
      epic: 'IOS-E2',
      title: 'Replace java.time in core:science with kotlinx-datetime',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'chore',
      agent: true,
      context: `**Why.** \`java.time\` does not exist on Kotlin/Native. Six \`core:science\` files use it: \`calendar/Calendar.kt\` (LocalDate, DayOfWeek, TemporalAdjusters), \`plan/Ics.kt\` (Instant, OffsetDateTime, ZoneOffset, DateTimeFormatter), \`plan/Matching.kt\`, \`plan/PlanText.kt\`, \`race/Race.kt\` (including an inline \`OffsetDateTime.parse\` near line 274) and \`util/Js.kt\` (the \`DateKeys\` helper). Swap them for kotlinx-datetime while the module is still JVM-only, so the golden tests prove nothing moved before any iOS target exists.

Watch the parsing edge cases the TypeScript engine relies on (offsets, \`Z\`, fractional seconds in \`Race.kt\` and \`Ics.kt\`): add JsSemantics cases for each before swapping.`,
      acceptance: [
        'No `java.time` import remains in `android/core/science/src/main`.',
        'kotlinx-datetime is added to `gradle/libs.versions.toml` at a pinned version.',
        'New `JsSemanticsTest` cases pin the date parsing and formatting edge cases the goldens depend on.',
        ANDROID_SAFE,
      ],
      testPlan: [
        '`./android/gradlew -p android :core:science:test` (all golden tests) and `pnpm check:android` green on CI.',
      ],
      files: ['android/core/science/src/main/**', 'android/gradle/libs.versions.toml'],
      dependsOn: ['IOS-001'],
    },
    {
      key: 'IOS-011',
      epic: 'IOS-E2',
      title: 'Make the JavaScript number semantics in Js.kt multiplatform',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'chore',
      agent: true,
      context: `**Why.** \`core/science/util/Js.kt\` copies JavaScript's \`Number.prototype.toFixed\`, number-to-string and \`Math.round\` (ties up) behaviour with \`java.math.BigDecimal\` / \`RoundingMode\` and \`java.lang.Math\`. That is parity-critical: every pace string and plan text in the goldens goes through it. \`Math.round\` (15 uses), \`Math.floorDiv\` (4), \`Math.floorMod\` (1) and \`Math.rint\` (1) are spread over Checkpoints, Disruptions, Replan, Steps, DanielsAdjust, BestEfforts and Polyline.

Rewrite these on \`kotlin.math\` plus a small exact decimal routine (for \`toFixed\`, the shortest round-trip double printing JS uses), so the same code runs on JVM and Native. This is the riskiest part of the KMP move: prove it by brute force.`,
      acceptance: [
        'No `java.math` or `java.lang.Math` use remains in `core:science` main sources; helpers live in `util/Js.kt` with `jsRound`, `floorDiv`, `floorMod` and `toFixed` equivalents.',
        'A property test compares the new `toFixed`/number-to-string against the old BigDecimal implementation on at least 1,000,000 seeded doubles (including halves, negatives, subnormals and values near 1e21) with zero differences, on the JVM.',
        'The same `JsSemanticsTest` file runs unchanged once the module gains iOS targets (IOS-012).',
        ANDROID_SAFE,
      ],
      testPlan: [
        '`./android/gradlew -p android :core:science:test` green on CI, including the property test.',
      ],
      files: [
        'android/core/science/src/main/kotlin/**/util/Js.kt',
        'android/core/science/src/main/**',
        'android/core/science/src/test/**',
      ],
      dependsOn: ['IOS-001'],
    },
    {
      key: 'IOS-012',
      epic: 'IOS-E2',
      title: 'Turn core:model and core:science into Kotlin Multiplatform modules',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**What.** Add a \`stride.kmp.library\` convention plugin in \`android/build-logic\` and apply it to \`core:model\` and \`core:science\`: targets \`jvm\`, \`iosArm64\` and \`iosSimulatorArm64\`, sources moved to \`commonMain\`/\`commonTest\`. Android modules keep depending on them exactly as before through the JVM target.

**Goldens on iOS.** \`golden/Golden.kt\` reads files with \`java.io.File\` and \`System.getProperty("stride.goldenDir")\`. Make the loader an \`expect\`/\`actual\` (JVM: file system; iOS: the test bundle path passed by Gradle) so \`GoldenParityTest\`, \`AdaptationGoldenTest\`, \`PlanVisualsGoldenTest\` and \`VdotProgressionGoldenTest\` run in \`commonTest\` on both JVM and \`iosSimulatorArm64\`.

**CI.** Kotlin/Native iOS targets link only on macOS. Add a job to \`.github/workflows/android.yml\` (or the new \`ios.yml\`, if IOS-021 lands first) on \`macos-latest\` that runs \`:core:science:iosSimulatorArm64Test\`, with path filters so it runs only when \`android/core/**\` or \`contracts/science-golden/**\` change. Local Windows builds must still work: iOS targets are skipped off macOS (\`kotlin.native.ignoreDisabledTargets=true\`).`,
      acceptance: [
        '`core:model` and `core:science` build for jvm, iosArm64 and iosSimulatorArm64; no Android module changes its dependencies.',
        'All four golden test classes run in `commonTest` and pass on JVM and on the iOS simulator, reading the same `contracts/science-golden/*.json`.',
        'Kover coverage for `core:science` stays at or above its floor (80%).',
        'Local `pnpm check:android` on Windows still works (iOS targets skipped with a notice).',
        ANDROID_SAFE,
        NO_MAC,
      ],
      testPlan: [
        '`./android/gradlew -p android :core:science:jvmTest` and `pnpm check:android` on Ubuntu CI.',
        '`./android/gradlew -p android :core:science:iosSimulatorArm64Test` green on the macOS job.',
      ],
      files: [
        'android/build-logic/**',
        'android/core/model/**',
        'android/core/science/**',
        '.github/workflows/android.yml',
      ],
      dependsOn: ['IOS-010', 'IOS-011'],
    },
    {
      key: 'IOS-013',
      epic: 'IOS-E2',
      title: 'Move the demo season and coach facts into shared Kotlin',
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'chore',
      agent: true,
      context: `**Why.** Demo mode and the coach's "what Stride sends" list must be identical on Android and iOS, or the apps will disagree in screenshots, reviews and support. Today they live in Android-only modules: \`DemoDataGenerator\` in \`core:data\`, and \`CoachFacts.kt\`, \`PlanFacts.kt\` and \`NumberCheck.kt\` (which drops reply sentences whose numbers are not in the facts) in \`feature:coach\`.

Move the pure parts into a new KMP module \`core:shared\` (or into \`core:science\` if they have no extra dependencies), leaving thin Android wrappers. Add a golden file for the demo season (\`contracts/science-golden/demo-season.json\`) so a change to the demo shows up in review, and goldens for the facts and number check.`,
      acceptance: [
        'The demo data generator, coach fact builders and number check run from shared Kotlin; Android behaviour and Roborazzi baselines are unchanged.',
        'New golden files `demo-season.json` and `coach-facts.json` are produced by the TypeScript side where it has an equivalent, or by a Kotlin generator documented in `contracts/science-golden/README.md`.',
        'The shared tests pass on JVM and the iOS simulator.',
        'Android Roborazzi baselines are byte-identical (no re-record).',
      ],
      testPlan: [
        '`pnpm check:android` (Ubuntu CI) and the macOS `iosSimulatorArm64Test` job green.',
      ],
      files: [
        'android/core/shared/**',
        'android/core/data/**',
        'android/feature/coach/**',
        'contracts/science-golden/**',
      ],
      dependsOn: ['IOS-012'],
    },
    {
      key: 'IOS-014',
      epic: 'IOS-E2',
      title: 'Ship the engine to Xcode as a Swift package with a Swift-friendly facade',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**What.** Build an \`XCFramework\` named \`StrideEngine\` from \`core:model\`, \`core:science\` and \`core:shared\` with Gradle's \`assembleStrideEngineXCFramework\`, and wrap it in a local Swift package (\`ios/Packages/StrideEngine/Package.swift\`, binary target) that the app depends on.

**Facade.** Raw Kotlin exports are awkward in Swift (\`KotlinDouble\`, sealed classes as subclasses, \`List\` as \`NSArray\`). Add an \`iosMain\` facade with one entry point per thing the app needs (\`paces(vdot:)\`, \`buildPlan(...)\`, \`matchPlan(...)\`, \`replan(...)\`, \`predict(...)\`, \`pmc(...)\`, demo season, coach facts) that takes and returns plain Swift-friendly types, and document it. The facade is the only API the Swift code may import.

**Bridge tests.** Swift tests in the package call the facade with inputs from three golden files and assert the outputs, proving values survive the bridge (doubles, nulls, enums, dates).`,
      acceptance: [
        '`StrideEngine.xcframework` builds on the macOS runner and is consumed by `ios/Packages/StrideEngine` as a binary target; the framework is a CI artifact, never committed.',
        'The facade covers every engine call listed in `ios/Packages/StrideEngine/README.md`; Swift code does not import raw Kotlin types.',
        'Swift bridge tests read `daniels-paces.json`, `replan.json` and `predictions.json` and match every case.',
        'The framework size and build time are recorded in the README.',
        NO_MAC,
      ],
      testPlan: [
        '`swift test` for the package on the macOS CI job (after `assembleStrideEngineXCFramework`).',
      ],
      files: [
        'android/core/science/src/iosMain/**',
        'android/core/shared/**',
        'ios/Packages/StrideEngine/**',
      ],
      dependsOn: ['IOS-012', 'IOS-013'],
    },

    {
      key: 'IOS-015',
      epic: 'IOS-E2',
      title: 'Fail the gate when iOS Swift code re-implements engine logic',
      phase: 'MVP',
      priority: 'high',
      size: 'S',
      type: 'chore',
      agent: true,
      context: `**Why.** ADR 0012 makes "no third engine" a hard rule: every number, plan, pace, prediction, match, re-plan, demo season, coach fact and JS-compatible number format comes from the shared Kotlin engine through the \`StrideEngine\` facade, and Swift only does UI and platform I/O. The golden and bridge tests prove the engine is right; nothing yet stops a screen from quietly computing its own pace or load in Swift. This issue adds the tripwire the ADR proposes (decision 2, point 3).

**What.** \`scripts/ios-engine-guard.mjs\`, run from \`pnpm check\` (plain Node, so it runs on Windows and Ubuntu with no Mac). It scans \`ios/**/*.swift\` (excluding \`ios/Packages/StrideEngine/\`, the facade's own package) and fails on: importing the raw Kotlin framework module instead of the facade; engine constants and formulas (Daniels/VDOT coefficients, TRIMP/CTL/ATL time constants, pace-zone percentages); and number formatting that bypasses the engine's formatters for paces, distances or durations. An inline \`// engine-guard: allow <reason>\` comment exempts a line. When \`ios/\` does not exist yet it passes with a notice.`,
      acceptance: [
        '`scripts/ios-engine-guard.mjs` runs in `pnpm check` and exits non-zero with file:line and the rule broken for each finding.',
        'Rules cover raw Kotlin module imports, engine constants/formulas and engine-bypassing number formatting, as listed in ADR 0012; `// engine-guard: allow <reason>` exempts a line (a bare allow without a reason fails).',
        '`ios/Packages/StrideEngine/` is excluded; a missing `ios/` passes with a notice.',
        '`scripts/ios-engine-guard.test.mjs` (in `pnpm test:scripts`) has a fixture per rule that fails, a clean fixture that passes, and an allow-comment case.',
        'AGENTS.md lists the guard; ADR 0012 drops "proposed" from the guard.',
      ],
      testPlan: ['`pnpm test:scripts` and `pnpm check` green on CI.'],
      files: [
        'scripts/ios-engine-guard.mjs',
        'scripts/ios-engine-guard.test.mjs',
        'package.json',
        'AGENTS.md',
        'docs/adr/0012-ios-app-architecture.md',
      ],
      dependsOn: ['IOS-001'],
    },

    // ── IOS-E3 App foundation ──────────────────────────────────────────────────────────────
    {
      key: 'IOS-020',
      epic: 'IOS-E3',
      title: 'Scaffold the SwiftUI app for iPhone and iPad with a generated Xcode project',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'chore',
      agent: true,
      context: `**What.** Create \`ios/\` with an XcodeGen \`project.yml\` (the \`.xcodeproj\` is generated in CI and git-ignored, so agents never hand-merge \`project.pbxproj\`), a SwiftUI \`App\` target \`Stride\` (bundle ID \`org.stride.app\`, iPhone and iPad, iOS/iPadOS 18), a unit-test target using Swift Testing, a UI-test target (XCUITest), SwiftLint and swift-format configs, and an \`ios/README.md\` with every command.

Requirements from Apple: Xcode 26+ / iOS 26 SDK for uploads; a launch screen; resizable scenes with all iPad orientations (TN3192: \`UIRequiresFullScreen\` no longer opts out); \`ITSAppUsesNonExemptEncryption = NO\` (HTTPS only). Swift 6 language mode with strict concurrency.`,
      acceptance: [
        '`ios/project.yml` generates a project that builds and launches to a placeholder screen on an iPhone and an iPad simulator.',
        'Swift 6 strict concurrency is on; SwiftLint and swift-format run with zero violations.',
        'Info.plist has the launch screen, supported orientations for iPad, scene manifest with multiple windows, and `ITSAppUsesNonExemptEncryption = NO`.',
        '`ios/README.md` lists every command (generate, build, test, lint, snapshots) and the pinned Xcode version; AGENTS.md gets an iOS row pointing at it.',
        NO_MAC,
      ],
      testPlan: [
        'The `ios` workflow (IOS-021) builds and runs the unit and UI test targets on iPhone and iPad simulators.',
      ],
      files: ['ios/**', 'AGENTS.md', '.gitignore'],
      dependsOn: ['IOS-001'],
    },
    {
      key: 'IOS-021',
      epic: 'IOS-E3',
      title: 'Add the ios CI workflow on macOS runners',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'chore',
      agent: true,
      context: `**What.** \`.github/workflows/ios.yml\`, triggered on PRs that touch \`ios/**\`, \`android/core/**\`, \`contracts/science-golden/**\`, \`assets/brand/**\` or the workflow itself, and on \`main\`. Runs on a pinned macOS runner image with an exact Xcode version, per ADR 0012 (free for this public repo, but jobs can queue: keep one job, cache Gradle, Kotlin/Native and SPM). Steps: select the pinned Xcode, build the \`StrideEngine\` XCFramework, \`xcodegen\`, SwiftLint, \`xcodebuild test\` on an iPhone and an iPad simulator, upload \`.xcresult\` and snapshot diffs as artifacts on failure.

Add a \`record-snapshots\` \`workflow_dispatch\` input that re-records snapshot baselines and commits them back to the PR branch (the Android \`record-screenshots\` pattern), since no one can record locally.

The macOS jobs have been flaky in this repo (\`test (macos-latest, 22)\` timeouts): keep the iOS job out of the required \`build\` gate until IOS-072 proves it stable.`,
      acceptance: [
        '`ios.yml` runs on the listed paths and is skipped otherwise; a clean run finishes in under 25 minutes with warm caches.',
        'Failures upload `.xcresult` bundles and snapshot diff images.',
        '`record-snapshots` re-records baselines and pushes a signed-off commit to the PR branch.',
        'The workflow uses pinned action SHAs like the other workflows and `permissions: contents: read` (write only in the record job).',
      ],
      testPlan: [
        'A PR that touches `ios/**` shows the `ios` check green; a no-op PR elsewhere skips it.',
      ],
      files: ['.github/workflows/ios.yml', 'scripts/ci-changes.mjs'],
      dependsOn: ['IOS-020'],
    },
    {
      key: 'IOS-022',
      epic: 'IOS-E3',
      title: 'Generate the Night track design system for SwiftUI from tokens.json',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**What.** \`scripts/brand-ios.mjs\` (the twin of \`scripts/brand-android.mjs\`) generates from \`assets/brand/\`:
- \`ios/Stride/DesignSystem/Tokens.generated.swift\`: colours for light and dark (as asset-catalog colour sets with both appearances), chart zone colours, radius, spacing and type scale;
- the bundled fonts (Inter, Barlow Condensed) registered in Info.plist;
- Phosphor icons as template images in the asset catalog;
- the app icon from the launcher layers (iOS 26 single 1024 px icon, with dark and tinted variants) and the launch screen.

Android mirrors colours by hand; iOS generates them, and \`--check\` in CI fails when the generated files are stale. Components: \`StrideCard\`, stat tile, glyph chips, the zone letter badge (E/M/T/I/R, never colour alone), buttons.`,
      acceptance: [
        '`node scripts/brand-ios.mjs` regenerates every file; `node scripts/brand-ios.mjs --check` runs in CI and fails on drift.',
        'Every new asset is listed in `assets/brand/manifest.json` and `THIRD_PARTY_NOTICES.md` (`scripts/brand-tokens.test.ts` passes).',
        'A Swift contrast test checks every text/background pair meets WCAG AA in both appearances, using the same pairs as `ContrastTest` on Android.',
        'Strava orange is not used anywhere; the zone badges always carry their letter.',
        SNAP,
      ],
      testPlan: [
        '`pnpm test` (brand tokens test), `node scripts/brand-ios.mjs --check`, and the `ios` workflow (component snapshots).',
      ],
      files: [
        'scripts/brand-ios.mjs',
        'ios/Stride/DesignSystem/**',
        'ios/Stride/Assets.xcassets/**',
        'assets/brand/manifest.json',
      ],
      dependsOn: ['IOS-020'],
    },
    {
      key: 'IOS-023',
      epic: 'IOS-E3',
      title: 'Build the app shell: iPhone tab bar, iPad sidebar, resizable windows',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**What.** The same five destinations as Android (\`TopLevelDestination.kt\`): **Today, Runs, Fitness, Plan, You**, with onboarding on its own flow before them. On iPhone: \`TabView\`. On iPad and in wide windows: \`NavigationSplitView\` with a sidebar, using the size class, so a narrow Stage Manager window or Slide Over falls back to tabs. State restoration per scene, so two iPad windows can show different screens.

Navigation is value-based (\`NavigationStack(path:)\`) with \`Codable\` routes mirroring \`core/navigation\`, so deep links (\`stride://plan/day/2026-12-14\`) and state restoration share one path type.`,
      acceptance: [
        'Five destinations with Phosphor icons and labels; tabs on compact width, sidebar on regular width, switching live as an iPad window resizes.',
        'Two iPad windows can show different destinations; each restores its screen after relaunch.',
        'A `stride://` deep link opens the matching screen; an unknown link opens Today.',
        SNAP,
        A11Y,
      ],
      testPlan: [
        'Unit tests for route encoding; XCUITest resizes are covered by snapshots at compact and regular widths in the `ios` workflow.',
      ],
      files: ['ios/Stride/App/**', 'ios/Stride/Navigation/**'],
      dependsOn: ['IOS-022'],
    },
    {
      key: 'IOS-024',
      epic: 'IOS-E3',
      title: 'Store data in SQLite with GRDB, mirroring the Room v4 schema',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**What.** A \`StrideStore\` module on GRDB with the same tables as Android's Room v4 (\`core/database/schemas/4.json\`): activity, lap, stream, daily_wellness, activity_metrics, daily_load, sync_state, race_result, race_override, best_effort, plan_progress, plan_progress_override. Plus the saved plan and its previous revision (Android keeps them in \`PlanRepository\`). Migrations are numbered and tested from an empty database and from every earlier version.

**At rest.** Follow ADR 0011's reasoning on iOS: the database file uses \`NSFileProtectionComplete\` (\`completeUntilFirstUserAuthentication\` if background refresh needs it; say which in the ADR note) and is excluded from iCloud and iTunes backup (\`isExcludedFromBackup\`), because App Review 5.1.3 forbids personal health data in iCloud. Demo mode uses a separate \`stride-demo.sqlite\`, as Android does.`,
      acceptance: [
        'Every Room v4 table has a GRDB record type and table; a test compares column names and types with `4.json`.',
        'Migration tests run from empty and from each prior version.',
        'The database file has the chosen file protection class and is excluded from backup; a test asserts both attributes.',
        'Demo and real data live in separate files; switching modes never mixes rows.',
        IOS_CI,
      ],
      testPlan: ['Swift Testing suite `StrideStoreTests` in the `ios` workflow.'],
      files: ['ios/Stride/Store/**', 'docs/adr/0011-android-local-db-encryption.md'],
      dependsOn: ['IOS-020'],
    },
    {
      key: 'IOS-025',
      epic: 'IOS-E3',
      title: 'Keep secrets in the Keychain and add the privacy manifest',
      phase: 'MVP',
      priority: 'high',
      size: 'S',
      type: 'feature',
      agent: true,
      context: `**Secrets.** Android keeps \`garmin_api_key\` (+ expiry), \`garmin_access_token\` (+ expiry) and \`anthropic_api_key\` in Tink + Keystore (\`SecretStore.kt\`). On iOS they go in the Keychain with \`kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly\` (background sync must read the token; \`ThisDeviceOnly\` keeps them out of backups and off other devices). Plain preferences (units, sync window, demo mode, coach enabled, last sync) go in \`UserDefaults\`.

**Privacy manifest.** \`PrivacyInfo.xcprivacy\` declares the required-reason APIs actually used (UserDefaults, file timestamps, system boot time if any), no tracking, and the collected data types (health and fitness, used for app functionality, not linked to identity, not used for tracking). It must cover the StrideEngine framework too.`,
      acceptance: [
        'A `SecretStore` protocol with a Keychain implementation and an in-memory test double; the key never appears in logs or `description`.',
        'Deleting all data (IOS-050) removes every Keychain item.',
        "`PrivacyInfo.xcprivacy` exists for the app and the framework; Xcode's privacy report in CI lists no undeclared required-reason API.",
      ],
      testPlan: [
        'Keychain round-trip and wipe tests on the simulator in the `ios` workflow; privacy report step in CI.',
      ],
      files: [
        'ios/Stride/Secrets/**',
        'ios/Stride/PrivacyInfo.xcprivacy',
        'ios/Packages/StrideEngine/**',
      ],
      dependsOn: ['IOS-020'],
    },
    {
      key: 'IOS-026',
      epic: 'IOS-E3',
      title: 'Add demo mode backed by the shared demo season',
      phase: 'MVP',
      priority: 'high',
      size: 'S',
      type: 'feature',
      agent: true,
      context: `**Why.** Demo mode lets anyone (and App Review, under guideline 2.1(a)) use the whole app with no Garmin key, and it gives every snapshot and Maestro flow deterministic data. Load the shared demo season (IOS-013) into the demo database at first use, with a pinned clock in tests (\`STRIDE_NOW\` equivalent via a launch argument), so iOS shows exactly what Android shows.`,
      acceptance: [
        'Demo mode fills the demo database from the shared generator; turning it off returns to the real (possibly empty) database.',
        'With the pinned clock launch argument, two runs produce identical database contents (a test hashes them).',
        'The demo season matches `demo-season.json`.',
      ],
      testPlan: ['`DemoModeTests` in the `ios` workflow.'],
      files: ['ios/Stride/Demo/**'],
      dependsOn: ['IOS-014', 'IOS-024'],
    },

    // ── IOS-E4 Garmin sync & data ──────────────────────────────────────────────────────────
    {
      key: 'IOS-030',
      epic: 'IOS-E4',
      title: 'Write the Garmin Personal API client in Swift with recorded fixtures',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**What.** The Swift twin of \`core:garmin\`'s \`GarminClient\` on \`URLSession\` with async/await: exchange the pasted key at \`personal.connectapi.garmin.com/.../token\` for a 24-hour token (no refresh token, so re-exchange when it expires), then \`activities(range)\`, \`activityDetail\`, \`fitFile\` (a zipped FIT file) and \`wellness(range)\` over 28–31 day windows. Map errors exactly as Android does: rejected key, expired key, rate limit, server error, offline.

**Fixtures.** Reuse the Android test fixtures (and MVP-002's reviewed real fixtures once they exist) through a \`URLProtocol\` stub, so no test touches the network. The Garmin terms say the personal tier is "not intended for commercial applications serving multiple end users": like Android, each person pastes their own key; never ship a key.`,
      acceptance: [
        'Token exchange, re-exchange after expiry, every endpoint and every error state are covered by tests against recorded fixtures.',
        'The key and token are read from the `SecretStore` and never logged.',
        'Responses decode into the shared `core:model` types (through the facade) so sync and the engine see the same structures as Android.',
        IOS_CI,
      ],
      testPlan: ['`GarminClientTests` (URLProtocol stubs, no network) in the `ios` workflow.'],
      files: ['ios/Stride/Garmin/**', 'android/core/garmin/src/test/resources/**'],
      dependsOn: ['IOS-014', 'IOS-025'],
    },
    {
      key: 'IOS-031',
      epic: 'IOS-E4',
      title: 'Parse FIT files with the Garmin FIT Swift SDK, matching the Android parser',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**What.** Android parses laps and streams with the Garmin FIT Java SDK in \`core:garmin/fit/FitParser.kt\`. Use Garmin's FIT SDK for Swift (check its licence against \`THIRD_PARTY_NOTICES.md\`) to produce the same laps and streams (time, distance, HR, cadence, altitude, lat/long) from the same files.

**Parity.** For every FIT fixture Android tests, export the Android parser's output once as JSON (\`contracts/fit-golden/*.json\`, generated by a Kotlin test task) and assert the Swift parser matches it within float tolerance.`,
      acceptance: [
        'The Swift parser reproduces the Android parser output for every fixture in `contracts/fit-golden/`.',
        'The FIT SDK licence is recorded in `THIRD_PARTY_NOTICES.md`.',
        'Unzipping the Garmin `fitFile` response works for single and multi-file archives.',
        IOS_CI,
      ],
      testPlan: [
        '`FitParserTests` in the `ios` workflow; the Kotlin task that writes `contracts/fit-golden` runs in `pnpm check:android` with a staleness check.',
      ],
      files: [
        'ios/Stride/Garmin/Fit/**',
        'contracts/fit-golden/**',
        'android/core/garmin/src/test/**',
        'THIRD_PARTY_NOTICES.md',
      ],
      dependsOn: ['IOS-030'],
    },
    {
      key: 'IOS-032',
      epic: 'IOS-E4',
      title: 'Sync in the background and recompute metrics with the shared engine',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**What.** The Swift twin of \`core:data/sync/SyncManager.kt\`: a sync run fetches new activities and wellness for the chosen window (28–730 days), stores them, then recomputes with the shared engine in the same order Android does (activity metrics, daily load and PMC, best efforts, race detection, plan progress matching, plan adaptation as in PLAN-063/#679). It is idempotent: a second run with no new data writes nothing.

**When.** On launch, pull-to-refresh, "Sync now" in You, and a \`BGAppRefreshTask\` about once a day (iOS decides the exact time; say so in the UI). A sync in progress blocks a second one (the advisory lock from ADR 0004). Failures are stored and shown, as \`last_sync_failure\` is on Android.`,
      acceptance: [
        'A full sync from fixtures fills every table; a second identical sync changes nothing (row hashes equal).',
        'Recomputed load, PMC, best efforts and plan progress for the fixture history equal the Android values for the same fixtures (shared golden or a recorded Android output).',
        'Background refresh is registered and scheduled; a test drives the handler directly.',
        'Concurrent syncs are refused; failures surface in You and on Today.',
        IOS_CI,
      ],
      testPlan: ['`SyncTests` with the stubbed Garmin client in the `ios` workflow.'],
      files: ['ios/Stride/Sync/**'],
      dependsOn: ['IOS-026', 'IOS-031'],
    },
    {
      key: 'IOS-033',
      epic: 'IOS-E4',
      title: 'Build the Connect Garmin screen with key expiry and re-key flows',
      phase: 'MVP',
      priority: 'high',
      size: 'S',
      type: 'feature',
      agent: true,
      context: `**What.** Match \`feature/connect\`: paste a Personal API key, pick its expiry (30 days, 90 days, 180 days, 1 year, as Garmin issues them), connect, and see the first sync. States: rejected key, expired key, expiring within 7 days (banner on Today with a link to Garmin Connect's key page), lost Keychain item. A local notification the day before expiry is optional and asks permission only when the user turns it on.`,
      acceptance: [
        'Connect, rejected, expired, expiring-soon and lost-key states all render and recover.',
        'The expiry banner appears 7 days before expiry and links to the Garmin key page.',
        COPY,
        SNAP,
        A11Y,
      ],
      testPlan: ['View-model tests and snapshots in the `ios` workflow.'],
      files: ['ios/Stride/Features/Connect/**'],
      dependsOn: ['IOS-023', 'IOS-030'],
    },
    {
      key: 'IOS-034',
      epic: 'IOS-E4',
      title: 'Import FIT files from the Files app and share sheet',
      phase: 'MVP',
      priority: 'low',
      size: 'S',
      type: 'feature',
      agent: true,
      context: `**Why.** Garmin's API is not the only way runs exist: watches from other brands, old files, or a Garmin key that has lapsed. Accept \`.fit\` (and \`.zip\` of FITs) through \`fileImporter\` and as a share-sheet / "Open in Stride" target (document type in Info.plist), parse with IOS-031, dedupe against Garmin activities by start time and distance, then recompute.`,
      acceptance: [
        'Importing a FIT file adds the run once; importing it again or syncing the same run from Garmin does not duplicate it.',
        'Stride appears in the share sheet for `.fit` files.',
        'Bad files show a clear error and change nothing.',
      ],
      testPlan: ['Import and dedupe tests in the `ios` workflow.'],
      files: ['ios/Stride/Import/**', 'ios/Stride/Info.plist'],
      dependsOn: ['IOS-032'],
    },

    // ── IOS-E5 Screens: parity with Android ────────────────────────────────────────────────
    {
      key: 'IOS-040',
      epic: 'IOS-E5',
      title: 'Build onboarding with profile, PAR-Q screening and the health disclaimer',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**What.** The five Android steps (\`feature/onboarding\`): Welcome → Profile → PAR-Q (yes/no questions that can raise health flags) → Disclaimer → Finish, handing off to Connect Garmin or demo mode. App Review 1.4.1 expects health apps to remind users to consult a doctor: the disclaimer and the PAR-Q flag copy say so plainly.`,
      acceptance: [
        'All five steps, with back navigation and the PAR-Q flag stored as on Android.',
        'Finishing offers "Connect Garmin" and "Try the demo".',
        COPY,
        SNAP,
        A11Y,
      ],
      testPlan: ['View-model tests and snapshots in the `ios` workflow.'],
      files: ['ios/Stride/Features/Onboarding/**'],
      dependsOn: ['IOS-023', 'IOS-026'],
    },
    {
      key: 'IOS-041',
      epic: 'IOS-E5',
      title: "Build Today: form, today's planned session, readiness and last run",
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**What.** Match \`TodayScreen.kt\`: form (TSB), the next workout, today's planned session after adaptation (moved or deferred, with reasons), the illness check-in entry, last run, weekly volume, and readiness from resting HR.`,
      acceptance: [
        'Every Android Today card exists with the same data for the demo season.',
        'Empty states for no plan, no runs and no wellness data.',
        PARITY_UI,
        COPY,
        SNAP,
        A11Y,
      ],
      testPlan: ['Snapshots against the demo season in the `ios` workflow.'],
      files: ['ios/Stride/Features/Today/**'],
      dependsOn: ['IOS-023', 'IOS-026'],
    },
    {
      key: 'IOS-042',
      epic: 'IOS-E5',
      title: 'Build Runs: the month-grouped list, activity detail and route',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**What.** The runs list grouped by month with race medals, and the activity detail (\`ActivityDetailScreen\`): stats, load, splits, HR and pace over time, HR zones, efficiency and Garmin attribution. Charts use Swift Charts. The route is drawn offline from the engine's projected polyline, like Android's \`RouteCard\`; the tiled MapKit map, full-screen map and thumbnails come in MAP-021/MAP-022 (GPS route maps workstream).`,
      acceptance: [
        'List and detail show the same values as Android for the demo season.',
        'Charts have accessibility descriptions (`AXChartDescriptor`) and audio graphs.',
        STRAVA_GARMIN_ATTR,
        PARITY_UI,
        SNAP,
        A11Y,
      ],
      testPlan: ['Snapshots for list, detail and route in the `ios` workflow.'],
      files: ['ios/Stride/Features/Runs/**'],
      dependsOn: ['IOS-023', 'IOS-026'],
    },
    {
      key: 'IOS-043',
      epic: 'IOS-E5',
      title: 'Build Races and personal records with confirm and reject',
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**What.** Match \`RacesScreen\`: races the detector proposed, which the user confirms or rejects (stored as \`race_override\`), and personal records per standard distance with history and the medal art from \`assets/brand\`.`,
      acceptance: [
        'Confirm and reject persist and survive a re-sync.',
        'PRs per distance with history match Android for the demo season.',
        PARITY_UI,
        SNAP,
        A11Y,
      ],
      testPlan: ['View-model and snapshot tests in the `ios` workflow.'],
      files: ['ios/Stride/Features/Races/**'],
      dependsOn: ['IOS-042'],
    },
    {
      key: 'IOS-044',
      epic: 'IOS-E5',
      title: 'Build Fitness: PMC, ACWR, intensity split, resting HR and calendar heatmap',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**What.** Match \`FitnessScreen.kt\`: the PMC (fitness, fatigue, form) with time ranges, ACWR, weekly intensity split, zones, the resting-HR trend with its baseline band, and the training calendar heatmap with streaks. Swift Charts throughout; the heatmap can be a custom grid.`,
      acceptance: [
        'Each Android Fitness card exists with the same numbers for the demo season.',
        'Charts have accessibility descriptions and audio graphs; colour never carries meaning alone.',
        PARITY_UI,
        SNAP,
        A11Y,
      ],
      testPlan: ['Snapshots in the `ios` workflow.'],
      files: ['ios/Stride/Features/Fitness/**'],
      dependsOn: ['IOS-023', 'IOS-026'],
    },
    {
      key: 'IOS-045',
      epic: 'IOS-E5',
      title: 'Build the VDOT progression chart and race estimates',
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**What.** Match \`VdotCard\` (PLAN-065/#678): the VDOT step line that changes only on evidence (filled dots set it, hollow dots did not), training breaks, the 80% prediction band to race day, the goal VDOT line, the evidence table, and fused race estimates with their 80% ranges. Note from the Android demo: the band starts below the step line (around 36 vs 39.4). If PLAN work changes that, follow it; do not "fix" it in the view.`,
      acceptance: [
        'Chart, legend, table and estimates match Android for the demo season.',
        'The table is the accessible alternative to the chart and is reachable by VoiceOver.',
        PARITY_UI,
        SNAP,
        A11Y,
      ],
      testPlan: ['Snapshots in the `ios` workflow.'],
      files: ['ios/Stride/Features/Fitness/Vdot/**'],
      dependsOn: ['IOS-044'],
    },
    {
      key: 'IOS-046',
      epic: 'IOS-E5',
      title: 'Build the plan builder and the season view with lanes and splits',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**What.** Match \`feature/plan\`: the builder form (Race: distance, date, optional goal time; or Build fitness: weeks; run days; long-run day), generation through the shared Daniels builder, and the "lanes and splits" view from \`PlanLanes.kt\`: header plate, season strip (phases I–IV, planned vs completed km, quality letters), caps bars, pace ladder, and the week agenda with workout glyphs and structured steps.`,
      acceptance: [
        'Building a plan for every distance (5K, 10K, half, marathon, custom, build fitness) gives the same plan as Android for the same inputs and clock.',
        'Season strip, caps bars, pace ladder and agenda match `plan-visuals.json` cases.',
        PARITY_UI,
        COPY,
        SNAP,
        A11Y,
      ],
      testPlan: [
        'Plan-equality tests against the shared engine and snapshots in the `ios` workflow.',
      ],
      files: ['ios/Stride/Features/Plan/**'],
      dependsOn: ['IOS-023', 'IOS-026'],
    },
    {
      key: 'IOS-047',
      epic: 'IOS-E5',
      title: 'Build the adaptive plan: day status, mark done, re-plan, undo, check-in',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**What.** Match \`PlanAdapt.kt\` (PLAN-062/#680): every session shows Done, Partly done, Missed, Skipped or Pending (glyph plus word); a context menu (and long press) marks done, skipped or unlink, which beats the matcher at every later sync; the plan-changes banner explains what changed and why, with Undo (one level) and "Re-plan now"; and the "How do you feel today?" check-in applies the neck check read-only (never saved). At most one automatic re-plan a day; a second waits as a "Tomorrow:" note.`,
      acceptance: [
        'Status, overrides, re-plan, undo and check-in behave as on Android, with the same rules (one automatic re-plan a day, readiness and illness never saved).',
        'Overrides survive a re-sync; undo restores the previous revision exactly.',
        PARITY_UI,
        COPY,
        SNAP,
        A11Y,
      ],
      testPlan: [
        'View-model tests and snapshots in the `ios` workflow; covered end to end by the plan-adapt Maestro flow (IOS-070).',
      ],
      files: ['ios/Stride/Features/Plan/Adapt/**'],
      dependsOn: ['IOS-032', 'IOS-046'],
    },
    {
      key: 'IOS-048',
      epic: 'IOS-E5',
      title: 'Show the methods pages offline behind every "why this pace?" link',
      phase: 'MVP',
      priority: 'medium',
      size: 'S',
      type: 'feature',
      agent: true,
      context: `**What.** Android bundles \`docs/science/daniels.md\` and renders it in-app at anchors (\`MethodsScreen\`). Bundle the same file at build time (a build phase copies it, so it can never drift) and render it with native Markdown (\`AttributedString(markdown:)\` per block, tables as grids), scrolling to the anchor each "why this pace?" link names.`,
      acceptance: [
        'The bundled page is byte-identical to `docs/science/daniels.md` on the same commit (a test compares hashes).',
        'Every anchor the app links to exists (test), and opening a link scrolls to it.',
        SNAP,
        A11Y,
      ],
      testPlan: ['Anchor and hash tests plus snapshots in the `ios` workflow.'],
      files: ['ios/Stride/Features/Methods/**', 'ios/project.yml'],
      dependsOn: ['IOS-046'],
    },
    {
      key: 'IOS-049',
      epic: 'IOS-E5',
      title: 'Export the plan to calendars with structured steps',
      phase: 'MVP',
      priority: 'medium',
      size: 'S',
      type: 'feature',
      agent: true,
      context: `**What.** Match PLAN-067 (#670): the shared \`planToIcs\` writes the \`.ics\`; share it with \`ShareLink\`. Optionally add events straight to a chosen calendar with EventKit (asks for calendar access only when used).`,
      acceptance: [
        "The exported `.ics` is byte-identical to Android's for the demo plan and pinned clock.",
        'EventKit add is optional, asks permission only on use, and handles denial.',
      ],
      testPlan: ['ICS equality test against the shared engine in the `ios` workflow.'],
      files: ['ios/Stride/Features/Plan/Export/**'],
      dependsOn: ['IOS-046'],
    },
    {
      key: 'IOS-050',
      epic: 'IOS-E5',
      title: 'Build You: units, sync, demo, export, delete everything, profile, licences',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**What.** Match \`feature/settings\`: units, sync window (28–730 days), Sync now, demo on/off, AI coach (ask or off), export all data as JSON (\`fileExporter\`, same shape as Android's export), delete everything (database, Keychain, preferences; back to onboarding), profile edit, and licences (from \`THIRD_PARTY_NOTICES.md\`). Dynamic colour has no iOS equivalent; leave it out.`,
      acceptance: [
        'Every setting persists and takes effect without a relaunch.',
        "The JSON export validates against the same schema as Android's export.",
        'Delete everything leaves no rows, files or Keychain items (test).',
        COPY,
        SNAP,
        A11Y,
      ],
      testPlan: ['Settings, export and wipe tests plus snapshots in the `ios` workflow.'],
      files: ['ios/Stride/Features/You/**'],
      dependsOn: ['IOS-024', 'IOS-025', 'IOS-023'],
    },
    {
      key: 'IOS-051',
      epic: 'IOS-E5',
      title: 'Add the opt-in AI coach with explicit third-party AI consent',
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**What.** Match \`feature/coach\`: off by default; the user pastes their own Anthropic key; the app calls the Messages API directly (default model as on Android, \`claude-haiku-5-5\`) with only the computed facts from the shared fact builders (IOS-013), shown first in a "What Stride sends" list; the shared number check drops reply sentences whose numbers are not in the facts.

**App Review 5.1.2(i)** (November 2025) requires clear disclosure and explicit permission before personal data goes to a third-party AI. Before the first request, show a consent screen naming Anthropic, listing what is sent and linking the privacy policy, with "Allow" and "Not now". Consent is stored, shown in You, and can be withdrawn.`,
      acceptance: [
        'No request is ever sent before consent; withdrawing consent stops all requests (test with a stubbed transport).',
        'The request body contains only the shared facts, and it equals what the "What Stride sends" list shows.',
        'Replies pass through the shared number check.',
        'The key lives in the Keychain and is never logged.',
        COPY,
        SNAP,
        A11Y,
      ],
      testPlan: ['Coach tests with a stubbed `URLProtocol` (no network) in the `ios` workflow.'],
      files: ['ios/Stride/Features/Coach/**'],
      dependsOn: ['IOS-014', 'IOS-025', 'IOS-023'],
    },

    // ── IOS-E6 iPad & accessibility ────────────────────────────────────────────────────────
    {
      key: 'IOS-060',
      epic: 'IOS-E6',
      title: 'Give iPad real layouts: split views, multi-column Fitness, week and day side by side',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**What.** On regular width: Runs is a list-detail split (list left, activity right); Plan shows the week agenda beside the selected day's steps and paces; Fitness lays its cards out in two or three columns; the VDOT chart and the season strip use the extra width instead of scaling up. Everything still works at every Stage Manager window size and in Slide Over (compact width falls back to the iPhone layout). Pointer hover effects on interactive rows; keyboard shortcuts (⌘1–⌘5 for destinations, ⌘R sync, arrow keys in lists).`,
      acceptance: [
        'Runs, Plan and Fitness have distinct regular-width layouts; compact windows use the iPhone layout.',
        'Snapshots at iPad full screen, half Split View and a small Stage Manager window, light and dark.',
        'Keyboard shortcuts appear in the ⌘-hold overlay and work; rows have pointer hover effects.',
        A11Y,
      ],
      testPlan: ['iPad snapshots at three widths in the `ios` workflow.'],
      files: ['ios/Stride/Features/**'],
      dependsOn: ['IOS-042', 'IOS-044', 'IOS-047'],
    },
    {
      key: 'IOS-061',
      epic: 'IOS-E6',
      title: 'Audit accessibility on iPhone and iPad and gate it in CI',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'test',
      agent: true,
      context: `**What.** One XCUITest per top-level screen calls \`performAccessibilityAudit()\` (dynamic type, contrast, hit region, element description, clipped text) on iPhone and iPad, in light and dark, with documented, narrowly scoped ignores for known SwiftUI false positives. A manual VoiceOver pass over the demo journeys (onboarding, Today, a run, the plan, check-in) is recorded in \`docs/testing/ios-accessibility.md\`, as ANDX-017 does for Android. Reduce Motion turns off chart animations; Bold Text and Increase Contrast are respected.`,
      acceptance: [
        'Accessibility audits pass for every top-level screen on iPhone and iPad, light and dark; each ignore has a comment and a link.',
        'The manual VoiceOver pass is written up with the issues found and fixed.',
        'Reduce Motion, Bold Text and Increase Contrast are honoured (snapshots).',
      ],
      testPlan: ['`AccessibilityAuditTests` in the `ios` workflow.'],
      files: ['ios/StrideUITests/**', 'docs/testing/ios-accessibility.md'],
      dependsOn: ['IOS-060'],
    },

    // ── IOS-E7 Quality gates ───────────────────────────────────────────────────────────────
    {
      key: 'IOS-070',
      epic: 'IOS-E7',
      title: 'Run the Maestro journeys on the iOS simulator in CI',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'test',
      agent: true,
      context: `**What.** Port \`android/maestro\` (demo-smoke, plan, plan-adapt, wipe, rotation, dark) to \`ios/maestro\` against a simulator \`.app\` build; Maestro supports iOS simulators, not physical devices. Share flow logic where Maestro allows (\`runFlow\` with platform-specific selectors). The smoke flow runs on every iOS PR; the rest nightly, like \`android-e2e.yml\`.`,
      acceptance: [
        'All six journeys pass on an iPhone simulator; demo-smoke and plan also on an iPad simulator.',
        'demo-smoke runs on every `ios` PR; the full suite runs nightly and on PRs labelled `e2e`.',
        'Selectors use accessibility identifiers, not text, so copy changes do not break flows.',
      ],
      testPlan: ['Maestro job in `ios.yml` and the nightly `ios-e2e.yml`.'],
      files: ['ios/maestro/**', '.github/workflows/ios.yml', '.github/workflows/ios-e2e.yml'],
      dependsOn: ['IOS-047', 'IOS-050'],
    },
    {
      key: 'IOS-071',
      epic: 'IOS-E7',
      title: 'Add coverage thresholds for the Swift code',
      phase: 'MVP',
      priority: 'medium',
      size: 'S',
      type: 'chore',
      agent: true,
      context: `**What.** Collect coverage with \`xcodebuild -enableCodeCoverage YES\`, summarise with \`xccov\`, and fail below thresholds per target, the way Kover floors work on Android (\`CoverageFloors.kt\`): store, sync, Garmin and secrets 80%; features 50%; app 60%. Document it in \`docs/testing/coverage.md\`.`,
      acceptance: [
        'CI fails when a target drops below its floor; the summary is posted in the job summary.',
        '`docs/testing/coverage.md` has an iOS section with the floors and how to raise them.',
      ],
      testPlan: ['Coverage step in `ios.yml`.'],
      files: ['.github/workflows/ios.yml', 'scripts/ios-coverage.mjs', 'docs/testing/coverage.md'],
      dependsOn: ['IOS-021'],
    },
    {
      key: 'IOS-072',
      epic: 'IOS-E7',
      title: 'Make the iOS checks required once they are stable',
      phase: 'MVP',
      priority: 'medium',
      size: 'XS',
      type: 'chore',
      agent: true,
      context: `**Why.** macOS runner jobs have been the flakiest in this repo (abandoned \`test (macos-latest, 22)\` runs). Only make the \`ios\` job part of the required \`build\` gate (\`scripts/ci-gate.mjs\`) after 20 consecutive green runs on \`main\`, and add a retry for runner-level failures (not test failures). Record the decision in \`docs/testing/ci.md\` (or the CI doc that exists).`,
      acceptance: [
        'Evidence of 20 consecutive green `ios` runs on main is linked in the PR.',
        'The `build` gate requires the `ios` job when iOS paths changed and skips it otherwise.',
        'Runner-level failures retry once; test failures never retry.',
      ],
      testPlan: ['`scripts/ci-gate.test.mjs` covers the new job; `pnpm test:scripts` passes.'],
      files: ['scripts/ci-gate.mjs', 'scripts/ci-gate.test.mjs', '.github/workflows/ci.yml'],
      dependsOn: ['IOS-070'],
    },
    {
      key: 'IOS-106',
      epic: 'IOS-E7',
      title: 'Profile the iOS workflow and cut its run time',
      phase: 'MVP',
      priority: 'medium',
      size: 'S',
      type: 'chore',
      agent: true,
      context: `**Why.** The \`ios\` job in \`.github/workflows/ios.yml\` takes about 2 hours, and every merge from \`main\` into an iOS PR restarts it. On #994 (job 158587270846) it took 2h02m: **Test on iPad 61 min** and **Test on iPhone 45 min**, run one after the other on the same runner. Building the StrideEngine XCFramework took 6 min, the bridge tests 5 min and the build for testing 2 min. Then \`ios-maestro-smoke\` adds about 14 min. GitHub's \`macos-26\` arm64 pool is also short ("not acquired by Runner of type hosted"), so a long job holds a scarce runner, and each retry costs another 2 hours.

**What.** Measure first: from the \`.xcresult\` bundles of a few recent runs, list the slowest test classes and tests on each device, and how much is simulator boot, settling (\`settle-simulator.sh\`), snapshot tests, UI tests and accessibility audits. Then cut the time without dropping coverage. Candidates to weigh with that data:
- Run the iPhone and iPad tests as two parallel jobs from one build. Upload the built products, as the Maestro job already does.
- Run only the unit and snapshot tests on the iPad, and the full UI suite on the iPhone. Keep the iPad checks that matter, such as layout and split view.
- Use \`-parallel-testing-enabled\` for the unit test target where the tests are independent.
- Cache the XCFramework when \`android/core/**\` hasn't changed.

Write the numbers before and after into the PR, and the chosen layout into \`ios/README.md\`.`,
      acceptance: [
        'The PR has a per-step and per-test-class timing breakdown from at least 3 recent `ios` runs.',
        'The time from the first iOS job start to the `ios` check result drops by at least 40% on a typical PR, measured on 3 runs.',
        'No test is dropped without a stated replacement; the snapshot, accessibility audit and Maestro coverage are unchanged.',
        'Recording snapshots (`record-snapshots=true`) and screenshots (`screenshots=true`) still work.',
      ],
      testPlan: [
        'Run the `iOS` workflow on the PR; compare its timings with the baseline runs; `pnpm test:scripts` passes if `scripts/ci-changes.mjs` or the CI gate changes.',
      ],
      files: ['.github/workflows/ios.yml', 'ios/README.md', 'ios/project.yml'],
      dependsOn: [],
    },

    // ── IOS-E8 TestFlight release ──────────────────────────────────────────────────────────
    {
      key: 'IOS-080',
      epic: 'IOS-E8',
      title: 'Sign and upload to TestFlight from a tag-triggered workflow',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'chore',
      agent: true,
      context: `**What.** \`.github/workflows/release-ios.yml\`, triggered by \`ios-v*\` tags (the \`android-v*\` pattern): in the protected \`ios-release\` environment, install the certificate and profile into a temporary keychain, \`xcodebuild archive\` and \`-exportArchive\` with an App Store export plist, and upload with the App Store Connect API key (\`xcrun altool --upload-package\` or the App Store Connect API). Attach the \`.ipa\` checksum and dSYMs to the GitHub Release. PRs that touch the release path get a dry run that archives without signing secrets and stops before upload.`,
      acceptance: [
        'A dry run on PRs archives an unsigned build and never touches secrets.',
        'Pushing `ios-v<version>` uploads a build that appears in TestFlight.',
        'The temporary keychain and decoded files are deleted in an `always()` step.',
        'dSYMs and the checksum are attached to the GitHub Release.',
      ],
      testPlan: [
        'Dry run green on the PR; first real upload verified by the maintainer in TestFlight.',
      ],
      files: [
        '.github/workflows/release-ios.yml',
        'scripts/ios/release-build.sh',
        'ios/ExportOptions.plist',
      ],
      dependsOn: ['IOS-003', 'IOS-021'],
    },
    {
      key: 'IOS-081',
      epic: 'IOS-E8',
      title: 'Version the iOS app with the release process',
      phase: 'MVP',
      priority: 'medium',
      size: 'S',
      type: 'chore',
      agent: true,
      context: `**What.** \`ios/version.json\` (\`versionName\`, \`build\`), bumped by \`scripts/ios-version.mjs\` from \`pnpm run version\` exactly like \`scripts/android-version.mjs\` (including the \`--check\` that the build number increases since the last \`ios-v*\` tag, and the \`pathToFileURL\` entry guard so it runs on Windows). \`project.yml\` reads it into \`CFBundleShortVersionString\` and \`CFBundleVersion\`.`,
      acceptance: [
        '`pnpm run version` bumps `ios/version.json` on Windows and Linux when `ios/` changed since the last tag.',
        '`node scripts/ios-version.mjs --check` fails when the build number did not increase.',
        'The built app reports the version from `ios/version.json` (test reads the bundle).',
      ],
      testPlan: ['`scripts/ios-version.test.mjs` in `pnpm test:scripts`.'],
      files: [
        'ios/version.json',
        'scripts/ios-version.mjs',
        'scripts/ios-version.test.mjs',
        'package.json',
      ],
      dependsOn: ['IOS-020'],
    },
    {
      key: 'IOS-082',
      epic: 'IOS-E8',
      title: 'Write the privacy policy, App Privacy answers and review notes',
      phase: 'MVP',
      priority: 'high',
      size: 'S',
      type: 'docs',
      agent: true,
      context: `**Why.** External TestFlight needs Beta App Review, and both TestFlight and the App Store need a privacy policy URL. Write \`docs/legal/ios-privacy.md\` (what is stored on the device, what goes to Garmin and, with consent, to Anthropic, nothing to Stride's own servers, how to delete everything) and publish it at a stable URL (GitHub Pages for this repo, or the domain from GOV-016 if it exists). Draft the App Privacy questionnaire answers (Health & Fitness, Diagnostics none, not linked to identity, no tracking), the export compliance answer, and Beta App Review notes that point the reviewer at demo mode (guideline 2.1(a)) and explain the Garmin key.

Coordinate with SEC-002 (the Groups privacy policy): this policy covers the local-only app and must not promise anything the group features will change without an update.`,
      acceptance: [
        '`docs/legal/ios-privacy.md` exists and is published at a URL recorded in `docs/release/ios-signing.md`.',
        '`docs/release/ios-app-store.md` holds the App Privacy answers, export compliance answer and review notes, ready to paste.',
        'The privacy text matches what the code does (the AI consent, Keychain, no backup of health data).',
      ],
      testPlan: ['`pnpm check` passes; reviewed in PR.'],
      files: ['docs/legal/ios-privacy.md', 'docs/release/ios-app-store.md'],
      dependsOn: ['IOS-051'],
    },
    {
      key: 'IOS-083',
      epic: 'IOS-E8',
      title: 'Generate App Store screenshots for iPhone and iPad from UI tests',
      phase: 'MVP',
      priority: 'low',
      size: 'S',
      type: 'chore',
      agent: true,
      context: `**What.** A UI-test target walks the demo season and saves screenshots at the sizes App Store Connect requires (iPhone 6.9" 1320×2868, or 6.5" 1284×2778; iPad 13" 2064×2752), light mode, no alpha, as a CI artifact. The same set feeds TestFlight's "What to test" and the README.`,
      acceptance: [
        'A workflow_dispatch job produces the full screenshot set at the required pixel sizes (test checks dimensions).',
        'Screens: Today, Plan season, adapted week, VDOT chart, a run with route, iPad split view.',
      ],
      testPlan: ['Screenshot job in `ios.yml` (manual trigger).'],
      files: ['ios/StrideUITests/Screenshots/**', '.github/workflows/ios.yml'],
      dependsOn: ['IOS-060'],
    },
    {
      key: 'IOS-084',
      epic: 'IOS-E8',
      title: 'Ship the first TestFlight build to friends with an install guide',
      phase: 'MVP',
      priority: 'high',
      size: 'S',
      type: 'task',
      agent: false,
      context: `**Human-only.** Tag the first \`ios-v\` release, submit it for Beta App Review with the notes from IOS-082, add the friends who use the Android APK to the "Friends" group, and send them the guide. Builds expire after 90 days, so schedule a fresh upload at least every 80 days (or after every release).

An agent can draft \`docs/release/install-ios.md\` (install TestFlight, accept the invite, connect Garmin or try the demo, what expiry means) in a separate PR before this issue closes.`,
      acceptance: [
        'Beta App Review approved; at least one friend has installed the app from TestFlight.',
        '`docs/release/install-ios.md` exists and is linked from the README and the GitHub Release.',
        'A calendar reminder exists for re-uploading before day 90.',
      ],
      testPlan: ['Maintainer confirms in the issue.'],
      files: ['docs/release/install-ios.md'],
      dependsOn: ['IOS-004', 'IOS-080', 'IOS-082', 'IOS-061', 'IOS-070'],
    },
    {
      key: 'IOS-085',
      epic: 'IOS-E9',
      title: 'Decide whether to list Stride publicly on the App Store',
      phase: 'Next',
      priority: 'low',
      size: 'XS',
      type: 'task',
      agent: false,
      context: `**Human-only decision.** TestFlight serves "a few friends". A public App Store listing means full App Review, a public privacy policy and support URL, and closer reading of guidelines 1.4.1 (health claims), 5.1.2(i) (third-party AI) and the Garmin Personal API terms ("not intended for commercial applications serving multiple end users"). The Android equivalent is LATER-E2 (Google Play).`,
      acceptance: ['The decision and its reasons are recorded in `docs/release/ios-app-store.md`.'],
      testPlan: ['Maintainer confirms in the issue.'],
      dependsOn: ['IOS-084'],
    },

    // ── IOS-E9 Apple Health & Apple Watch (Later) ──────────────────────────────────────────
    {
      key: 'IOS-090',
      epic: 'IOS-E9',
      title: 'Read runs and resting heart rate from Apple Health',
      phase: 'Next',
      priority: 'medium',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**Why.** Apple Watch runs land in Apple Health with full GPS route and heart rate, so HealthKit is a real second source. It is not a Garmin replacement: community reports say Garmin Connect writes workouts to Apple Health without the GPS route and without the full heart-rate series.

**What.** Ask for read access to workouts (running), \`HKWorkoutRoute\` (via \`HKWorkoutRouteQuery\`), heart rate, resting heart rate and VO2max, only when the user turns the source on in You. Import running workouts as activities with streams, dedupe against Garmin and FIT imports by start time and distance (prefer the richer copy), and use resting HR for readiness. Background delivery (about hourly at best) triggers a sync. HealthKit works on iPad only from iPadOS 17; check \`isHealthDataAvailable()\`.

App Review 5.1.3: no health data in iCloud (the database is already excluded from backup), none used for ads, and the privacy policy says what is read.`,
      acceptance: [
        'Turning on Apple Health asks for exactly the listed read types; turning it off stops reads and leaves imported runs.',
        'A workout from HealthKit imports with route and HR streams; the same run from Garmin is not duplicated.',
        'Resting HR from HealthKit feeds readiness when Garmin wellness is absent.',
        'Usage strings and the privacy policy describe the reads.',
        IOS_CI,
      ],
      testPlan: [
        'Import and dedupe tests with an injected `HKHealthStore` stand-in; a manual check on a real iPhone with an Apple Watch run.',
      ],
      files: ['ios/Stride/Health/**', 'ios/Stride/Info.plist', 'docs/legal/ios-privacy.md'],
      dependsOn: ['IOS-032', 'IOS-002'],
    },
    {
      key: 'IOS-091',
      epic: 'IOS-E9',
      title: 'Send Daniels structured workouts to Apple Watch with WorkoutKit',
      phase: 'Next',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** Daniels sessions are structured (warm-up, repeats of work and recovery, cool-down) with pace ranges, and WorkoutKit's \`CustomWorkout\` (warmup, \`IntervalBlock\`s, cooldown) can schedule exactly that onto the Apple Watch Workout app with pace alerts, using \`WorkoutScheduler.shared.schedule(_:at:)\`.

**What.** Map the shared engine's \`steps\` (\`SimpleStep\` / \`RepeatStep\`, distance or time goals, pace bands) to WorkoutKit; schedule the coming week from the plan screen ("Send to Apple Watch"), and re-schedule after a re-plan. Forum reports list gaps (some mixed distance-and-time interval shapes): steps that cannot be expressed fall back to a plain open goal and say so.`,
      acceptance: [
        'Every workout in `workouts.json` maps to a WorkoutKit workout or a documented fallback (table test).',
        'Scheduling the week shows the sessions in the Watch Workout app on a real device (manual check).',
        'A re-plan replaces previously scheduled sessions instead of duplicating them.',
      ],
      testPlan: [
        'Mapping tests over `workouts.json` in the `ios` workflow; manual check on a paired Apple Watch.',
      ],
      files: ['ios/Stride/Watch/**'],
      dependsOn: ['IOS-047'],
    },
    {
      key: 'IOS-092',
      epic: 'IOS-E9',
      title: "Add a Today widget and a Siri answer for today's run",
      phase: 'Next',
      priority: 'low',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**What.** A WidgetKit widget (small and medium, Home Screen and Lock Screen) showing today's planned session after adaptation, its pace and the week's progress, refreshed after each sync; and an App Intent "What's my run today?" for Siri and Shortcuts that answers with the same text the plan's step text gives. The widget reads a small shared snapshot in the app group, never the database directly.`,
      acceptance: [
        'Widget sizes render the demo day (snapshots) and update after a sync.',
        'The App Intent returns the same session text as the plan screen.',
      ],
      testPlan: ['Widget snapshot tests and intent tests in the `ios` workflow.'],
      files: ['ios/StrideWidgets/**', 'ios/Stride/Intents/**'],
      dependsOn: ['IOS-047'],
    },

    // ── IOS-E10 Stride Groups on iOS (P1+) ─────────────────────────────────────────────────
    {
      key: 'IOS-100',
      epic: 'IOS-E10',
      title: 'Sign in with Apple and Google against the Stride cloud',
      phase: 'P1',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** App Review 4.8: an app that offers Google sign-in for its primary account must also offer an equivalent private option, in practice Sign in with Apple. ADR 0008 plans Google ID-token sign-in for Android; the Worker (CLOUD-004) must also verify Apple identity tokens, or iOS cannot ship groups.

**What.** \`AuthenticationServices\` Sign in with Apple and Google Sign-In on iOS, exchanging the ID token for a Stride session at the Worker; the session token in the Keychain. If CLOUD-004 does not accept Apple tokens, add that to the Worker in this issue (with its authz matrix test).`,
      acceptance: [
        'Both sign-in options work against `wrangler dev` with the seeded backend; sign out clears the Keychain.',
        'The Worker verifies Apple identity tokens (audience, issuer, expiry, nonce) with tests.',
        'Hiding the email address with Apple still yields a working account.',
      ],
      testPlan: [
        'Worker tests in `apps/cloud`; iOS auth tests with a stubbed Worker in the `ios` workflow.',
      ],
      files: ['ios/Stride/Auth/**', 'apps/cloud/src/auth/**'],
      dependsOn: ['CLOUD-004', 'IOS-084'],
    },
    {
      key: 'IOS-101',
      epic: 'IOS-E10',
      title: 'Build groups, members and universal-link invites on iOS',
      phase: 'P1',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**What.** The iOS twins of ANDX-003, ANDX-004 and ANDX-005: groups list and create, group detail with members and roles, and invites that open the app through universal links (apple-app-site-association on the invite domain from GOV-016), falling back to the web landing page.`,
      acceptance: [
        'Create a group, invite with a link, accept on a second simulator, see both members, all against `wrangler dev`.',
        'Universal links open the app when installed and the web page otherwise.',
        SNAP,
        A11Y,
      ],
      testPlan: ['iOS tests against the seeded backend (QA-002) in CI.'],
      files: ['ios/Stride/Features/Groups/**'],
      dependsOn: ['IOS-100', 'SOCIAL-003', 'SOCIAL-002'],
    },
    {
      key: 'IOS-102',
      epic: 'IOS-E10',
      title: 'Build the group feed with comments, reactions, report and block',
      phase: 'P2',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**What.** The iOS twins of ANDX-006, ANDX-007 and ANDX-008 on the SOCIAL APIs: the feed (respecting \`STRAVA_VISIBILITY\`), activity detail with comments and reactions, and report and block for users and content (App Review 1.2 requires user-generated content to be filterable, reportable and blockable).`,
      acceptance: [
        'Feed, comments, reactions, report and block work against the seeded backend.',
        'Blocked users and their content disappear immediately and stay hidden.',
        STRAVA_GARMIN_ATTR,
        SNAP,
        A11Y,
      ],
      testPlan: ['iOS tests against the seeded backend in CI.'],
      files: ['ios/Stride/Features/Feed/**'],
      dependsOn: ['IOS-101', 'SOCIAL-005', 'SOCIAL-006', 'SOCIAL-007', 'SOCIAL-004'],
    },
    {
      key: 'IOS-103',
      epic: 'IOS-E10',
      title: 'Build group chat over WebSocket and push through APNs',
      phase: 'P4',
      priority: 'medium',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**What.** The iOS twins of ANDX-012 and ANDX-013: chat on the GroupRoom WebSocket protocol (\`URLSessionWebSocketTask\`), with history, read receipts and typing, and push notifications. The backend sends through FCM HTTP v1 (CHAT-010), which delivers to iOS through APNs: register the APNs key in Firebase (human, with GOV-012) and the FCM token with the device-token API (CHAT-009). Ask for notification permission only when the user joins a chat.`,
      acceptance: [
        'Two simulators exchange messages in a group in real time against `wrangler dev`.',
        'A push arrives on a real device for a new message (manual check), and tapping it opens the chat.',
        'Notification permission is asked in context, and denial is handled.',
      ],
      testPlan: [
        'Protocol tests against the CHAT-002 fixtures in the `ios` workflow; manual push check.',
      ],
      files: ['ios/Stride/Features/Chat/**', 'ios/Stride/Push/**'],
      dependsOn: ['IOS-101', 'CHAT-004', 'CHAT-009', 'CHAT-010'],
    },
    {
      key: 'IOS-104',
      epic: 'IOS-E10',
      title: 'Delete the account in the app and export the data',
      phase: 'P2',
      priority: 'high',
      size: 'S',
      type: 'feature',
      agent: true,
      context: `**Why.** App Review 5.1.1(v): an app that creates accounts must let people delete them inside the app. The iOS twin of ANDX-015: "Delete account" in You calls the deletion cascade (SEC-007), signs out, wipes local data and, for Sign in with Apple accounts, revokes the Apple token.`,
      acceptance: [
        'Delete account removes the server account (cascade test), revokes the Apple token, and wipes the device.',
        'Data export downloads the SEC-009 JSON.',
      ],
      testPlan: ['iOS tests against the seeded backend in CI.'],
      files: ['ios/Stride/Features/You/Account/**'],
      dependsOn: ['IOS-100', 'SEC-007'],
    },
    {
      key: 'IOS-105',
      epic: 'IOS-E11',
      title: 'iOS: sync from a chosen morning time and notify when the morning report is ready',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context:
        "The daily background refresh (`BackgroundSync`, IOS-032) asks for a `BGAppRefreshTask` about 24 h after the last one, so iOS may run it at any hour. iOS never guarantees a time, but an app may ask for a refresh no earlier than one.\n\nAdd a **Morning report** setting in You (off by default; a time, default 06:30). Turning it on asks for notification permission (`UNUserNotificationCenter`). While on, the next refresh's `earliestBeginDate` is the next occurrence of that time. When the refresh runs it syncs and checks `MorningReport.sleepArrived` through the facade (MVP-027). Until sleep is in, it asks for another refresh 30 min later, for up to 3 hours. Then it posts one local notification with the report's title and body, which opens Today, and goes back to the next morning. The app also checks on launch and foreground, so opening Stride in the morning notifies only if that day has had none yet. The UI says plainly that iOS decides the exact time. Never notify twice for the same day.",
      acceptance: [
        'You has a Morning report switch and time; on asks for notification permission, off cancels the scheduled request and pending notification.',
        "The next refresh asks for the chosen time; a refresh before sleep arrives asks again 30 min later, up to 3 h; once it's in, one notification per day with the shared text, opening Today.",
        'No notification when permission is denied, sleep never arrives in the window, or the day already had one.',
        'Unit tests cover the request dates, retries and once-a-day rule with a fake clock and scheduler; UI copy says iOS picks the exact time.',
      ],
      testPlan: [
        "The `iOS` workflow (unit tests; the You screen's UI test and accessibility audit)",
      ],
      files: [
        'ios/Stride/Sync/**',
        'ios/Stride/Features/You/**',
        'ios/Stride/App/**',
        'ios/StrideTests/**',
      ],
      dependsOn: ['MVP-027'],
    },
  ],
};
