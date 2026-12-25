# 07. Architecture, performance, reliability and delivery of the Android revamp

Scope: `android/` code architecture, how ready it is for a redesign, real bugs, backlog overlap, and a delivery plan.
Method: read-only code reading, `gh` read-only, line counts and greps. **Nothing was built or run** (no Gradle, no tests,
no emulator). Paths are relative to the repo root. Each claim is marked **[V]** verified by reading the code
or `gh` output, **[I]** inferred, or **[?]** not checked.

---

## 1. What is there

### Modules (`android/settings.gradle.kts`) [V]

| Layer | Modules | Main Kotlin lines |
|---|---|---|
| Shell | `app` (Navigation 3, adaptive navigation suite, Hilt root) | 1,146 |
| Features | `today` 843, `plan` 2,451, `fitness` (Progress hub) 1,815, `activities` 2,207, `settings` 1,365, `coach` 921, `connect` 701, `onboarding` 552 | 10,855 |
| UI core | `core:designsystem` 2,927 (theme 421, components 592, charts 1,835), `core:ui` 1,124, `core:navigation` 148 | 4,199 |
| Data | `core:data` 4,350, `core:database` 1,140 (Room v7, 6 migrations, exported schemas), `core:datastore` 645, `core:garmin` 702 | 6,837 |
| Shared engine (KMP, also iOS) | `core:science` 18,723, `core:shared` 12,074, `core:model` 409 | 31,206 |

The whole Android-only UI (features + app + core:ui) is about **13,000 lines**. The engine is more than twice that and is
not touched by a visual redesign. This is a small UI on a large, well-tested engine, which is the good case for a revamp.

### State and data flow [V]

- UDF as in ADR 0007: 14 ViewModels expose `StateFlow` (`stateIn(..., WhileSubscribed(5_000))`), screens use
  `collectAsStateWithLifecycle` (15 uses, 0 plain `collectAsState`). Screens are stateless `XScreen(state, callbacks)`
  with a thin `XRoute`, which is what screenshot tests render.
- Room is the source of truth for runs, laps, streams, wellness, metrics, races, plan progress, sync state
  (`core/database/.../StrideDatabase.kt:47`, version 7). `DatabaseHolder` swaps the real and demo database and every
  repository flow follows it (`core/database/.../DatabaseHolder.kt:22-61`).
- Preferences DataStore holds settings/profile, encrypted secrets (Tink + Keystore), and **the whole training plan as
  one JSON string** in its own file (`core/data/.../plan/PlanRepository.kt:92-99,188`, `PlanModule.kt:21-22`).
- Sync: WorkManager. `SyncManager` enqueues a daily periodic Garmin job and an expedited one-off for "Sync now"
  (`core/data/.../sync/SyncManager.kt:52-70`); Health Connect has its own unique works
  (`healthconnect/HealthConnectWorker.kt:56-76`). `GarminSyncer` is one linear pipeline: incremental week, resumable
  28-day backfill windows, FIT downloads, recompute, plan progress, plan adaptation
  (`sync/GarminSyncer.kt:122-229`). Runs are serialised on `SyncLock`.
- Read side: `InsightsRepository` recomputes Today/Fitness/Progress from Room off the main thread with a 300 ms settle
  window after write bursts (`insights/Insights.kt:161-199, 395-407`).
- Startup: `StrideApplication.onCreate` installs StrictMode (debug) and does everything else in `appScope`
  (`app/.../StrideApplication.kt:44-60`). No `runBlocking` in production code (only in one instrumented test).

### Tests [V]

- About 150 test classes. JVM + Robolectric on every PR, **all pinned to SDK 36** (`@Config(sdk = [36])` 45 times,
  `ScreenshotDefaults.SDK` 32 times; `StrideSdk.kt:15`), while `minSdk` is 28 (`StrideSdk.kt:12`).
- Roborazzi: **201 committed baseline PNGs, about 34 MB**, from 17 `captureScreenshot` call sites (parameterised by
  theme and variant): plan 42, activities 38, fitness 34, today 24, designsystem 18, settings 15, connect 10,
  onboarding 10, app 5, coach 5. Variants: 78 light, 78 dark, 16 font 200 %, 10 font 150 %, 18 RTL, 5 medium, 3 expanded.
  Recorded only on CI (`docs/testing/screenshots.md`).
- Compose UI tests select by text 123 times, by test tag 56, by content description 42.
- Maestro: 6 flows (`android/maestro/`): 61 selectors by visible text, 33 by id. Smoke runs on every Android PR, the
  rest nightly.
- Baseline Profile + Macrobenchmark journeys (`benchmarks/.../Journeys.kt:26-76`) drive the app by visible text
  ("Welcome to Stride", "Get started", "About you", "Health check", "Try demo", "Next workout").
- Parity: 54 JSON goldens in `contracts/science-golden/` (engine and shared screen models). Kover: 60 % aggregate plus
  per-module floors (`build-logic/.../CoverageFloors.kt`).

---

## 2. How revamp-ready it is

### Styling goes through the theme, but the theme is thin [V]

Counts over `src/main` of the eight feature modules (plus `app` and `core:ui` where stated):

| What | Count | Reading |
|---|---|---|
| Hard-coded hex colours (`Color(0x…)`) | **0** | Every colour is a theme role. |
| Named colour constants | 6 in features, 1 in core:ui | All `Color.Unspecified`/`Transparent` defaults, no literal reds or greys. |
| `MaterialTheme.colorScheme/typography/shapes` references | 310 in features, 34 in core:ui | The redesign lands by changing the theme. |
| `StrideTheme.colors` (zones, form, charts) | 37 | Semantic colours are central too. |
| Literal `N.dp` | **241 in features**, 22 core:ui, 2 app | No spacing tokens exist in Kotlin. Top values: 8 (58), 12 (35), 16 (30), 4 (23). |
| Literal `N.sp` | 4 | Fine. |
| `FontWeight.` overrides | 24 in features, 4 core:ui | Small. |
| Ad-hoc `TextStyle(...)` / `.copy(fontSize…)` | 4 | Fine. |
| Design-system imports vs raw Material 3 imports | 178 vs 128 | Features still call `Text`, `Scaffold` (14), `FilterChip` (6), `ListItem`, dialogs and pickers directly. |
| Animation APIs (`animate*AsState`, `AnimatedVisibility`, `AnimatedContent`, shared elements, haptics) | **0** | The app has no motion at all outside Vico charts. |

What `core:designsystem` offers today: a light and dark Material 3 scheme, 19 semantic colours, 5 shapes, a typography
scale (Inter + Barlow Condensed), `LocalReduceMotion`, and 11 components (`StrideCard`, `StatTile`, `StatusPill`,
`SectionHeader`, three buttons, top bar, avatar, demo banner, loading/empty/error states) plus the chart kit
(`theme/Theme.kt`, `StrideColors.kt`, `Type.kt`, `Motion.kt`, `component/*.kt`).

What it lacks: spacing, elevation, gradient and motion tokens; list rows, chips, sheets, dialogs, segmented controls,
skeletons, hero/metric layouts. `assets/brand/tokens.json` already has `spacing` (0..64) and a type `scale`, but Android
does not expose them, and Android's `Color.kt` is a hand-written mirror that `ContrastTest` only spot-checks, while web
(`apps/web/src/theme/tokens.css`) and iOS (`Tokens.generated.swift`) are generated.

**Verdict: a re-skin is cheap; a striking redesign needs a bigger design system first.** A new palette, type scale and
card style reach every screen with no feature edits. Layout rhythm (241 literals), motion (none) and the richer
components do not exist yet and must be built in `core:designsystem` before screens are rebuilt.

### Composables and ViewModels are not oversized [V]

- Largest UI files: `PlanScreen.kt` 628, `PlanLanes.kt` 527, `TodayScreen.kt` 519, `RouteMapScreen.kt` 514,
  `SettingsScreen.kt` 499, `MetricDetailScreen.kt` 402. Each is a set of small private card composables.
- Only two composables are long: `SettingsScreen` (about 249 lines, `SettingsScreen.kt:127`) and `RouteMapTileLayers`
  (about 129, `RouteMapScreen.kt:251`). Detekt caps methods at 120 lines.
- Largest ViewModels: `PlanViewModel` 358, `ConnectViewModel` 297, `SettingsViewModel` 285, `OnboardingViewModel` 260.
  Acceptable; `PlanViewModel` mixes the builder form, plan view, adaptation, check-in and export and would be better as
  two when Plan is rebuilt.

### Screen logic: partly shared, partly Android-only [V]

- Shared with iOS and used by Android: metric tiles (`MetricTilesSession`), plan view/builder/adapt/calendar
  (`PlanViews`, `PlanBuilder`, `PlanAdapt`), runs and races views, profile rules, coach facts, morning report, FIT and
  Health import.
- **Not used by Android:** `core:shared`'s `TodayScreenModel`/`todayScreen()` and `FitnessScreenModel`/`FitnessSession`
  and `TodayWidgets` have 0 references in Android main code. Android builds Today and Fitness in
  `core/data/.../insights/Insights.kt` (407 lines) and formats in Compose (`feature/today/TodayScreen.kt`,
  `core/ui/Format.kt`); parity with the shared model is held by tests (`TodayParityTest`, `RunsParityTest`,
  `PlanViewParityTest`, `SyncRecomputeParityTest`).
- Consequence: a redesigned Today done only in Compose would have to be done again for iOS and the widget. Moving
  Android onto the shared screen models first makes the later iOS and web work a layout job.

### What a redesign does to the existing safety nets

| Net | Effect of a redesign | Cost |
|---|---|---|
| Roborazzi baselines (201 PNG, 34 MB) | A token change invalidates all 201; a screen rebuild invalidates that module's set (5 to 42). | One manual CI run per re-record; recent manual `android.yml` runs took about 6 to 16 minutes [V, `gh run list`]. Each full re-record adds about 34 MB of binary history to git, so keep full re-records to two or three. Review is by `*_compare.png` artifacts. |
| Compose UI tests (123 text selectors) | Break when copy or structure changes. | Per screen, part of each rebuild. |
| Maestro (61 text, 33 id selectors) | Smoke flow gates every PR and reads onboarding and tab copy. | Move to ids before the redesign, then it survives. |
| Baseline Profile and Macrobenchmarks | Journeys select by text; the committed profile is **still the hand-written wildcard seed** (`app/src/main/generated/baselineProfiles/baseline-prof.txt:1-5`, one commit in its history) although the nightly job is green. Wildcard rules survive a redesign, so nothing breaks, but startup has never had a real generated profile. | Switch journeys to ids; commit a generated profile at the end. |
| Engine goldens (`contracts/science-golden`, 54 files) | Untouched by layout and colour. Touched only if a shared screen model's fields or text change (`today-screen.json`, `fitness-screen.json`, `metric-tiles-screen.json`, `plan-builder.json`, `today-widget.json`, `morning-report.json`). | A golden change means the iOS facade tests must reproduce it, which runs on macOS CI for any `android/core/**` change (AGENTS.md). |
| iOS and web tokens | `tokens.json` is the single source; `pnpm brand:ios --check` runs in `pnpm test:scripts` and web's `tokens.test.ts` checks `tokens.css`. Editing the existing palette in place forces an iOS regenerate and a re-record of the 196 iOS snapshot PNGs, plus web. [I: the exact failure was not run] | Add the new theme as new token keys that iOS and web ignore until their turn (see plan). |
| Kover floors, `checkHardcodedText`, Detekt Compose rules, ATF accessibility checks in screenshots | Keep working and keep the rebuild honest (780 strings are all in resources; no translations yet, so copy changes are cheap). | None. |

---

## 3. Bugs

### The six open issues [V = code path confirmed by reading; none executed]

| # | Verdict | Evidence | Fix size | Before revamp? |
|---|---|---|---|---|
| **1033** sync drops a cardiac check-in | **Confirmed.** | `PlanAdaptation.checkIn()` only calls `todayView(note)` and publishes to the in-memory `lastToday` (`PlanAdaptation.kt:126,169-180,264-266`). `afterSync()` calls `adapt()` with `note = null` (`:148-150,164`), and `run()` publishes the plain view (`:223-224`). Two more paths do the same: `RoomMorningReportSource.report()` calls `todayView()` with no note (`sync/MorningReportSource.kt:36`), and `TodayViewModel.refreshPlanToday()` (`TodayViewModel.kt:85`). The halt also dies with the process by design (`TodayViewModel.kt:103-104`). | S to M | **Yes, first.** Safety behaviour. Persist today's answer (date-keyed) and make every `adapt`/`todayView` call use it. |
| **1034** Next workout shown while halted | **Confirmed.** | `TodayScreen.kt:139` adds `NextWorkoutCard` with no look at `state.planToday.halted`; the halt is handled only inside `PlanTodayCard` (`:168`). The shared model does the same (`core/shared/.../today/TodayScreen.kt:122`), so iOS (`ios/Stride/Features/Today/TodayScreen.swift:161`) probably has it too [I, not checked]. The widget and morning report do handle it (`widget/TodayWidget.kt:92`, `morning/MorningReport.kt:61`). | S | **Yes.** Fix in the shared model so the rebuilt Today inherits it. |
| **1032** Sync now fails on Android 9 to 11 | **Confirmed by reading.** | `SyncManager.kt:64` always sets `setExpedited`; `SyncWorker.kt:95-101` has no `getForegroundInfo()`; grep finds none in the repo and no foreground-service declaration. On API below 31 WorkManager runs expedited work as a foreground service and asks for that info [I: library behaviour, not run here; the issue reports a Robolectric repro at SDK 30]. Tests never run below SDK 36. | S | **Yes** if anyone runs Android 9 to 11 (the first-sync-after-connect path is hit, so the app looks dead). Either add `getForegroundInfo()` + notification channel, or do not expedite below API 31. Add SDK 28/30 Robolectric runs for the workers. |
| **1035** window shortened then widened | **Confirmed.** | The widen check compares the stored target (`GarminSyncer.kt:138-139`), but finishing a backfill writes `backfillCursorDate = target, backfillComplete = true` without updating `backfillTargetDate` (`:172,176-178`). After 180 → 90 → 180 the stored target is still the 180-day one, so `isAfter` is false and nothing is fetched. | S | Soon, not blocking. Data layer; no UI overlap. |
| **1036** interrupted catch-up leaves a gap | **Confirmed.** | With no stored success, the resume point is the newest stored Garmin run (`:154-160`); windows are newest first (`core/garmin/.../DateWindows.kt:16-21`), so one stored recent window hides the older one for good. | M | Not blocking. Needs a persisted catch-up cursor. |
| **1037** plan overwritten during adaptation | **Confirmed.** | `run()` reads `plans.current()` then saves (`PlanAdaptation.kt:218-222,237-247`) under its own `mutex`; `PlanRepository.create()`/`delete()` take no lock (`PlanRepository.kt:126-153,194-198`). | S | Not blocking. Fix when Plan is rebuilt (one lock or compare plan id + revision before saving). |

Note: these six carry only `bug, area:android`, not `factory`/`agent:ok`, so `pnpm factory next` will not pull them [V, labels].

### New findings

**N1. The plan can vanish or lock three tabs, and it is in no export.** Confidence: high on the code paths, low on how
often corruption happens.
- The plan DataStore is created without a corruption handler (`core/data/.../plan/PlanModule.kt:21-22`), unlike the
  settings and secrets stores (`core/datastore/.../DataStoreModule.kt:41-49`, AUD-027). Failing scenario: a corrupt
  `stride_plan.preferences_pb` makes `dataStore.data` throw on every read, so `PlanRepository.stored` throws
  (`PlanRepository.kt:92`); Plan, Today (via `adaptation.state`, `TodayViewModel.kt:68`) and Progress (via `plans.plan`,
  `Insights.kt:178,193`) show their error state for ever, and `delete()` (`:196`) cannot repair it because `edit` reads first.
- A plan whose JSON no longer decodes becomes "no plan" silently (`runCatching { … }.getOrNull()`,
  `PlanRepository.kt:96`), and so does a plan that a newer engine's `validatePlan` now rejects (`:98`). The next
  `create()` overwrites it. Two tests cover old shapes (`PlanRepositoryTest.kt:134,226`), nothing covers a refused one.
- `StrideExport` holds profile, activities, wellness, loads and race overrides but **no plan, plan progress or
  check-ins** (`core/data/.../export/DataExporter.kt:41-51`); there is no import; backups are off by design
  (`AndroidManifest.xml:29`, ADR 0011). Runs can be re-synced; the plan, its adaptation log and manual marks cannot.
- Why it matters for a revamp: reworking plan models is exactly when a decode or validation break ships.

**N2. A run whose FIT file cannot be fetched or parsed is downloaded again on every sync, for ever.** Confidence: high
on the code, medium on impact.
- `idsMissingStreams` returns every Garmin run with `has_streams = 0` (`core/database/.../dao/Daos.kt:59-60`). A
  non-fatal fetch error is skipped (`GarminSyncer.kt:186`) and an unparseable file is logged and skipped (`:205`);
  neither is recorded, so the next daily sync and every pull-to-refresh request the same files, newest first.
- Failing scenario: several manual or file-less runs on Garmin. Each sync spends requests on them; a rate limit is
  fatal (`:377`) and aborts the sync before `lastSuccessEpochSec` is stored (`:223`), so the next sync starts at the
  same failing files [I: depends on Garmin's limits, not measured].

**N3. The plan is decoded and re-validated on the main thread.** Confidence: high that it runs there, magnitude unmeasured.
- `PlanRepository.stored` is `combine(...)` with JSON decode plus `validatePlan` in the transform and no `flowOn`
  (`PlanRepository.kt:92-99`). `PlanViewModel` collects `plans.plan` in `viewModelScope` (`PlanViewModel.kt:183-187`),
  and `PlanAdaptation.state` combines `plans.stored` again (`PlanAdaptation.kt:132`), collected by Plan and Today.
  The flow is not shared, so each collector decodes the full plan (and its kept previous revision) and runs the
  guardrails separately on each emission. The Insights flows do this correctly with `flowOn` (`Insights.kt:169`).
- Fix: `flowOn(dispatcher)` plus one `shareIn`/`stateIn` in the repository. S.

**N4. No real Baseline Profile has ever been committed** (see section 2). Startup after a redesign with more
composables and fonts will be slower than it needs to be. S, but needs the nightly artifact.

**N5. Nothing is tested below SDK 36** while `minSdk` is 28. 1032 is the first bug of this class; notification
channels, the splash screen, Health Connect availability and dynamic colour gating are the others at risk. S.

Minor: `DatabaseHolder.demo` is read unsynchronised (`DatabaseHolder.kt:29,34`); "Sync now" uses
`ExistingWorkPolicy.KEEP` (`SyncManager.kt:67`), so a pull-to-refresh while an earlier one is in backoff does nothing
visible. Neither blocks anything.

Not found: main-thread I/O at startup, `runBlocking`, unkeyed lazy lists (38 keys, 11 content types over 6 lazy
containers), leaked scopes, or battery-heavy scheduling (one daily job per source, network-constrained, exponential
backoff, 5 attempts). Recomposition was not profiled [?]; Compose stability config only covers `core.model`,
`kotlinx.datetime` and `java.time` (`android/compose_compiler_config.conf`), while screens also take
`core.science.model` and `core.shared` types, which matters once animation is added.

---

## 4. Backlog overlap

- The backlog (`tools/factory/src/backlog/*.ts`, 366 keys, all seeded as issues) has **no design or revamp
  workstream**. The plan must be added as a backlog file plus an entry in `index.ts`; issue bodies are overwritten by
  the seeder (`docs/factory/README.md`, "Changing the plan").
- The solo Android work is essentially done: NAV 16/16 closed, MAP 13/13, RACE 20/20, AUD 41/41, MVP 26/28, PLAN 44/46.
  NAV fixed the four-tab layout (Today, Plan, Progress, You) on 2026-12-17 (`backlog/nav.ts:3-22`); a revamp that moves
  tabs would undo week-old work, so treat the information architecture as a given unless the UX findings say otherwise.
- In flight and overlapping: **PR 995 / INTEG-016** (Strava as an Android source; touches Connect and Settings),
  **PR 1012** (Kotlin group bump, 11 updates) and **PR 1003** (maplibre-compose). Land or close these before the first
  baseline re-record, or they collide with it.
- **MVP-023** (first signed APK for friends) and **GOV-015** (release keystore) are open and human-only. Decide the
  order: releasing the current app as v1 before the revamp gives a fallback build and real-device feedback on 1032.
- Parked Groups work (**ANDX-001..018**, ANDF-003, 22 open) describes screens against today's design system
  (ANDX-010 programme calendar, ANDX-011 stats, ANDX-017 accessibility audit, ANDX-018 adaptive layouts). No conflict
  while parked; their text will need a pass once the new design system exists.
- iOS: IOS-061 (accessibility gate) is in progress and IOS-072 will make iOS checks required. After that, every
  `core:shared` change in the revamp also waits for macOS CI.

---

## 5. Delivery plan

Principles: every PR passes `pnpm check:android`, ships on `main`, and leaves the app usable. Content first (shared,
golden-tested), then look. One screen per PR. No long-lived branch.

### Flag and theme strategy

- **Tokens and base components: no flag.** They change every screen at once by design. Do it as one PR with no layout
  edits so the 201 diffs are pure restyle and reviewable, then re-record once.
- **New tokens live beside the old ones.** Add the new theme under new keys in `tokens.json` and generate Android's
  `Color.kt`, spacing and type from it. iOS and web keep reading the old keys until their own revamp, so their
  generated files and snapshots do not move. [I: confirm `brand-ios.mjs` and `brand-tokens.test.ts` tolerate extra keys.]
- **Screen rebuilds: one short-lived `uiV2` switch at the entry provider.** Each feature installs its screens through
  an `EntryProviderInstaller`, so a rebuilt screen is a second composable chosen by one boolean (a `UserPreferences`
  key, default on in debug, off in release until the phase is done). Use it only for rebuilds that take more than one
  PR (shell, Today, Plan). Delete the old screen and its baselines in the PR that flips the default. No flag
  infrastructure exists today, and more than this is not worth building for a solo app.

### Phases

**Phase 0. Stabilise (about a week, all S/M).**
1. Fix 1033 and 1034 in `core:shared` + `PlanAdaptation` (persist the day's check-in; suppress the suggestion when halted).
2. Fix 1032; add SDK 28 and 30 Robolectric runs for workers and notifications (N5).
3. Plan safety (N1): corruption handler on the plan store, keep an undecodable or refused plan instead of dropping it,
   add the plan and progress to the export. Move plan decoding off the main thread and share it (N3).
4. Fix 1035 and N2 (record FIT failures with a retry limit). 1036 and 1037 can follow in parallel with later phases.
5. Land PR 995, 1012, 1003. Optionally cut the v1 APK (MVP-023).

**Phase 1. Make the tests redesign-proof (S/M).**
- Maestro flows and benchmark journeys select by id, not copy. Compose tests for behaviour use tags; text assertions
  stay only where the text is the point.
- Add the revamp workstream to the backlog with these phases as issues.

**Phase 2. Design system v2 (M/L). The one full re-record.**
- Generated tokens: colour, spacing, type, shape, plus new elevation, gradient and motion tokens with a reduce-motion path.
- New components: list row, chip, sheet, dialog, segmented control, skeleton, hero metric, progress ring; restyled
  cards, buttons, bars and charts. Each gets a gallery screenshot in `core:designsystem` (light, dark, font 200 %).
- Replace the 265 literal `dp` with spacing tokens as each screen is touched; add a Detekt rule for raw `dp` in
  `feature/*` once the count is near zero.
- Extend the Compose stability config to the science and shared model packages before adding animation.

**Phase 3. Shared screen models (M).**
- Move Android's Today and Fitness onto `core:shared`'s `TodayScreenModel` / `FitnessScreenModel`, extended with
  whatever the new designs need, goldens updated once. After this, Android screens only lay out shared models.

**Phase 4. Screens, one PR each, in this order.**
1. Shell: navigation bar/rail, top bar, scaffold, transitions (5 baselines).
2. Today (24 baselines): highest daily value, smallest file set.
3. Plan (42): split `PlanViewModel` into builder and plan view; fix 1037 here.
4. Progress hub, metric detail, VDOT, calendar (34): charts are already in the design system.
5. Runs, run detail, route map, records (38).
6. Onboarding and Connect (20): these drive the smoke flow and the benchmark journeys, so do them after Phase 1.
7. You/Settings (15), then Coach (5).
Each PR: rebuild, behaviour tests, re-record only that module, before/after images in the PR.

**Phase 5. Finish.**
- Remove `uiV2` and old screens, restore the full variant matrix where it was trimmed, run the Macrobenchmarks,
  **commit a generated Baseline Profile**, re-run the accessibility checks, update ADR/README/AGENTS.md.
- Hand iOS and web the token set and the shared screen models.

### Baseline strategy

- Full re-records: at most three (Phase 2 tokens, Phase 2 components if separate, Phase 5). Everything else is per module.
- During Phase 4 keep light, dark and one font-200 % capture per screen state; add 150 %, RTL and tablet sizes back when
  the screen is final. This cuts review load and repository growth while layouts are still moving.
- Never record locally (the docs already say so); use `gh workflow run android.yml -f record-screenshots=true`.

### Risks

| Risk | Mitigation |
|---|---|
| A safety behaviour regresses during the Today rebuild | Fix 1033/1034 first with tests in `core:shared`, so the rule lives below the UI. |
| A plan model change drops users' plans | N1 fixes in Phase 0; add a "stored plan from the previous release still loads" test per release. |
| Token change spills into iOS and web | New token keys, not edits in place. |
| Screenshot review fatigue (hundreds of diffs) | Restyle-only PRs separate from layout PRs; per-module records. |
| Repository bloat from PNG churn | Cap full re-records; trim the variant matrix mid-flight. |
| Performance regressions from motion, blur and gradients | Stability config, real Baseline Profile, Macrobenchmark before/after on the nightly device. |
| Shared-model churn slows on macOS CI once IOS-072 lands | Do Phase 3 in one or two PRs, before the per-screen work. |

---

## 6. Ranked recommendations

| # | Recommendation | Impact | Effort |
|---|---|---|---|
| 1 | Fix 1033 + 1034 in the shared layer (persist the check-in for the day; no suggestion while halted) | H | S-M |
| 2 | Fix 1032 and test workers at SDK 28/30 | H | S |
| 3 | Protect the plan: corruption handler, never drop an unreadable plan silently, export it (N1) | H | S-M |
| 4 | Build design system v2 with generated tokens, spacing, motion and the missing components before any screen | H | L |
| 5 | Put Android Today/Fitness on the shared screen models so iOS and web reuse the content | H | M |
| 6 | Make Maestro and benchmark journeys select by id | M | S |
| 7 | Decode and validate the plan off the main thread, once (N3) | M | S |
| 8 | Stop re-downloading failed FIT files (N2); fix 1035 | M | S |
| 9 | Commit a generated Baseline Profile; extend Compose stability config | M | S |
| 10 | Add the revamp as a backlog workstream; land PR 995/1012/1003 first | M | S |
| 11 | Fix 1036 and 1037 | L-M | M / S |

## 7. Not verified

- Nothing was compiled, run or profiled; all bug verdicts are from reading. 1032 depends on WorkManager's behaviour
  below API 31, which was not exercised here.
- Performance (startup time, recomposition counts, main-thread cost of the plan decode) was not measured.
- Whether iOS shows the suggestion while halted, and whether `brand-ios.mjs` accepts extra token keys, were not checked.
- N2's impact depends on Garmin's rate limits and how many runs lack a FIT file.
- CI record time (6 to 16 minutes) is taken from recent manual `android.yml` runs, which I assume include record runs.
