# StrideEngine: the shared engine for the iOS app

The Swift package the app uses for **every** number, plan and prediction
([ADR 0012](../../../docs/adr/0012-ios-app-architecture.md) §1 and §4, IOS-014).
It wraps the shared Kotlin engine (`android/core/model`, `core:science`,
`core:shared`), the same code the Android app runs, held to
[`contracts/science-golden`](../../../contracts/science-golden/README.md).

```
StrideEngineKt   binary target: the Kotlin engine as a static XCFramework (built, never committed)
StrideEngine     the facade: plain Swift types, the only module app code may import
```

```swift
import StrideEngine

let paces = try StrideEngine.shared.paces(vdot: 50)
paces.splits.interval.m1000   // 235 (Int?, nil where Daniels' table leaves it blank)
```

## Rules

- **App code imports `StrideEngine` only**, never `StrideEngineKt`. `pnpm guard:ios`
  (`scripts/ios-engine-guard.mjs`) fails on a raw Kotlin import outside this package,
  and `StrideEngine` itself uses `internal import StrideEngineKt`, so no public
  declaration here can expose a Kotlin type.
- **No logic in Swift**, here or in the app. The facade only maps types. If a screen
  needs something the engine does not expose, add an engine function (TypeScript first
  for a science rule, then Kotlin, with a golden), an entry in
  `android/core/shared/src/iosMain/kotlin/org/stride/engine/EngineBridge.kt`, a Swift
  entry point here, a bridge test, and a row in the table below.
- **Errors, not crashes.** Every Kotlin entry point is `@Throws(Throwable::class)`, so a
  Kotlin `require` (NaN, a broken document) is a Swift ``EngineError``; a refused re-plan
  is a ``ReplanError`` with its code and guardrail findings.
- **How values cross.** Outputs are the engine's typed Kotlin objects, read field by
  field into Swift structs: doubles are bit-exact (no text round trip), Kotlin's boxed
  `Int?`/`Double?` become Swift optionals, enums become their wire names (`"easy"`,
  `"10k"`) or Swift enums with those raw values. Structured inputs are `Encodable`
  Swift values sent as JSON in the engine's wire format (packages/schemas, the goldens,
  Android's stored plan) and decoded by the engine's own serializers, so a field means
  exactly what it means on Android. Plans and plan progress are engine documents: Swift
  reads them through typed, read-only views and stores their `json`; only the engine
  builds or changes one.
- **Names** avoid `NSObject` selectors (`description`, `hash`, `zone`, `copy`, `class`)
  on the Kotlin side; a clashing Kotlin property is read through a helper.
- Calls are synchronous and thread-safe; the engine holds no state.

## The facade

Every engine call the app may make. Each has at least one Swift bridge test in
`Tests/StrideEngineTests`.

| `StrideEngine.shared.…` | Kotlin engine call | Bridge test |
|---|---|---|
| `paces(vdot:)` → `DanielsPaces` | `danielsPaces` | every `danielsPaces` case of `daniels-paces.json`, Table 5.2 at VDOT 50, NaN throws |
| `velocityAtVo2(_:)` → `Double` | `velocityAtVo2` | every `velocityAtVo2` case of `daniels-paces.json` |
| `riegelTimeSec(t1Sec:d1M:d2M:exponent:)` → `Double` | `riegelTimeSec` | every case of `predictions.json` |
| `goalDistanceM(_:)` → `Double` | `goalDistanceM` | 〃 |
| `predict(_: PredictionInput)` → `RacePredictions` | `predictRaces` | 〃 |
| `assessGoal(_:predictions:)` → `GoalAssessment` | `assessGoal` | 〃 |
| `pmc(dailyLoads:options:)` → `[PmcPoint]` | `buildPmcSeries` | every `buildPmcSeries` case of `pmc.json` |
| `buildPlan(_: PlanRequest)` → `PlanBuild` | `danielsPlanInputs` + `buildAthletePlan` | build, validate, JSON round trip |
| `matchPlan(_:request:prior:)` → `PlanProgress` | `matchPlan` | a run on a planned day is matched |
| `progressSummary(_:progress:asOf:)` → `PlanProgressSummary` | `summarizeProgress` | 〃 |
| `replan(plan:progress:options:)` → `ReplanResult` (throws `ReplanError`) | `replan` | every `replan` case of `replan.json` |
| `replanWeekStart(plan:asOf:)`, `replanEntryOptions(pastWeeks:)`, `replanProgress(plan:progress:regenerated:)`, `planDayDate(plan:week:day:)` | the same | 〃 |
| `TrainingPlan(json:)` / `.json`, `PlanProgress(json:)` / `.json`, `PlanWeek.list(json:)`, `PlanDay(json:)`, `RacePredictions(json:)` | the engine's serializers | used by every plan and prediction test; bad JSON throws |
| `demoSeason(today:seed:)` → `DemoSeason` | `DemoDataGenerator.generate` | `demo-season.json`: every activity, its laps and streams, every wellness day |
| `coachPlanFacts(plan:today:units:vdotJson:adaptations:)` → FACTS JSON | `buildPlanFacts` | every `buildPlanFacts` case of `coach-facts.json` |
| `coachTrendFacts(inputsJson:vdot:units:)` → FACTS JSON | `buildTrendFacts` | every `buildTrendFacts` case of `coach-facts.json` |
| `checkReplyNumbers(_:factsJson:)` → `CheckedReply` | `checkReplyNumbers` | every `checkReplyNumbers` case of `coach-facts.json` |
| `coachActivityFacts(activityJson:metricsJson:units:zone:)` → FACTS JSON | `buildActivityFacts` (through `CoachBridge`) | every `buildActivityFacts` case of `coach-facts.json`; no metrics |
| `coachTrendInputs(requestJson:)` → TrendInputs JSON or nil | core:shared `trendInputs` (Android `InsightsRepository.today()`'s trend part, IOS-051) | stored rows to trend facts; nothing to explain; bad input throws |
| `coachFactLines(factsJson:)` → `[CoachFactLine]`, `coachUserPrompt(factsJson:)`, `coachSystemPrompt`, `coachDisclaimer` | core:shared `coachFactLines`, `coachUserPrompt`, `COACH_SYSTEM_PROMPT`; core:science `DISCLAIMER` | the lines and prompt carry the same FACTS; bad JSON throws |
| `trimRoute(_:metres:)` → `[RoutePoint]` | `Polyline.trimRoute` | every `trimRoute` case of `route-trim.json` |
| `routeTrimSettingLabel`, `routeTrimOptions` → `[RouteTrimOption]`, `routeTrimSetting(_:)` | `Polyline.ROUTE_TRIM_SETTING_LABEL`, `ROUTE_TRIM_OPTIONS`, `routeTrimSetting` | the `routeTrimOptions` case of `route-trim.json`; unknown values read as Off |
| `garminActivityPage(_:)` → `GarminActivityPage`, `garminActivityDetail(_:)` → `RecordedActivity?`, `garminWellness(_: GarminWellnessBodies)` → `GarminWellness` | `GarminDecoder.activityPage` / `activityDetail` / `wellness` (core:shared, also used by Android's core:garmin) | Android's Garmin fixtures (`android/core/garmin/src/test/resources/fixtures`): pages, malformed items, detail zone, merged wellness (IOS-030) |
| `fitActivity(_: FitDecodedFile, activityId:fallbackIsRun:)` → `FitActivity?` (with its `route: ActivityRoute?`) | `FitActivityMapper.map` (core:shared, also used by Android's core:garmin `FitParser`), then `FitRoutes.from` for the route (core:shared, also used by Android's sync, MAP-020) | records, laps, positions, cadence fallback, no timestamps (IOS-031); the stored route of an L-shaped run with a dropout, none without two fixes (MAP-020); the app's `FitParserTests` replay `contracts/fit-golden` |
| `decodeRoute(_:)` → `[RoutePoint]` | `Polyline.decode` | Google's polyline example, empty line (MAP-020) |
| `metricsSession(_: MetricsPassRequest)` → `MetricsSession` (`toComputeIds`, `compute(activityId:streams:)` → `ComputedMetrics`, `finish(_:overrides:)` → `MetricsOutcome`); `planMatchSession(plan:request:)` → `PlanMatchSession` (`candidateIdsWithStreams`, `addStreams(_:)`, `match(entries:overrides:asOf:)` → `ProgressRows`) | core:shared `MetricsPass` and `PlanMatcher` (IOS-032; Android's `ScienceMetricsRecomputer` delegates to the same pass), `EngineBridge.activityStreams` (streams cross as `DoubleArray`s: a NaN gap cannot travel as JSON) | every row of `sync-recompute.json` from the demo season (metrics, daily load, best efforts, races, plan progress), an incremental pass, errors (`SyncBridgeTests`) |
| `distance`, `distanceUnit`, `distanceWithUnit`, `elevation`, `duration`, `durationShort`, `pace(speedMps:units:)`, `pace(secPerKm:units:)`, `paceUnit`, `paceWithUnit`, `number`, `percent`, `missingValue` → `String` | `RunsBridge` → `RunsFormat` (core:shared; numbers through `formatFixed`, Java's `%.Nf` in pure Kotlin) | Android's `FormatTest` values (IOS-042); Android's `RunsParityTest` holds `RunsFormat` to `core:ui` `Format` on the demo season |
| `isRun(sport:)`, `sportLabel(_:)`, `runMonths(_:fallbackZone:)` → `[RunsMonth]`, `raceActivityIds(results:overrides:)` → `Set<Int64>` | `RunsView.isRun` / `sportLabel` / `months` / `raceActivityIds` | month groups in the activity's zone, an override always wins (IOS-042) |
| `runPage(_:plan:streams:past:)` → `RunPage` | `RunPage.build` (Android's `ActivityDetailScreen`: `RunDetails.build`, `streamCharts`, `traceRange`, `splitPaceBands`) | `run-page.json`, `run-detail-screen.json` (IOS-130) |
| `runPageRoute(_:polyline:timeSec:distanceM:streams:)` → `RunPageRoute?`, `runSpots(_:width:height:padding:)` | `RunPageRoute.build` (`routeWithTimes`, `RunsView.routeLayers`, `routePositions`: Android's `routeMapLayers`) | `run-page.json`; a timed route's markers and bands, a trim, no line (IOS-130, MAP-021, MAP-022) |
| `EngineDay.isResting`, `EngineDay.currentVdot` | `DayReader.resting`, `DayReader.currentVdot` (the Fitness screen's VDOT) | a stopped day, a day that cannot be read, a day with nothing kept (IOS-130) |
| `dataExport(_: DataExportRequest)` → JSON `String`, `readDataExport(_:)` → `DataExportSummary` | core:shared `DataExport.build` / `encode` / `summarize` (Android's `DataExporter` writes the same `StrideExport` document) | the demo season exported and read back with the strict schema; not-an-export throws (IOS-050) |
| `routeThumbnail(polyline:trimMetres:width:height:padding:)` → `RouteDrawing?` | `RunsView.routeThumbnail` (trim, `routeFromPoints` to 64 points, `Polyline.project`: Android's `RouteThumbnail`) | the demo route in a 48 pt box, no line (MAP-022) |
| `routeLayersDrawing(_:width:height:padding:)` → `RouteLayersDrawing` | `RunsView.routeLayersDrawing` (`Polyline.project` of the line, segments and markers in the line's frame) | segment bands and marker count kept, inside the box (MAP-022) |
| `planFormDefaults(today:)` → `PlanFormDefaults`, `parseGoalTime(_:)`, `formatGoalTime(_:)`, `parseCustomDistance(_:units:)`, `formatCustomDistance(_:units:)`, `raceDistance(forMetres:)`, `newPlanIdentity(epochSec:)`, `fitnessSeed(_:today:)` → `PlanSeed?` | core:shared `PlanBuilder` (Android's `PlanGeneration` and `PlanViewModel` delegate to it), through `PlanBridge` | form dates and limits, goal-time and custom-distance text, the demo season's seed (IOS-046) |
| `buildFormPlan(_: PlanFormRequest, context: PlanBuildContext, kept: KeptCheckIns, replacing:, state:, progress:, deleted:)` → `FormPlanBuild`, `longerLongRunsOnly(_:)` → `TrainingPlan?` | `PlanBuilder.build`: stored rows to the fitness seed and history runs, then `danielsPlanInputs` + `buildAthletePlan` | every `buildFormPlan` case of `plan-builder.json` (Kotlin-generated; Android's `PlanBuilderParityTest` builds the same plans) |
| `planFormLength(raceDate:weeks:today:)` → `PlanFormLength`, `planFormPreview(_:context:kept:replacing:state:progress:rows:zone:units:)` → `PlanFormPreview?` | core:shared `PlanForm.preview`, the same steps `buildFormPlan` takes: the season, the switch for longer long runs, the goal time judged, and the days a check-in keeps light, before a plan is made (IOS-128). Nil while training is stopped |
| `planView(_:today:units:progress:)` → `PlanView` | core:shared `PlanViews.build` (Android's `planVisuals` plus every number as core:ui `Format` prints it; `PlanViewParityTest` in feature:plan) | every `planView` case of `plan-builder.json` |
| `adaptPlan(_:request:)` → `PlanAdaptDecision`, `replanNow(_:request:reason:)` → `ManualReplanOutcome`, `checkIn(_:request:symptom:)` → `CheckInResult`, `undo(_:request:previous:previousState:)` → `PlanUndo`, `adaptBanner(stateJson:)` → `PlanAdaptBanner`, `planProgress(planId:rows:)` → `PlanProgress`; `match(entries:overrides:asOf:extra:)` takes a runner's mark | core:shared `PlanAdapt` (the loop Android's `PlanAdaptation` runs: VDOT raise, breaks, one automatic re-plan a day, "Re-plan now", the neck check, undo) over stored rows (`AdaptRows`), through `PlanAdaptBridge` | every case of `plan-adapt.json` (IOS-047) |
| `checkInState(_:today:)` → `CheckInState`, `checkInAnswered(_:symptom:today:)`, `canTakeBackCheckIn(answered:now:)`, `checkInWithoutPlan(_:today:)`, and the plan under its hold: `shownPlan`, `exportedPlan`, `heldPlanIcs`, `heldWatchWeek`, `heldCoachPlanFacts` | core:shared `KeptCheckIn` (Android's check-in hold rule) over the one text the app stores and never reads, through `CheckInBridge` | `CheckInBridgeTests` (also `check-in-hold.json`, through `checkInHold`, `suggestionInHold` and `planInHold`); the rules in `KeptCheckInTest` (#1134, #1135) |
| `illnessAnswered`, `takenBack`, `clearedByClinician`, `oldCheckInDaysForgotten` → `KeptCheckIns`; `painAnswered`, `painDeleted`, `illnessDeleted` → `CheckInChange` (what is kept and every copy of a plan to store); `checkInDay(_:plan:request:units:)` → `CheckInDay` and `checkInSummary(_:today:)` → `CheckInSummary`, which never fail: what cannot be worked out is a stop; `painPlan`, `keptPainPlan` → `PainPlan` | core:shared `CheckInAnswers` (IOS-114: pain and illness as they are kept, the rules of Android's store) over the one text the app stores on the phone and never reads, logs or sends, through `CheckInAnswersBridge`. No screen uses it before IOS-121 | `CheckInAnswersBridgeTests` replays `check-in-answers.json` and the pain cases of `plan-models.json` |
| `planEditPreview(_:plan:kept:request:units:)` → `PlanEditDraft?` (nil while training is stopped), `planEditConfirmed(_:saved:kept:today:zone:)` → `PlanEditSave` (`.save`, `.planChanged`, `.nothingToSave`) | core:shared `HeldEdits` and `PlanEditor.edit` (IOS-115: Android's `PlanEditing` uses the same rules: no edit while stopped, no run on a held day, no stale preview), through `PlanEditBridge` | `PlanEditBridgeTests`: the edit cases of `plan-models.json`, the stop rules and stale previews; `plan-edit.json` and `plan-edit-races.json` through the engine's fixtures, as the app has no edit that skips the check-ins |
| `EngineDay.racePage(_:)`, `pacingPage(_:)`, `raceWeek(_:)` → `EngineRaceWeek` (`page`, `clock(epochSec:)`), `fuelPage(_:)`, `runFuel(_:activityId:)`; `course(gpx:distanceM:units:)`, `stepped`, `reworded`, `ownItem`, `fuelProduct`, `fuelRate`, `fuelLogEntry`, `logged`, `raceDistanceChanged(to:from:profile:)`; the pacing page brings its chart (`coursePicture`), forecast steps (`weather`) and pace band (`band`) ready to draw | core:shared `DayReader`, `RaceEdits`, `RaceCourses`, `PacingViews` and `RaceDistances` (IOS-140; Android's race screens use the same rules: no number while a check-in stops training or holds the race), through `RaceHubBridge`, `RacePacingBridge`, `RaceWeekBridge` and `FuelBridge` | `RaceHubBridgeTests`: `race-hub.json`; `RacePagesBridgeTests`: `race-pages.json`, and the goldens of the rules under them through the engine's fixtures |
| `EngineDay.afterRace(_:)` → `AfterRacePage?` (nil unless the race is over) | core:shared `AfterRacePage` (IOS-144; Android's race page draws the same block): while training is stopped only the result is left | `AfterRaceBridgeTests`: `after-race.json` |
| `weeksOnPlan(_:plan:request:)` → `WeeksOnPlan?`, and the log behind it: `planDayNoted`, `planDaysHeld`, `planDaysSynced`, `planDayTakenBack`, `planDaysLeaving`, `planDaysRestored`, `planDaysForgotten` → `PlanDayLog` | core:shared `PlanDayLog` (Android's day log) over one text the app stores on the phone next to the check-ins and never reads, exports, logs or sends, through `PlanEditBridge` | every case of `weeks-on-plan.json`; held days, those of a replaced pain answer, a taken-back answer, eight weeks, a damaged text |
| `planCalendarIcs(_:timeZone:now:units:)`, `planCalendarIcs(_:timeZone:epochSec:units:)`, `planCalendarFileName`, `planCalendarEvents(_:units:)` → `[PlanCalendarEvent]` | core:shared `PlanCalendar` (Android's `PlanViewModel.calendarIcs` delegates to it), through `PlanCalendarBridge` | every case of `plan-calendar.json`, byte for byte (IOS-049) |
| `watchWorkout(sessionJson:)` → `WatchWorkoutPlan?`, `watchWeek(_:today:)` → `[WatchSession]` | core:shared `WatchWorkouts` (IOS-091: a session's steps in WorkoutKit's `CustomWorkout` shape, goals in metres or seconds, pace bands as speed ranges in m/s, documented fallbacks; the plan's sessions over the seven days from today), through `WatchWorkoutBridge`; the values cross as JSON | every case of `watch-workouts.json` (every Daniels workout of `workouts.json`, the fallback shapes, a demo-season plan's weeks), a rest day, a broken session |
| `workoutGlyph(stepsJSON:optionsJSON:)`, `seasonStrip(_:progress:asOf:)`, `weekIntensityVsCaps(_:)`, `paceLadder(vdot:units:)`, `planA11ySummary(_:progress:asOf:units:)` | core:science `PlanVisuals.kt` | every case of `plan-visuals.json` |
| `importedRuns(_:results:overrides:zone:units:)` → `ImportedRuns` | `ImportedRuns` (core:shared, also behind Android's last onboarding step) | the demo season's runs, first day, longest run in km and mi, and races (IOS-135) |
| `checkProfile(_: ProfileEntry, today:base:)` → `ProfileCheck`, `profileEntry(stored:)` → `ProfileEntry`, `profileDigits(_:field:)`, `profileRaceDistances` | `ProfileRules.check` / `entry` / `digits`, `ProfileRaceDistance` (core:shared, also behind Android's `ProfileFormState.validate`) | every case of `profile-rules.json`; a stored profile reads back into the form; errors carry their bounds; a broken profile throws (IOS-040) |
| `parqQuestions`, `healthDisclaimer`, `screenReadiness(_:)` → `ReadinessScreening` | `PARQ_QUESTIONS`, `DISCLAIMER`, `screenReadiness` | the `PARQ_QUESTIONS`, `DISCLAIMER` and `screenReadiness` cases of `safety.json` (IOS-040) |
| `races(results:overrides:)` → `[ScoredRace]`, `personalRecords(efforts:results:overrides:asOf:)` → `PersonalRecordTable`, `effortTime(_:)` → `String` | `RacesView.races` / `personalRecords` (`resolveRaceResults` + `raceEfforts` + `buildPersonalRecords`, Android's `RaceRepository`) / `effortTime` (`formatEffortTime`) | a verdict always wins, newest first, a confirmed race sets the PR and a rejected one loses only its race time (IOS-043) |
| `runsList(_: RunsListRequest, plan: TrainingPlan?, past: PlanPast?)` → `RunsList` (its filters with their months and totals, the rows with the plan mark), `recordsPage(_: RecordsPageRequest)` → `RecordsPage` | `RunsListBridge` → core:shared `runsList` and `recordsPage` (IOS-131; Android's `ActivitiesViewModel` and `RacesViewModel` use the same rules, held by `RunsParityTest` and `RacesParityTest`). Both cross as JSON: display data, every number already formatted | every case of `runs-list.json` from the synced demo season, an empty database (`RunsListBridgeTests`) |
| `fitnessSession(_: FitnessRequest, plan: TrainingPlan?)` → `FitnessSession` (`zoneRunIds`, `hasActivities`, `addStreams(_:)`, `screen(range:imperial:)` → `FitnessScreenModel`, whose `vdot` is the `VdotCardModel`); `formatNumber(_:decimals:)` → `String` | core:shared `FitnessSession` (IOS-044: the Fitness cards' values, axis ticks and Android's number formatting; Android's `InsightsRepository` uses the same functions), `FitnessFormat.number`. IOS-045: the request's race results and verdicts and the saved plan feed `fitnessVdot` (resolver VDOT, `predictRaces`, `vdotHistory`; Android's `InsightsRepository` calls it too) and `vdotCard` (Android's `VdotCard` and `progressionChartData` values). The screen crosses as JSON (`FitnessScreenModel` is `Codable`): it is display data, every number already formatted | both cases of `fitness-screen.json` from the synced demo season (race results and plan included), the VDOT card's history, goal, band and estimates, an empty database, `formatNumber` against Android's `%.Nf` (`FitnessBridgeTests`) |
| `todaySession(_: TodayInputs, plan:)` → `TodayEngineSession` (`streamIds`, `addStreams(_:)`, `report(imperial:)` → `TodayReport`) | core:shared `TodaySession` (IOS-041): Android's `InsightsRepository.today` (form band, ACWR, weekly volume, readiness, next workout) and `PlanAdaptation.todayView` (today's session after the adaptation rules), formatted as Android's `Format` does (`TodayFormat` on `formatFixed`); `TodayBridge` | the empty state, formatted cards, miles (`TodayBridgeTests`); the app's `TodayParityTests` replay `today-screen.json` |
| `TodayEngineSession.morningReport(imperial:)` → `MorningReport` (`date`, `sleepArrived`, `title`, `body`) | core:shared `morningReport` (MVP-027): whether a sleep record exists for the night ending on the session's day, and the morning notification's title ("Readiness 82 · High", or "Your morning report is ready" without readiness) and body (last night's sleep and today's session after the adaptation rules, or the suggested workout; a rest day says so), from the Today screen's text; `MorningReportBridge` | the three cases of `morning-report.json` from the synced demo season (sleep in and not, plan and not, km and miles), an empty database (`MorningReportBridgeTests`) |
| `TodayEngineSession.widget(imperial:)` → `TodayWidget` (`date`, `kind`, `sessions`, `planned`, `note`, `week`, `answer`) | core:shared `TodayWidgets.build` (IOS-092): the Today widget's snapshot (today's sessions after the adaptation rules with the plan screen's title, totals, step text and pace ranges; the plan week's done and planned distance and their fraction, else this week's distance) and the Siri answer, from the same Today session; `TodayWidgetBridge`, the value crosses as JSON | the three cases of `today-widget.json` from the synced demo season (plan and not, a rest day, km and miles), an empty database (`TodayWidgetBridgeTests`) |
| `day(_: DayRequest, plan:kept:log:units:)` → `EngineDay` (`noted(_:)` → the `PlanDayLog` to store, `report` → `DayReport`, `session(date:index:)` → `SessionPage`, `plan`, `planWeek(_:)`, `planSession(_:)` for the app's own screens; `widget()`, `morningReport()`, `calendarFile(timeZone:epochSec:)`, `exportedPlan`, `watchWeek()`, `coachPlanFacts`, `coachReadiness` for what leaves it) | core:shared `DayReader` (IOS-116): today put together as Android's `TodayRepository` does (`dayPicture`), with readiness v2, pain and illness. It never throws: what cannot be worked out is a day without training. Only `report` says what was answered | every case of `today-day.json` and `today-answer.json`, the week and session cases of `plan-models.json` |
| `reviewSession(_: ReviewRequest, plan:kept:log:units:)` → `ReviewSession` (`monday(of:weeks:)`, `weekRunIds(_:)`, `longRunIds`, `addRun(_:streams:laps:)`, `week(_:)` → `WeekReviewPage`, `runningLoad(_:)` → `RunningLoadPage`, `runningLoadTile()`, `durability()` → `DurabilityPage`) | core:shared `ReviewSession` (IOS-133): the pages opened from Progress, put together as Android's `RunReviewRepository` and `ProgressRepository` do, with next week as the Plan page shows it. Only `WeekReviewPage.share` leaves the phone. Rows that cannot be read throw | every case of `week-review-screen.json` and `review-pages.json` |
| `runDurability(inputJson:)`, `durabilityTrend(inputJson:)`, `durabilityRunsMissing(compared:)`, `runSplits(inputJson:)` | core:science `runDurability`, `durabilityTrend`, `durabilityRunsMissing`, `runSplits` | every case of `durability.json` |
| `readinessV2(inputJson:)`, `easedWorkout(_:readinessJson:illness:)` → JSON `String` | `ReadinessV2.kt`, `easeWorkout`; the screens read readiness from `day` | every case of `readiness-v2.json` |
| `ReadinessScreenModel.howItWorks`, `.disclaimer`; `RunFeel` (`effortScale`, `noteLimit`, `word(_:)`), `runFeelEntry(_:)` → what to store or nil, `runFeelView(_:)` → `RunFeelView` | core:shared `ReadinessScreenModel`, `RunFeelView`, core:model `RunFeel` (IOS-123: the readiness page's fixed texts, and how a run felt), through `ReadinessBridge` and `RunFeelBridge`. No error quotes the note | every case of `run-feel.json` (`RunFeelBridgeTests`) |
| `metricTilesSession(_: MetricTilesRequest, plan:)` → `MetricTilesSession` (`streamIds`: only runs without a stored intensity split, none after a sync, NAV-005; `addStreams(_:)`, `tiles()` → `MetricTiles`, `detail(_:range:)` → `MetricDetail`, `explanation(of:units:)` → `String?`, `method(of:)` → `String?`: "How Stride works it out", NAV-004); `metricCatalogue()` → `[MetricDefinition]`, `paceChange(_:units:)` → `MetricChange` (a pace's change between the two paces as printed, `paceIn`, #1316), `statusWord(of:)`, `emptyText(of:)`, `distance(km:units:decimals:)` (a `km` metric value as distance text, NAV-031) | core:shared `MetricTilesSession` (NAV-002: the Kotlin port of packages/core's `metricTiles` / `metricDetail`, NAV-001, over the stored rows: daily loads, wellness with HRV and sleep, the intensity split from each run's stored `activity_metrics` easy / moderate / hard seconds (NAV-005; a run without one falls back to its streams), `vdotSources`' VDOT history, resolver and predictions), `METRIC_CATALOGUE`, `METRIC_STATUS_WORDS`, `METRIC_EMPTY_TEXT`, `METRIC_METHODS`, `metricExplanation`, `renderMetricText`. Tiles and details cross as JSON in metric-tiles.json's shape | both cases of `metric-tiles-screen.json` from the synced demo season, status words and explanations, the catalogue against `metric-tiles.json`, an empty database (`MetricTilesBridgeTests`) |
| `MetricTilesSession.hub(kept:)` → `ProgressHub` (tiles, their lines over the normal range, the hero's days), `page(_:range:kept:units:)` → `MetricPage` (detail, explanation, method, chart), `FitnessSession.cards(range:stopped:units:)`, `signed(_:decimals:)`, `metricTrend(_:)`, `weeklyLoadSplit(rowsJson:asOf:weeks:)` | core:shared `progressHub`, `progressPage`, `metricTrend` and `weeklyLoadSplit` (Android's Progress draws the same lines) under the hold of everything kept of the check-ins, pain too, through `ProgressBridge` (#1244): a stop leaves out paces and race times, a rest day every explanation | every case of `progress-screen.json` and `metric-trends.json`, a stop of years ago and an unreadable one (`ProgressBridgeTests`) |

Not in the facade yet (add them with the screens that need them, as above): zones, the coach's
activity facts (`buildActivityFacts`) and heat adjustment. (Loads, ACWR, best efforts
and race detection run inside `metricsSession`, IOS-032; the VDOT resolver, predictions and history
run inside `fitnessSession`, IOS-045.)

The bridge tests read the goldens straight from `contracts/science-golden/` (the
simulator shares the Mac's file system) and compare as `Golden.kt` does: strings and
booleans exactly, numbers within 1e-6 relative. The `replan.json` scenarios and the
`buildPlanFacts` plans are built by the engine's own fixtures
(`EngineGoldenFixtures`, through `Tests/StrideEngineTests/EngineFixtures.swift`, the one
test file that imports the raw module), never by a Swift copy of them.

## Build and test (macOS)

```sh
ios/Packages/StrideEngine/build-xcframework.sh     # Gradle: assembleStrideEngineXCFramework, copies into Frameworks/
cd ios/Packages/StrideEngine
xcodebuild test -scheme StrideEngine -destination 'platform=iOS Simulator,name=iPhone 17 Pro'
```

The package is iOS-only (its binary target has `ios-arm64` and `ios-arm64-simulator`
slices), so its tests run on a simulator through `xcodebuild test`, not a host
`swift test`. Rebuild the framework after any change under `android/core/`. The app
(`ios/project.yml`) depends on the package, so `xcodegen generate` and `xcodebuild`
need the framework built first.

There is no Mac in development: the **`iOS` workflow** (`.github/workflows/ios.yml`)
builds the framework, uploads it as the `StrideEngineKt.xcframework` artifact, runs
the bridge tests, then builds and tests the app (which links the engine).

## Size and build time

Measured on the `iOS` workflow ([run 48719846466](https://github.com/jaypetez/stride/actions/runs/48719846466):
`macos-26`, Xcode 26.6, Kotlin 2.4.21), release framework, static:

| | |
|---|---|
| `assembleStrideEngineXCFramework` (fresh runner, Gradle cache read-only) | 259 s |
| `StrideEngineKt.xcframework` | 38 MB on disk: 18 MB static library per slice (`ios-arm64`, `ios-arm64-simulator`); 10.8 MB zipped as the CI artifact |
| Objective-C header | 7,410 lines (the facade plus every engine type it reaches) |
| Bridge tests (`xcodebuild test`: package build, simulator boot, 11 tests) | 342 s, of which the tests themselves 23 s |
| Call cost | 1,101 `paces(vdot:)` calls in 57 ms |

The static library is linked into the app, which strips what it does not use; the
spike's single-file framework was 4.6 MB, the whole engine is about four times larger.

## Privacy

`Sources/StrideEngine/PrivacyInfo.xcprivacy` ships as a resource of the `StrideEngine`
target, so it lands in the app next to the engine's code. The engine does no tracking
and collects nothing. The `iOS` workflow's privacy report
(`scripts/ios-privacy-report.mjs --app`) scans the linked app, Kotlin/Native runtime
included, for required-reason APIs; every one it finds is declared there.
