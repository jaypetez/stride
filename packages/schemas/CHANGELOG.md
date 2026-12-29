# @stride/schemas

## 0.4.0

### Minor Changes

- e3a5ace: A marathon plan can have up to 3 long runs of 28 to 32 km (#1219). This is an option and it is off by default; a plan without it does not change. It is given only when your weekly distance, longest run, run days and pace allow it, else you get the normal plan and the reason. These long runs may take up to 3 hours and 40% of the week, and the week after each one is easier. After a break, illness or pain the longer runs go away first, and none comes within 14 days, also not after an undo or in a new plan. They may end up a little shorter than planned, depending on what you really run. Before each one Stride checks that you really ran enough in the last 4 weeks. Each says to stop after 3 hours, even if you have not reached the distance. In the CLI: `stride plan --race marathon --extra-long-runs`. In the API and MCP: `preferences.extraLongRuns`.
- e3a5ace: The CLI and the API remember an illness you tell in a note (#1279), so it still rests or eases your training on the next days without a note, as the app does: a stop until you confirm that a clinician has cleared you, a fever for its rest and easy days, a head cold for that day. Longer marathon long runs wait 14 days after it. Only the kind and the days are kept, never your words, in a file on your computer that only you can read; it is in no calendar, workout file, log or prompt. `stride check-in` shows what holds, `stride check-in delete` deletes it, and `stride check-in cleared` ends a stop. In the API: `GET`, `POST` and `DELETE /check-in`, and `POST /check-in/cleared`. The web app reports your note once, when you check in with your own data, shows what holds, and lets you delete the answer or confirm a clearance; switching between demo and your data empties the note. After "I feel fine" or a clearance only the last day stays, until the wait of the longer long runs is over. A file that cannot be read pauses training until you answer again. The MCP server keeps to it and never mentions it. Demo keeps nothing.
- 80f8154: Detailed routes from Strava GPS streams (MAP-030). `stride sync` now asks for the `latlng` stream with the others (same read-only endpoint and scope), simplifies it in core (`activityRouteFromStreams`, MAP-001) and stores it on the cached activity as `Activity.route` (`polyline` plus an index-aligned `distanceM`/`timeSec` track for MAP-002); the raw fixes are never stored and the route expires with the activity at the 7-day cache limit. `resolveActivityRoute` picks the line to draw: the stream route, else Strava's summary polyline, else none for treadmill and manual runs. New `GET /activities/:id` (with `?demo=true`) returns an activity with its resolved `route`; `GET /analyze/:id` draws the same route, so the web map shows the detailed line. Core also gains `simplifyRouteIndices`, `gpsDistanceM` and `demoActivityRoute`.
- e5bbcb5: The engine behind the Android revamp. What changes for everyone:
  
  - A walk or hike is never scored by running pace. Its load comes from heart rate, or from an easy walking effort without it.
  - The first easy runs after a fever are at most 45 minutes.
  
  New and additive: a plan can carry `tuneUps` (races before the goal race) and `holds` (days off, easy or shorter after time off or a pain check-in), and every re-plan keeps both. An edited plan can be saved when a limit was already broken on days the edit cannot change: that same finding is then a warning, and any new one still blocks.
- da17122: Shoes can be kept without Strava gear (RVP-082). `countShoeRuns` puts each run in the shoe picked for it, or in the one that was the default when it started, `changeDefaultShoe` changes the default without moving older runs, and `deleteDefaultShoe` ends it with a deleted shoe. A `Shoe` can have a `startKm`, the distance it had when it was added. Android's new Shoes page uses the Kotlin twin; Strava shoes work as before.

### Patch Changes

- a0e87a9: A note about a serious symptom no longer deletes your training plan. The stop message and the week of rest are still shown, but the plan, goal, progress and undo copy you already have stay as they are, and so do calendar and workout files you exported. The output says that nothing was saved.
- 8fea440: The next-workout suggestion no longer calls an old run "your last session" (#32). A hard run now holds back quality only on its own day and the next, by the athlete's local day (`CoachContext.today`), not a UTC clock that may already be on tomorrow. After more than 2 days off, the first 2 days back are easy, the plan's own rule (PLAN-033). Plan summaries say "An 8-week", "An 11-week" and "An 18-week". The Kotlin engine mirrors all of it.
  
  "Hard" now means at least 5 minutes in the hard zone by heart rate, or by pace for a run without heart rate (`recentActivities[].hardSec`), the same split as the week's "% hard". The old average-pace cutoff called ordinary easy runs hard. Every run of today and yesterday counts, not just the last one. A long run (14 km or more) also keeps quality off its day and the next, however easy it was, and below TSB -10 the rationale no longer says "reasonably fresh".
- 811f996: A day with two activities no longer loses one's training load when they leave the 7-day raw cache on different syncs (#863). Sync works out each pruned activity's load before its raw data goes, and the stored day adds it back to the load it rebuilds from the activities still cached, under a new optional `DailyLoad.prunedLoads` (activity id to its tss, duration, distance and method). An activity fetched again counts from its raw data, not twice; one deleted upstream still loses its load. Once no cached activity backs the day, it keeps its total and drops `prunedLoads`. A `daily-loads.json` written before this still reads.
- 573e3b1: The weekly distance (the volume tile, `GET /metrics` and the web's weekly bars) counts runs only (#1182): a ride or a walk no longer adds to it, and still counts for load and time. Days synced before this version keep their old distance until `stride sync --rebuild`. The coach also gets the real weekdays of a plan whose race is not on a Sunday (#1162).

## 0.3.0

### Minor Changes

- f01c755: One authoritative current VDOT with provenance, and time trials (PLAN-003). Core `resolveCurrentVdot(input)` picks the current VDOT from races and time trials in a 112-day window (normalised for altitude and heat, highest wins; marathon goals prefer sources of at least 10 km), then the profile value, then the most recent expired source ("make a conservative estimate"), then the training-run estimate (`underestimate: true`), and applies the Daniels Table 9.1 break factor for the longest gap without training since the source. It returns `{ vdot, raw, source, sourceRef, ageDays, freshness, underestimate, adjustments, candidates, reasons }` with a rejection reason for every unused candidate. New durable `TimeTrial` record (`time-trials.json`), `stride time-trial add --distance <m> --time <m:ss> [--date] [--altitude] [--temp] [--dewpoint] [--note]`, and `POST /time-trials` / `GET /time-trials` (demo is read-only). Profile anchors, race recalibration, `fitnessSeed` and `predictRaces` are unchanged. New `contracts/science-golden/vdot-resolver.json` (not ported to Kotlin yet).
- abc2cda: The coach narrates Daniels plans, and two read-only tools are appended (PLAN-027). With an LLM, the plan proposal and plan summary prompts now carry the Daniels facts after the cached system prompt (which is byte-identical): the phase I-IV names and purposes, each quality session's step text, the E/M/T/I/R paces at the plan's VDOT, each week's cap usage and the goal assessment. For a quality slot the model may pick one of the library ids code offers for it (`danielsSlotOffers`; the slot's own T/I/R family at the week's volume and VDOT, never in taper weeks or marathon plans, at most `SLOT_OFFER_MAX`); code rebuilds the chosen session at the slot's distance and re-validates the plan, so the model never sets a number. `LlmPlanDay` gains an optional `libraryId`. New coach/MCP tools, appended after the existing ones: `get_training_paces` (resolved VDOT, provenance and Daniels paces) and `get_plan_week` (one stored-plan week with steps, step text and cap usage; demo uses the deterministic demo Daniels plan). MCP now lists 13 tools. The no-key path and every demo output are unchanged.
- 24e233f: Pace ladder on web and CLI (PLAN-044). New schema `PacesView` and core `coach/paces.ts` (`pacesView`): the resolved current VDOT (PLAN-003) with its provenance in numbers and words, the five Daniels lanes from `paceLadder` (PLAN-040) with their names and per-400 m splits, and "why this pace?" links to `docs/science/daniels.md#paces` and `#vdot`. New read-only API `GET /paces?demo=true[&units=km|mi]`, `stride paces [--demo] [--json] [--miles]` (aligned table plus a provenance line), and a web "Paces" card (an accessible table with decorative lanes on one shared pace axis, E drawn as a range, a provenance plate with a stale/expired badge and a time-trial hint). `standardDistanceLabel` moved to `science/race.ts` (still exported from `@stride/core`).
- 4929f42: Capture race and highlight signals from Strava (RACE-010). `Activity` gains optional `stravaWorkoutType`, `isRaceFlagged`, `prCount`, `achievementCount`, `gearId` and `summaryPolyline`; the Strava mapper fills them from the summary payload it already fetches (no new scopes or endpoints), with `isRaceFlagged` true only for runs with `workout_type === 1`. Activities stored before this change still parse. On Android, Garmin's `eventType.typeKey` now maps to `Activity.isRaceFlagged` (Room schema v2).
- ec7e29c: Detect races (RACE-011). Core `detectRace(activity, context)` is a pure, weighted scorer (source race flag, name keywords, standard distance ±2%, VDOT vs the rolling 56-day best, HR/pace intensity for the duration, stop gap, weekend-morning start) returning `{ score, isRace, reasons }`; `isRace` at score ≥ 0.5. New `RaceResult`/`RaceOverride` schemas. Sync now persists race results durably in `race-results.json` (they outlive the 7-day raw activity prune), user verdicts set with `store.setRaceOverride(id, 'confirmed' | 'rejected')` live in `race-overrides.json` and always win, and a recent race whose VDOT beats the current anchor recalibrates `vdot`/`thresholdSpeedMps`. The demo history gains a Saturday parkrun 5k and a half marathon (replacing one Sunday long run), which changes demo PMC/plan numbers and the science goldens.
- e54f171: Races everywhere (RACE-012). CLI `stride races [--demo] [--all] [--json]` lists detected races (newest first) with score and reasons, and `stride races confirm|reject <id>` stores a verdict (in memory only with `--demo`). API `GET /races` (`?demo=true` is read-only) returns `{ races, candidates, demo }`, and `PATCH /races/:id {"override":"confirmed"|"rejected"}` stores a verdict (`demo: true` applies it in memory and returns `saved: false`); an unknown id is a 404 `{ error, requestId }`. The MCP server and the coach toolset gain a read-only `get_races` tool, appended last so the existing tool order is unchanged (MCP now lists 9 tools); it returns derived numbers only (no activity names or free text). The web dashboard has a Races card: a timeline with distance badges, finish time, VDOT, medal art, the "why we think this was a race" reasons in a disclosure, confirm/reject buttons (disabled and explained in demo) and a "View on Strava" link for Strava races. Core adds `loadRaceList`, `toRaceList`, `demoRaceResults`, `coachRaceFacts`, `standardDistanceLabel` and `formatFinishTime`.
- 22b3086: Personal records per standard distance (400 m to marathon) with PR history: core `bestEfforts` two-pointer over streams, durable per-activity segment efforts stored at sync, whole-race times from race results (rejected races excluded), `stride prs`, `GET /prs`, MCP `get_personal_records` and a web Personal records card with medal art and a "new PR" highlight.
- a3af27f: Shoe mileage tracking with retire-soon warnings (RACE-021). A new `Shoe` schema and a durable shoe ledger (`shoes.json`) are updated at every sync: the shoe list (name, primary, retired, Strava's own total) is refreshed best-effort from the `/athlete` response, and each retained run is counted into its shoe by `gearId`, keyed by activity id so a re-synced activity never double-counts and runs survive the 7-day raw prune. Strava's total wins when present; the ledger is the fallback. Shoes Strava no longer lists are dropped, and activities removed by reconciliation are un-counted. Each shoe has a retire limit (default 700 km) with `warn` at 90% or more and `retire` at 100% or more. New surfaces: `stride shoes [--demo] [--set-limit <id> <km>] [--json]`, `GET /shoes` (`?demo=true`) and `PATCH /shoes/:id` (demo is read-only), and a web Shoes card with shoe art, accessible progress bars and "View on Strava" links. Demo mode has two shoes, one near retirement.
- e8a8108: Heat-adjusted target paces (RACE-022). Core `heatAdjustmentPct(tempC, dewPointC)` and `heatAdjustPace(pace, tempC, dewPointC)` use the temperature + dew point (°F sum) table: 0% at or below 100 °F, interpolated through the band edges up to 10% at 180 °F, and `notRecommended` (no pace) above 180 °F. Inputs are validated (dew point not above the temperature). `applyHeatToWorkout` slows the next workout's target pace and records the % applied; when it is too hot a hard or long session becomes a short easy run by effort, backed by a new `validateNextWorkoutHeat` guardrail, and the safety layer raises a heat warning. New surfaces: `stride next --temp <c> --dewpoint <c>`, `temp`/`dewpoint` on `GET /next`, and temperature and dew point fields in the web check-in (never stored). The coach sees only the computed numbers. New `contracts/science-golden/heat.json`.
- a604cee: Resting heart rate trend and readiness (RACE-023). A new `WellnessDay` morning check-in (resting HR, optional HRV and sleep) is stored durably in `wellness.json`. Core `restingHrTrend` compares the 7-day window with a 30-day baseline and flags `elevated` (more than 5 bpm or 2 SD above it); `readiness` combines that flag with TSB and ACWR into a 0-100 score with reasons (neutral 50 when there is not enough data). Low readiness never yields a hard or long session from `proposeNextWorkout`, backed by a new `validateNextWorkout` guardrail. New surfaces: `GET`/`POST /wellness` (demo is read-only), `rhr` on `GET /next`, `stride wellness add` and `stride next --rhr`, a resting-HR field in the web check-in and a Readiness card with an RHR sparkline. The coach and MCP's `get_next_workout_inputs` see only the computed readiness and its reasons, never the raw series.

### Patch Changes

- d689f55: Add structured workout steps to sessions (PLAN-010). `WorkoutSuggestion` gains optional `steps` (leaf steps with a `StepIntensity` and a one-level repeat block), `vdot`, `thresholdSpeedMps`, `libraryId` and `source`; legacy plans parse unchanged and no existing enum changed. Core adds `flattenSteps`, `sessionTotals`, `describeSteps` (Daniels notation, km or miles), `danielsPoints` (DRF4 Figure 4.5) and `withSteps`. `thresholdFromSession` now prefers an explicit `thresholdSpeedMps`/`vdot`, and repair, readiness and heat swaps carry those anchors; heat on a structured session slows each step's pace band and keeps the targets equal to the step totals. New golden: `contracts/science-golden/steps.json`.
- 126af0c: Add evidence-based load guardrails for Daniels plans (PLAN-013). `TrainingPlan` gains optional `methodology: "daniels"`, `PlanWeek` optional `allowBackToBackQ`, and `GuardrailViolation` optional `evidence` (`strong` | `moderate` | `weak`); legacy plans parse and validate unchanged. For `methodology: "daniels"` plans, `validatePlan`/`repairPlan` add a single-run spike rule (a run may be at most 10% longer than the longest run of the previous 30 days, or +1 km, counting `ctx.recentRuns` and the plan's own runs; repaired by capping the run; Frandsen 2025), hard-day spacing (48 h between I/R sessions, no back-to-back Q days except Daniels' race-week I-then-T pattern, no long run the day after a quality session; repaired by downgrading to easy; Stanley 2013), and weak-evidence warnings for two-week volume, deload cadence and Z1 time share. Every number sits in `LOAD_GUARDRAIL_POLICY` with its evidence rating. ACWR is not used to fail or repair a plan. New golden: `contracts/science-golden/daniels-guardrail.json`.
- 9f42684: Add the Daniels season skeleton (PLAN-020): `allocateDanielsPhases` splits a season into phases I–IV from DRF4 Figure 10.2 (with the skip-phase-I, start-at-III and after-a-break rules), `danielsToPlanPhase` maps them onto the existing plan phases, and `progressWeeklyKm` holds weekly distance for 3 (or 4) weeks before stepping it by min(16 km, 1.6 km per run), never above the runner's peak and with phase II capped at phase I's level + 16 km. `PlanWeek` gains an optional `danielsPhase`; stored plans are unchanged. New `contracts/science-golden/season.json`.
- f194d8f: Add athlete availability and Daniels week templates (PLAN-021). `PlanPreferences` (run days 3–7, long-run day, preferred quality days, unavailable days, units) is stored, optionally, on the goal; goals saved before it load with the defaults (5 days, Sunday long run, km), and `resolvePlanGoal` keeps it when a plan request rebuilds the goal. `weekTemplate(prefs, danielsPhase, distance)` places the long run, Q1–Q3, E and E+strides days and rest: 1 Q for <= 3 runs, 2 for 4–6, 3 for 7 (2 for a marathon), never two Q days in a row nor a Q the day before the long run, one rest day every week, strides on two E days from phase I week 4. Preferences that cannot all be met relax in a fixed order (rest > strides > Q3 > Q2) and come back as `warnings`. New store helpers `loadPlanPreferences` / `savePlanPreferences`.
- be1d6eb: Track plan progress (PLAN-030). Core adds the pure matcher `matchPlan` / `matchActivityToSession` in `coach/matching.ts` (ENGINE-006's spec: same local date ±1 day, closest distance/duration, intensity from steps or the zone distribution; `completed` ≥ 80% at the planned intensity, `partial` 40-80% or a lower intensity, `missed` once the day ends, `skipped` by the user; re-ingesting never double-counts). `stride sync` stores `plan-progress.json` so matches outlive the 7-day Strava prune, and user overrides always win. New schemas `PlanProgress`, `PlanProgressEntry`, `PlanProgressOverride`, `PlanProgressSummary`, `PlanSessionStatus` and `PlanProgressAction` (additive; no stored-plan enum changed). New surfaces: `stride plan progress` and `stride plan mark <date> done|skipped|unlink`, `GET /plan/progress` and `PATCH /plan/progress/:key` (writes unless `demo`), and an additive `progress` summary on `GET /plan`. New golden: `contracts/science-golden/matching.json`.
- 5a3f3d5: Re-plan the remaining weeks while keeping completed history (PLAN-031). Core adds `replan(plan, progress, { asOf, reason, profile, runs, currentVdot, athleteContext })` in `coach/replan.ts`: every day before `asOf` and every day with a completed or partial session stays byte for byte (so its progress entries stay valid); the rest is rebuilt with `buildDanielsPlan` from the resolved current VDOT, the actual weekly km and the real 30-day runs, over the weeks left to the same race day. The joined plan passes `validatePlan` against the real runs, the rebuilt season passes `validateDanielsPlan` (taper included), and the spike rule and seeded CTL ramp are checked with missed sessions counted as rest. `TrainingPlan` gains optional `revision`, `replannedFrom` and `replanReason` (additive). New surfaces: `stride plan --replan [--reason]` / `--undo-replan`, `POST /plan/replan` (writes unless `demo`, 422 on guardrail failure) and `POST /plan/replan/undo`; the previous revision is kept as `plan.prev.json`.

## 0.2.18

No changes in this release.

## 0.2.17

No changes in this release.

## 0.2.16

No changes in this release.

## 0.2.15

### Patch Changes

- Dependency maintenance: `@anthropic-ai/sdk` 0.133.0 → 1.3.0, `hono` 4.13.14, `@hono/node-server` 2.1.5, `@modelcontextprotocol/sdk` 1.32.2, `react`/`react-dom` 19.3.1, `@tanstack/react-query` 5.104.5, `dotenv` 18.0.9; dev tooling (`tsup` 9, `biome` 2.6.3, `vitest` 5.0.5, `turbo` 2.11.10, `vite` 8.3.5, `happy-dom` 21.0.4, commitlint 21.2.4); `github/codeql-action` 4.39.1. Added overrides for `launch-editor` and `body-parser` to clear high-severity advisories.

## 0.2.14

### Patch Changes

- Batch dependency updates: `@anthropic-ai/sdk` 0.133.0, `zod` 4.6.6, `dotenv` 18.0.7, `@tanstack/react-query` 5.104.2, `@playwright/test` 1.64.0, `@vitejs/plugin-react` 6.1.2, `happy-dom` 21.0.1, `vite` 8.3.4, `@types/node` 26.6.5. CI: `actions/upload-artifact` 7.0.2, `actions/setup-node` 7.1.0, `ossf/scorecard-action` 2.5.0, `github/codeql-action` 4.38.3.

## 0.2.13

### Patch Changes

- 5666b80: Batch dependency updates, including security fixes: `@modelcontextprotocol/sdk` 1.32.0 (GHSA-6qxp-vccf-f47h), `proxy-addr` 2.0.8, `shell-quote` 1.11.0, `source-map-js` 1.2.2.

## 0.2.12

### Patch Changes

- 76e4088: Dependency maintenance batch: @anthropic-ai/sdk 0.128.0, @modelcontextprotocol/sdk 1.30.1, vite 8.3.1, vitest + @vitest/coverage-v8 5.0.2, turbo 2.11.5, lint-staged 17.6.0, github/codeql-action 4.38.2, and esbuild 0.27.7 -> 0.28.2 via override (Dependabot alert #1).

## 0.2.11

### Patch Changes

- f96339c: Dependency maintenance batch.
  
  Runtime: `hono` 4.13.7 -> 4.13.8, `@tanstack/react-query` 5.102.8 -> 5.103.1,
  `dotenv` 17.4.2 -> 18.0.1 (major; every call site already passes
  `{ quiet: true }`, so stdout stays clean for the MCP stdio wire).
  
  Security: `ip-address` 10.3.1 -> 10.7.2 (transitive via
  `@modelcontextprotocol/sdk` -> `express-rate-limit`), fixing a moderate
  advisory (patched in 10.5.1) with a lockfile-only update.
  
  CI: `github/codeql-action` (`init`/`analyze`/`upload-sarif`) 4.38.0 -> 4.38.1,
  all three pinned to the same SHA.
  
  Dev tooling: `@commitlint/cli` and `@commitlint/config-conventional` 21.2.2 ->
  21.2.3, `@types/node` 26.5.0 -> 26.6.2, `tsx` 4.23.13 -> 4.23.15.

## 0.2.10

### Patch Changes

- d679000: Completes the dev-dependencies bump from the previous release: `vitest`/
  `@vitest/coverage-v8` 5.0.0 -> 5.0.1, held back at the time after CI showed
  `apps/web` typecheck failures.
  
  That was misdiagnosed as a vitest regression. `@vitest/expect`'s `Assertion`
  type declaration is byte-identical between 5.0.0 and 5.0.1 (diffed the
  packed npm tarballs directly). The real cause: Dependabot's frozen lockfile
  snapshot resolved two different `@types/node` versions across the two
  peer-qualified `vitest@5.0.1` variants in the workspace, so
  `@testing-library/jest-dom`'s vitest type augmentation landed on a
  different physical vitest instance than the one `apps/web`'s test files
  actually imported. Re-resolving the lockfile today converges both variants
  onto a single `@types/node` and fixes it, with no version pin changes
  beyond the intended bump.

## 0.2.9

### Patch Changes

- d39d097: Dependency maintenance batch. No runtime behaviour changed outside routine
  patch/minor bumps to third-party libraries.
  
  Runtime deps: `zod` 4.5.4 -> 4.6.5, `@anthropic-ai/sdk` 0.124.0 -> 0.127.0,
  `@clack/prompts` 1.8.0 -> 1.8.1, `react`/`react-dom`/`@types/react`/
  `@types/react-dom` 19.2.x -> 19.3.0.
  
  The `react`/`react-dom` pair and the `@anthropic-ai/sdk` bump each needed a
  Dependabot rebase to land: React refuses to boot when `react` and `react-dom`
  resolve to different versions ("Incompatible React versions"), so the two
  PRs had to merge back-to-back rather than independently; the SDK PR's first
  CI run predated the React merge and was retested after rebasing onto the
  updated lockfile.
  
  CI: `github/codeql-action` (`init`/`analyze`/`upload-sarif`) 4.37.9 -> 4.38.0.
  `init` and `analyze` pin the same SHA in `codeql.yml`, so Dependabot's split
  PRs each show a version mismatch and fail their own `Analyze` check in
  isolation — same shape as the React pairing above, resolved by merging both.
  
  Dev tooling: `@biomejs/biome` 2.5.12 -> 2.5.14, `@changesets/cli` 3.0.2 ->
  3.0.3, `lint-staged` 17.5.0 -> 17.5.1, `turbo` 2.10.12 -> 2.11.2, `happy-dom`
  20.14.0 -> 20.14.5, `vite` 8.2.2 -> 8.3.0.
  
  `vitest`/`@vitest/coverage-v8` are deliberately held at 5.0.0 (Dependabot
  proposed 5.0.1): bumping them makes `@testing-library/jest-dom@7.0.1`'s
  vitest module augmentation resolve against the 5.0.1 peer variant, and every
  jest-dom matcher (`toBeInTheDocument`, etc.) disappears from the `Assertion`
  type, breaking `apps/web`'s typecheck. jest-dom's own peer range (`>= 0.32`)
  is too loose to catch this at install time. Revisit once jest-dom ships a
  vitest 5.0.1-compatible release.

## 0.2.8

### Patch Changes

- 8f37212: Security and CI maintenance. No runtime behaviour changed — every change here is
  confined to the dev toolchain and the workflow pins.
  
  Security: the `js-yaml@4` override pinned `^4.3.1` and the lockfile resolved to
  exactly 4.3.1, inside the vulnerable range of GHSA-2883-xcg3-v3hh (`>=4.0.0
  <4.3.2`). `js-yaml` reaches the tree transitively via `@commitlint/cli >
  @commitlint/load > cosmiconfig`, and Dependabot's security-update job runs with
  `update-subdependencies: false`, so it could not fix this itself — its run
  errored out. Both override lines now pin the patched versions (`js-yaml@4` →
  `^4.3.2`, `js-yaml@3` → `^3.15.2`). The v3 pin is currently unused, since the
  `@changesets/cli` 3.x bump dropped the `read-yaml-file` path that pulled it in,
  but is kept as a defensive pin.
  
  This advisory was failing the `audit` job, which fails the aggregate `build`
  gate — the single required check on `main` — and so had the whole Dependabot
  queue blocked.
  
  CI: `pnpm/action-setup` 6.0.10 → 6.1.0 and `changesets/action` 2.1.1 → 2.1.2
  (patch-only; no input renames, so the lockstep with `@changesets/cli` v3 holds).

## 0.2.7

### Patch Changes

- 61ab7c6: Batch dependency maintenance. Runtime: `hono` 4.13.5 → 4.13.7 (api, web),
  `@anthropic-ai/sdk` 0.122.0 → 0.124.0 (core), `@hono/zod-validator` 0.9.0 →
  0.9.1 (api), and `@clack/prompts` 1.7.0 → 1.8.0 (cli). Dev tooling: `vitest`
  and `@vitest/coverage-v8` 4.1.11 → 5.0.0, `@types/node` 26.2.0 → 26.5.0,
  `@playwright/test` 1.62.1 → 1.63.0, `@changesets/cli` 3.0.1 → 3.0.2, and
  `lint-staged` 17.4.1 → 17.5.0.
  
  `@clack/prompts` 1.8.0 pulls `@clack/core` 1.5.0, which retypes `isCancel` from
  `(value) => value is symbol` to `(value) => value is typeof CANCEL_SYMBOL`.
  TypeScript therefore no longer narrows `boolean | symbol` to `boolean` after the
  guard, so the PAR-Q screening loop in `stride profile` needed an explicit
  `boolean` assertion at one call site. Type-level only; no runtime behaviour
  changed.

## 0.2.6

### Patch Changes

- ecfc597: Patch the `qs` transitive dependency to 6.16.0, clearing two moderate advisories
  (GHSA-4mjr-xmp4-gh2g denial of service via attacker-controlled `isBuffer`, and
  GHSA-x5fp-wj9c-mxmx array-limit bypass via bracket-key comma parsing). `qs` is
  reached through `express`/`body-parser` under `@modelcontextprotocol/sdk`, so it
  was in the runtime tree.

## 0.2.5

### Patch Changes

- chore: dependency maintenance
  
  Roll up the ten open Dependabot updates and patch three high-severity
  `fast-uri` advisories. No runtime behaviour changed.
  
  Runtime: `hono` 4.12.34 -> 4.13.5 (api, web), `@hono/node-server` 2.1.0 ->
  2.1.1 (api), `@anthropic-ai/sdk` 0.116.0 -> 0.122.0 (core),
  `@tanstack/react-query` 5.101.4 -> 5.102.8 (web), and `zod` 4.4.3 -> 4.5.4
  (catalog).
  
  Dev tooling: `@biomejs/biome` 2.5.7 -> 2.5.11, `@changesets/cli` 2.31.1 ->
  3.0.1, `@commitlint/cli` 21.2.1 -> 21.2.2, `@commitlint/config-conventional`
  21.2.0 -> 21.2.2, `vitest` and `@vitest/coverage-v8` 4.1.10 -> 4.1.11,
  `lint-staged` 17.3.0 -> 17.4.1, `tsx` 4.23.12 -> 4.23.13, `turbo` 2.10.9 ->
  2.10.12, `@testing-library/react` 16.3.2 -> 16.3.3, `@types/react-dom` 19.2.4
  -> 19.2.5, `@vitejs/plugin-react` 6.0.5 -> 6.1.1, `happy-dom` 20.11.2 ->
  20.12.0, and `vite` 8.2.1 -> 8.2.2.
  
  CI actions: `github/codeql-action` (init/analyze/upload-sarif) v4.37.6 ->
  v4.37.9, and `changesets/action` v1.9.0 -> v2.1.1, whose v2 renamed every
  input the release job passes and requires Changesets CLI v3.
  
  Security: the `fast-uri` override moves to ^3.1.6, clearing
  GHSA-f65p-4m7j-42xc, GHSA-fph4-wmhf-6fwf and GHSA-jqff-g426-hqxp. They reach
  the tree only through dev tooling (`@commitlint/cli` -> `@commitlint/load` ->
  `@commitlint/config-validator` -> `ajv`) but were failing the required audit
  gate on every open pull request.

## 0.2.4

### Patch Changes

- chore: dependency maintenance

  Roll up the three open Dependabot updates. No runtime behaviour changed.

  Runtime: `@anthropic-ai/sdk` 0.115.0 -> 0.116.0 (core) and `@hono/node-server`
  2.0.12 -> 2.1.0 (api).

  Dev tooling: `@types/node` 26.1.2 -> 26.2.0, `tsx` 4.23.5 -> 4.23.12, `turbo`
  2.10.8 -> 2.10.9, `@testing-library/jest-dom` 7.0.0 -> 7.0.1, `happy-dom`
  20.11.1 -> 20.11.2, and `vite` 8.2.0 -> 8.2.1.

## 0.2.3

### Patch Changes

- chore: dependency maintenance and transitive security patches

  Patch three high-severity advisories reachable only through dev tooling, each of
  which was held in place by one of our own resolution pins. `fast-uri`
  (GHSA-7p8r-x3mc-p8w7, host confusion via backslash) was pinned by an existing
  override to `^3.1.4` while the fix shipped in 3.1.5 — the override itself was
  holding the vulnerable version. `js-yaml` (GHSA-5p4m-2wfm-xmqj / CVE-2026-59870,
  quadratic CPU in `!!omap` resolution) is reached through `@changesets/cli` on
  both the 3.x and 4.x lines, so each major is pinned separately rather than
  forced onto one.

  Runtime: `hono` 4.12.32 -> 4.12.34.

  Dev tooling: `@biomejs/biome` 2.5.6 -> 2.5.7, `lint-staged` 17.1.1 -> 17.3.0,
  `tsx` 4.23.1 -> 4.23.5, `turbo` 2.10.7 -> 2.10.8, `@playwright/test` 1.62.0 ->
  1.62.1, `@types/react` 19.2.17 -> 19.2.18, `@types/react-dom` 19.2.3 -> 19.2.4,
  `@vitejs/plugin-react` 6.0.4 -> 6.0.5, and `vite` 8.1.5 -> 8.2.0.

  CI actions: `github/codeql-action` (init/analyze/upload-sarif) v4.37.3 ->
  v4.37.6 and `pnpm/action-setup` 6.0.9 -> 6.0.10.

  No runtime behaviour changed; `pnpm audit --audit-level=high` is clean.

## 0.2.2

## 0.2.1

## 0.2.0

### Patch Changes

- 19e260c: docs: architecture, ADRs, per-package READMEs, and worked examples

  Add `docs/architecture.md` (three-layer model + data flow + diagram), four ADRs
  under `docs/adr/` (raw-`.ts` workspaces, durable daily-load series, Option A plan
  generation, advisory sync lock), per-package READMEs for core/schemas/config and
  the cli/api/mcp apps, and a runnable `examples/` directory with real,
  byte-reproducible offline command output. README updated with `doctor`/`profile`,
  the `--note` flag and PAR-Q screening, a Documentation section, and an OpenSSF
  Best Practices badge placeholder. Docs-only; no runtime code changed.

## 0.1.0
