# @stride/web

## 0.4.0

### Minor Changes

- e3a5ace: The CLI and the API remember an illness you tell in a note (#1279), so it still rests or eases your training on the next days without a note, as the app does: a stop until you confirm that a clinician has cleared you, a fever for its rest and easy days, a head cold for that day. Longer marathon long runs wait 14 days after it. Only the kind and the days are kept, never your words, in a file on your computer that only you can read; it is in no calendar, workout file, log or prompt. `stride check-in` shows what holds, `stride check-in delete` deletes it, and `stride check-in cleared` ends a stop. In the API: `GET`, `POST` and `DELETE /check-in`, and `POST /check-in/cleared`. The web app reports your note once, when you check in with your own data, shows what holds, and lets you delete the answer or confirm a clearance; switching between demo and your data empties the note. After "I feel fine" or a clearance only the last day stays, until the wait of the longer long runs is over. A file that cannot be read pauses training until you answer again. The MCP server keeps to it and never mentions it. Demo keeps nothing.
- 1b724ee: Hide the start and finish of routes (MAP-003). Core `trimRoute(points, metres)` removes everything within N metres of either end, measured along the line, and interpolates the new ends on the line so the start and finish markers sit on them; a route no longer than twice the trim leaves nothing (no map). `trimmedRoute(route, metres)` gives the drawable route with fresh bounds, `ROUTE_TRIM_OPTIONS` the setting's choices and wording (Off, 200 m, 500 m, 1 km; default Off) and `routeTrimSetting` reads a stored value. Ported to the shared Kotlin engine (`Polyline.trimRoute`, also behind the iOS `StrideEngine` facade) and pinned by the new `contracts/science-golden/route-trim.json`. The web route map has a "Hide start and finish" select, stored in localStorage; Android has it under You > Display and trims the activity route card; iOS has the stored setting and its picker for the You screen and the maps to use. Display only: stored routes and distance totals never change.
- 521ad34: Full-screen web route map, pace colours and list thumbnails (MAP-031). Core `routeOverlay(track, { unit, paces, trimM })` gives a full-screen map's km (or mile) markers and pace-coloured segments with the privacy trim applied, composed from MAP-012's `trimmedRouteSplitMarkers` and `routePaceSegments(trimRouteTrack(...))` exactly as Android's route map is, so every app shares one definition. `routePaceLegend(paces)` names each pace band with its range, and `activityRoutePolyline(activity)` gives the encoded line an activity list draws (stream route, else summary line, else null). `GET /activities` adds `routePolyline` to each summary, and the demo list carries the demo season's routes. On the web, the route card has a "Full screen" control that opens a modal map with numbered split markers, a MapLibre line coloured by pace band (data-driven `line-color`), a legend and a plain/pace toggle; Escape and Close hand focus back to the control. Offline, or when tiles fail, the dialog draws the same markers and colours as SVG. The activity list shows small offline SVG route thumbnails that never load MapLibre.
- 3abd428: Split the web dashboard into Today, Plan, Progress and You behind hash routes
  (`#today`, `#plan`, `#progress`, `#you`), with a side nav on wide screens and a
  bottom bar on narrow ones. Only the visible section fetches its data; old links
  redirect and unknown ones open Today (NAV-010).
- 0634e0d: NAV-011: web Progress hub and metric pages. Core adds `metricHubView` and `metricDetailView` (every tile and detail word and number as text, metric or imperial), the API serves them at `GET /metrics` and `GET /metrics/:id?range=`, and the web `#progress` section opens with the 13 metric tiles; each opens `#progress/metric/<id>` with a range switch, the series chart, what it means, how Stride works it out and related tiles.
- b23585d: NAV-012: web Progress gets an Overview / Runs / Records tab list (arrow keys, view in the hash). Runs lists every activity and opens `#progress/runs/<id>` with the run's summary and route; Records holds personal records, races and shoes.

### Patch Changes

- 2a2d12d: Confirming or rejecting a race now also refreshes the Personal records table on the same tab, so a rejected race's time no longer stays up as a record (#1017).
- 6d412c8: Race-day pacing always uses the GPX course you just picked: another file with the same name and length no longer shows the first course's splits, and the same file can be picked again after Clear course (#1030).
- 9b98e06: The Current form card and the fitness chart show "0" instead of "-0" when form or the weekly ramp rounds to zero (#1031).
- 1c6f943: Generating a plan in My data now also refreshes the Race-day pacing card beside it, which reads the goal race the plan just saved (#1039).
- a0e87a9: A note about a serious symptom no longer deletes your training plan. The stop message and the week of rest are still shown, but the plan, goal, progress and undo copy you already have stay as they are, and so do calendar and workout files you exported. The output says that nothing was saved.
- 6cdf074: The safety screen now recognises other ways of writing the symptoms it already stops for, such as "chest pains", "pain in my chest", "my chest hurts", "passing out", "lost consciousness" and "heart skipped a beat", also with extra spaces, line breaks or curly apostrophes. Everything that stopped before still stops.
- a5c5e5a: Claude's text in the CLI, API, web and MCP now goes through the same number check as in the phone apps. A sentence that states a pace, distance, time or other number that is not in the facts is dropped, and when too much of the text would go, Stride shows its own text instead. This covers the workout analysis, the reason for the next run, the plan summary and the reasons for the plan's sessions. Numbers the runner typed, such as a goal of 100 km weeks, do not count as facts. When the dropped sentence was a warning, Stride shows its own text too, so the go-ahead beside it never stands alone.
  
  The check, in the phone apps too, now reads "5 min/km" as a pace, "55/100" as a score and "12 km/h" as a speed.
- 5267867: A note about an illness now changes the suggested next run, not only today's planned session. With a fever, a stomach bug or other symptoms below the neck it is rest. With a head cold it is an easy run of at most 45 minutes. This is the rule the plan already followed, and it can only make the day easier.
- 5267867: When a note about an illness makes the suggested run easier, Claude's reason for it is now checked against that limit, as in the phone apps. If the text may send the runner out for anything harder or longer, Stride shows its own reason instead.
- cc8915c: A note such as "sore legs, no fever" no longer rests a healthy runner. This only counts when a plain "no", "not" or "without" stands right before the symptom and nothing else in the note could be an illness. In doubt, as with "no fever yesterday" or "not sure if I have a fever", Stride still treats it as one.
- 573e3b1: The weekly distance (the volume tile, `GET /metrics` and the web's weekly bars) counts runs only (#1182): a ride or a walk no longer adds to it, and still counts for load and time. Days synced before this version keep their old distance until `stride sync --rebuild`. The coach also gets the real weekdays of a plan whose race is not on a Sunday (#1162).
- 2e2d43c: Upgrade to hono 5. Running or building Stride now needs Node.js 22.12 or later.
- 10d4906: Route split markers and pace bands (MAP-002). Core `routeSplitMarkers(track, 'km' | 'mi')` places a marker at each whole km or mile of a GPS track (points with cumulative distance and elapsed time), interpolated between the two fixes around it, with its elapsed and split time. `routePaceSegments(track, danielsPaces(vdot))` cuts the line into runs that share a pace band: `slow` (slower than easy) or the Daniels E/M/T/I/R zone the pace ladder shows (`routePaceBandLimits`), from a 200 m distance-weighted median pace, with pauses carrying the band before them. `routeTrackOf(resolveActivityRoute(activity))` feeds the MAP-030 stored route (decoded points with index-aligned `distanceM` / `timeSec`) straight in. Ported to the shared Kotlin engine (`RouteTracks`, plus the `simplifyRouteIndices` and `gpsDistanceM` twins of MAP-030, pinned in `route-simplify.json`) and pinned by the new `contracts/science-golden/route-splits.json`. The band colours are a new design token, `chart.<theme>.routeBands` in `assets/brand/tokens.json`, exposed as `--route-band-*` CSS variables (web `routeBandVar`), `StrideColors.routeBand(id)` on Android and `ChartColors.routeBands` on iOS.
- Updated dependencies [e3a5ace]
- Updated dependencies [e3a5ace]
- Updated dependencies [e3a5ace]
- Updated dependencies [e3a5ace]
- Updated dependencies [ae4c1a9]
- Updated dependencies [ae4c1a9]
- Updated dependencies [125b35e]
- Updated dependencies [6ff7bff]
- Updated dependencies [de050ba]
- Updated dependencies [f993a4b]
- Updated dependencies [df6c12e]
- Updated dependencies [6144f9c]
- Updated dependencies [8cb4da1]
- Updated dependencies [68e7846]
- Updated dependencies [6a962a5]
- Updated dependencies [630d86a]
- Updated dependencies [a0e87a9]
- Updated dependencies [3f1bdd3]
- Updated dependencies [6cdf074]
- Updated dependencies [17acdd0]
- Updated dependencies [a5c5e5a]
- Updated dependencies [63a36e6]
- Updated dependencies [182b3e8]
- Updated dependencies [182b3e8]
- Updated dependencies [5267867]
- Updated dependencies [5267867]
- Updated dependencies [182b3e8]
- Updated dependencies [cc8915c]
- Updated dependencies [182b3e8]
- Updated dependencies [e3a5ace]
- Updated dependencies [e3a5ace]
- Updated dependencies [fa0a9ff]
- Updated dependencies [fa0a9ff]
- Updated dependencies [e3a5ace]
- Updated dependencies [e3a5ace]
- Updated dependencies [e3a5ace]
- Updated dependencies [ae4c1a9]
- Updated dependencies [7b71f5f]
- Updated dependencies [3a6beaf]
- Updated dependencies [3a6beaf]
- Updated dependencies [5ec60cf]
- Updated dependencies [4850922]
- Updated dependencies [8064321]
- Updated dependencies [87658a3]
- Updated dependencies [5ec60cf]
- Updated dependencies [d298c27]
- Updated dependencies [9ef548f]
- Updated dependencies [8fea440]
- Updated dependencies [9d4b592]
- Updated dependencies [811f996]
- Updated dependencies [2eda242]
- Updated dependencies [2555bbf]
- Updated dependencies [537b22d]
- Updated dependencies [89fcbe3]
- Updated dependencies [e5bbcb5]
- Updated dependencies [573e3b1]
- Updated dependencies [b2fff06]
- Updated dependencies [2555bbf]
- Updated dependencies [573e3b1]
- Updated dependencies [fe39900]
- Updated dependencies [573e3b1]
- Updated dependencies [e5bbcb5]
- Updated dependencies [09dbb78]
- Updated dependencies [2e2d43c]
- Updated dependencies [96f1555]
- Updated dependencies [c201d29]
- Updated dependencies [5ddfb79]
- Updated dependencies [10d4906]
- Updated dependencies [1b724ee]
- Updated dependencies [b9ea275]
- Updated dependencies [ec2c330]
- Updated dependencies [80f8154]
- Updated dependencies [521ad34]
- Updated dependencies [2d74852]
- Updated dependencies [6604aef]
- Updated dependencies [25d5446]
- Updated dependencies [0634e0d]
- Updated dependencies [952ed98]
- Updated dependencies [e3a5ace]
- Updated dependencies [868603d]
- Updated dependencies [3c54736]
- Updated dependencies [182b3e8]
- Updated dependencies [e5bbcb5]
- Updated dependencies [013eb02]
- Updated dependencies [013eb02]
- Updated dependencies [da17122]
- Updated dependencies [e3a5ace]
- Updated dependencies [677d015]
- Updated dependencies [6a5030b]
  - @stride/core@0.4.0
  - @stride/schemas@0.4.0
  - @stride/api@0.4.0

## 0.3.0

### Minor Changes

- c14ff97: Marathon realism (PLAN-005). New core `science/marathon.ts`: `individualRiegelExponent` (Blythe & Király 2016, shrunk toward 1.08), `vickersModel1` / `vickersModel2` (Vickers & Vertosick 2016, race + weekly mileage), `tandaMarathon` (Tanda 2011, suppressed outside its calibration range), `fusePredictions` (log-time inverse-variance fusion, correlation 0.5, 80% interval) and `marathonTrainingPaceSecPerKm` (for PLAN-024). `predictRaces` adds an additive `range` (median + 80% band) and `estimators[]` per distance, reads weekly volume from the daily-load series, never uses raw Riegel 1.06 for the marathon, and reports the marathon VDOT time only as the optimistic bound. `assessGoal` rates the goal against the fused median (thresholds unchanged). CLI `predict`, MCP `get_race_predictions` and the web predictions card show the range. New `contracts/science-golden/marathon.json` (not ported to Kotlin yet).
- 3c5b4ec: Web plan redesign, "lanes and splits" (PLAN-043). New core `coach/plan-view.ts` (`planView`) gathers the PLAN-040 view models (season strip, workout glyphs, intensity vs caps, accessible summary) with per-day lanes: steps text, pace ranges, progress status and the today flag; `plan-view-data.ts` loads it for the demo season or the store. `GET /plan` gains additive `visuals` and `disclaimer` fields and a read-only `?demo=true` (the 12-week demo season); `POST /plan` gains `visuals`. The web "Training plan" card loads the saved plan on mount (an empty state invites generation), draws a season strip (phase bands, hollow planned and solid completed bars, quality letters, race and today lines) over the week table, then one week in detail with day lanes, caps bars and a leaned today marker, and adds goal time, run days and long-run day to the generate form.
- 24e233f: Pace ladder on web and CLI (PLAN-044). New schema `PacesView` and core `coach/paces.ts` (`pacesView`): the resolved current VDOT (PLAN-003) with its provenance in numbers and words, the five Daniels lanes from `paceLadder` (PLAN-040) with their names and per-400 m splits, and "why this pace?" links to `docs/science/daniels.md#paces` and `#vdot`. New read-only API `GET /paces?demo=true[&units=km|mi]`, `stride paces [--demo] [--json] [--miles]` (aligned table plus a provenance line), and a web "Paces" card (an accessible table with decorative lanes on one shared pace axis, E drawn as a range, a provenance plate with a stale/expired badge and a time-trial hint). `standardDistanceLabel` moved to `science/race.ts` (still exported from `@stride/core`).
- 4640f83: VDOT progression chart with a prediction band to race day (PLAN-045). New core `science/vdot-history.ts`: `vdotHistory` builds a step series that changes only on evidence (races, time trials, checkpoints, training breaks; each step is `resolveCurrentVdot` as of its day and carries its evidence), an 80% band from the fused goal-distance prediction that widens toward race day (`estimate: true`), and a shared VDOT / goal-time axis. `predictionRangeAt` exposes the fused range at any distance. New read-only API `GET /vdot?demo=true[&weeks=N]`, a web "VDOT progression" card (step line, evidence dots, band, dashed goal line, screen-reader tables), and `stride predict` prints the step history (`--json` adds `vdotHistory`). New `contracts/science-golden/vdot-history.json` (not ported to Kotlin yet).
- e54f171: Races everywhere (RACE-012). CLI `stride races [--demo] [--all] [--json]` lists detected races (newest first) with score and reasons, and `stride races confirm|reject <id>` stores a verdict (in memory only with `--demo`). API `GET /races` (`?demo=true` is read-only) returns `{ races, candidates, demo }`, and `PATCH /races/:id {"override":"confirmed"|"rejected"}` stores a verdict (`demo: true` applies it in memory and returns `saved: false`); an unknown id is a 404 `{ error, requestId }`. The MCP server and the coach toolset gain a read-only `get_races` tool, appended last so the existing tool order is unchanged (MCP now lists 9 tools); it returns derived numbers only (no activity names or free text). The web dashboard has a Races card: a timeline with distance badges, finish time, VDOT, medal art, the "why we think this was a race" reasons in a disclosure, confirm/reject buttons (disabled and explained in demo) and a "View on Strava" link for Strava races. Core adds `loadRaceList`, `toRaceList`, `demoRaceResults`, `coachRaceFacts`, `standardDistanceLabel` and `formatFinishTime`.
- 22b3086: Personal records per standard distance (400 m to marathon) with PR history: core `bestEfforts` two-pointer over streams, durable per-activity segment efforts stored at sync, whole-race times from race results (rejected races excluded), `stride prs`, `GET /prs`, MCP `get_personal_records` and a web Personal records card with medal art and a "new PR" highlight.
- 9bab4ee: Race predictions (RACE-014). Core `predictRaces(context)` estimates 5k/10k/half/marathon times from the most recent race result (not rejected, within 120 days), falling back to the VDOT/threshold anchors, with a Daniels VDOT time and a Riegel (exponent 1.06) cross-check per distance, the source effort, a 0-1 confidence (source age, distance gap, confirmed/auto/anchor) and `estimate: true`; with no usable data it returns an explicit `reason` instead of numbers. `assessGoal(goal, predictions)` rates the stored goal time realistic (needs at most +2% VDOT) / stretch (at most +6%) / unrealistic, with the gap in seconds and the required VDOT. New surfaces: `stride predict [--demo] [--json]`, `GET /predictions` (`?demo=true`), the MCP tool `get_race_predictions` (appended; 9 tools) and a web "Race predictions" card with an accessible goal gauge. New `contracts/science-golden/predictions.json`.
- b7dec4e: Race-day pacing plan (RACE-015). Core `pacingPlan({ distanceM, targetSec, strategy, profile?, tempC?, dewPointC? })` returns per-km and per-mile target splits that sum exactly to the target: `even` (same effort) or `negative` (pace factor from +1.5% to -1.5% across the race). An optional course profile (distance/elevation points, e.g. from `parseGpxProfile`) adjusts each 100 m step by `gradeAdjustFactor` (grades clamped to ±15%), so climbs get slower targets and descents faster with the same total; optional race-day temperature and dew point slow the whole target via the RACE-022 heat table (no splits above it). `raceDayReadiness(plan, pmc)` carries the PMC through the plan's remaining `targetTss` and checks race-morning TSB against the +5..+25 taper window. New surfaces: `stride pace-plan [--demo] [--strategy even|negative] [--gpx file] [--target M:SS] [--temp/--dewpoint] [--miles] [--json]`, read-only `POST /pace-plan`, and a web "Race-day pacing" card with strategy/unit toggles, a GPX upload (parsed and resampled in the browser by core) and a printable wristband. New `contracts/science-golden/pacing.json`.
- b772d10: Training calendar heatmap and streaks (RACE-020). Core `calendarHeatmap(dailyLoads, { weeks, throughDate })` builds a Monday-first weeks x 7 grid (default 53 weeks, at most 106) from the durable daily-load series, so it outlives the 7-day activity cache. Each active day gets a load level 1-4 from the window's load quartiles (R-7 percentiles 25/50/75; upper edges inclusive), rest days are 0 and days after the reference day are `future`. The grid also carries month labels and totals. `streaks(dailyLoads, asOf)` returns the current and longest run-day streaks and active-week (Monday-start) streaks. A day without a run yet does not break a streak until it is over. New `GET /calendar` (`?demo=true`, `weeks=1..106`), a web "Training calendar" card (streak tiles, a GitHub-style heatmap with month labels, a tooltip per day, arrow-key navigation and an sr-only summary), the Android Fitness screen's calendar card (26 weeks), the Kotlin port and `contracts/science-golden/calendar.json`.
- a3af27f: Shoe mileage tracking with retire-soon warnings (RACE-021). A new `Shoe` schema and a durable shoe ledger (`shoes.json`) are updated at every sync: the shoe list (name, primary, retired, Strava's own total) is refreshed best-effort from the `/athlete` response, and each retained run is counted into its shoe by `gearId`, keyed by activity id so a re-synced activity never double-counts and runs survive the 7-day raw prune. Strava's total wins when present; the ledger is the fallback. Shoes Strava no longer lists are dropped, and activities removed by reconciliation are un-counted. Each shoe has a retire limit (default 700 km) with `warn` at 90% or more and `retire` at 100% or more. New surfaces: `stride shoes [--demo] [--set-limit <id> <km>] [--json]`, `GET /shoes` (`?demo=true`) and `PATCH /shoes/:id` (demo is read-only), and a web Shoes card with shoe art, accessible progress bars and "View on Strava" links. Demo mode has two shoes, one near retirement.
- e8a8108: Heat-adjusted target paces (RACE-022). Core `heatAdjustmentPct(tempC, dewPointC)` and `heatAdjustPace(pace, tempC, dewPointC)` use the temperature + dew point (°F sum) table: 0% at or below 100 °F, interpolated through the band edges up to 10% at 180 °F, and `notRecommended` (no pace) above 180 °F. Inputs are validated (dew point not above the temperature). `applyHeatToWorkout` slows the next workout's target pace and records the % applied; when it is too hot a hard or long session becomes a short easy run by effort, backed by a new `validateNextWorkoutHeat` guardrail, and the safety layer raises a heat warning. New surfaces: `stride next --temp <c> --dewpoint <c>`, `temp`/`dewpoint` on `GET /next`, and temperature and dew point fields in the web check-in (never stored). The coach sees only the computed numbers. New `contracts/science-golden/heat.json`.
- a604cee: Resting heart rate trend and readiness (RACE-023). A new `WellnessDay` morning check-in (resting HR, optional HRV and sleep) is stored durably in `wellness.json`. Core `restingHrTrend` compares the 7-day window with a 30-day baseline and flags `elevated` (more than 5 bpm or 2 SD above it); `readiness` combines that flag with TSB and ACWR into a 0-100 score with reasons (neutral 50 when there is not enough data). Low readiness never yields a hard or long session from `proposeNextWorkout`, backed by a new `validateNextWorkout` guardrail. New surfaces: `GET`/`POST /wellness` (demo is read-only), `rhr` on `GET /next`, `stride wellness add` and `stride next --rhr`, a resting-HR field in the web check-in and a Readiness card with an RHR sparkline. The coach and MCP's `get_next_workout_inputs` see only the computed readiness and its reasons, never the raw series.

### Patch Changes

- 5c70670: Extend the vendored Phosphor v2.0.8 icon subset for race planning (PLAN-041): `flag-checkered`, `flag-pennant`, `road-horizon`, `chart-line-up`, `steps`, `gauge`, `target`, `repeat`, `pulse`, `ruler`, `bed`, `hourglass-medium`, `watch` and `wave-sine`, byte-identical to upstream, exposed by the web `Icon` component and as Android `StrideIcon` vector drawables.
- cba6179: Rebuild the web dashboard on the Night track brand kit (RACE-002): CSS custom properties generated from `assets/brand/tokens.json` (with a drift test), Night track dark plus a matching light theme behind a persisted system/dark/light header toggle, self-hosted Inter and Barlow Condensed, a Phosphor `Icon` component, logo and wordmark in the header, favicon set and `theme-color`, hero stat tiles, skeleton loaders with `aria-busy`, visible focus rings and `prefers-reduced-motion` support.
- 41e9c09: Move the web charts to Recharts (RACE-003). The PMC now draws fitness (CTL) as a filled area and fatigue (ATL) as a dashed line, with form (TSB) on its own panel over shaded fresh / optimal / overreaching bands. It has month-day axes, gridlines, a hover and arrow-key tooltip showing all three values, and a 6 weeks / 3 months / 6 months / 1 year range selector. Two new cards show weekly volume (distance or time) and time in HR zones for the analysed activity, with an 80/20 split marker. Core adds `FORM_BANDS`/`classifyForm`, `weeklyVolume` and `hrZoneBreakdown`. `GET /pmc` now returns `formBands` and `weeklyVolume`, and `GET /analyze/:id` returns `hrZones`. The charts use the brand chart tokens in both themes, respect reduced motion, keep their screen-reader data tables, and are code-split so Recharts loads in its own chunk.
- 72ed17e: Show each run's route on a map (RACE-006). Core adds `decodePolyline`/`encodePolyline` (Google encoded polylines), `routeBounds`, `routeFromPolyline` and `projectRoute`, plus a deterministic `demoRoutePolyline()`. `GET /analyze/:id` now returns `route` (points, bounds, start and finish, or `null` when the activity has no GPS route) and `activity` (`id`, `name`, `source`). The web "Latest analysis" card draws the route with MapLibre GL on the keyless OpenFreeMap style (dark on Night track, positron on light) with start and finish markers and an always-visible OpenStreetMap credit. MapLibre is code-split into its own chunk. Offline, or when the style, tiles or WebGL fail, the route is drawn as an SVG on a plain background. A run without a route shows no map. On Android, the activity detail can draw a route offline on a plain Canvas (Kotlin port of the polyline maths). It stays hidden until Garmin GPS ingestion lands.
- Updated dependencies [26f8430]
- Updated dependencies [65d4706]
- Updated dependencies [f01c755]
- Updated dependencies [e2f0fb9]
- Updated dependencies [c14ff97]
- Updated dependencies [d689f55]
- Updated dependencies [1b9a501]
- Updated dependencies [5d21833]
- Updated dependencies [126af0c]
- Updated dependencies [9f42684]
- Updated dependencies [f194d8f]
- Updated dependencies [3f0cf5f]
- Updated dependencies [c485e5c]
- Updated dependencies [c124126]
- Updated dependencies [63d5c13]
- Updated dependencies [f4b1408]
- Updated dependencies [abc2cda]
- Updated dependencies [1b665ce]
- Updated dependencies [fd40df0]
- Updated dependencies [be1d6eb]
- Updated dependencies [5a3f3d5]
- Updated dependencies [97717e3]
- Updated dependencies [f65ff23]
- Updated dependencies [3c5b4ec]
- Updated dependencies [24e233f]
- Updated dependencies [4640f83]
- Updated dependencies [16a57b6]
- Updated dependencies [41e9c09]
- Updated dependencies [72ed17e]
- Updated dependencies [4929f42]
- Updated dependencies [ec7e29c]
- Updated dependencies [e54f171]
- Updated dependencies [22b3086]
- Updated dependencies [9bab4ee]
- Updated dependencies [b7dec4e]
- Updated dependencies [b772d10]
- Updated dependencies [a3af27f]
- Updated dependencies [e8a8108]
- Updated dependencies [eb9c240]
- Updated dependencies [a604cee]
  - @stride/core@0.3.0
  - @stride/schemas@0.3.0
  - @stride/api@0.3.0

## 0.2.18

### Patch Changes

- Updated dependencies [7b33907]
  - @stride/core@0.2.18
  - @stride/api@0.2.18
  - @stride/schemas@0.2.18

## 0.2.17

### Patch Changes

- Updated dependencies [f23763d]
- Updated dependencies [f0a31e2]
- Updated dependencies [abeec57]
- Updated dependencies [abeec57]
- Updated dependencies [e13e1f5]
- Updated dependencies [75065cc]
- Updated dependencies [b0d99cd]
  - @stride/core@0.2.17
  - @stride/api@0.2.17
  - @stride/schemas@0.2.17

## 0.2.16

### Patch Changes

- Updated dependencies [a3a80b9]
- Updated dependencies [9121c6d]
- Updated dependencies [8c3aef4]
- Updated dependencies [a830b7e]
- Updated dependencies [7151987]
- Updated dependencies [2c5898e]
- Updated dependencies [2f03757]
- Updated dependencies [5dc2ba6]
- Updated dependencies [2e2f2cb]
- Updated dependencies [a830b7e]
  - @stride/core@0.2.16
  - @stride/api@0.2.16
  - @stride/schemas@0.2.16

## 0.2.15

### Patch Changes

- Dependency maintenance: `@anthropic-ai/sdk` 0.133.0 → 1.3.0, `hono` 4.13.14, `@hono/node-server` 2.1.5, `@modelcontextprotocol/sdk` 1.32.2, `react`/`react-dom` 19.3.1, `@tanstack/react-query` 5.104.5, `dotenv` 18.0.9; dev tooling (`tsup` 9, `biome` 2.6.3, `vitest` 5.0.5, `turbo` 2.11.10, `vite` 8.3.5, `happy-dom` 21.0.4, commitlint 21.2.4); `github/codeql-action` 4.39.1. Added overrides for `launch-editor` and `body-parser` to clear high-severity advisories.
- Updated dependencies
  - @stride/api@0.2.15
  - @stride/core@0.2.15
  - @stride/schemas@0.2.15

## 0.2.14

### Patch Changes

- Batch dependency updates: `@anthropic-ai/sdk` 0.133.0, `zod` 4.6.6, `dotenv` 18.0.7, `@tanstack/react-query` 5.104.2, `@playwright/test` 1.64.0, `@vitejs/plugin-react` 6.1.2, `happy-dom` 21.0.1, `vite` 8.3.4, `@types/node` 26.6.5. CI: `actions/upload-artifact` 7.0.2, `actions/setup-node` 7.1.0, `ossf/scorecard-action` 2.5.0, `github/codeql-action` 4.38.3.
- Updated dependencies
  - @stride/core@0.2.14
  - @stride/api@0.2.14
  - @stride/schemas@0.2.14

## 0.2.13

### Patch Changes

- 5666b80: Batch dependency updates, including security fixes: `@modelcontextprotocol/sdk` 1.32.0 (GHSA-6qxp-vccf-f47h), `proxy-addr` 2.0.8, `shell-quote` 1.11.0, `source-map-js` 1.2.2.
- Updated dependencies [5666b80]
  - @stride/core@0.2.13
  - @stride/api@0.2.13
  - @stride/schemas@0.2.13

## 0.2.12

### Patch Changes

- 76e4088: Dependency maintenance batch: @anthropic-ai/sdk 0.128.0, @modelcontextprotocol/sdk 1.30.1, vite 8.3.1, vitest + @vitest/coverage-v8 5.0.2, turbo 2.11.5, lint-staged 17.6.0, github/codeql-action 4.38.2, and esbuild 0.27.7 -> 0.28.2 via override (Dependabot alert #1).
- Updated dependencies [76e4088]
  - @stride/api@0.2.12
  - @stride/core@0.2.12
  - @stride/schemas@0.2.12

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
- Updated dependencies [f96339c]
  - @stride/api@0.2.11
  - @stride/core@0.2.11
  - @stride/schemas@0.2.11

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
- Updated dependencies [d679000]
  - @stride/api@0.2.10
  - @stride/core@0.2.10
  - @stride/schemas@0.2.10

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
- Updated dependencies [d39d097]
  - @stride/api@0.2.9
  - @stride/core@0.2.9
  - @stride/schemas@0.2.9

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
- Updated dependencies [8f37212]
  - @stride/api@0.2.8
  - @stride/core@0.2.8
  - @stride/schemas@0.2.8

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
- Updated dependencies [61ab7c6]
  - @stride/api@0.2.7
  - @stride/core@0.2.7
  - @stride/schemas@0.2.7

## 0.2.6

### Patch Changes

- ecfc597: Patch the `qs` transitive dependency to 6.16.0, clearing two moderate advisories
  (GHSA-4mjr-xmp4-gh2g denial of service via attacker-controlled `isBuffer`, and
  GHSA-x5fp-wj9c-mxmx array-limit bypass via bracket-key comma parsing). `qs` is
  reached through `express`/`body-parser` under `@modelcontextprotocol/sdk`, so it
  was in the runtime tree.
- Updated dependencies [ecfc597]
  - @stride/api@0.2.6
  - @stride/core@0.2.6
  - @stride/schemas@0.2.6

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
- Updated dependencies
  - @stride/api@0.2.5
  - @stride/core@0.2.5
  - @stride/schemas@0.2.5

## 0.2.4

### Patch Changes

- chore: dependency maintenance

  Roll up the three open Dependabot updates. No runtime behaviour changed.

  Runtime: `@anthropic-ai/sdk` 0.115.0 -> 0.116.0 (core) and `@hono/node-server`
  2.0.12 -> 2.1.0 (api).

  Dev tooling: `@types/node` 26.1.2 -> 26.2.0, `tsx` 4.23.5 -> 4.23.12, `turbo`
  2.10.8 -> 2.10.9, `@testing-library/jest-dom` 7.0.0 -> 7.0.1, `happy-dom`
  20.11.1 -> 20.11.2, and `vite` 8.2.0 -> 8.2.1.

- Updated dependencies
  - @stride/api@0.2.4
  - @stride/core@0.2.4
  - @stride/schemas@0.2.4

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

- Updated dependencies
  - @stride/core@0.2.3
  - @stride/schemas@0.2.3
  - @stride/api@0.2.3

## 0.2.2

### Patch Changes

- Update dependencies to their latest releases (via Dependabot):

  - `@anthropic-ai/sdk` 0.111.0 → 0.115.0
  - `hono` 4.12.30 → 4.12.32
  - `@hono/node-server` 2.0.10 → 2.0.12
  - `@modelcontextprotocol/sdk` 1.29.0 → 1.30.0
  - `@tanstack/react-query` 5.101.2 → 5.101.4, and `react` / `react-dom` 19.2.7 → 19.2.8
  - dev tooling: `@biomejs/biome`, `@types/node`, `@playwright/test`,
    `@testing-library/jest-dom` (6 → 7), `@vitejs/plugin-react`, `happy-dom`,
    `lint-staged`, and `turbo`
  - CI actions: `actions/checkout` v7.0.1, `github/codeql-action` v4.37.3, and
    `ossf/scorecard-action` v2.4.4
  - a pnpm `overrides` entry pins `fast-uri` to ^3.1.4, clearing GHSA-v2hh-gcrm-f6hx
    from the required `audit` gate

- Updated dependencies
  - @stride/core@0.2.2
  - @stride/api@0.2.2
  - @stride/schemas@0.2.2

## 0.2.1

### Patch Changes

- Update dependencies to their latest releases (via Dependabot):

  - `@anthropic-ai/sdk` 0.110.0 → 0.111.0
  - `hono` 4.12.28 → 4.12.30
  - `@hono/node-server` 2.0.8 → 2.0.10
  - `@hono/zod-validator` 0.8.0 → 0.9.0
  - dev tooling: the `dev-dependencies` group (6 updates)
  - CI actions: `pnpm/action-setup`, `actions/setup-node`, and `github/codeql-action` (init/analyze/upload-sarif)

- Updated dependencies
  - @stride/core@0.2.1
  - @stride/api@0.2.1
  - @stride/schemas@0.2.1

## 0.2.0

### Minor Changes

- c682989: Wire safety + a typed client across the CLI, API, and web surfaces.

  API: route every failure through `onError` so all error responses share the
  `{ error, requestId }` envelope with a matching `x-request-id` header and the
  right status (rate-limit 429, Strava 502, sync-lock 409, else 500), including the
  404 branches and zValidator failures (custom hook). Lock CORS to the web origin
  (`STRIDE_WEB_ORIGIN`, default `http://localhost:5173`) instead of `*`. Thread a
  safety `note` through `/analyze/:id`, `/next`, and `/plan`, surface the coach
  `disclaimer`/`flags` in the JSON, and add `POST /profile/screening` (PAR-Q via
  `screenReadiness`, persisting `medicalClearance`/`healthFlags`). Routes are chained
  so `AppType` carries the schema for RPC.

  CLI: add `--note` to `analyze`/`next`/`plan` and thread it into the coach; print
  the coach `disclaimer` from the result (not a hard-coded string) and show safety
  `flags` first, with a prominent STOP banner; offer PAR-Q onboarding in `profile`
  (interactive-only, TTY/`--json`-safe); guard `--weeks` against `NaN`.

  Web: consume the API through Hono's typed `hc` client off `@stride/api`'s
  `AppType` (no hand-maintained response interfaces), reuse `formatPace`/
  `formatDuration` from `@stride/core/science`, and replace the plain-text
  attribution with a compliant styled "Powered by Strava" badge (Strava orange, no
  fabricated logo) while keeping the "View on Strava" links.

### Patch Changes

- Updated dependencies [71d11c3]
- Updated dependencies [1b5a68b]
- Updated dependencies [19e260c]
- Updated dependencies [d355613]
- Updated dependencies [671fa6c]
- Updated dependencies [6507f11]
- Updated dependencies [d89eaa9]
- Updated dependencies [c682989]
  - @stride/core@0.2.0
  - @stride/schemas@0.2.0
  - @stride/api@0.2.0

## 0.1.0

### Patch Changes

- @stride/schemas@0.1.0
