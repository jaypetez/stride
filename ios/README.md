# Stride for iPhone and iPad

The native SwiftUI app for iPhone and iPad, at parity with the Solo Garmin
Android app. The architecture is [ADR 0012](../docs/adr/0012-ios-app-architecture.md).

- SwiftUI, **iOS and iPadOS 18.0** minimum, Swift 6 language mode with
  complete strict concurrency (warnings are errors).
- Bundle ID `org.stride.app`, one universal target for iPhone and iPad, with
  the Today widget extension `org.stride.app.widgets` (IOS-092). Both share the
  app group `group.org.stride.app`; simulator builds sign ad hoc, so the
  entitlement needs no team or provisioning profile there.
- The Xcode project is **generated** from [`project.yml`](project.yml) with
  [XcodeGen](https://github.com/yonaskolb/XcodeGen). `Stride.xcodeproj` is
  git-ignored: change `project.yml`, never `project.pbxproj`.
- This is a standalone build, not part of the pnpm workspace.

## No core logic in Swift (hard rule)

Swift here is UI, platform I/O and presentation only. Every number (load,
CTL/ATL/TSB, zones, VDOT, paces, predictions, plans, re-plans) and every
number formatted as text comes from the shared Kotlin engine through the
`StrideEngine` facade package ([`Packages/StrideEngine`](Packages/StrideEngine/README.md),
IOS-014), which lists every engine call the app may make. App code may only
`import StrideEngine`, never the raw Kotlin module (`StrideEngineKt`).

If a screen needs a number the engine does not expose, add an engine function
(TypeScript first for a science rule, then Kotlin, with a golden) and a facade
entry. Do not write the maths, the constants or a `NumberFormatter` in Swift.
A guard in `pnpm check` will scan `ios/**/*.swift` for this (IOS-015); review
sends such a PR back.

## Pinned toolchain

| Tool | Version | Where it is pinned |
|---|---|---|
| macOS runner image | `macos-26` | `.github/workflows/ios.yml` (`runs-on`) |
| Xcode | 26.6 (`/Applications/Xcode_26.6.app`), iOS 26 SDK | `.github/workflows/ios.yml` (`XCODE_APP`) |
| Swift | the compiler in that Xcode; Swift 6 language mode | `project.yml` (`SWIFT_VERSION`) |
| Simulators | iPhone 17 Pro, iPad Pro 13-inch (M5) | `.github/workflows/ios.yml` |
| XcodeGen | 2.49.1 (SHA-256 checked) | `.github/workflows/ios.yml` |
| SwiftLint | 0.65.1 (SHA-256 checked) | `lint.sh` |
| swift-format | the one in the Swift 6.3.3 Linux image (digest checked), the Swift of that Xcode | `lint.sh` |

An Xcode upgrade is its own PR that changes the image, `XCODE_APP`, the
Swift image in `lint.sh` and this table together, and keeps the `ios` workflow green. Apple's yearly minimum SDK
for uploads (each April) is the deadline for it.

Swift packages are pinned to exact versions (`exactVersion` in
[`project.yml`](project.yml)), and their resolved revisions are committed in
`Stride.xcodeproj/project.xcworkspace/xcshareddata/swiftpm/Package.resolved`,
the one file under the generated project that is not git-ignored (XcodeGen
keeps it when it regenerates). A package bump changes both in one PR.

| Package | Version | Used for |
|---|---|---|
| [GRDB.swift](https://github.com/groue/GRDB.swift) | 7.12.1 | The on-device SQLite database (`Stride/Store`) |
| [FIT Swift SDK](https://github.com/garmin/fit-swift-sdk) | 21.222.0 | Reading FIT files (`Stride/Garmin/Fit`, IOS-031), the same profile version as Android's `com.garmin:fit`; FIT Protocol License (`THIRD_PARTY_NOTICES.md`); pulls in swift-collections |
| [swift-snapshot-testing](https://github.com/pointfreeco/swift-snapshot-testing) | 1.19.7 | Design-system snapshot tests (`StrideTests` only); pulls in swift-custom-dump, swift-syntax and xctest-dynamic-overlay |

## Storage

`Stride/Store` is the on-device database (IOS-024): GRDB on SQLite with the
same tables, columns, keys and indices as Android's Room v14 schema
(`android/core/database/schemas/.../14.json`), plus the iOS-only `saved_plan`
table (Android keeps the saved plan in a DataStore).

- **GPS routes** (`activity_route`, MAP-020): the engine builds the route
  with the FIT file (`fitActivity` returns it as `route`: cleaned,
  simplified and encoded, with each point's time and distance, Android's
  `FitRoutes`), and `StrideStore.saveRoute(of:)` stores it, or deletes the
  row when the file has no GPS. Draw it with the facade's `decodeRoute`;
  Swift does no route maths.
- **What the runner enters** (IOS-113): fuel, race checklists and plans, a
  morning's energy, soreness and stress, time trials, how runs felt, strength
  and shoes (`EnteredRecords.swift`, `EnteredStore.swift`). A pain or illness
  answer has no table: it stays in `CheckInStore`'s file, and the days it held in
  the log beside it.
- **Export and delete:** `YouDataExporter` hands the rows to core:shared's
  `DataExport`, which leaves out what a pain answer was about, the same for
  both apps (`contracts/science-golden/data-export.json`). List a new table in
  `exportedTables`, or in `tablesNotExported` with the reason: `ExportRowsTests`
  fails until it is there. "Delete all data" deletes the files, so it covers
  every table.
- **Migrations** `v1` to `v14` each reach the Room version of the same number
  and run the create statements from its exported JSON. Append a migration
  for every new Room version; never edit one that has shipped.
  `StrideStoreTests` compares each step with Room's `N.json` (copied into the
  test bundle from `android/`; list a new one in `project.yml`), so the
  schemas cannot drift, and `StoreMigrationTests` migrates from every earlier
  version with rows in every table.
- **At rest:** `stride.sqlite` (and `stride-demo.sqlite` in demo mode, a
  separate file so rows never mix) live in `Application Support/Store` with
  Data Protection `completeUntilFirstUserAuthentication` and excluded from
  backup. Why: [ADR 0011](../docs/adr/0011-android-local-db-encryption.md),
  iOS note.
- **Dumb storage:** the store loads and saves rows. Metrics, loads, races and
  plan progress are computed by the shared engine and stored unchanged; no
  SQL aggregates (ADR 0012).

## Demo mode

`Stride/Demo` is "Try the demo" (IOS-026, Android `DemoMode`): it fills the
separate demo database (`stride-demo.sqlite`) with the synthetic season from the
shared Kotlin generator (`StrideEngine.demoSeason`, IOS-013), so the whole app
works with no Garmin key and iOS stores exactly the rows Android stores.
Leaving demo mode deletes the demo file and reopens the real database
untouched. At launch `restore()` reopens the demo database, and rebuilds it if
it was filled on an earlier day. `DemoModeTests` checks the rows against
`contracts/science-golden/demo-season.json` and hashes two pinned runs.

The derived tables (metrics, daily load, best efforts, races) are filled by the
recompute pipeline (IOS-032, `Stride/Sync`). The synthetic routes (MAP-004) go into the route
table, the line only, as on Android.

**Launch arguments** (the iOS twin of `STRIDE_NOW`, for UI tests, snapshots and
Maestro flows; `LaunchOptions`):

| Argument | Effect |
|---|---|
| `-StrideNow 2026-12-10T12:00:00Z` | Pins the clock (ISO 8601, fractional seconds allowed). |
| `-StrideTimeZone Europe/London` | The pinned clock's zone (IANA id or offset); UTC if omitted. |
| `-StrideDemo` | Start in demo mode. |
| `-StrideNoMapTiles` | Route cards and the full-screen map draw the route offline and never load MapKit tiles (`RouteMapTiles`, MAP-021); the unit-test host never loads them either. |

`DemoMode.start(with:)` applies them at launch (enter demo mode, or restore
it). `AppServices` calls it when it opens the database at launch.

## Sync

`Stride/Sync` is the Swift twin of Android's `GarminSyncer` and `SyncManager`
(IOS-032). A run fetches the last 7 days, then backfills newest-first 28-day
windows back to the sync window (28–730 days, default 180; the cursor in
`sync_state` makes it resumable), downloads the FIT files of runs without
streams, and recomputes with the shared engine in Android's order:
`MetricsRecomputer` (activity metrics, daily load and PMC/ACWR, best efforts,
races and the PLAN-004 anchor recalibration, through the facade's
`metricsSession`, which is core:shared's `MetricsPass`, the pass Android's
`ScienceMetricsRecomputer` runs), then `PlanProgressRefresher` (`planMatchSession`,
PLAN-062), then the plan adaptation loop (`PlanAdaptationRunner`, IOS-047:
core:shared's `PlanAdapt`, the loop Android's `PlanAdaptation` runs, through the
facade's `adaptPlan`; at most one automatic re-plan a day, never in demo data).
Every write is an upsert, so a
second identical sync leaves every row hash unchanged.

### FIT import

`Stride/Import` (IOS-034) imports `.fit` files, and ZIP archives of them, from
the Files app (the import button in Progress's Runs view) or from the share sheet and "Open in
Stride" (`onOpenURL` with a file URL). `FitArchive` unpacks a ZIP, `FitReader`
reads the messages, and the engine (`fitImport`, core:shared's `FitImport`)
returns the activity to store (source `FIT_IMPORT`, id minus its start time)
with its laps, streams and route. `fitImportDuplicate` refuses a run that is
already stored (the same file, or the same run from Garmin: start within two
minutes, distance within 5 % or 100 m), and a later Garmin sync replaces an
imported run with its Garmin copy (`fitImportsReplaced`). A new run goes through
`MetricsRecomputer` and `PlanProgressRefresher` like synced ones. A bad file is
an alert and changes nothing; demo mode imports nothing.

It runs on launch, on pull-to-refresh, from "Sync now" (`SyncController`), and
in a `BGAppRefreshTask` (`BackgroundSync`, identifier `org.stride.app.sync`)
asked for about once a day; iOS decides the exact time and the UI says so. A
sync in progress refuses a second one (`SyncLock`, ADR 0004's advisory lock).
Failures are stored by Android's names (`lastSyncFailure` in `UserDefaults`)
and shown on the status card (`SyncStatusBanner`) until a sync succeeds.

`SyncTests` drive it against a stubbed Garmin client; `SyncParityTests` check
the stored rows against `contracts/science-golden/sync-recompute.json`, which
core:shared writes and Android's Room path (`SyncRecomputeParityTest`)
reproduces.

## Today

`Stride/Features/Today` is Android's `TodayScreen` (IOS-120). `TodayLoader`
reads the rows, the saved plan and the kept check-in and hands them to the
engine's `EngineDay` (core:shared `DaySession`), the one answer every surface
of the app shares. The screen shows:

- one hero (`TodayHeroContent`): today's session with its steps, a changed,
  moved or skipped one with the reason, a rest day, a race, a stop, or the
  question whether today's run replaced the session. No other card says what
  to do;
- the check-in that still counts, readiness, "Something off?" and the coach,
  the week with a mark for each day, the last run and last night's readings.
  What is not in yet says so and is never a zero.

The check-in (`Features/CheckIn`, IOS-121) asks about illness, pain and
energy. `CheckInStore` keeps the first two in one protected file, which only
the engine writes and reads; energy, soreness and stress are a row of the
database and are in the export. An answer is kept before anything else is
worked out. A warning sign in a pain note therefore stops training first, then
the sheet asks about it, and only a "no" that was saved ends the stop. The note
itself is never stored. The saved plan is eased for pain only when the runner
says so, with one undo.

A run on a day that a check-in held or tired readings eased is not held against
the runner (#1311). `CheckInStore` also keeps the log of those days
(`PlanDayLogs`), in a protected file next to the answers that is in no backup
and no export. core:shared's `PlanDayLog` has every rule; Swift only stores the
text. Today is noted whenever it is worked out, and every change of the plan and
every sync goes into the log too. The Plan, the runs list and the week review
read it. The days go after eight weeks, with the answers the runner deletes, and
with "Delete all data"; the demo has a log of its own in memory. A week whose
days are gone is not compared with the plan. `PlanDayLogTests` cover this.

While training is stopped only the stop and its check-in are on the page. A
saved plan that cannot be read is a stop too, never a suggestion in its place.
On a wide iPad window the hero and the week sit beside the rest. A button is
there only when its page is (`Route.hasScreen`). The widget, Siri and the
morning report read the same day but get only what the engine lets out: "rest"
or "easy", never why (ADR 0011).

When the database cannot be read, the widget and Siri say to open Stride and
show no session: the last snapshot may hold one that a check-in has stopped
since. The widget says that coaching is paused only when the kept check-in,
a file of its own, is a stop or cannot be read.

Android's last run card also says how the run went against its session ("As
planned", "Partly done", "Not matched"). iOS leaves that out for now.

`TodayParityTests` check the page the demo season gives from the iOS database
against `contracts/science-golden/today-answer.json`, `today-screen.json` and
`today-day.json`, `TodayHeroTests` the hero over the
days of `today-day.json`, `TodayCheckInTests` that a stop outlasts the day, a
restart, a new plan and an undo; `TodaySnapshotTests` every state, and
`TodayUITests` run the accessibility audit.

## Readiness

`Stride/Features/Readiness` is Android's readiness page (IOS-123), opened from
Today's card and `stride://today/readiness`. It reads the same `EngineDay` as
Today: the verdict, what it did to the session, the runner's own answers about
energy, soreness and stress, each signal against their normal range, and how it
is worked out. The answers can be changed and removed. On a day a check-in
holds the engine's headline says so first, and while training is stopped only
the stop is there.

`RunFeelCard(activityId:)` asks how a run felt: an effort from 1 to 10, a note,
or both. It reads its own answer, so a run's page only has to place it. Its
sheet, what is typed and an open question about a warning sign are in
`AppNavigation.runFeel` (`RunFeelSheets`), one per window, and shown by the
shell: turning an iPhone or resizing an iPad window loses nothing. The note is in the export the runner makes and is never logged or sent.

`ReadinessPageTests` and `RunFeelTests` check the words, the answers and where
they go, `ReadinessSnapshotTests` every state, and `ReadinessUITests` run the
accessibility audit.

## Change your plan

`Stride/Features/Plan/Edit` is Android's `PlanEditScreen` (IOS-126), opened
from This week, Today's Adjust sheet and `stride://plan/edit`: move a run, take
days off, change the running days or the race, and races on the way.
`PlanEditModel` holds the form; what its fields show, allow and ask for is
core:shared's `PlanEditForms` (`PlanEditForm.swift` in the facade).

Every change goes through `PlanChangeModel`, which the session page uses too:
it is shown first (`PlanPreviewSheet`), saved only as shown and only while the
plan and the check-ins are still the same (`PlanChangeStore`), and can be taken
back until the plan changes again. While training is stopped only the stop is
there. Days can be dragged, and every move is in a menu as well.

`PlanEditTests` check that, `PlanEditSnapshotTests` every state, and
`PlanEditUITests` run the accessibility audit.

## Session

`Stride/Features/Session` is Android's session page (IOS-122), opened from
Today, a calendar event and `stride://plan/day/<date>`. `SessionLoader` reads
it from the same `EngineDay` as Today, so the two cannot disagree. It shows the
session as one hero (`SessionHeroContent`), its steps with their pace ranges,
what changed and why, and what it is for. It can be marked done or skipped, and
the mark cleared.

While training is stopped only the stop is there, whatever day was asked for. A
race a check-in holds has no target, no steps and nothing about how to race it.
"Send to Apple Watch" is there only when the watch gets the very steps on the
page (`SessionPage.onWatch`).

Move and Shorten (IOS-126) show what they do to the plan first, in the sheet of
"Change your plan". A moved session takes the page to its new day.

Not there yet: the heat adjustment, and fuel.

`SessionPageTests` check the words, the stops, what goes to the watch and the
marks, `SessionSnapshotTests` every state, and `SessionUITests` run the
accessibility audit.

## The race

`Stride/Features/Race` is Android's race page (IOS-141), opened from Plan, You
and `stride://race`. `RaceLoader` reads it from the same `EngineDay` as Today
(`racePage`, core:shared's `RaceHubs`), with what the runner entered
(`race_plan`, `race_checklist` and the fuel tables, which core:shared's
`StoredRaceRows` reads). It shows the countdown, the predicted range with the
goal on one lane (`RaceRangeView`), the goal's rating, the build so far and what
still needs doing.

While training is stopped only the stop is there, also after the race. A race a
check-in holds shows until when, and no goal, prediction or target.

`RaceWeek/` is race week and race day (IOS-143), opened from the race page and
`stride://plan/race/day`: the countdown, the start time, each day's run and the
checklist, and on race day `RaceDayView`, black with very large numbers in both
themes. `RaceWeekPageModel` asks the engine for the race clock while race day is
on screen, and reads everything again when the day or the time zone is another
one. The start is the phone's local time; a start that was tapped is an instant.
`RaceWeekSheets` in `AppNavigation` holds what is typed. A stop, and a hold that
reaches race day, take the place of both screens, on race morning too.

`Pacing/` is the target and how to run it (IOS-142): the splits, the hills of a
GPX course, the forecast and the pace band. `CourseReader` reads a picked file
only up to the engine's limit and keeps the points, not the file; nothing is
uploaded. The band is shared as text or as a picture that is drawn when it is
taken and never written to a file. A plan that gives the race day another
distance forgets the target, the course and the saved splits
(`RaceDistanceStore`). A stop or a hold that reaches race day leaves no split
and no band.

`After/` is the days after it (IOS-144): the page asks how the race went, or
reads it from the run, then shows the gentle days with today as Today has it, and
the next goal (`afterRace`, core:shared's `AfterRacePage`). An answer can always
be taken back; on race day the race and its clock are then back. Under a stop the
result is only a record.

Not there yet: fuel (IOS-145). Its row has no link until `Route.hasScreen`
says so (`BuiltPage`).

`RacePageTests` check the words, the stops, a held race and the links,
`RaceSnapshotTests` every state, and `RaceUITests` run the accessibility audit.
`RaceWeekTests`, `RaceClockTests`, `RaceWeekSnapshotTests` and `RaceWeekUITests`
do the same for race week, `PacingTests`, `PacingStopTests`, `PacingSnapshotTests`
and `RacePacingUITests` for pacing, and `AfterRaceTests`, `AfterRaceSnapshotTests`
and `RaceRecoveryUITests` for the days after. The demo starts again on every new day,
so `RaceRecoveryUITests` reaches race day with the runner's own database and a
later pinned day.

## You (settings)

You (`Stride/Features/You`, IOS-050, IOS-134) mirrors Android's
`feature/settings`: a short first page (`YouHub`: the runner, a Garmin key that
needs them, the goal race) that leads to a page for each group of settings.
In a wide iPad window (`WideLayout`) the first page stays on the left and the
chosen page shows beside it (`YouSplit`). Every setting is a `UserDefaults`
preference the other screens read on their next load, so nothing needs a
relaunch.

| Page | Link | What is on it |
| --- | --- | --- |
| Connections | `stride://you/connections` | Garmin, Apple Health (its switch has a page of its own), how far back to sync, "Sync now", demo mode |
| Units and appearance | `stride://you/appearance` | Units, theme |
| Notifications | `stride://you/notifications` | The morning report and its time, the way to Settings |
| Data and privacy | `stride://you/data` | What is stored, the route privacy trim, the coach's consent, export, delete everything |
| About and licences | `stride://you/about` | Version, promises, the licences |
| Goal race | `stride://you/goal` | A race that is not in a plan |

- **Theme** (`ThemeSetting`) is set on every window (`WindowTheme`), so sheets
  and alerts follow it too, from the first frame. The system draws the launch
  picture before the app runs, so that one always follows the phone.
- **The goal race** is core:shared's `RaceCountdowns` through
  `GoalRaceBridge.kt` and `GoalRace.swift`. While the runner's last health
  answer stops training, or holds race day, You shows the race and its date on
  the calm card: no days to go, no goal time and no plan week.
- **Export** is the engine's document (core:shared `DataExport`, the
  `StrideExport` Android's `DataExporter` writes), saved with `fileExporter`.
  It never reads a secret.
- **Delete all data** (`YouDataEraser`) does nothing in the demo, where the page
  shows "Exit demo" in its place, nor while a sync runs. It takes the sync lock
  and first deletes both database files (`StoreHolder.wipe`, or
  `StoreFiles.removeAll` when the database could not be opened at launch). If
  one cannot be deleted it says so and leaves everything else alone. Then it
  cancels background sync and removes the kept health answer, what a first start
  that was cut off has kept (`OnboardingDraftStore`), every Keychain
  item, the temporary files and every preference, which puts the app back on
  onboarding, and last the workouts scheduled on the Apple Watch. Without a new
  database it
  asks the runner to close and open Stride (`YouRestartScreen`). A file next to
  the databases (`WipeMarker`) says what a wipe still has to do: a wipe that was
  cut off is finished at the next launch, before the database opens or a sync
  runs. If only the watch is left, that launch touches nothing else. Before the
  first unlock after a restart the file cannot be read, so nothing is deleted,
  the database stays closed and the file stays for a later launch.
- **Profile** rules are onboarding's (core:shared `ProfileRules`, through the
  `checkProfile` / `profileEntry(stored:)` / `profileDigits` facade entries);
  the error words are onboarding's `ProfileError.message`.
- **Licences** list what `THIRD_PARTY_NOTICES.md` says the app ships plus the
  linked Swift packages; `scripts/ios-licences.test.ts` keeps them in step.
- Its strings are in `Stride/Features/You/You.xcstrings`; words it shares with
  onboarding are in `Stride/Localizable.xcstrings`.

## The first start (IOS-135)

`Features/Onboarding` runs before the four destinations: Welcome, then About
you, Health check, Before you start, the source, the goal race and the last
step. It is one `NavigationStack`, so the system's back button and swipe work.

- **Nothing is asked for before it was chosen.** The Apple Health sheet, the
  file picker and the Garmin key page open only from the last step's button for
  the chosen source. It never asks for notifications, and the coach stays off.
- **The health questions and the disclaimer cannot be skipped**
  (`OnboardingModel.canContinue`, checked again before anything is connected or
  saved). The questions, their screening and the disclaimer come from the engine.
- **It goes on where it was cut off.** Every change is saved in `onboarding.json`
  next to the databases (`OnboardingDraftStore`): protected, out of backups, and
  deleted when the first start is finished or with "Delete all data". The answers
  are never in the preferences; those keep only whether any was "yes".
- **Nothing suggests a run before it is finished.** A file opened from Mail can
  store runs earlier, and a Garmin key can outlive the app in the Keychain.
  Until then the Today widget and Siri say to open Stride, no morning report is
  posted, and Stride syncs by itself only once "Connect Garmin" was tapped
  (`SyncGate`).
- **Runs stored before the profile** (the demo, such a file) are scored again
  with the heart rates just typed, before the app opens.
- **What the import found** is counted by core:shared's `ImportedRuns`
  (`ImportedRunsBridge.kt`, `ImportedRuns.swift`), as on Android.
- The profile and goal fields are You's (`YouAboutFields`, `YouHeartRateFields`,
  `YouGoalFields`). Its strings are in `Onboarding.xcstrings`; the names of the
  sexes, units, races and profile errors (`ProfileLabels.swift`) are shared.
- `-StrideFreshStart` drops what an earlier launch left (UI tests).

## Commands

Run them from `ios/` on a Mac with the pinned Xcode selected
(`sudo xcode-select -s /Applications/Xcode_26.6.app`).

| Command | What it does |
|---|---|
| `Packages/StrideEngine/build-xcframework.sh` | Build the shared Kotlin engine as `StrideEngineKt.xcframework` (Gradle, JDK 21) into the engine package. Run it first, and again after any change under `android/core/`: the app links it. |
| `xcodegen generate` | Generate `Stride.xcodeproj` from `project.yml`. Run it after every pull and every `project.yml` change. |
| `xcodebuild build -project Stride.xcodeproj -scheme Stride -destination 'platform=iOS Simulator,name=iPhone 17 Pro'` | Build the app for the iPhone simulator. |
| `xcodebuild test -project Stride.xcodeproj -scheme Stride -destination 'platform=iOS Simulator,name=iPhone 17 Pro'` | Unit tests (Swift Testing, `StrideTests`) and UI tests (XCUITest, `StrideUITests`) on an iPhone. |
| `xcodebuild test -project Stride.xcodeproj -scheme Stride -destination 'platform=iOS Simulator,name=iPad Pro 13-inch (M5)'` | The same tests on an iPad. |
| Signing | Simulator builds sign ad hoc (`CODE_SIGN_IDENTITY[sdk=iphonesimulator*] = -`, no team). Don't pass `CODE_SIGNING_ALLOWED=NO`: the Keychain refuses an unsigned app (`-34018`) and the Keychain tests fail. |
| `xcodebuild test ... -only-testing:StrideTests` | Only the unit tests (any destination above). |
| `./lint.sh` | The two linters below, as CI runs them. Needs Docker and no Mac; `--fix` applies swift-format. |
| `swiftlint lint --strict` | SwiftLint ([`.swiftlint.yml`](.swiftlint.yml)); any warning fails. |
| `xcrun swift-format lint --strict --recursive Stride StrideWidgets StrideTests StrideUITests` | swift-format check ([`.swift-format`](.swift-format)); any finding fails. |
| `xcrun swift-format format --in-place --recursive Stride StrideWidgets StrideTests StrideUITests` | Apply swift-format. |
| `cd Packages/StrideEngine && xcodebuild test -scheme StrideEngine -destination 'platform=iOS Simulator,name=iPhone 17 Pro'` | The engine's Swift bridge tests: the facade replays the science goldens. |
| Snapshots | `StrideTests/DesignSystem/DesignSystemSnapshotTests.swift` ([swift-snapshot-testing](https://github.com/pointfreeco/swift-snapshot-testing), pinned in `project.yml`). Never recorded locally: CI records and commits the baselines (see [Snapshot baselines](#snapshot-baselines)). iPhone snapshots are compared on the iPhone simulator only (an iPad host draws their text slightly differently); iPad snapshots are compared on both. The app shell snapshots (`StrideTests/Navigation`) compare every configuration on its own simulator only. |

## Without a Mac

Development is on Windows: no iOS build or test runs locally. Every iOS claim
is proven by the **`iOS` GitHub Actions workflow** (`.github/workflows/ios.yml`)
on the pinned macOS image, and the PR links that run. It builds the shared
Kotlin engine as `StrideEngineKt.xcframework` (uploaded as an artifact) and runs
the engine package's Swift bridge tests before the app is built and tested.
Iterate with pushes and
`gh run view <id> --log-failed`.

**When it runs.** Every PR to `main` starts the cheap `changes` job;
[`scripts/ci-changes.mjs`](../scripts/ci-changes.mjs) decides whether the
macOS jobs run. They do for changes to `ios/**`, the shared engine
(`android/core/{model,science,shared}/**`, the Room schemas and Garmin
fixtures the tests read, and the Gradle build files), the bundled
`docs/science/daniels.md`, `contracts/science-golden/**`, `contracts/fit-golden/**`
(the FIT parser's parity contract, IOS-031), `assets/brand/**` (the
design system is generated from the tokens), `scripts/ios-privacy-report.mjs`,
`scripts/ios-coverage.mjs` or the workflow itself, and `ios` shows
as *skipped* otherwise. Dependabot PRs skip it unless they bump the Kotlin /
Kotlin Multiplatform toolchain (a Kotlin or KMP line in
`android/gradle/libs.versions.toml`, or the Gradle wrapper). Pushes to `main` on
those paths and manual runs always run it. The `ios` check is **not** part of the required `build` gate yet
(IOS-072 decides that once the macOS jobs have proven stable).

**What it does.** First `ios-lint`, on Linux and within minutes, runs swift-format and
SwiftLint over the app and the engine package ([`lint.sh`](lint.sh)); on a format
mismatch its log has the patch. No Mac is asked for until it passes. Then two macOS jobs start together, `ios-tests (iphone)` and
`ios-tests (ipad)`, and each runs every test on its device (IOS-106):

1. Select the pinned Xcode.
2. Restore the `StrideEngine` XCFramework from the cache, or build it from the
   Kotlin engine when anything under `android/core/`, the Gradle files or the
   package's own script changed (the Gradle and Kotlin/Native caches are read
   for that; only `main` writes them). The JDK 21 is the runner image's own
   (`JAVA_HOME_21_arm64`), never downloaded; the job fails if it is missing.
3. *iPhone job:* the engine's Swift bridge tests. A failure ends the job red, but only
   after the app's own tests, so one run shows every failure.
4. `xcodegen generate` and `xcodebuild build-for-testing` (signed ad hoc, see
   Signing above). Swift package checkouts are cached
   (`-clonedSourcePackagesDirPath`), keyed on the committed `Package.resolved`.
   *iPhone job:* the privacy report on the built app.
5. Boot the simulator and run the unit and snapshot tests
   (`-only-testing:StrideTests`) as soon as it has booted: they touch nothing on
   screen, so they need not wait for its startup load to pass. Then
   [`settle-simulator.sh`](settle-simulator.sh) waits for whatever is left of the
   startup load, and the UI tests run (`-only-testing:StrideUITests`), also after a
   failed unit test. Both gather coverage (`-enableCodeCoverage YES`). See
   [A stalled simulator](#a-stalled-simulator) for the push daemon this step stops.
6. *iPhone job:* the Maestro demo-smoke journey on the same simulator and app (see
   [Maestro journeys](#maestro-journeys)). Its screenshots, JUnit report and logs
   are uploaded as `ios-maestro-smoke-results`.
7. Merge the unit and UI `.xcresult` bundles and upload `xccov`'s report as JSON
   (`ios-coverage-iphone`, `ios-coverage-ipad`), also after a failed test.
8. On failure, upload the `.xcresult` bundles (`ios-xcresult-<device>`) and the
   snapshot diff images (`ios-snapshot-diffs-<device>`).

Then **`ios`**, on Ubuntu, is the result of the workflow: it fails unless both
jobs passed, and runs [`scripts/ios-coverage.mjs`](../scripts/ios-coverage.mjs) on
the two coverage reports, which fails below a floor (IOS-071) and writes the table
to the job summary, also when a test failed. Floors and how to raise them:
[`docs/testing/coverage.md`](../docs/testing/coverage.md#ios-swift).

**Why this layout.** GitHub's `macos-26` runners are scarce: a job waits minutes
for one, and some are never picked up ("The job was not acquired by Runner of type
hosted"). So the workflow uses two macOS jobs, no more than before IOS-106 (the
tests, then a separate Maestro job), and neither waits for another macOS job:

- Each job builds the app itself. That repeats a 3-minute build, but one shared
  build job would mean a third runner and a second wait in the middle of the run.
- No `-parallel-testing-enabled`: it runs clones of the simulator side by side, and
  one busy simulator already stalls these 3-core Macs (#944). Swift Testing runs the
  unit tests concurrently inside the one app process anyway.
- Every test still runs on both devices; none is iPhone-only to save time.
- A device that failed, or got no runner, is re-run alone with
  `gh run rerun <id> --failed`. A red Maestro smoke re-runs the iPhone job.

### A stalled simulator

A UI test that fails with `Failed to get matching snapshots: Timed out while
evaluating UI query` met a simulator that stood still, not a wrong screen. The
cause found in #1170 was the simulator's push daemon, `apsd`: on GitHub's Macs it
never keeps its connection to Apple's push server, connects again several times a
second, and logs every try. With the two log daemons it took most of one of
the three cores for the whole run. `ios.yml` stops it once the simulator has
booted, and turns Spotlight off. The app has no push notifications; if it ever
gets them, their tests need `apsd` back.

- The UI test step ends with **What the Mac was busy with**: idle CPU, memory and
  the busiest processes, twice a minute. Look there first. No idle CPU and a system
  process at the top is a new cause to stop, not a test to run again.
- An audit reads the screen once, in one snapshot, before it starts (`AuditRules`).
  If that read hits the timeout above, it is made once more, and the run gets a
  **Simulator stall** warning. No check has run at that point, so no result is lost.
  No other query is retried.
- A tab or sidebar row is tapped once (`openDestination`). "never selected" means
  that no check saw the row selected (the tap was lost, or taken back at once), "selection reset" that the app took the selection back
  (#1149).

Open a downloaded `.xcresult` with `xcrun xcresulttool` on any Mac, or read
the failing assertion in the step log.

## Maestro journeys

[`maestro/`](maestro) holds the end-to-end journeys (IOS-070), the iOS twins of
[`android/maestro`](../android/maestro): **demo-smoke**, **plan**,
**plan-adapt**, **wipe**, **rotation** and **dark**, with shared subflows in
`maestro/common/` (onboarding into the demo, launching straight into demo mode,
opening a screen by its `stride://` link, picking a Progress view with its switch,
the back button, reading a run down to its last card, closing a leftover system
link prompt, creating and deleting a plan). Maestro drives iOS simulators only, never a device. Every flow is
offline, in demo mode, on a pinned clock (`-StrideNow`), and selects by
accessibility identifier (`screen.<name>`, `onboarding.*`, `runs.row.<id>`,
`plan.*`, `you.*`), never by copy, so a wording change does not break a flow.
Screens are opened by deep link, which works the same with the iPhone's tab
bar and the iPad's sidebar; demo-smoke, which every PR runs, taps the tab or
the sidebar row instead (`common/tab.yaml`), because a busy simulator can take
longer to deliver a link than the 10 s iOS allows. Flows that relaunch the app (rotation, wipe)
onboard through the UI; the others start with `-onboardingComplete YES
-StrideDemo`. wipe and dark need the You screen (IOS-050).

| When | Where | What |
|---|---|---|
| Every PR that runs the iOS tests | `ios.yml`, job `ios-tests (iphone)` | `demo-smoke` on the iPhone simulator, after the UI tests, with the app that job built |
| Nightly (03:41 UTC), by hand, and on PRs labelled `e2e` | `ios-e2e.yml` | every journey on the iPhone (`dark` with the simulator in dark appearance), and `demo-smoke` and `plan` (tag `ipad`) on the iPad |

[`maestro/run.sh`](maestro/run.sh) does what both workflows do: it finds the
named simulator, boots it, installs the app and runs `maestro test` on it
(`APPEARANCE=dark` switches the simulator's appearance around the run). Before
installing, it waits (at most 8 minutes) for a freshly booted simulator to
settle: the startup load stalls screenshots on CI's small Macs, and Maestro's
driver quits when one times out. That wait is
[`settle-simulator.sh`](settle-simulator.sh), which `ios.yml` also runs before
its UI tests, where a touch could get lost. The script also waits up to 5
minutes for a Mac that does not list its simulators yet, then fails and names
the one it missed; `ios.yml` asks for that before it builds anything. Both
workflows install Maestro in a step before it with
[`maestro/install.sh`](maestro/install.sh), which tries a failed download up to 3
times; a journey that fails is never run again. On a
Mac with [Maestro](https://maestro.mobile.dev) installed, from the repo root:

```sh
xcodebuild build -project ios/Stride.xcodeproj -scheme Stride -sdk iphonesimulator \
  -destination 'platform=iOS Simulator,name=iPhone 17 Pro' -derivedDataPath /tmp/stride-dd
app=/tmp/stride-dd/Build/Products/Debug-iphonesimulator/Stride.app
ios/maestro/run.sh "iPhone 17 Pro" "$app" ios/maestro/demo-smoke.yaml
ios/maestro/run.sh "iPhone 17 Pro" "$app" ios/maestro/ --exclude-tags=dark
APPEARANCE=dark ios/maestro/run.sh "iPhone 17 Pro" "$app" ios/maestro/ --include-tags=dark
ios/maestro/run.sh "iPad Pro 13-inch (M5)" "$app" ios/maestro/ --include-tags=ipad
```

Without a Mac, label the PR `e2e` to run the whole suite on it.

## Snapshot baselines

Snapshot tests use swift-snapshot-testing (IOS-022). The workflow sets its
environment for the test process (`TEST_RUNNER_*` variables, which xcodebuild
passes on without the prefix):

- `SNAPSHOT_TESTING_RECORD=never` on normal runs: a missing or different
  baseline fails the test; it is never recorded silently.
- `SNAPSHOT_ARTIFACTS=$RUNNER_TEMP/snapshot-diffs`: where failure images go,
  uploaded as the `ios-snapshot-diffs-<device>` artifacts.

Baselines live in `__Snapshots__/` next to each test file and are committed.
No one records them by hand. To record or re-record them for a PR:

```sh
gh workflow run ios.yml --ref <your-pr-branch> -f record-snapshots=true
```

That run tests with `SNAPSHOT_TESTING_RECORD=all` on both simulators, one job each
(the snapshot assertions fail by design while recording, so the test step may go
red without failing the job; the UI tests record nothing and are skipped). Each job
packs the files under `ios/**/__Snapshots__/` it recorded, and a separate
`commit-snapshots` job (the only one with `contents: write`;
it never runs repository code) pushes them to the branch as a signed-off
`test(ios): re-record snapshot baselines` commit. It refuses to run on `main`.
A push made with the workflow's token does not start new checks: push again
to the branch afterwards so CI verifies the new baselines. Review the PNGs in
the PR diff before merging.

## App Store screenshots

The App Store set (IOS-083) comes from a UI test too, never from a hand-held
simulator:

```sh
gh workflow run ios.yml --ref <branch> -f screenshots=true
```

That run builds as usual but, in place of the test steps, runs only
`StrideUITests/Screenshots/AppStoreScreenshots` on the iPhone 17 Pro Max
(6.9", 1320×2868) and the iPad Pro 13-inch (2064×2752), one simulator at a
time, with the status bar pinned to 9:41 and a full battery. The test walks
the demo season on the pinned day in light mode, offline: Today, the plan's
season, the adapted week after a head-cold check-in, the VDOT page, a run with
its route and, on iPad, the full map beside the run's stats. It saves each
screen as an opaque PNG (no alpha channel, which App Store Connect refuses)
and fails if one is not at its device's App Store size.
`scripts/ios-screenshots.mjs` then checks the whole set (every screen there,
size, no alpha, 8-bit) and the workflow uploads it as the
`ios-app-store-screenshots` artifact. Every other run skips the test: it runs
only when `STRIDE_SCREENSHOTS_DIR` is set. The same set feeds TestFlight's
"What to test" and the README.

## Layout

```
project.yml            XcodeGen spec: targets, settings, the Stride scheme
Stride/                the app target
  App/                 @main StrideApp, AppRoot (onboarding gate, scene restoration,
                       deep links), NavigationShell, DestinationScreen (route -> screen),
                       placeholder screens, AppServices (the one database, sync)
  Features/Runs/       Runs (IOS-042, IOS-131): the list by month with its totals, the filters, the plan mark and offline
                       route thumbnails (the window keeps the filter; words in Runs.xcstrings)
  Features/Runs/Detail/  a run's page (IOS-130, core:shared's RunPage; words in RunPage.xcstrings): the route from
                       edge to edge on a still MapKit map with the offline drawing as fallback (MAP-021), the planned
                       session and how each step went, how it felt (Features/Readiness), the traces that share one
                       scrubber with both routes, splits, laps, fade, zones and load; and the full-screen map that
                       pans, zooms and rotates with markers and pace colours: a cover on iPhone, beside the page on
                       iPad where both fit (MAP-022)
  Features/Races/      Records (IOS-043, IOS-131): the runs that may have been races, the personal records and the races
                       with the runner's verdicts, all from the engine's RecordsPage; words in Races.xcstrings
  Features/Plan/       Plan (IOS-046, IOS-124): the plan builder form, and the saved plan as This week,
                       Season and Paces behind one switch; the engine builds the plan and every page
    Builder/           the cards of the form and what its plan would be, before it is made (IOS-128)
    Week/              This week: the hero, one week at a time, the notices and the limits
    Season/            the season's bars and parts, and "Changed to keep you safe" (IOS-125)
    Paces/             the paces, the fitness score, the heat and time trials (IOS-127)
    Edit/              "Change your plan" (IOS-126): the form, a change shown first, saved and taken back
    Adapt/             the adaptive plan (IOS-047): session marks, the rebuild and its undo; core:shared's PlanAdapt decides
    Export/            the calendar export (IOS-049): the engine's .ics through ShareLink, or the sessions added
                       to a calendar the user picks with EventKit (calendar access asked only then)
  Features/CheckIn/    the check-in (#1134, IOS-121) of Today and the plan: illness, pain with the question about a
                       warning sign, energy, and the cards of the kept answers; core:shared's CheckInAnswers,
                       WarningSigns and PlanEditor decide, CheckIn.xcstrings holds the words
  Features/Methods/    the methods page (IOS-048): docs/science/daniels.md, copied into the bundle by the
                       resources build phase (project.yml), drawn with native Markdown behind every "why?" link
  Features/Connect/    Connect Garmin (IOS-033): paste the key, its lifetime and expiry, rejected/expired/lost
                       keys, Today's expiry banner; its words in Connect.xcstrings
  Navigation/          Route, TopLevelDestination, DeepLink, AppNavigation, NavigationStore
  Features/Onboarding/ the first start (IOS-040, IOS-135): welcome, profile, PAR-Q, disclaimer, source, goal and
                       the import; its rules come from the engine, its words are in Onboarding.xcstrings
  Sync/                Garmin sync, the engine recompute, the background refresh and the status card (IOS-032)
  Import/              FIT file import from the Files app and the share sheet, with dedupe (IOS-034)
  Widgets/             TodayWidgetPublisher (IOS-092): writes the engine's Today widget snapshot to the app group
                       after a sync, a plan change, a return to the foreground and a new day, then reloads the widget
  Intents/             "What's my run today?" for Siri and Shortcuts (IOS-092): the engine's answer in the plan
                       screen's words, from the database; when that cannot be read, to open Stride
  Features/Fitness/    Progress (NAV-032): the Overview / Runs / Records switch; Overview is the hub (IOS-132):
                       the hero (fitness, fatigue, form), the engine's metric tiles in four groups and a page
                       per metric (range switch, chart, explanation, related tiles; beside the hub on a wide iPad),
                       its words in Progress.xcstrings. FitnessSource reads the kept check-ins, pain too: while they stop
                       training no pace or race time is shown. The pages reuse cards (intensity split, calendar
                       heatmap, zones) over the engine's FitnessScreenModel. Vdot/ (IOS-045): the VDOT progression
                       chart, its table and the race estimates; Vdot.xcstrings. DurabilityScreen (IOS-133) compares
                       how the long runs held up; Durability.xcstrings. WeeksOnPlan (IOS-129) words the engine's
                       weeks on plan, the streak's tile and page; WeeksOnPlan.xcstrings. ExtraTile holds the hub's week card and the
                       tiles of the pages that are not metrics
  Features/Load/       running load beside total load (IOS-133); Load.xcstrings
  Features/WeekReview/ the week review and its picture for the system share sheet (IOS-133), which holds nothing about
                       the body; WeekReview.xcstrings. ReviewSource and ReviewLoader read the engine's ReviewSession for
                       this page, running load and durability
  Features/Today/      Today (IOS-120): loader, model, hero, cards and the `Today` String Catalog
  Features/Race/       the race page (IOS-141): loader, model, hero, range, cards and the `Race` String Catalog
  Features/Session/    the session page (IOS-122): loader, model, hero, cards and the `Session` String Catalog
  Garmin/              the Garmin Personal API client on URLSession (IOS-030); the engine decodes the bodies
    Fit/               FitReader (FIT Swift SDK, messages only) and FitParser; the engine maps laps and streams (IOS-031)
  Secrets/             SecretStore: the Keychain store and an in-memory double
  Store/               the GRDB database: schema, records, engine-to-row mappers, files, demo/real holder
  Demo/                demo mode (the shared demo season) and the clock with its launch arguments
  DesignSystem/        Night track theme, components, Tokens.generated.swift
    Floodlit/          the redesign's tokens and components (IOS-110), for redesigned screens only
    Charts/            the redesign's charts and their shared scrubber (IOS-111)
  Assets.xcassets/     generated colours, icons, app icon and launch screen
  Resources/Fonts/     generated copies of the brand fonts
  Localizable.xcstrings  the String Catalog: user-facing text, matching Android's copy
  Info.plist           launch screen, orientations, scene manifest, export compliance
  PrivacyInfo.xcprivacy  the app's privacy manifest
StrideWidgets/         the Today widget extension (IOS-092): small and medium on the Home Screen, rectangular and
                       inline on the Lock Screen. It reads only the snapshot in the app group (no database, no
                       engine) and shares the design system's tokens, theme, colours and fonts with the app
  Shared/              the snapshot, its file, the widget's views and Widgets.xcstrings, also compiled into the app
Packages/StrideEngine/ the engine facade package (IOS-014): see its README
maestro/               Maestro journeys on the simulators (IOS-070), shared subflows in common/, run.sh
StrideTests/           unit tests (Swift Testing), hosted in the app
  Store/               StrideStoreTests: Room schema parity, migrations, files; StoreMappersTests
  Demo/                DemoModeTests: golden parity, pinned-clock determinism, leaving demo mode
  Sync/                SyncTests (stubbed Garmin client), SyncParityTests (sync-recompute.json), background refresh
  Fitness/             ProgressModelTests (metric-tiles-screen.json and fitness-screen.json parity, empty tiles,
                       ranges, related pages, every state), ProgressScreenTests (progress-screen.json parity, the
                       check-in's hold, picking a day), VdotCardTests, snapshots in __Snapshots__/
  Features/Today/      TodayParityTests (today-answer.json), the hero, the model, snapshots in __Snapshots__/
  Features/Race/       the race page's words, stops, held race and links, snapshots in __Snapshots__/
  Features/Session/    the session page's words, stops, watch workout and marks, snapshots in __Snapshots__/
  Widgets/             the widget's snapshot (written, read back, rewritten on change, the plan screen's words) and
                       its snapshots per family in __Snapshots__/
  Intents/             the Siri answer equals the plan screen's text; no session when the database cannot be read
  Garmin/              GarminClientTests: Android's Garmin fixtures through a URLProtocol stub, no network
    Fit/               FitParserTests: contracts/fit-golden parity, corrupted files, multi-file downloads
  Navigation/          route encoding, deep links, shell snapshots in __Snapshots__/
  Features/Onboarding/ the steps, the draft, the source and its import, and snapshots in __Snapshots__/
  Features/Runs/       RunsLoaderTests and RunDetailTests (the demo season through the engine), Runs and run page snapshots
  Features/Methods/    MethodsPageTests (bundled page = repo page by hash, anchors, parser), Methods snapshots
  Features/Connect/    Connect Garmin model tests (stubbed token exchange) and snapshots
  Features/Plan/       PlanLoaderTests (the app makes plan-builder.json's plans), PlanModelTests, PlanBuilderTests,
                       PlanAdaptTests (marks, re-plan, undo, the daily loop, the check-in), PlanExportTests (the .ics is
                       plan-calendar.json's bytes; EventKit asks only on use), PlanPageTests, PlanSeasonTests,
                       PlanPacesTests, and snapshots of the form, the pages and the sheets
  DesignSystem/        design-system tests; snapshot baselines in __Snapshots__/
StrideUITests/         UI tests (XCUITest): the shell, deep links, restoration, onboarding, accessibility audits
.swiftlint.yml         SwiftLint rules
.swift-format          swift-format rules
lint.sh                runs both on Linux (Docker); lint-check.txt has the violations it tests SwiftLint with
```

## App shell and navigation

The shell (IOS-023, NAV-032) mirrors Android's `TopLevelDestination.kt`: **Today, Plan,
Progress, You**, with the same labels and Phosphor icons (the fill weight when selected).
Progress has an **Overview / Runs / Records** switch (`ProgressScreen`, `FloodlitSwitch`):
the metric hub, the runs list and races and records, the screens of the five-tab app's
Fitness and Runs tabs and its Races & records page (docs/design/progress.md §5). You has a
Methods row. Onboarding is its own flow before them (`AppRoot` checks the
`onboardingComplete` preference). `DestinationScreen` maps each route to its screen.

- **Adaptive.** `NavigationShell` follows the horizontal size class: a `TabView` on
  compact width (iPhone, and an iPad window in Slide Over or narrowed in Split View or
  Stage Manager), a `NavigationSplitView` sidebar on regular width. It switches live as a
  window resizes; the selection, every stack's path and Progress's view live in
  `AppNavigation`, so nothing is lost. iPad keeps the sidebar (the design spec's choice).
- **Value-based routes.** `Route` mirrors Android's `core/navigation` keys (plus
  `planDay`). Each destination has its own `NavigationStack(path:)` of `Route`s.
- **Per-window restoration.** Each window owns an `AppNavigation` and keeps only a window
  ID in `@SceneStorage`. Its `NavigationState` (JSON of the selection, the paths and
  Progress's view) is
  written to `UserDefaults` by `NavigationStore` on every change, keyed by that ID, so two
  iPad windows show different screens and each reopens on its own after relaunch, without
  relying on the system saving scene state before the app is killed. A window whose ID was
  lost opens on the last screen shown in any window. The
  encoded shape is pinned by `RouteTests`: change a case only with a migration. A window
  saved by the five-tab app restores into the four tabs (`LegacyNavigation`): Runs opens
  Progress on Runs, its run kept (a pushed Races & records becomes Records), and Fitness
  opens Progress on Overview, its metric page kept.
- **Deep links.** `stride://` is registered in `Info.plist`. `DeepLink` maps the same paths
  as Android's `DeepLink.kt` (`RouteParityTests` lists every Android route with its iOS
  twin). The five-tab app's `runs[/<activityId>|/races]` and `fitness` redirect to Progress;
  anything else opens Today, and a day or id that cannot be right is left out.
- **Pages still to be built** (IOS-112). A route whose screen does not exist yet answers
  false to `Route.hasScreen`: a link to it opens the nearest page that does exist, and
  saved navigation drops it. The issue that builds the screen removes that line and adds
  the screen to `DestinationScreen`.
- **Tests.** `StrideTests/Navigation` (route encoding, deep links, the navigation model,
  the tab map and five-tab restoration, shell snapshots at compact and regular width) and
  `StrideUITests/AppShellUITests` (every destination and former screen, Progress's views,
  deep links old and new, an unknown link, restoration after relaunch and from a five-tab
  window, onboarding first, and `performAccessibilityAudit()` on the shell and onboarding).
- **iPad layouts (IOS-060).** On regular width with room for two panes (`WideLayout`),
  Progress's Runs view is a list-detail split (`RunsLayout`), Plan shows the week agenda beside its
  pages (`PlanPagesView`), where This week shows the selected day's steps and paces, and Progress shows the hub beside
  the selected metric's page. Compact windows (iPhone, Slide Over, small
  Stage Manager windows) keep the iPhone layouts. The Runs list and the Plan agenda are
  selectable lists, so the arrow keys move through them; chips and row menus have
  pointer hover effects. `StrideCommands` adds ⌘1 to ⌘4 (the destinations, in the
  focused window) and ⌘R (sync now), listed in the ⌘-hold overlay.
  `WideLayoutSnapshotTests` draws all three screens at full screen, half Split View and
  a small Stage Manager window, light and dark.

## Design system (Night track)

`assets/brand/tokens.json` is the single source for web, Android and iOS.
[`scripts/brand-ios.mjs`](../scripts/brand-ios.mjs) (`pnpm brand:ios`) generates,
and nobody edits by hand:

- `Stride/DesignSystem/Tokens.generated.swift`: `BrandColors` and `ChartColors`
  (asset names plus both hex values), the WCAG `ContrastPairs`, `Spacing`,
  `Radius`, `TypeScale`, `FontNames` and the `StrideIcon` names;
- `Stride/DesignSystem/Floodlit/FloodlitTokens.generated.swift`: the redesign's
  colours, spacing, radii, number sizes and motion, from the `floodlit` block;
- `Stride/Assets.xcassets`: a colour set per token with light and dark
  appearances, Phosphor icons as vector template images, the launch screen
  (`LaunchBackground`, `LaunchMark`) and the app icon (one 1024 px image with
  dark and tinted variants, rendered from `assets/brand/ios/*.svg` with
  `node scripts/brand-ios.mjs --raster`);
- `Stride/Resources/Fonts/`: Inter and Barlow Condensed, and their `UIAppFonts`
  and `UILaunchScreen` entries in `Info.plist`.

`node scripts/brand-ios.mjs --check` fails on any stale or stray file; it runs in
`pnpm test:scripts` (`scripts/brand-ios.test.mjs`), so CI catches drift. The
hand-written part is `Stride/DesignSystem/Theme.swift` (colours, fonts that scale
with Dynamic Type) and `Components/`: `StrideCard`, `StatTile`, `GlyphChip`,
`ZoneBadge` (the E/M/T/I/R letter always shows; the zone colour only repeats it)
and the `.stridePrimary` / `.strideOutlined` / `.strideText` button styles.
`StrideTests/DesignSystem/` checks the catalog against the tokens, every WCAG
pair in both appearances (the same contract as Android's `ContrastTest`), the
fonts, icons and launch screen, and snapshots `DesignSystemShowcase`.

### Floodlit (the redesign)

Redesigned screens use the components in `Stride/DesignSystem/Floodlit/`, the
charts in `Stride/DesignSystem/Charts/` and
`FloodlitColors`; the others keep the parts above until their own issue. The API
and its rules are in [`COMPONENTS.md`](../docs/design/revamp/COMPONENTS.md#ios).
`FloodlitShowcase.swift` and `ChartShowcase.swift` show each one in use. Their samples are the previews,
the snapshots (`FloodlitSnapshotTests`) and, in a debug build launched with
`-StrideFloodlit`, the pages `FloodlitUITests` audits.

## Info.plist requirements

- `UILaunchScreen`: the brand launch screen (`LaunchBackground` colour, `LaunchMark` image), written by `scripts/brand-ios.mjs`.
- `UIAppFonts`: the bundled Inter and Barlow Condensed TTFs, written by `scripts/brand-ios.mjs`.
- `UISupportedInterfaceOrientations~ipad`: all four orientations, and no
  `UIRequiresFullScreen`, so iPad scenes are resizable (TN3192).
- `UIApplicationSceneManifest` with `UIApplicationSupportsMultipleScenes`:
  multiple windows on iPad.
- `ITSAppUsesNonExemptEncryption = NO`: the app only uses HTTPS.
- `BGTaskSchedulerPermittedIdentifiers` (`org.stride.app.sync`) and
  `UIBackgroundModes` `fetch`: the daily background sync (IOS-032).
- `CFBundleDocumentTypes` (viewer, rank `Alternate`) for `com.garmin.fit`, declared in
  `UTImportedTypeDeclarations` (`.fit`, `application/vnd.ant.fit`), with
  `LSSupportsOpeningDocumentsInPlace = NO`: Stride is in the share sheet and "Open in" for
  FIT files, which arrive as copies in `Documents/Inbox` and are deleted once imported (IOS-034).

`StrideTests/AppConfigurationTests.swift` asserts each of these on the built app.

## Versioning

`ios/version.json` (`versionName`, `build`) is the app's version (IOS-081).
`project.yml` mirrors it as `MARKETING_VERSION` and `CURRENT_PROJECT_VERSION`,
which `Info.plist` reads into `CFBundleShortVersionString` and
`CFBundleVersion`; XcodeGen cannot read JSON, so `scripts/ios-version.mjs`
writes both. Never edit one by hand without the other: `pnpm test:scripts`
fails on drift (`node scripts/ios-version.mjs --sync` copies `version.json`
into `project.yml`).

- `pnpm run version` (after `changeset version`) runs the script. When `ios/`
  changed since the last `ios-v*` tag, `build` goes up by one and
  `versionName` follows the repo version in the root `package.json` (kept if
  that has not moved, so the store gets a new build of the same version).
  `--minor` / `--major` force a bump instead. It works on Windows too.
- `node scripts/ios-version.mjs --check` fails unless `project.yml` matches
  `version.json` and `build` is higher (and `versionName` no lower) than at
  the last `ios-v*` tag.
- `AppConfigurationTests` checks the built app reports `version.json`, which
  `project.yml` copies into the test bundle.

## Secrets and privacy

- **Secrets** (the Garmin API key and its expiry, the Garmin access token and
  its expiry, the Anthropic key) go through `SecretStore`
  (`Stride/Secrets/`). `KeychainSecretStore` keeps them as generic passwords
  under the service `org.stride.app.secrets`,
  `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly` and never synchronisable:
  background sync can read the token after the first unlock, and the items
  stay out of iCloud Keychain, backups and device transfer. The key names
  match Android's `SecretStore.kt` (Tink + Keystore there). A `Secret` prints
  as `Secret(<redacted>)` in every description, `dump` and the debugger; only
  `reveal()` returns the value. `removeAll()` empties every Keychain item
  class, which "Delete all data" (IOS-050) calls. `InMemorySecretStore` is
  the double for tests and previews.
- **Plain preferences** (units, sync window, demo mode, coach enabled, last
  sync) go in `UserDefaults`, never in the Keychain.
- **The AI coach** (`Stride/Features/Coach/`, IOS-051) is off by default and
  sends nothing until the user allows it: before the first request a consent
  screen names Anthropic, lists exactly what is sent (the engine's
  "What Stride sends" lines, made from the same FACTS JSON as the request)
  and links the privacy policies (App Review 5.1.2(i)). The permission
  (`coachConsentVersion`: when the list of what is sent grows, the user is
  asked again, #1175) is shown in You and withdrawn there or on the coach
  screen; `AnthropicClient` checks it again right before every request. Only
  engine-computed facts from Garmin or demo rows are sent (there is no Strava
  data on iOS), the key stays in the Keychain, and every reply passes the
  engine's number check. The prompts, facts and lines come from core:shared
  through `CoachBridge`, so iOS sends what Android sends.
- **Privacy manifests:** `Stride/PrivacyInfo.xcprivacy` (no tracking; health
  and fitness data for app functionality, not linked, not tracking;
  UserDefaults `CA92.1`) and
  `Packages/StrideEngine/Sources/StrideEngine/PrivacyInfo.xcprivacy` (shipped
  as a resource of the package's `StrideEngine` target). `node scripts/ios-privacy-report.mjs`
  validates both (it runs in `pnpm test:scripts`); with `--app` the `iOS`
  workflow scans the built app's imported symbols and selectors for
  required-reason APIs and fails on one that no manifest declares, writing
  the report to the job summary. Xcode's own privacy report needs an archive
  in the Organizer, so this is its headless stand-in. Declare a new category
  in the PR that starts using the API.
- `StrideTests/SecretStoreTests.swift` (Keychain round trip, accessibility,
  wipe, redaction) and `StrideTests/PrivacyManifestTests.swift` run hosted in
  the app on both simulators.
