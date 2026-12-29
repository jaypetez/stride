# @stride/core

## 0.4.0

### Minor Changes

- e3a5ace: A marathon plan can have up to 3 long runs of 28 to 32 km (#1219). This is an option and it is off by default; a plan without it does not change. It is given only when your weekly distance, longest run, run days and pace allow it, else you get the normal plan and the reason. These long runs may take up to 3 hours and 40% of the week, and the week after each one is easier. After a break, illness or pain the longer runs go away first, and none comes within 14 days, also not after an undo or in a new plan. They may end up a little shorter than planned, depending on what you really run. Before each one Stride checks that you really ran enough in the last 4 weeks. Each says to stop after 3 hours, even if you have not reached the distance. In the CLI: `stride plan --race marathon --extra-long-runs`. In the API and MCP: `preferences.extraLongRuns`.
- e3a5ace: The CLI and the API remember an illness you tell in a note (#1279), so it still rests or eases your training on the next days without a note, as the app does: a stop until you confirm that a clinician has cleared you, a fever for its rest and easy days, a head cold for that day. Longer marathon long runs wait 14 days after it. Only the kind and the days are kept, never your words, in a file on your computer that only you can read; it is in no calendar, workout file, log or prompt. `stride check-in` shows what holds, `stride check-in delete` deletes it, and `stride check-in cleared` ends a stop. In the API: `GET`, `POST` and `DELETE /check-in`, and `POST /check-in/cleared`. The web app reports your note once, when you check in with your own data, shows what holds, and lets you delete the answer or confirm a clearance; switching between demo and your data empties the note. After "I feel fine" or a clearance only the last day stays, until the wait of the longer long runs is over. A file that cannot be read pauses training until you answer again. The MCP server keeps to it and never mentions it. Demo keeps nothing.
- ae4c1a9: When you move your race or re-plan, a run no longer lands on a rest day your plan had in the 7 days after your last long run if that makes 7 days clearly heavier than what you have been running (#1314). Its running does not go to another day. Choosing other running days still changes them.
- ae4c1a9: Moving your race or re-planning no longer leaves you with far too little running for weeks. Weeks that are over now count as they are, so they no longer pull the weeks ahead down (#1306, #1315). Every limit stays as it was. An easy run in a new or changed plan no longer goes over 2.5 hours when a long run is shortened (#1319).
- fa0a9ff: A sore or recovering runner who moves the race or changes running days close to it keeps a few short easy runs: at most 45 minutes, in weeks with fewer than 3 running days, never longer than the plan had that day, and only on days the check-in no longer holds. With a fever or severe pain today nothing is put back. A day that ends as rest no longer gives the reason of an easy run.
- 96f1555: A note that describes an injury ("sharp knee pain, injured", "pulled my calf") now makes today a rest day in the next-workout suggestion and in the saved plan's view of today, instead of only showing a warning. Notes about a heart attack, atrial fibrillation, coughing up blood, chest discomfort or pain that spreads down an arm now stop coaching.
- 5ddfb79: GPS route simplification (MAP-001). Core `simplifyRoute(points, { toleranceM, maxPoints, timesSec })` runs Ramer–Douglas–Peucker on an equirectangular projection around the route's mean latitude (default 5 m), raising the tolerance until at most `maxPoints` (default 500) remain, always keeping the first and last fix. `cleanGpsFixes` drops out-of-range and null-island fixes and, with times, jumps faster than 15 m/s, and snaps fixes to 5 decimals so the encoded route round-trips exactly. `routeFromPoints` builds the storable, drawable route of raw GPS fixes. Ported to the shared Kotlin engine (`Polyline.simplifyRoute`, `cleanGpsFixes`, `routeFromPoints`) and pinned by the new `contracts/science-golden/route-simplify.json`.
- 10d4906: Route split markers and pace bands (MAP-002). Core `routeSplitMarkers(track, 'km' | 'mi')` places a marker at each whole km or mile of a GPS track (points with cumulative distance and elapsed time), interpolated between the two fixes around it, with its elapsed and split time. `routePaceSegments(track, danielsPaces(vdot))` cuts the line into runs that share a pace band: `slow` (slower than easy) or the Daniels E/M/T/I/R zone the pace ladder shows (`routePaceBandLimits`), from a 200 m distance-weighted median pace, with pauses carrying the band before them. `routeTrackOf(resolveActivityRoute(activity))` feeds the MAP-030 stored route (decoded points with index-aligned `distanceM` / `timeSec`) straight in. Ported to the shared Kotlin engine (`RouteTracks`, plus the `simplifyRouteIndices` and `gpsDistanceM` twins of MAP-030, pinned in `route-simplify.json`) and pinned by the new `contracts/science-golden/route-splits.json`. The band colours are a new design token, `chart.<theme>.routeBands` in `assets/brand/tokens.json`, exposed as `--route-band-*` CSS variables (web `routeBandVar`), `StrideColors.routeBand(id)` on Android and `ChartColors.routeBands` on iOS.
- 1b724ee: Hide the start and finish of routes (MAP-003). Core `trimRoute(points, metres)` removes everything within N metres of either end, measured along the line, and interpolates the new ends on the line so the start and finish markers sit on them; a route no longer than twice the trim leaves nothing (no map). `trimmedRoute(route, metres)` gives the drawable route with fresh bounds, `ROUTE_TRIM_OPTIONS` the setting's choices and wording (Off, 200 m, 500 m, 1 km; default Off) and `routeTrimSetting` reads a stored value. Ported to the shared Kotlin engine (`Polyline.trimRoute`, also behind the iOS `StrideEngine` facade) and pinned by the new `contracts/science-golden/route-trim.json`. The web route map has a "Hide start and finish" select, stored in localStorage; Android has it under You > Display and trims the activity route card; iOS has the stored setting and its picker for the You screen and the maps to use. Display only: stored routes and distance totals never change.
- b9ea275: Synthetic demo GPS routes (MAP-004). Core `demoRoute(seq, distanceM)` draws a made-up loop or out-and-back around an invented park (no real location or person), scaled to the run's distance, jittered like GPS and simplified with MAP-001's `simplifyRoute`; `withDemoRoutes(activities)` sets it as `summaryPolyline` on every outdoor demo run and none on treadmill runs or other sports. `demoRoutePolyline()` (the web and API demo run's map) now draws from it. The shared Kotlin demo season (`DemoRoutes`, `DemoActivity.route`) uses the same function, `contracts/science-golden/demo-season.json` pins every demo run's route, and a TypeScript test replays each one, so web, Android and iOS draw identical routes.
- ec2c330: Full-screen Android route map and runs-list thumbnails (MAP-012). Core adds `trimRouteTrack(track, metres)`, the part of a timed track the privacy trim keeps (exactly `trimRoute`'s points, with distance and time interpolated at the new ends), and `trimmedRouteSplitMarkers(track, unit, metres)`, the whole-run km/mile markers that lie on that part, so pace colours and markers honour "Hide start and finish". Ported to the shared Kotlin engine (`RouteTracks`) and pinned by new cases in `contracts/science-golden/route-trim.json`. On Android, tapping the route card opens a full-screen map (OpenFreeMap tiles, or the offline drawing) with km or mile markers, the pace-coloured line with a legend and a plain-line toggle; the runs list shows a small offline route thumbnail beside each GPS run.
- 80f8154: Detailed routes from Strava GPS streams (MAP-030). `stride sync` now asks for the `latlng` stream with the others (same read-only endpoint and scope), simplifies it in core (`activityRouteFromStreams`, MAP-001) and stores it on the cached activity as `Activity.route` (`polyline` plus an index-aligned `distanceM`/`timeSec` track for MAP-002); the raw fixes are never stored and the route expires with the activity at the 7-day cache limit. `resolveActivityRoute` picks the line to draw: the stream route, else Strava's summary polyline, else none for treadmill and manual runs. New `GET /activities/:id` (with `?demo=true`) returns an activity with its resolved `route`; `GET /analyze/:id` draws the same route, so the web map shows the detailed line. Core also gains `simplifyRouteIndices`, `gpsDistanceM` and `demoActivityRoute`.
- 521ad34: Full-screen web route map, pace colours and list thumbnails (MAP-031). Core `routeOverlay(track, { unit, paces, trimM })` gives a full-screen map's km (or mile) markers and pace-coloured segments with the privacy trim applied, composed from MAP-012's `trimmedRouteSplitMarkers` and `routePaceSegments(trimRouteTrack(...))` exactly as Android's route map is, so every app shares one definition. `routePaceLegend(paces)` names each pace band with its range, and `activityRoutePolyline(activity)` gives the encoded line an activity list draws (stream route, else summary line, else null). `GET /activities` adds `routePolyline` to each summary, and the demo list carries the demo season's routes. On the web, the route card has a "Full screen" control that opens a modal map with numbered split markers, a MapLibre line coloured by pace band (data-driven `line-color`), a legend and a plain/pace toggle; Escape and Close hand focus back to the control. Offline, or when tiles fail, the dialog draws the same markers and colours as SVG. The activity list shows small offline SVG route thumbnails that never load MapLibre.
- 6604aef: Adds the Progress hub's metric catalogue (#889, NAV-001): `metricTiles(input, asOf)` and `metricDetail(id, range, input, asOf)` in `packages/core/src/metrics/`. Thirteen fixed metrics in four groups (form and load, body, performance, history) each return a value, unit, status key, tone, change against 7 or 28 days earlier, a 28-day or 8-week sparkline, or an empty reason. A detail page adds the series for 4w/3m/1y/all, an explanation key with its numbers for a fixed text template, the Methods anchor (null where the Methods page has no section yet) and related metrics. Status keys reuse the engine's form bands, ACWR flags, resting-HR trend, VDOT freshness, prediction confidence, the 80/20 target and the weekly ramp cap. HRV and sleep (already optional on `WellnessDay`) now get tiles, and the demo check-ins carry them. New golden `contracts/science-golden/metric-tiles.json`.
- 25d5446: Every Progress metric now has an engine "How Stride works it out" text (#947, NAV-004): `metricDetail` adds `methodKey` and `methodValues` for the fixed `METRIC_METHODS` templates (filled with engine constants by `metricMethodText`), and every catalogue metric links to a Methods section: the new `#load` (form, fitness, fatigue), `#body` (resting HR, HRV, sleep) and `#history` (intensity, streak) sections of `docs/science/daniels.md`.
- 0634e0d: NAV-011: web Progress hub and metric pages. Core adds `metricHubView` and `metricDetailView` (every tile and detail word and number as text, metric or imperial), the API serves them at `GET /metrics` and `GET /metrics/:id?range=`, and the web `#progress` section opens with the 13 metric tiles; each opens `#progress/metric/<id>` with a range switch, the series chart, what it means, how Stride works it out and related tiles.
- 868603d: Export planned sessions as Garmin FIT workout files (PLAN-068): `sessionToFitWorkout` / `planFitWorkouts` in core (a small, deterministic FIT encoder), `stride plan --fit-workouts <dir>` in the CLI and `GET /plan/workouts/:date.fit` in the API. The watch runs the session's own steps with pace alerts after the file is copied to `GARMIN/NewFiles`.
- 3c54736: The app tells you again what it changed to keep a new plan safe (#1088). After building, "See what" opens a short list: which runs or weeks changed, what they were first, what they are now and why. The list stays with the plan, under Season. The plan builder now also returns the plan as it was before the safety repairs (`unrepaired`).
- e5bbcb5: The engine behind the Android revamp. What changes for everyone:
  
  - A walk or hike is never scored by running pace. Its load comes from heart rate, or from an easy walking effort without it.
  - The first easy runs after a fever are at most 45 minutes.
  
  New and additive: a plan can carry `tuneUps` (races before the goal race) and `holds` (days off, easy or shorter after time off or a pain check-in), and every re-plan keeps both. An edited plan can be saved when a limit was already broken on days the edit cannot change: that same finding is then a warning, and any new one still blocks.
- 013eb02: - A run that cannot be lined up with its planned steps says "Could not compare" instead of a verdict: with totals only, or when lost GPS hides half of the faster parts. A step hidden by a hole in the recording is left out of the count.
  - Rides and other sports in place of runs count as a break from running from three days on, so the plan eases the return. It never adds load. A ride does not end such a break, and the fitness it cost is taken off once.
  - At most two strength sessions a week; a stored preference of three is read as two.
  - New: `durabilityRunsMissing`, how many comparable long runs a trend still needs.
- 013eb02: - New: a tune-up race can be moved in one step (`move_tune_up`). The week it leaves gets its training back, the week it goes to pays for it, and one undo brings the old plan back.
  - A new race date that leaves no time to ease off is refused, with the nearest date that works. `newRaceMinDays`: 7 days for a 5k, 10 for a 10k, 14 for a half or a marathon.
  - Up to three days earlier (`RACE_CORRECTION_MAX_DAYS`) is a correction of the same race, and is allowed inside that limit too. The three days count in total from the date the plan was built or last re-planned with room for a taper (`raceBuiltFor`, a new optional plan field). Until the race, a re-plan of a corrected plan only eases it too, or keeps its days when nothing changed. A race moved to a later day is counted from that day. The plan then only gets easier, and a held day never takes the race.
  - A new name for the race changes only the name. It used to rebuild the training.
  - Fixed: a new race date or distance in the last week no longer loses the race or keeps the old one, and "re-plan now" of a light race week is no longer refused because of the race's own length.
  - Fixed: repairing a plan never changes a race's distance or time, or turns it into an easy run. The training next to it gives way instead.
  - Taking a race off a held day leaves rest there.
  - New: `runDays` for the metric tiles. With it the weekly volume counts runs alone; without it nothing changes.
- da17122: Shoes can be kept without Strava gear (RVP-082). `countShoeRuns` puts each run in the shoe picked for it, or in the one that was the default when it started, `changeDefaultShoe` changes the default without moving older runs, and `deleteDefaultShoe` ends it with a deleted shoe. A `Shoe` can have a `startKm`, the distance it had when it was added. Android's new Shoes page uses the Kotlin twin; Strava shoes work as before.
- 6a5030b: Weeks on plan (#1114): the engine counts the weeks in a row in which you did what your plan asked, rest, eased days and days held for illness or pain included. One session left out a week is fine, a day that was eased never counts as left out, a break without a reason does, and running more than planned adds nothing. The week streak no longer asks you to run "to keep it going". The Android app shows it in place of the day streak.

### Patch Changes

- e3a5ace: Android: a switch for longer long runs when you build a marathon plan (#1219). It is off until you turn it on. It says what these runs cost and who they are for, and when they do not fit it stays off and says why. It reads your check-ins and the days you left out first, also those of a plan you deleted, so a new plan already waits when it has to. In the plan these runs are called "Longer long run", the week and the run's own page say to stop after 3 hours, and the race page counts those still to come. "Re-plan now" says why when these runs no longer fit.
- e3a5ace: Android: when the note of a pain check-in or a message to the coach names a warning sign, such as chest pain or fainting, Stride stops training as before and now asks whether you have it, or have had it in the last few weeks. Only a clear "no" ends the stop. With "severe pain" in a message to the coach there is no question, and the stop stays. A fever or a cold in the same message still counts after a "no". A "no" that could not be saved ends nothing: Stride says so and you can answer again. No answer keeps it until a clinician has cleared you. In the coach chat this takes the place of "That was a mistake" (#1285).
- 125b35e: Sync no longer loses runs in two cases. A run Strava has no streams for (HTTP 404, e.g. a manual entry) keeps its summary instead of failing the whole sync (#1013). When a rate-limited first import is resumed, the runs done since the first sync are fetched by the sync after it: a resumed backfill reads only older runs, so it no longer moves the `lastSyncedAt` watermark (#1014).
- 6ff7bff: A sync no longer writes back the profile it read when it started (#1015): health screening flags, units and other edits saved while it ran are kept, and it only adds the anchors it worked out. `stride profile`'s screening and `POST /profile/screening` likewise keep anchors a sync saved meanwhile. New `LocalStore.updateProfile(fn)` reads and writes the profile in one queued step.
- f993a4b: A sync that waits out Strava's rate limit refreshes an access token that expired during the wait, instead of failing with a 401 (#1025).
- df6c12e: A sync now finds runs uploaded up to 7 days after they were done (#1026), and fetches the streams an earlier sync had to skip because of the rate limit while the run is still cached (#1027). It is still one list request; runs already cached are not fetched again or kept longer than 7 days, and manual entries no longer cost a stream request.
- 6144f9c: Undoing a re-plan keeps the sessions done, skipped or matched to a run since the re-plan, instead of going back to the progress from before it (#1028).
- 68e7846: MCP answers now start with the safety flags, as the CLI does: a note about chest pain no longer comes back headlined as a valid plan, and a pain or illness warning is no longer only in the data. `get_recent_activities` returns up to 50 activities when asked instead of stopping at 10, and `analyze_workout` says so when nothing has been synced.
- 6a962a5: A sync now catches up when more than 400 activities are waiting: before, it read the same two pages each time and never moved on. A normal sync still makes one list request. East of UTC, a race or a personal record from that morning is now counted in the same sync instead of being taken for a run in the future.
- 630d86a: A morning check-in dated after today is now refused with a clear message, as a time trial already is. Before, a mistyped year was saved as if it had worked and then ignored.
- a0e87a9: A note about a serious symptom no longer deletes your training plan. The stop message and the week of rest are still shown, but the plan, goal, progress and undo copy you already have stay as they are, and so do calendar and workout files you exported. The output says that nothing was saved.
- 3f1bdd3: The reason given for a re-plan and the note on a time trial are now checked for serious symptoms, like every other note. A re-plan whose reason mentions chest pain or fainting is refused with the stop message and leaves the plan unchanged. A time trial is still recorded, with the message shown first.
- 6cdf074: The safety screen now recognises other ways of writing the symptoms it already stops for, such as "chest pains", "pain in my chest", "my chest hurts", "passing out", "lost consciousness" and "heart skipped a beat", also with extra spaces, line breaks or curly apostrophes. Everything that stopped before still stops.
- 17acdd0: Calls to the Claude API now give up after a fixed time and are retried at most once, so a stalled connection no longer holds up the CLI, API or MCP server: they answer with the text computed in code. Before, the SDK's defaults (10 minutes per attempt, two retries) applied.
- a5c5e5a: Claude's text in the CLI, API, web and MCP now goes through the same number check as in the phone apps. A sentence that states a pace, distance, time or other number that is not in the facts is dropped, and when too much of the text would go, Stride shows its own text instead. This covers the workout analysis, the reason for the next run, the plan summary and the reasons for the plan's sessions. Numbers the runner typed, such as a goal of 100 km weeks, do not count as facts. When the dropped sentence was a warning, Stride shows its own text too, so the go-ahead beside it never stands alone.
  
  The check, in the phone apps too, now reads "5 min/km" as a pace, "55/100" as a score and "12 km/h" as a speed.
- 63a36e6: A plan is dated on the athlete's own day (#1181). `createdAt` was written in UTC, so a plan made on an evening in America was dated tomorrow, and a race or time trial on that day never raised the plan's VDOT. It is now the local time with its offset, and plans saved earlier are read on the local day when that is earlier. The iPhone and iPad app reads "today" the same way: late in the evening in America and early in the morning in New Zealand, today's session keeps its right state.
- 182b3e8: Too close to a race for a new taper, a re-plan adds nothing: no day before the race gets longer or harder than in the plan you had, also after a new goal time or other running days. A day that would get more stays as it was, or becomes easy running.
- 182b3e8: A race that was brought forward can be moved part of the way back in the last days before it. The runs stay as they are, with rest up to the new race day.
- 5267867: A note about an illness now changes the suggested next run, not only today's planned session. With a fever, a stomach bug or other symptoms below the neck it is rest. With a head cold it is an easy run of at most 45 minutes. This is the rule the plan already followed, and it can only make the day easier.
- 5267867: When a note about an illness makes the suggested run easier, Claude's reason for it is now checked against that limit, as in the phone apps. If the text may send the runner out for anything harder or longer, Stride shows its own reason instead.
- 182b3e8: A day held for an illness or for pain has no hard running after a re-plan, also when the intervals sit inside a long easy run.
- cc8915c: A note such as "sore legs, no fever" no longer rests a healthy runner. This only counts when a plain "no", "not" or "without" stands right before the symptom and nothing else in the note could be an illness. In doubt, as with "no fever yesterday" or "not sure if I have a fever", Stride still treats it as one.
- 182b3e8: A small plan no longer holds a long run of a few metres, or less, after the race moves or the running days change. A plan saved with one gets a rest day there the next time it is re-planned.
- e3a5ace: In a plan in miles, a session that is shortened to fit a day or trimmed to a per-session cap is described in miles too (#1209).
- e3a5ace: A healthy runner who changes their plan close to the race keeps the easy running they had. When the rebuilt plan would hold less than three quarters of the saved one and the change does not ask for less, the saved days get their running back: all of it easy, never more than was planned for the day, and nothing back with pain, an illness hold or a break (#1214).
- fa0a9ff: On Android the preview of a plan change now shows each day as the other screens will show it. While a check-in for illness or pain holds days, the before and after of those days, the weekly distances and the number of changed days all take the rest and the easy running into account, so no hard run is offered on such a day. What is saved stays the same. When none of the days you see changes yet, the preview says so.
- e3a5ace: A longer marathon long run (#1219) is now always at least 20 days before race day. When you move the race nearer, a long run that would be closer goes back to the normal limits. An undo does not bring it back.
- e3a5ace: A new marathon plan no longer has a longer long run (#1219) within 8 days of one from the plan it replaces, and its first week stays an easier one. The same holds when you move the race after doing that run a day early or late. On Android, an illness answer you take back no longer keeps longer long runs away. A changed plan now counts a run done a day early or late once, on the day it was run: it counted twice, which allowed too much running in the days after it.
- e3a5ace: Moving a marathon to another day is no longer refused because of runs you have already done. The week after a longer long run stays an easier week, also when you move the race again. A new longer long run never lands beside one you have just done, and a week that is over no longer makes the runs ahead shorter.
- ae4c1a9: A long run that was cut to less than an easy run of its week is now shown as an easy run: in the plan, Today, the calendar, the watch, the week review and the coach's facts. The plan itself does not change. Its reason says that it was the long run and was made shorter to keep you safe, and the coach knows it too. A run you already did keeps its name, and so does a longer long run (#1223).
- 7b71f5f: On Android the pain check-in now lists its changes as the other screens will show them. A day that a fever rests, or that low readiness already made easier, no longer reads as a run the runner is not to do.
- 3a6beaf: The week review keeps to your check-ins (#1226). It took next week from the saved plan, so it could name a hard run on a day you should rest. Now it shows the same days as the Plan tab, a race on a held day says not to run it, this week too, and one plain line stands there while training is paused. While a check-in rests today or stops training, the week review and the run page keep their facts and give no advice for your next runs. They never say why.
- 3a6beaf: Android: while a check-in stops training, Progress and Profile show no training paces and no race times, and the recovery card after a race shows no minutes to run (#1227). They say "Training is paused." in their place. Everything you measured stays.
- 5ec60cf: Android: a run on a past day that a check-in held or eased is no longer compared with the harder session in the saved plan: not on the run page, in the list of runs, in the durability trend or in the week review (#1269). That also goes for a run on such a day that was matched to the session of the day before or after.
- 4850922: No screen sends you to a race that your check-in rules out (#1271). On such a race day, and the day before it, the Plan tab's top card says not to race instead of wishing you luck and telling you how to start. Today no longer counts down to that race, its session page no longer says how to run it, and the coach leaves out the goal time. After the plan, a day of rest gets no advice to run, and the recovery card shows no minutes for the days ahead that you should rest.
- 8064321: A race you have already run no longer counts as one your check-in rules out (#1275). If you report pain or an illness after the race, Plan and Today no longer say not to race, and the coach can name your goal time again. Once the race is run, the Plan tab's top card says so instead of wishing you luck. A run of the day before, a race marked done early and, while a check-in rules the race out, a warm-up do not count as the race. The You page stops counting the days to a race that your check-in rules out, or while training is stopped, and the coach no longer calls the week "Race week" then.
- 87658a3: Android: when the note of a pain check-in names a warning sign for the heart, breathing or fainting, the training stop can no longer be undone with "I tapped this by mistake". Only a clinician's clearance ends it, as for every such stop. A warning sign you tapped can still be taken back for ten minutes (#1276).
- 5ec60cf: A race in the plan is matched only to a run of its own day, by the local start date, so an easy run on the day before no longer shows the race as done. A race can be marked done from its own day on: before that, the CLI and `PATCH /plan/progress/:key` (409) say so, and Android does not offer it. What you said about the race before that, such as leaving it out, stays. A wrong match or an early mark that is already saved is corrected at the next sync (#1280).
- d298c27: Android: the note under "How did it feel?" after a run is now checked for warning signs, as the check-in's note is. When the note of a run from the last four weeks names one, such as chest pain or fainting, Stride stops training first and then asks whether you have it, or have had it in the last few weeks. Only a clear "no" ends the stop, or a clinician who has cleared you. Changing or removing the note does not. "Severe pain" stops training until your next check-in. For an older run nothing stops, but Stride says what to do if you have the symptoms now. A note that could not be saved is kept on the page to try again (#1313).
- 9ef548f: Android: when a stop for a warning sign in a run's note cannot be saved, the run page now says that it is lost when you close Stride, and "Try again" saves it. The cards on Today and the plan say so too, for every check-in answer, the pain check-in says so where you answered, and none calls it saved (#1322).
- 8fea440: The next-workout suggestion no longer calls an old run "your last session" (#32). A hard run now holds back quality only on its own day and the next, by the athlete's local day (`CoachContext.today`), not a UTC clock that may already be on tomorrow. After more than 2 days off, the first 2 days back are easy, the plan's own rule (PLAN-033). Plan summaries say "An 8-week", "An 11-week" and "An 18-week". The Kotlin engine mirrors all of it.
  
  "Hard" now means at least 5 minutes in the hard zone by heart rate, or by pace for a run without heart rate (`recentActivities[].hardSec`), the same split as the week's "% hard". The old average-pace cutoff called ordinary easy runs hard. Every run of today and yesterday counts, not just the last one. A long run (14 km or more) also keeps quality off its day and the next, however easy it was, and below TSB -10 the rationale no longer says "reasonably fresh".
- 9d4b592: A ride or other non-running activity is no longer scored by running pace: its load comes from heart rate or duration, and the coach's weekly volume counts runs only (#862).
- 811f996: A day with two activities no longer loses one's training load when they leave the 7-day raw cache on different syncs (#863). Sync works out each pruned activity's load before its raw data goes, and the stored day adds it back to the load it rebuilds from the activities still cached, under a new optional `DailyLoad.prunedLoads` (activity id to its tss, duration, distance and method). An activity fetched again counts from its raw data, not twice; one deleted upstream still loses its load. Once no cached activity backs the day, it keeps its total and drops `prunedLoads`. A `daily-loads.json` written before this still reads.
- 2eda242: "Today" is now the athlete's local day everywhere a calendar day is decided (#864): plan progress (live views, `PATCH /plan/progress/:key`, `stride plan mark` and `stride sync`'s matching), the plan's today on `/next` and `stride next`, re-plans and VDOT checkpoints, a new plan's start date, wellness check-ins, time trials, the calendar streaks and the VDOT, paces, predictions, pace-plan and PR views. These took the UTC date before, so west of UTC in the evening today's session already counted as missed, and east of UTC in the morning a time trial dated today was rejected. New core helpers `localWallClockIso` and `resolveLocalNowIso` give the local wall-clock time written with a `Z`, the convention of `start_date_local`; a pinned `STRIDE_NOW` is used unchanged, so demo and pinned output is the same. Timestamps (`updatedAt`, race override `setAt`, the `.ics` DTSTAMP) stay true UTC.
- 2555bbf: Android: a change in form no longer has a sign beside its arrow. A drop read "↓ +1.9 since last week", and TalkBack said "down +1.9"; both are "1.9" now, as on the web and iOS.
- 537b22d: Claude's workout rationale and plan summary are no longer cut off by a small output limit. Thinking counts towards the limit, so 400 or 500 tokens could run out before the answer, and Stride then showed its own text instead.
- 89fcbe3: A new goal race is named after its distance instead of keeping the old race's name (#865), and race verdicts saved at the same time no longer lose one (#866).
- e5bbcb5: Keep the stricter answer. A hard session missed for a day or two no longer moves onto a day that a fever or a cold holds, and a re-plan after a week or more off leaves such a day no more than it had, so no held day gets longer than in the saved plan. A mild pain answer no longer says "Keep it easy" while the plan still rests for a severe one. Where holds overlap, the strictest kind applies with the smallest share. Race-day fuelling never uses a rate that upset the stomach in practice.
- 573e3b1: Seven plan and fitness fixes. Weekday preferences now fall on the right weekday when the race is not on a Sunday (#1162), and race week leaves unavailable days free, without longer runs on the others (#1163). When a re-plan moves the long run to another weekday, the first two weeks are eased to what you just ran, and after a break to what you ran lately. The weeks after that climb step by step to the full plan. When no safe plan can be built, your saved plan is eased the same way, and the app says so instead of announcing faster paces. A race run to the end counts as completed whatever its heart rate (#1164). Miles are written as miles in race week (#1166). The VDOT chart no longer shows a profile value before the day it was set (#1154), nor a dot at 0 for a race without a trusted pace (#1156). On race day the taper check shows the form you start with, and gives no taper advice (#1155).
- b2fff06: Four fixes. A run changed to a ride on Strava loses its personal records and race result at the next sync (#1152). A logged time trial now feeds the race predictions, the goal rating and the race-day pace target (#1153). A new plan no longer reuses a race date that has passed or belongs to another race, and a race date in the past is refused (#1165). A new plan never shows the old plan's done and skipped marks (#1167).
- 2555bbf: "What it means" on a metric's page now speaks your units. It printed the engine's own numbers ("Threshold pace 309 s/km", "Estimated 21097.5 m time 7228 s", kilometres for a runner who uses miles); it now reads "Threshold pace 5:09/km" or "8:17/mi" and "Estimated half marathon time 2:00:28", on the web, Android and iOS and in what the coach is told. A race of another distance is named in your units too, and so are the races in your VDOT history (web chart, `stride predict`; `GET /vdot` adds `units`). A pace in miles is now rounded once, so the metric's page and the pace ladder show the same second.
- 573e3b1: The weekly distance (the volume tile, `GET /metrics` and the web's weekly bars) counts runs only (#1182): a ride or a walk no longer adds to it, and still counts for load and time. Days synced before this version keep their old distance until `stride sync --rebuild`. The coach also gets the real weekdays of a plan whose race is not on a Sunday (#1162).
- fe39900: Claude's session explanations no longer go missing from long plans. The answer for a plan of about 16 weeks or more could exceed the 4096-token output limit, and a cut-off answer was dropped whole. The limit is now 16,000.
- 573e3b1: A faster pace no longer comes in right after a break. Before, an automatic raise in the first days back rebuilt the plan and took the easier days away again. The raise now waits until the easy days are over, and a race or time trial from those days still counts then.
- e5bbcb5: `replan` and plan edits take the days a check-in holds: a rebuild gives none of them more than the plan had, and nothing hard. The holds saved in the plan (pain, time off) count without being passed, and a VDOT raise waits for the pain days. When the race moves, only the days the athlete really had set that limit: the old race day and new dates keep their easy runs, and no held week is left empty when the plan had enough runs in it.
- 09dbb78: A hard session is no longer moved onto a day that illness or a return from a break keeps easy. Low readiness earlier in the week could put a missed session on it, even on today.
- c201d29: The iPhone and iPad app now adapts a plan as Android does (IOS-116). It judges readiness from resting heart rate, HRV, sleep and training load, where it used resting heart rate and load only, and it counts only runs, not every sport, when it decides how much running to add. Today, its widget and the morning report ease a day for the same reasons, so a bad night counts there too, and a warm-up on race day no longer counts as the race. A plan changes at least as carefully as before. Today's one answer, the plan's week, a session and readiness are shared by both apps, ready for the new iPhone screens.
- 2d74852: The MCP server answers within a minute even when Claude is slow. One tool call now spends at most 50 seconds on Claude; what Claude has not finished by then uses Stride's own text. Before, a plan could take over four minutes, and MCP clients drop a request after one.
- 952ed98: Android: two fixes, and a new question about what the coach sends.
  
  - The coach's one-tap explanations are now told the longest you may run today on a day when Stride limits your training, so fewer of them suggest more and are then hidden. The reason is never sent. The coach's notes now name this limit, and so does the chat's, so Stride asks you to agree again. Until you do, the chat sends nothing, and there is no explanation on a day with a limit.
  - Digits in big and stacked numbers now have the same width, so times line up and a running clock no longer moves sideways.
- e3a5ace: A re-plan stops easing the first weeks once nothing is over the limit any more. The plans are the same, made faster (#1212).
- 182b3e8: Changing the race date or the running days close to the race no longer turns every day until the race into rest. Runs the new plan has no room for move to days you already had a run on: easy, and never longer than they were. "Re-plan now" in race week is no longer refused because of a run already done. Close to the race, asking for fewer running days now gives no more than that number. A weekday you take off is a rest day this week too, when the week still fits the limits without it. A race moved a few days later no longer leaves a healthy runner a week or more without a run when the days they had allow one. After a break, the days a changed plan keeps are held to what you ran lately. Faster paces that come some weeks after a break no longer take away the runs before the race.
- e3a5ace: Android: an answer that ends or eases a training limit, such as "Nothing hurts" or "I feel fine", now counts only once it is saved. Before, when it could not be saved, Stride showed the limit as gone until the app was closed, and then it was back. An answer that adds a limit still counts at once. When a saved pain answer can't be read, Today and the plan now also say when to call for help.
- 677d015: Without a race or time trial, the plan's paces only go up after at least 4 completed quality sessions at the current level (#1217). One session was enough before when it was the only one planned. The other rules stay, and the reason now says how many sessions are still missing. In the last 14 days before the race they no longer go up without a race or time trial that proves it.
- Updated dependencies [e3a5ace]
- Updated dependencies [e3a5ace]
- Updated dependencies [a0e87a9]
- Updated dependencies [8fea440]
- Updated dependencies [811f996]
- Updated dependencies [573e3b1]
- Updated dependencies [80f8154]
- Updated dependencies [e5bbcb5]
- Updated dependencies [da17122]
  - @stride/schemas@0.4.0

## 0.3.0

### Minor Changes

- 26f8430: Daniels training paces from VDOT (PLAN-001). Core `danielsPaces(vdot)` returns the E range, M, T, I and R paces (sec/km, sec/mile, sec/400 m) plus T 400/1000/mile, I 400/1000/1200/mile and R 200/300/400/600/800 splits, reproducing Daniels' Running Formula Table 5.2 (VDOT 30-85) and Table 5.3 (M below 30). Splits the book leaves blank for the bout limits are `null`; VDOT outside 20-85 is clamped and flagged `outOfTable`. Also exports `velocityAtVo2`, the inverse of `vo2FromVelocity`. `trainingSpeeds` is unchanged and now `@deprecated` in favour of `danielsPaces`. New `contracts/science-golden/daniels-paces.json` (not ported to Kotlin yet).
- 65d4706: Daniels adjustment tables (PLAN-002). Core `detrainingFactor(days, { crossTraining })` (Table 9.1, exact on every row) and `weightAdjustedVdot` (Figure 9.2), `returnToRunPlan(breakDays, preBreakWeeklyKm)` (Table 9.2 phases, per-day load fractions and weekly caps), `easyDaysAfterRace` / `easyDaysBeforeRace`, `altitudeRaceAdjustmentSec` (Table 6.1, bilinear, with `outsideSource` / `extrapolated` flags), `altitudeTrainingPaceAdjust`, and `normalizeVdotForConditions`, which returns a sea-level, neutral-weather VDOT next to the unchanged raw value. `danielsMarathonHeatFactor` (Table 6.2) is a test-only cross-check; the temperature + dew point model stays primary. New `contracts/science-golden/daniels-adjust.json`.
- f01c755: One authoritative current VDOT with provenance, and time trials (PLAN-003). Core `resolveCurrentVdot(input)` picks the current VDOT from races and time trials in a 112-day window (normalised for altitude and heat, highest wins; marathon goals prefer sources of at least 10 km), then the profile value, then the most recent expired source ("make a conservative estimate"), then the training-run estimate (`underestimate: true`), and applies the Daniels Table 9.1 break factor for the longest gap without training since the source. It returns `{ vdot, raw, source, sourceRef, ageDays, freshness, underestimate, adjustments, candidates, reasons }` with a rejection reason for every unused candidate. New durable `TimeTrial` record (`time-trials.json`), `stride time-trial add --distance <m> --time <m:ss> [--date] [--altitude] [--temp] [--dewpoint] [--note]`, and `POST /time-trials` / `GET /time-trials` (demo is read-only). Profile anchors, race recalibration, `fitnessSeed` and `predictRaces` are unchanged. New `contracts/science-golden/vdot-resolver.json` (not ported to Kotlin yet).
- e2f0fb9: Anchors and race recalibration follow the VDOT resolver (PLAN-004). One precedence rule everywhere: a threshold pace in the profile wins (source `user`, anchor VDOT = the VDOT that pace implies); otherwise threshold speed = `thresholdSpeedFromVdot` of the profile VDOT resolved through `resolveCurrentVdot` (source `profile`). New `resolveThresholdAnchor(profile)` returns `{ thresholdSpeedMps, vdot, source }`; `resolveThresholdSpeed` and `currentAnchorVdot` both read it, and new `vdotFromThresholdSpeed(speedMps)` is the inverse of `thresholdSpeedFromVdot`. `recalibrateAnchorsFromRaces(profile, races, asOfDate, dailyLoads?)` now applies the Daniels Table 9.1 break factor to the anchor and the race: a finished layoff can lower the anchor (`kind: 'break'`), one slower race never does; results add `kind`, `breakFactor` and `gapDays`, and `thresholdSpeedMps` has 4 decimals. Sync passes the durable daily loads and no longer fills a threshold pace from training when the athlete set a VDOT. `DEMO_PROFILE` VDOT is now 40.9 so it agrees with its 3.33 m/s threshold.
- c14ff97: Marathon realism (PLAN-005). New core `science/marathon.ts`: `individualRiegelExponent` (Blythe & Király 2016, shrunk toward 1.08), `vickersModel1` / `vickersModel2` (Vickers & Vertosick 2016, race + weekly mileage), `tandaMarathon` (Tanda 2011, suppressed outside its calibration range), `fusePredictions` (log-time inverse-variance fusion, correlation 0.5, 80% interval) and `marathonTrainingPaceSecPerKm` (for PLAN-024). `predictRaces` adds an additive `range` (median + 80% band) and `estimators[]` per distance, reads weekly volume from the daily-load series, never uses raw Riegel 1.06 for the marathon, and reports the marathon VDOT time only as the optimistic bound. `assessGoal` rates the goal against the fused median (thresholds unchanged). CLI `predict`, MCP `get_race_predictions` and the web predictions card show the range. New `contracts/science-golden/marathon.json` (not ported to Kotlin yet).
- 63d5c13: Goal time and custom distance on every plan surface (PLAN-025). `stride plan --goal-time <h:mm:ss> [--race custom --distance-m <m>]`, `POST /plan` body `goalTimeSec` / `customDistanceM`, and the MCP `generate_plan` args of the same names. Core `resolvePlanGoal` folds them into the stored goal, so a later call without them keeps the stored values (while the race stays the same) instead of dropping them; a custom race without a distance, a distance on a standard race and goal fields on a build plan are rejected (400 `{ error, requestId }` on the API). Every plan response gains an additive `goalAssessment` (`assessGoal`, plus `suggestedGoalSec` = the predicted time when the goal is unrealistic); the CLI prints it as a warning line. The plan itself does not use the goal time yet.
- f4b1408: Every plan surface now builds Daniels plans (PLAN-026). `stride plan`, `POST /plan`, `GET /plan.ics?demo=true`, MCP `generate_plan` and the web plan card (through the API) call `generatePlan`, which now runs `buildDanielsPlan`: Daniels phases (or the marathon 2Q programme), structured steps and the athlete's VDOT on every session, and `methodology: "daniels"`. The plan VDOT is the resolved current VDOT; week 1 is the last 4 weeks of running, never below 20 km a week (`PLAN_MIN_START_WEEKLY_KM`); the last 30 days of runs are the single-run spike baseline; the GOAL §7 CTL ramp cap is validated and repaired with the rest. The goal time now sets race-day pace and a marathon's goal VDOT. Availability is accepted everywhere: `--run-days <3-7>` and `--long-run-day <mon..sun|1-7>` on the CLI, and `preferences` (`runDaysPerWeek`, `longRunDay`, `qualityDays`, `unavailableDays`, `units`) on the API body and MCP args, merged over the stored preferences and saved with a race goal (not by MCP, which stays read-only). With an LLM, the structural proposal can only lend rationale to the Daniels sessions it agrees with. The legacy `buildPlanSkeleton` is deprecated for new callers but unchanged (Kotlin parity); plans saved before this still load, render and track progress. New golden `plan-inputs.json` (not ported to Kotlin yet).
- abc2cda: The coach narrates Daniels plans, and two read-only tools are appended (PLAN-027). With an LLM, the plan proposal and plan summary prompts now carry the Daniels facts after the cached system prompt (which is byte-identical): the phase I-IV names and purposes, each quality session's step text, the E/M/T/I/R paces at the plan's VDOT, each week's cap usage and the goal assessment. For a quality slot the model may pick one of the library ids code offers for it (`danielsSlotOffers`; the slot's own T/I/R family at the week's volume and VDOT, never in taper weeks or marathon plans, at most `SLOT_OFFER_MAX`); code rebuilds the chosen session at the slot's distance and re-validates the plan, so the model never sets a number. `LlmPlanDay` gains an optional `libraryId`. New coach/MCP tools, appended after the existing ones: `get_training_paces` (resolved VDOT, provenance and Daniels paces) and `get_plan_week` (one stored-plan week with steps, step text and cap usage; demo uses the deterministic demo Daniels plan). MCP now lists 13 tools. The no-key path and every demo output are unchanged.
- 3c5b4ec: Web plan redesign, "lanes and splits" (PLAN-043). New core `coach/plan-view.ts` (`planView`) gathers the PLAN-040 view models (season strip, workout glyphs, intensity vs caps, accessible summary) with per-day lanes: steps text, pace ranges, progress status and the today flag; `plan-view-data.ts` loads it for the demo season or the store. `GET /plan` gains additive `visuals` and `disclaimer` fields and a read-only `?demo=true` (the 12-week demo season); `POST /plan` gains `visuals`. The web "Training plan" card loads the saved plan on mount (an empty state invites generation), draws a season strip (phase bands, hollow planned and solid completed bars, quality letters, race and today lines) over the week table, then one week in detail with day lanes, caps bars and a leaned today marker, and adds goal time, run days and long-run day to the generate form.
- 24e233f: Pace ladder on web and CLI (PLAN-044). New schema `PacesView` and core `coach/paces.ts` (`pacesView`): the resolved current VDOT (PLAN-003) with its provenance in numbers and words, the five Daniels lanes from `paceLadder` (PLAN-040) with their names and per-400 m splits, and "why this pace?" links to `docs/science/daniels.md#paces` and `#vdot`. New read-only API `GET /paces?demo=true[&units=km|mi]`, `stride paces [--demo] [--json] [--miles]` (aligned table plus a provenance line), and a web "Paces" card (an accessible table with decorative lanes on one shared pace axis, E drawn as a range, a provenance plate with a stale/expired badge and a time-trial hint). `standardDistanceLabel` moved to `science/race.ts` (still exported from `@stride/core`).
- 4640f83: VDOT progression chart with a prediction band to race day (PLAN-045). New core `science/vdot-history.ts`: `vdotHistory` builds a step series that changes only on evidence (races, time trials, checkpoints, training breaks; each step is `resolveCurrentVdot` as of its day and carries its evidence), an 80% band from the fused goal-distance prediction that widens toward race day (`estimate: true`), and a shared VDOT / goal-time axis. `predictionRangeAt` exposes the fused range at any distance. New read-only API `GET /vdot?demo=true[&weeks=N]`, a web "VDOT progression" card (step line, evidence dots, band, dashed goal line, screen-reader tables), and `stride predict` prints the step history (`--json` adds `vdotHistory`). New `contracts/science-golden/vdot-history.json` (not ported to Kotlin yet).
- 4929f42: Capture race and highlight signals from Strava (RACE-010). `Activity` gains optional `stravaWorkoutType`, `isRaceFlagged`, `prCount`, `achievementCount`, `gearId` and `summaryPolyline`; the Strava mapper fills them from the summary payload it already fetches (no new scopes or endpoints), with `isRaceFlagged` true only for runs with `workout_type === 1`. Activities stored before this change still parse. On Android, Garmin's `eventType.typeKey` now maps to `Activity.isRaceFlagged` (Room schema v2).
- ec7e29c: Detect races (RACE-011). Core `detectRace(activity, context)` is a pure, weighted scorer (source race flag, name keywords, standard distance ±2%, VDOT vs the rolling 56-day best, HR/pace intensity for the duration, stop gap, weekend-morning start) returning `{ score, isRace, reasons }`; `isRace` at score ≥ 0.5. New `RaceResult`/`RaceOverride` schemas. Sync now persists race results durably in `race-results.json` (they outlive the 7-day raw activity prune), user verdicts set with `store.setRaceOverride(id, 'confirmed' | 'rejected')` live in `race-overrides.json` and always win, and a recent race whose VDOT beats the current anchor recalibrates `vdot`/`thresholdSpeedMps`. The demo history gains a Saturday parkrun 5k and a half marathon (replacing one Sunday long run), which changes demo PMC/plan numbers and the science goldens.
- e54f171: Races everywhere (RACE-012). CLI `stride races [--demo] [--all] [--json]` lists detected races (newest first) with score and reasons, and `stride races confirm|reject <id>` stores a verdict (in memory only with `--demo`). API `GET /races` (`?demo=true` is read-only) returns `{ races, candidates, demo }`, and `PATCH /races/:id {"override":"confirmed"|"rejected"}` stores a verdict (`demo: true` applies it in memory and returns `saved: false`); an unknown id is a 404 `{ error, requestId }`. The MCP server and the coach toolset gain a read-only `get_races` tool, appended last so the existing tool order is unchanged (MCP now lists 9 tools); it returns derived numbers only (no activity names or free text). The web dashboard has a Races card: a timeline with distance badges, finish time, VDOT, medal art, the "why we think this was a race" reasons in a disclosure, confirm/reject buttons (disabled and explained in demo) and a "View on Strava" link for Strava races. Core adds `loadRaceList`, `toRaceList`, `demoRaceResults`, `coachRaceFacts`, `standardDistanceLabel` and `formatFinishTime`.
- 22b3086: Personal records per standard distance (400 m to marathon) with PR history: core `bestEfforts` two-pointer over streams, durable per-activity segment efforts stored at sync, whole-race times from race results (rejected races excluded), `stride prs`, `GET /prs`, MCP `get_personal_records` and a web Personal records card with medal art and a "new PR" highlight.
- 9bab4ee: Race predictions (RACE-014). Core `predictRaces(context)` estimates 5k/10k/half/marathon times from the most recent race result (not rejected, within 120 days), falling back to the VDOT/threshold anchors, with a Daniels VDOT time and a Riegel (exponent 1.06) cross-check per distance, the source effort, a 0-1 confidence (source age, distance gap, confirmed/auto/anchor) and `estimate: true`; with no usable data it returns an explicit `reason` instead of numbers. `assessGoal(goal, predictions)` rates the stored goal time realistic (needs at most +2% VDOT) / stretch (at most +6%) / unrealistic, with the gap in seconds and the required VDOT. New surfaces: `stride predict [--demo] [--json]`, `GET /predictions` (`?demo=true`), the MCP tool `get_race_predictions` (appended; 9 tools) and a web "Race predictions" card with an accessible goal gauge. New `contracts/science-golden/predictions.json`.
- b7dec4e: Race-day pacing plan (RACE-015). Core `pacingPlan({ distanceM, targetSec, strategy, profile?, tempC?, dewPointC? })` returns per-km and per-mile target splits that sum exactly to the target: `even` (same effort) or `negative` (pace factor from +1.5% to -1.5% across the race). An optional course profile (distance/elevation points, e.g. from `parseGpxProfile`) adjusts each 100 m step by `gradeAdjustFactor` (grades clamped to ±15%), so climbs get slower targets and descents faster with the same total; optional race-day temperature and dew point slow the whole target via the RACE-022 heat table (no splits above it). `raceDayReadiness(plan, pmc)` carries the PMC through the plan's remaining `targetTss` and checks race-morning TSB against the +5..+25 taper window. New surfaces: `stride pace-plan [--demo] [--strategy even|negative] [--gpx file] [--target M:SS] [--temp/--dewpoint] [--miles] [--json]`, read-only `POST /pace-plan`, and a web "Race-day pacing" card with strategy/unit toggles, a GPX upload (parsed and resampled in the browser by core) and a printable wristband. New `contracts/science-golden/pacing.json`.
- b772d10: Training calendar heatmap and streaks (RACE-020). Core `calendarHeatmap(dailyLoads, { weeks, throughDate })` builds a Monday-first weeks x 7 grid (default 53 weeks, at most 106) from the durable daily-load series, so it outlives the 7-day activity cache. Each active day gets a load level 1-4 from the window's load quartiles (R-7 percentiles 25/50/75; upper edges inclusive), rest days are 0 and days after the reference day are `future`. The grid also carries month labels and totals. `streaks(dailyLoads, asOf)` returns the current and longest run-day streaks and active-week (Monday-start) streaks. A day without a run yet does not break a streak until it is over. New `GET /calendar` (`?demo=true`, `weeks=1..106`), a web "Training calendar" card (streak tiles, a GitHub-style heatmap with month labels, a tooltip per day, arrow-key navigation and an sr-only summary), the Android Fitness screen's calendar card (26 weeks), the Kotlin port and `contracts/science-golden/calendar.json`.
- a3af27f: Shoe mileage tracking with retire-soon warnings (RACE-021). A new `Shoe` schema and a durable shoe ledger (`shoes.json`) are updated at every sync: the shoe list (name, primary, retired, Strava's own total) is refreshed best-effort from the `/athlete` response, and each retained run is counted into its shoe by `gearId`, keyed by activity id so a re-synced activity never double-counts and runs survive the 7-day raw prune. Strava's total wins when present; the ledger is the fallback. Shoes Strava no longer lists are dropped, and activities removed by reconciliation are un-counted. Each shoe has a retire limit (default 700 km) with `warn` at 90% or more and `retire` at 100% or more. New surfaces: `stride shoes [--demo] [--set-limit <id> <km>] [--json]`, `GET /shoes` (`?demo=true`) and `PATCH /shoes/:id` (demo is read-only), and a web Shoes card with shoe art, accessible progress bars and "View on Strava" links. Demo mode has two shoes, one near retirement.
- e8a8108: Heat-adjusted target paces (RACE-022). Core `heatAdjustmentPct(tempC, dewPointC)` and `heatAdjustPace(pace, tempC, dewPointC)` use the temperature + dew point (°F sum) table: 0% at or below 100 °F, interpolated through the band edges up to 10% at 180 °F, and `notRecommended` (no pace) above 180 °F. Inputs are validated (dew point not above the temperature). `applyHeatToWorkout` slows the next workout's target pace and records the % applied; when it is too hot a hard or long session becomes a short easy run by effort, backed by a new `validateNextWorkoutHeat` guardrail, and the safety layer raises a heat warning. New surfaces: `stride next --temp <c> --dewpoint <c>`, `temp`/`dewpoint` on `GET /next`, and temperature and dew point fields in the web check-in (never stored). The coach sees only the computed numbers. New `contracts/science-golden/heat.json`.
- a604cee: Resting heart rate trend and readiness (RACE-023). A new `WellnessDay` morning check-in (resting HR, optional HRV and sleep) is stored durably in `wellness.json`. Core `restingHrTrend` compares the 7-day window with a 30-day baseline and flags `elevated` (more than 5 bpm or 2 SD above it); `readiness` combines that flag with TSB and ACWR into a 0-100 score with reasons (neutral 50 when there is not enough data). Low readiness never yields a hard or long session from `proposeNextWorkout`, backed by a new `validateNextWorkout` guardrail. New surfaces: `GET`/`POST /wellness` (demo is read-only), `rhr` on `GET /next`, `stride wellness add` and `stride next --rhr`, a resting-HR field in the web check-in and a Readiness card with an RHR sparkline. The coach and MCP's `get_next_workout_inputs` see only the computed readiness and its reasons, never the raw series.

### Patch Changes

- d689f55: Add structured workout steps to sessions (PLAN-010). `WorkoutSuggestion` gains optional `steps` (leaf steps with a `StepIntensity` and a one-level repeat block), `vdot`, `thresholdSpeedMps`, `libraryId` and `source`; legacy plans parse unchanged and no existing enum changed. Core adds `flattenSteps`, `sessionTotals`, `describeSteps` (Daniels notation, km or miles), `danielsPoints` (DRF4 Figure 4.5) and `withSteps`. `thresholdFromSession` now prefers an explicit `thresholdSpeedMps`/`vdot`, and repair, readiness and heat swaps carry those anchors; heat on a structured session slows each step's pace band and keeps the targets equal to the step totals. New golden: `contracts/science-golden/steps.json`.
- 1b9a501: Add a deterministic Daniels workout library (PLAN-011). `packages/core/src/coach/workouts.ts` exports `DANIELS_WORKOUTS` (74 entries from DRF4 Tables 4.1-4.4 plus combination sessions and strides, each with a weekly-km bracket and a table citation), `danielsWorkout(id, { vdot, weeklyKm, units })`, which returns a `WorkoutSuggestion` with structured `steps` paced from `danielsPaces`, `libraryId`, `source`, `vdot` and `thresholdSpeedMps`, and `workoutsFor(family, weeklyKm, { vdot })`. Rep-count ranges resolve against the bracket midpoint; I distance reps over the 5 min bout limit switch to time ("H") reps, and sessions with R reps over the 2 min limit are not offered. New golden: `contracts/science-golden/workouts.json`.
- 5d21833: Enforce Daniels' per-session intensity caps in the plan guardrail (PLAN-012, DRF4 ch. 4). On sessions with structured `steps`, `validatePlan` now checks M (min(29 km, 20% of the week, 30% under 64 km) and 110 min), T (10% of the week, or a steady 20 min / 30 min of cruise intervals, never over 24 km), I (min(10 km, 8%), H counting 5 min as 1 mile; bouts up to 5 min and recoveries no longer than the bout, +10%), R (min(8 km, 5%); bouts up to 2 min, recovery at least 2 x the bout or the same distance), I and R in one session at half their caps, at most two I sessions a week, and warns on E runs under 30 min. `methodology: "daniels"` plans also cap the long run at 30% of the week under 64 km, else 25%, and 150 min. Each rule has a stable code (`daniels.t_cap`, `daniels.i_bout`, `daniels.long_cap`, ...). `repairPlan` trims the work (fewer reps first, then shorter reps, never pace) and moves a capped long run's excess onto the week's easy runs. Legacy plans (no steps, no methodology) validate and repair unchanged; `guardrail.json` is byte-identical. New cases in `contracts/science-golden/daniels-guardrail.json`.
- 126af0c: Add evidence-based load guardrails for Daniels plans (PLAN-013). `TrainingPlan` gains optional `methodology: "daniels"`, `PlanWeek` optional `allowBackToBackQ`, and `GuardrailViolation` optional `evidence` (`strong` | `moderate` | `weak`); legacy plans parse and validate unchanged. For `methodology: "daniels"` plans, `validatePlan`/`repairPlan` add a single-run spike rule (a run may be at most 10% longer than the longest run of the previous 30 days, or +1 km, counting `ctx.recentRuns` and the plan's own runs; repaired by capping the run; Frandsen 2025), hard-day spacing (48 h between I/R sessions, no back-to-back Q days except Daniels' race-week I-then-T pattern, no long run the day after a quality session; repaired by downgrading to easy; Stanley 2013), and weak-evidence warnings for two-week volume, deload cadence and Z1 time share. Every number sits in `LOAD_GUARDRAIL_POLICY` with its evidence rating. ACWR is not used to fail or repair a plan. New golden: `contracts/science-golden/daniels-guardrail.json`.
- 9f42684: Add the Daniels season skeleton (PLAN-020): `allocateDanielsPhases` splits a season into phases I–IV from DRF4 Figure 10.2 (with the skip-phase-I, start-at-III and after-a-break rules), `danielsToPlanPhase` maps them onto the existing plan phases, and `progressWeeklyKm` holds weekly distance for 3 (or 4) weeks before stepping it by min(16 km, 1.6 km per run), never above the runner's peak and with phase II capped at phase I's level + 16 km. `PlanWeek` gains an optional `danielsPhase`; stored plans are unchanged. New `contracts/science-golden/season.json`.
- f194d8f: Add athlete availability and Daniels week templates (PLAN-021). `PlanPreferences` (run days 3–7, long-run day, preferred quality days, unavailable days, units) is stored, optionally, on the goal; goals saved before it load with the defaults (5 days, Sunday long run, km), and `resolvePlanGoal` keeps it when a plan request rebuilds the goal. `weekTemplate(prefs, danielsPhase, distance)` places the long run, Q1–Q3, E and E+strides days and rest: 1 Q for <= 3 runs, 2 for 4–6, 3 for 7 (2 for a marathon), never two Q days in a row nor a Q the day before the long run, one rest day every week, strides on two E days from phase I week 4. Preferences that cannot all be met relax in a fixed order (rest > strides > Q3 > Q2) and come back as `warnings`. New store helpers `loadPlanPreferences` / `savePlanPreferences`.
- 3f0cf5f: Add a distance-specific progressive taper and the Daniels race week (PLAN-022). `packages/core/src/coach/taper.ts` exports `taperLengthDays(distance, blockWeeks)` (5k 7, 10k 10, half 14 days; marathon 21 after a block of 12+ weeks, else 14; never over 21), `raceWeek(distance, importance)` (DRF4 ch. 13, 15 and 16 days-out tables; the last Q 3–5 days out with 2, or 3 before a goal race, easy days after it) and `applyTaper(weeks, { distance, blockWeeks })`. The taper cuts volume against the mean of the last two non-deload weeks (3 weeks −25/−45/−60%, 2 weeks −40/−60%, 1 week −50%; Bosquet 2007), steps down every week, keeps quality paces while cutting their work 40–60%, shortens rather than removes runs, and puts the goal race on race day at goal or VDOT-predicted pace. Every taper week is held to the Daniels per-session and long-run caps (`trimSessionToCaps`, `danielsVolumeCaps`). `guardrail-taper.ts` adds `validateTaper` / `validateDanielsTaper` (mean cut 30–70%, at most 21 days, strictly decreasing weeks), a standalone check for `methodology: "daniels"` plans; `validatePlan` and legacy plans are unchanged. New golden: `contracts/science-golden/taper.json`.
- c485e5c: Add the Daniels season builder for 5k, 10k and half marathon (PLAN-023). `packages/core/src/coach/daniels-plan.ts` exports `buildDanielsPlan(params)`, which wires together the PLAN issues already on main: Daniels phases (`allocateDanielsPhases`), hold-then-step weekly km from the athlete's current level (`progressWeeklyKm`, phase II capped by `phaseIICapKm`), week templates from the athlete's preferences (`weekTemplate`; 7 asked run days give 6 runs and a rest day, and two quality days are never back to back), Q slots filled from the workout library by phase emphasis (phase II R first with some T, every third week H and M; phase III I first, alternating T and M; phase IV T first with R and I), the half-marathon 2-week rotation (long run or M run, then T and R or I; long run at most 24 km), and the PLAN-022 taper and race week (`applyTaper`). Every run is sized distance-first under Daniels' caps, the single-run spike limit (seeded with the 30-day longest run) and the legacy guardrail's long-run share. Every session carries `vdot` and `thresholdSpeedMps`; every week has `danielsPhase`, `targetDistanceKm` and a deterministic `focus`. The plan is validated with the new `validateDanielsPlan` (`validatePlan` plus `validateDanielsTaper`, which stays out of `validatePlan` because `repairPlan` has no taper repair) and repaired with `repairPlan` when needed; the builder throws when it cannot validate. `kind: 'build'` gives phases I and II then a lighter "III-lite", with no taper and no race. New goldens: `contracts/science-golden/daniels-plan.json` and `week-template.json` (not ported to Kotlin yet); the Kotlin-pinned goldens are unchanged.
- c124126: Marathon plans in the Daniels builder (PLAN-024). `buildDanielsPlan` no longer refuses a marathon-length goal: it runs Daniels' 2Q programme (DRF4 ch. 16, Table 16.3) from the new `packages/core/src/coach/marathon-plan.ts`. A plan takes the last N weeks of the 18-week template, after 3 weeks of easy base when the runner lacks 6 weeks of running. Q1 sits in the long-run slot and rotates M run, T-L-T, long run; Q2 sits mid-week and rotates T, I+R, T. Weekly distance is 80-100% of the peak and never above the hold-then-step level. Training VDOT is min(current, goal − 2), then +1 and +1 by thirds, never above the current VDOT. Under 80 km a week M pace is the Vickers-aware training pace when a recent race is given. The long run aims for 32 km and is never over 35 km or 150 min (Fokkema et al. 2020), with Daniels' share cap and the spike rule still binding; only the latest 3 long-run weeks (2-5 with `longRuns30k`) may reach 30 km, the last 3-4 weeks out. The result's new `marathon` field reports the training VDOT and M pace per week, the 30 km runs, a readiness warning when the final 10 weeks' longest run is under 25 km, the volume tier, goal realism and the 14 easy days after the race. No schema changes; the Kotlin-pinned goldens are unchanged and `daniels-plan.json` gains a marathon case.
- 1b665ce: Daniels plans pace easy, recovery and long runs from the E range (PLAN-028). They used the legacy planner's intensity ratios (easy 0.75, long 0.72 of threshold speed), which put both targets slower than Daniels' E range, so the plan contradicted its own pace ladder. They now run at the slow end of `danielsPaces(vdot).easy` (`E_RUN_PACE_POINT`, an engineering default listed in `docs/science/daniels.md`). The minutes for a given distance, and so planned TSS, come down a little. Guardrail repairs, taper and race-week runs that re-derive an easy or long run keep the E pace. Legacy plans and the legacy planner are unchanged. Ported to the Android `core:science` engine in the same change (`ENGINE_VERSION` 5).
- fd40df0: A race week's planned distance now counts the race the same way everywhere (PLAN-029). Before, a Daniels race week's `targetDistanceKm` left the race out unless a guardrail repair had re-totalled the plan, so the same plan could report two different race-week totals. One function, `weekDistanceM`, now totals every week (builder, taper, `repairPlan`, re-plan, legacy planner): every run, the race included. The taper's cuts still measure training volume without the race (`weekVolumeKm`). The Android port follows, and `Science.ENGINE_VERSION` goes to 6.
- be1d6eb: Track plan progress (PLAN-030). Core adds the pure matcher `matchPlan` / `matchActivityToSession` in `coach/matching.ts` (ENGINE-006's spec: same local date ±1 day, closest distance/duration, intensity from steps or the zone distribution; `completed` ≥ 80% at the planned intensity, `partial` 40-80% or a lower intensity, `missed` once the day ends, `skipped` by the user; re-ingesting never double-counts). `stride sync` stores `plan-progress.json` so matches outlive the 7-day Strava prune, and user overrides always win. New schemas `PlanProgress`, `PlanProgressEntry`, `PlanProgressOverride`, `PlanProgressSummary`, `PlanSessionStatus` and `PlanProgressAction` (additive; no stored-plan enum changed). New surfaces: `stride plan progress` and `stride plan mark <date> done|skipped|unlink`, `GET /plan/progress` and `PATCH /plan/progress/:key` (writes unless `demo`), and an additive `progress` summary on `GET /plan`. New golden: `contracts/science-golden/matching.json`.
- 5a3f3d5: Re-plan the remaining weeks while keeping completed history (PLAN-031). Core adds `replan(plan, progress, { asOf, reason, profile, runs, currentVdot, athleteContext })` in `coach/replan.ts`: every day before `asOf` and every day with a completed or partial session stays byte for byte (so its progress entries stay valid); the rest is rebuilt with `buildDanielsPlan` from the resolved current VDOT, the actual weekly km and the real 30-day runs, over the weeks left to the same race day. The joined plan passes `validatePlan` against the real runs, the rebuilt season passes `validateDanielsPlan` (taper included), and the spike rule and seeded CTL ramp are checked with missed sessions counted as rest. `TrainingPlan` gains optional `revision`, `replannedFrom` and `replanReason` (additive). New surfaces: `stride plan --replan [--reason]` / `--undo-replan`, `POST /plan/replan` (writes unless `demo`, 422 on guardrail failure) and `POST /plan/replan/undo`; the previous revision is kept as `plan.prev.json`.
- 97717e3: Missed days, illness, breaks and low readiness defer or reduce the plan, never add load (PLAN-033). Core adds `coach/disruptions.ts`: `detectGap` (the break being returned from, by band), `adaptForGap` (1-2 days carry on and may move one missed Q 48 h on; 3-6 days resume at 80%, E only for 2 days; 7+ days re-plan through `replan` at VDOT x the DRF4 Table 9.1 factor and hold the return to the Table 9.2 loads, widen predictions 4%, offer a slower goal from 14 days and recommend moving a race under 8 weeks away from 28), `adaptForIllness` (the safety layer first: a cardiac red flag halts with no plan; then the neck check) and `applyReadinessToPlan` (low readiness swaps a Q for E and defers it at most twice, then deloads; suspended in the taper). `replan` gains an optional `gap` option, and `classifyIllness` joins the safety layer (with disproportionate breathlessness as a STOP). `stride next` and `GET /next` show today's planned session after these rules as `planToday` (read-only).
- f65ff23: Add plan visual data for the "Lanes and splits" plan views (PLAN-040), in `coach/plan-visuals.ts`. `workoutGlyph(steps)` draws a session's shape as an SVG path: width is time, height one of six fixed levels (jog/walk, E, M, T, I, R), with `null` when there are no steps. `seasonStrip(plan, progress, asOf)` gives each week's Daniels phase, planned and completed km, quality letters, today and race-week flags, plus phase bands. `weekIntensityVsCaps(week)` sets each zone's km and share against Daniels' per-session caps, using the guardrail's own cap functions (new export `sessionEffectiveCaps`). `paceLadder(vdot, units)` places the five Daniels paces per km or mile and per 400 m on one shared axis. `planA11ySummary(plan, progress, asOf)` returns the computed accessible sentence. New golden file `contracts/science-golden/plan-visuals.json` (not ported to Kotlin yet); the Kotlin-pinned goldens are unchanged.
- 16a57b6: Rich plan output and structured calendar events (PLAN-046). `stride plan` now prints a header plate (race, dates, goal time, VDOT and where it came from), the accessible plan summary, a Unicode season strip (planned vs done bars, phase labels I-IV, quality letters, this week and race week), the pace ladder, and per week one row per day with a block-character glyph of the session's shape, its zone letter, title, totals, Daniels step text and pace ranges. New `--week <n>` (one week) and `--miles` (miles in the print-out and the calendar) flags; `--json` is unchanged. The `.ics` export (`stride plan --ics`, `GET /plan.ics`, the web download) lists each step with its pace range, the VDOT and the "why this pace?" link in the event description, and puts the total distance in the title, with the same escaping, folding and stable UIDs. The text formatting lives in core (`coach/plan-text.ts`, golden-pinned in `contracts/science-golden/plan-text.json`) so the Android export can mirror it. Plans saved by the legacy planner still print and export.
- 41e9c09: Move the web charts to Recharts (RACE-003). The PMC now draws fitness (CTL) as a filled area and fatigue (ATL) as a dashed line, with form (TSB) on its own panel over shaded fresh / optimal / overreaching bands. It has month-day axes, gridlines, a hover and arrow-key tooltip showing all three values, and a 6 weeks / 3 months / 6 months / 1 year range selector. Two new cards show weekly volume (distance or time) and time in HR zones for the analysed activity, with an 80/20 split marker. Core adds `FORM_BANDS`/`classifyForm`, `weeklyVolume` and `hrZoneBreakdown`. `GET /pmc` now returns `formBands` and `weeklyVolume`, and `GET /analyze/:id` returns `hrZones`. The charts use the brand chart tokens in both themes, respect reduced motion, keep their screen-reader data tables, and are code-split so Recharts loads in its own chunk.
- 72ed17e: Show each run's route on a map (RACE-006). Core adds `decodePolyline`/`encodePolyline` (Google encoded polylines), `routeBounds`, `routeFromPolyline` and `projectRoute`, plus a deterministic `demoRoutePolyline()`. `GET /analyze/:id` now returns `route` (points, bounds, start and finish, or `null` when the activity has no GPS route) and `activity` (`id`, `name`, `source`). The web "Latest analysis" card draws the route with MapLibre GL on the keyless OpenFreeMap style (dark on Night track, positron on light) with start and finish markers and an always-visible OpenStreetMap credit. MapLibre is code-split into its own chunk. Offline, or when the style, tiles or WebGL fail, the route is drawn as an SVG on a plain background. A run without a route shows no map. On Android, the activity detail can draw a route offline on a plain Canvas (Kotlin port of the polyline maths). It stays hidden until Garmin GPS ingestion lands.
- eb9c240: Export the training plan to calendars as `.ics` (RACE-025): core `planToIcs` renders an RFC 5545 calendar (one all-day event per session, stable UIDs, CRLF, 75-octet folding, `DTSTAMP` from the injected clock), surfaced as `stride plan --ics <file>`, `GET /plan.ics` (`?demo=true` read-only), and an "Add to calendar" download on the web plan card.
- Updated dependencies [f01c755]
- Updated dependencies [d689f55]
- Updated dependencies [126af0c]
- Updated dependencies [9f42684]
- Updated dependencies [f194d8f]
- Updated dependencies [abc2cda]
- Updated dependencies [be1d6eb]
- Updated dependencies [5a3f3d5]
- Updated dependencies [24e233f]
- Updated dependencies [4929f42]
- Updated dependencies [ec7e29c]
- Updated dependencies [e54f171]
- Updated dependencies [22b3086]
- Updated dependencies [a3af27f]
- Updated dependencies [e8a8108]
- Updated dependencies [a604cee]
  - @stride/schemas@0.3.0

## 0.2.18

### Patch Changes

- 7b33907: Dependency maintenance: @anthropic-ai/sdk 1.14.0, hono 4.13.23, @hono/node-server 2.1.11, @tanstack/react-query 5.108.4, @clack/prompts 1.9.0, @testing-library/jest-dom 8.0.0, vitest 5.1.2, turbo 2.11.13, lint-staged 17.6.2.
- @stride/schemas@0.2.18

## 0.2.17

### Patch Changes

- f23763d: Dependency maintenance: vitest and @vitest/coverage-v8 5.1.0, @vitejs/plugin-react 6.2.1, @types/node 26.6.6, @hono/node-server 2.1.6; setup-gradle pinned to the v6.4.1 commit.
- f0a31e2: Dependency maintenance: @anthropic-ai/sdk 1.10.0, hono 4.13.17, commander 15.1.0, dotenv 18.0.10, @tanstack/react-query 5.107.1, vite 8.3.6, @vitejs/plugin-react 6.3.0, @playwright/test 1.65, @biomejs/biome 2.6.8.
- abeec57: Android: optional Garmin wellness endpoints no longer abort a sync, and a sync that stops partway still computes fitness metrics for the runs it imported.
- abeec57: Android: fix Garmin key connect failing with HTTP 406 by sending `Accept: */*` on the token exchange, and send a User-Agent on every Garmin request.
- e13e1f5: Android: Fitness fills in as soon as runs import, recomputing load after each Garmin sync window instead of only after the whole first sync (MVP-024).
- 75065cc: Plans now start from your last 4 weeks of training (MVP-025). A new `fitnessSeed` summarizes recent running (weekly minutes, longest run, recent VDOT, run count); `buildPlanSkeleton` takes it as an optional `seed` that sets week-1 volume, the first long run and paces, then grows at most 10% per loading week within the guardrails. `generatePlan` seeds from the coach context and returns the seed alongside the plan. The Android engine mirrors it, pinned by new science goldens.
- b0d99cd: Add a no-race "build my fitness" plan mode (MVP-026). `buildPlanSkeleton` and `generatePlan` take `kind: 'build'` for a 4-16 week block of base then build phases with a recovery week every 4th week and no peak, taper or race session, seeded from your last 4 weeks of training when available. The API (`POST /plan {kind: 'build', weeks}`), CLI (`stride plan --build --weeks N`), MCP `generate_plan` (`kind`) and the web plan card (Race | Build fitness toggle) can all create one, and the Android Plan tab offers the same toggle. Golden cases pin build-plan output in both engines.
- @stride/schemas@0.2.17

## 0.2.16

### Patch Changes

- a3a80b9: Android: settle and serialise sync, survive Keystore/DataStore corruption and hostile Garmin/FIT input, date runs by where they happened, harden coroutines, and refresh screens at midnight.
- 9121c6d: Android: tests for Settings, profile edit, sync scheduling and migrations with per-module coverage floors, offline Maestro flows and a PR emulator smoke job, the minified release built and checked on every PR, and backup turned off so the unencrypted database stays on the device (ADR 0011).
- 8c3aef4: Android: recoverable error states and a persisted last sync failure, onboarding that survives process death, localisable strings and locale-aware dates, TalkBack fixes with accessibility and font-scale/RTL screenshot checks, lazier startup and settled insights, a splash screen and a readable "model unavailable" coach error.
- a830b7e: API rate limits can be raised with STRIDE_API_LLM_RATE_LIMIT / STRIDE_API_SYNC_RATE_LIMIT, which the web e2e suite uses so it is not throttled.
- 7151987: Document that web e2e runs against the real API and needs ports 8720/5173 free.
- 2c5898e: Audit E1: complete PAR-Q screening, as-of-correct dates/PMC/ACWR, race-aligned plans that are never saved invalid, hardened guardrail and safety keywords, lock heartbeat, non-zero CLI exit codes, wall-clock-free demo, and fail-fast config.
- 2f03757: Close TypeScript test gaps (API routes and error mapping, planner property tests, core helpers, MCP live mode, factory gh client) and enforce per-package Vitest coverage thresholds in CI; the API now returns a 400 envelope for malformed JSON and a 404 envelope for unknown routes.
- 5dc2ba6: Close silent gate gaps (lint `.mjs`, typecheck scripts and web e2e, no `passWithNoTests`), cache Turbo in CI, replace the retired `pnpm audit` with osv-scanner, and document e2e and `POST /plan` side effects in AGENTS.md.
- 2e2f2cb: Harden the local API: loopback bind by default with an optional bearer token, Host allowlist, JSON-only writes, secure headers, body and rate limits, generic 5xx bodies, validated request ids, bounded notes, and a `stride connect` warning for missing Strava scopes.
- a830b7e: Web dashboard: show safety flags and the disclaimer, surface real API errors, fix accessibility, and run Playwright with axe against the real API.
- @stride/schemas@0.2.16

## 0.2.15

### Patch Changes

- Dependency maintenance: `@anthropic-ai/sdk` 0.133.0 → 1.3.0, `hono` 4.13.14, `@hono/node-server` 2.1.5, `@modelcontextprotocol/sdk` 1.32.2, `react`/`react-dom` 19.3.1, `@tanstack/react-query` 5.104.5, `dotenv` 18.0.9; dev tooling (`tsup` 9, `biome` 2.6.3, `vitest` 5.0.5, `turbo` 2.11.10, `vite` 8.3.5, `happy-dom` 21.0.4, commitlint 21.2.4); `github/codeql-action` 4.39.1. Added overrides for `launch-editor` and `body-parser` to clear high-severity advisories.
- Updated dependencies
  - @stride/schemas@0.2.15

## 0.2.14

### Patch Changes

- Batch dependency updates: `@anthropic-ai/sdk` 0.133.0, `zod` 4.6.6, `dotenv` 18.0.7, `@tanstack/react-query` 5.104.2, `@playwright/test` 1.64.0, `@vitejs/plugin-react` 6.1.2, `happy-dom` 21.0.1, `vite` 8.3.4, `@types/node` 26.6.5. CI: `actions/upload-artifact` 7.0.2, `actions/setup-node` 7.1.0, `ossf/scorecard-action` 2.5.0, `github/codeql-action` 4.38.3.
- Updated dependencies
  - @stride/schemas@0.2.14

## 0.2.13

### Patch Changes

- 5666b80: Batch dependency updates, including security fixes: `@modelcontextprotocol/sdk` 1.32.0 (GHSA-6qxp-vccf-f47h), `proxy-addr` 2.0.8, `shell-quote` 1.11.0, `source-map-js` 1.2.2.
- Updated dependencies [5666b80]
  - @stride/schemas@0.2.13

## 0.2.12

### Patch Changes

- 76e4088: Dependency maintenance batch: @anthropic-ai/sdk 0.128.0, @modelcontextprotocol/sdk 1.30.1, vite 8.3.1, vitest + @vitest/coverage-v8 5.0.2, turbo 2.11.5, lint-staged 17.6.0, github/codeql-action 4.38.2, and esbuild 0.27.7 -> 0.28.2 via override (Dependabot alert #1).
- Updated dependencies [76e4088]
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
  - @stride/schemas@0.2.7

## 0.2.6

### Patch Changes

- ecfc597: Patch the `qs` transitive dependency to 6.16.0, clearing two moderate advisories
  (GHSA-4mjr-xmp4-gh2g denial of service via attacker-controlled `isBuffer`, and
  GHSA-x5fp-wj9c-mxmx array-limit bypass via bracket-key comma parsing). `qs` is
  reached through `express`/`body-parser` under `@modelcontextprotocol/sdk`, so it
  was in the runtime tree.
- Updated dependencies [ecfc597]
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
  - @stride/schemas@0.2.3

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
  - @stride/schemas@0.2.1

## 0.2.0

### Minor Changes

- 1b5a68b: Durable daily-load persistence, incremental Strava sync, and rate limiting.

  Persist a derived per-day training-load series (`daily-loads.json`) forever as the
  single source of truth for the PMC/ACWR (GOAL.md §7), while raw Strava activities
  keep expiring at the 7-day cache limit (§4). Add a new `SyncState` (`meta.json`)
  schema, atomic + mutex-guarded store writes, a cross-process advisory sync lock,
  and `~`/`$HOME`/`%USERPROFILE%` expansion for `STRIDE_DATA_DIR`. Rewrite
  `syncStrava` with incremental/backfill/rebuild modes, migration seeding, deletion
  reconciliation, and a rate-limit-aware Strava client (proactive throttling,
  429 retry with `Retry-After`, graceful partial-result degradation). The read path
  (coach context, API `/pmc` + analyze/next/plan, MCP tools, CLI) now reads the
  durable series for live data, so fitness/fatigue survives the 7-day raw prune.

- 671fa6c: Modernize the Claude coach and enforce the safety layer.

  - Real proposal→repair→reject plan loop (Option A): when an LLM is present, `generatePlan` asks Claude for a STRUCTURAL plan via structured outputs (`messages.parse` + `zodOutputFormat`, new `LlmPlanProposal` schema — phases and per-day type/emphasis/rationale, no numbers), then deterministically materializes each session with `makeSession` and runs the hardened `validatePlan`→`repairPlan`→re-validate loop. Valid → return; repaired-to-valid → return (`repaired: true`); unrepairable/refused/empty → reject and fall back to the always-valid skeleton. The no-key path is untouched, so golden snapshots stay byte-identical.
  - Anthropic layer redesign: the `CoachLLM` seam now returns rich results (`CompleteResult`/`ParseResult`/`ClassifyResult`), with prompt caching (`cache_control` ephemeral on an expanded frozen persona), streaming for interactive paths, structured outputs for plans, adaptive thinking + per-tier `effort` (plan/opus=high, chat/sonnet=medium, classify/haiku=none), a tool runner over the shared toolset, refusal/truncation handling (discard model output → deterministic fallback), and usage/`request_id` audit logging (`coach/llm-log.ts`).
  - Shared read-only toolset (`coach/tools.ts`): a `CoachDataProvider` interface plus the five §8 fact tools, reused by both the coach tool runner and the MCP server so MCP and the coach expose byte-identical facts. MCP is now a thin adapter over the core toolset (adds `get_next_workout_inputs` and `get_plan_context`), emits the disclaimer, and accepts a `note` input.
  - Safety enforcement: a `disclaimer` is attached to every coach output (including the offline path); `analyzeWorkout` halts on a `stop` red flag (skips the LLM) like `suggestNextWorkout`; a `note` free-text param is threaded into `detectRedFlags` so `STOP_KEYWORDS` fire; a PAR-Q screening helper is exported; and an optional Haiku `classify` second pass augments WARNING-level flags on free text while keyword rules stay authoritative for `stop`.

### Patch Changes

- 71d11c3: Resolve 10 bugs found by the adversarial bug-hunt sweep.

  HIGH:

  - Sync: a rate-limit-truncated `rebuild` no longer wholesale-replaces (and wipes)
    the durable daily-load series — it only replaces wholesale when the fetch
    actually completed, otherwise it falls back to the safe merge that preserves
    existing PMC history.
  - Sync: an incremental sync no longer advances the `lastSyncedAt` watermark when
    its fetch was rate-limit-truncated, so gap activities are re-fetched next run
    instead of being orphaned.
  - Planner: `makeSession` for a `paceIf === 0` type (e.g. `cross_training`) no
    longer produces an `Infinity` target pace (which serialized to `null` and made
    the saved plan fail schema re-parse); the pace field is omitted and distance
    is 0.

  MEDIUM:

  - Guardrail: the back-to-back-hard repair now recovers the athlete's real
    threshold from the day's session instead of a hardcoded default, so the
    downgraded easy day is paced/sized correctly.
  - Coach: `generatePlan` now halts on a STOP red flag, returning a safe all-rest
    plan with the referral message instead of a full training block.
  - Store lock: an empty/mid-write lock file is no longer reclaimed immediately; it
    is only reclaimed after a short grace period, preventing two processes from
    both acquiring the lock.
  - Science: hrTSS from a stream now integrates over moving time (via the `moving`
    stream or by scaling elapsed→moving), consistent with the rTSS/avg-HR paths.
  - Verify: `scripts/smoke.mjs` scrubs `ANTHROPIC_API_KEY` and `STRAVA_*` from
    child process env so demo/verify paths stay offline and deterministic.
  - CLI: `plan --json` now includes `flags` and `disclaimer` (parity with
    `analyze --json` / `next --json`).

  LOW:

  - Science: time-in-zone (HR and pace) skips non-moving samples when a `moving`
    stream is present, so stops no longer inflate easy%/zone seconds.

- 19e260c: docs: architecture, ADRs, per-package READMEs, and worked examples

  Add `docs/architecture.md` (three-layer model + data flow + diagram), four ADRs
  under `docs/adr/` (raw-`.ts` workspaces, durable daily-load series, Option A plan
  generation, advisory sync lock), per-package READMEs for core/schemas/config and
  the cli/api/mcp apps, and a runnable `examples/` directory with real,
  byte-reproducible offline command output. README updated with `doctor`/`profile`,
  the `--note` flag and PAR-Q screening, a Documentation section, and an OpenSSF
  Best Practices badge placeholder. Docs-only; no runtime code changed.

- d355613: Harden the training-plan guardrail into a true repair-or-reject enforcer. The
  ramp check now uses GOAL §7's CTL cap (5–7 pts/week by experience) when the
  athlete's current fitness is known — projecting the plan's per-session TSS
  through the PMC EWMA — and falls back to the week-over-week TSS ratio only at
  cold start. `rest_minimum` and `long_run_cap` are promoted from advisory
  warnings to repairable errors, and `repairPlan` now also inserts a weekly rest
  day (converting the lowest-load non-quality day), caps an oversized long run,
  and scales a loading week down until its ramp is within cap; a `repaired` flag
  surfaces on `PlanValidation`. The deterministic demo plan still passes unchanged.
  Also tightens `CoachContext.recentActivities` to use the real `SportType` and
  `LoadMethod` enums instead of bare strings, and adds schema round-trip contract
  tests so core outputs can never silently drift from `@stride/schemas`.
- 6507f11: Harden the local OAuth connect flow and wire up deauthorization on disconnect.
  The CLI callback server now binds `127.0.0.1` only (previously all interfaces,
  so the one-time OAuth `code` was reachable from the LAN) and times out after 5
  minutes instead of hanging forever if the browser flow is abandoned, always
  closing the listener on success, failure, or timeout. The loopback wait is
  extracted into a testable `waitForOAuthCode` helper that preserves the CSRF
  `state` check. `stride disconnect` now calls `@stride/core`'s `deauthorize`
  (exposed on the package's public surface) best-effort to revoke the grant on
  Strava's side before deleting local tokens, in both the normal and `--purge`
  paths; a failed or offline revoke warns and continues rather than blocking
  local cleanup.
- d89eaa9: Fix three sports-science correctness defects: ACWR no longer raises false
  `very_high` injury flags during the first ~4 weeks of history (warm-up window +
  seeded EWMAs + low-chronic reliability guard); the PMC (fitness/fatigue/form) is
  now projected to the reference day so fatigue decays over rest days instead of
  freezing at the last activity; and treadmill (`trainer`) activities no longer
  drive pace-based rTSS or VDOT anchors (their belt-estimated distance is
  untrustworthy), falling back to heart-rate or duration.
- Updated dependencies [19e260c]
  - @stride/schemas@0.2.0

## 0.1.0

### Minor Changes

- Establish the 0.1.0 baseline: a local-first Strava AI running coach with a
  deterministic sports-science engine (load → PMC → ACWR → zones), a Claude coach,
  and four surfaces (CLI, HTTP API, web UI, MCP server) over one shared core.

### Patch Changes

- @stride/schemas@0.1.0
