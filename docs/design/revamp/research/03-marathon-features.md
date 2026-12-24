# 03 — Marathon usefulness: base to race day and recovery

Scope: what Stride does for a marathoner today, what is missing, and what to build first on Android.
Method: read the TypeScript engine (`packages/core`), the Kotlin engine (`android/core/science`, `android/core/shared`), the Android features (`android/feature/*`), `docs/science/daniels.md` and the backlog; traced callers with grep; checked evidence on the web. Nothing was built or run (no Gradle, no tests), and the Android UI was read from code and string resources, not from a running app.

Labels used below: **[V]** verified in code, **[I]** inferred, **[U]** not checked.

---

## 1. Summary

- The planning engine is strong and marathon-specific already: a Daniels 2Q marathon plan with long-run rules from Fokkema 2020, a volume-aware marathon prediction (Vickers, Tanda, individual Riegel) with an 80% range, a progressive taper, re-planning, VDOT checkpoints, and illness, break and readiness adaptations. Nearly all of it is ported to Kotlin with golden parity.
- The Android app shows the plan and its adaptation well, but it drops several things the Kotlin engine already computes (marathon advisories, goal rating, taper summary), and has no screen for three things the TS engine has (race-day pacing plan with GPX, heat-adjusted paces, time trials).
- Nothing anywhere in the repo covers fuelling, gut training, hydration, a race-week checklist, a race-day mode, a post-race recovery block, tune-up races, execution scoring against pace targets, or a durability trend. These are the real marathon gaps.

---

## 2. Capability inventory

"Kotlin engine" means `android/core/science` or `android/core/shared` commonMain. "Android UI" means reachable from a screen in `android/feature/*`.

### 2.1 Plan and adaptation

| Capability | TS core | Kotlin engine | Android UI |
|---|---|---|---|
| Daniels paces E/M/T/I/R from VDOT | Yes (`science/daniels.ts`) | Yes (`vdot/Daniels.kt`) | Yes: pace ladder (`plan_ladder_*` strings, `PlanView.kt:402`) [V] |
| Marathon 2Q plan, 18-week template, Q1 rotation M / T-L-T / long E | Yes (`coach/marathon-plan.ts:26-47`) | Yes (`plan/MarathonPlan.kt`, `DanielsPlan.kt`) | Yes: plans are built with it (`PlanGeneration.kt:109`) [V] |
| Long-run rules: target 32 km, max 35 km or 150 min, 30 km runs in last 12 weeks, last one 3+ weeks out | Yes (`marathon-plan.ts:76-93`) | Yes | Applied in the plan; the rules are not shown [V] |
| M-pace sessions (`M-D1`, `COMBO-MT`, `COMBO-SPLITM`, `COMBO-TLT`) | Yes (`coach/workouts.ts:202-472`) | Yes (`plan/Workouts.kt`) | Yes: session steps in week lanes [V] |
| Training VDOT progression toward goal (goal−2, +1 per third, never above current) | Yes (`marathon-plan.ts:165`) | Yes (`DanielsPlan.kt:1045`) | **Computed, not shown** [V] |
| Marathon plan info: advisories, readiness warning (longest run < 25 km in final 10 weeks), Vickers estimate, volume tier, list of 30 km runs, post-race easy days | Yes (`daniels-plan.ts:1263-1279`) | Yes (`DanielsPlan.kt:143, 884-945`) | **No.** `PlanBuilder.kt:241` returns `Built(plan, repairs, validation, …)` without `marathon`; no reader of `advisories` in `core/shared`, `core/data` or `feature/*` [V] |
| Availability: run days, long-run day | Yes | Yes | Yes (`plan_run_days`, `plan_long_run_day`) [V] |
| Availability: quality days, unavailable days | Yes (`preferences`) | Model only (`Models.kt:126-128`) | **No**: not in `PlanBuilder.kt` or `feature/plan` [V] |
| Guardrails: ramp, rest, hard-day spacing, Daniels caps, single-run spike, taper | Yes | Yes (`Guardrail.kt`, `LoadGuardrail.kt`, `DanielsCaps.kt`) | Yes: caps bars, "checked against the safety guardrails", refusal screen [V] |
| Progressive taper and race week | Yes (`coach/taper.ts`) | Yes (`plan/Taper.kt`) | Taper weeks appear in the plan; `taperSummaryOf` has no caller outside `Taper.kt`, so no taper summary card [V] |
| Race importance (goal vs ordinary race week) | Yes (`taper.ts:57`) | Yes (`Taper.kt:321`, `PlanInputs.kt:172`) | **No** form field [V]; CLI/API exposure [U] |
| Plan progress: runs matched to sessions (done / partial / missed / skipped) | Yes (`coach/matching.ts`) | Yes (`plan/Matching.kt`) | Yes: day status, mark done/skipped/unlink [V] |
| Re-plan the rest of the season, one undo | Yes (`coach/replan.ts`) | Yes | Yes ("Re-plan now", "Undo") [V] |
| VDOT checkpoints (race > 2% faster, capped; +1 after 4 good weeks) | Yes (`coach/checkpoints.ts`) | Yes | Yes (plan changes card, strip marker) [V] |
| Breaks, illness "neck check", low readiness: defer or ease, never add load | Yes (`coach/disruptions.ts`) | Yes (`plan/Disruptions.kt`) | Yes: check-in sheet (`core/ui` `strings.xml:80-95`), Today's plan card [V] |
| After 7+ days off: widen the prediction; after 28+ days: suggest moving the race | Yes (`disruptions.ts:87-89`, cites Feely 2023) | Yes [I] | Not found by name in `core/shared/plan` or `feature/plan`; may arrive inside reason text [I] |
| Garmin FIT workout per session | Yes (`coach/fit-workout.ts`) | Yes (`shared/plan/FitWorkout.kt`) | Yes: "send to watch" (`PlanLanes.kt:387-410`) [V] |
| Calendar export (.ics) | Yes | Yes | Yes [V] |
| Tune-up / secondary races inside a plan | **No** (no match for tune-up or secondary race in `packages/core/src` or `packages/schemas/src`) | No | No [V] |
| Post-race recovery block | **No**: `easyDaysAfterRace` is only a number in plan text (`daniels-plan.ts:1190, 1264`); the plan ends on race day | Same | No [V] |
| Fuelling, gut training, hydration | **No** (only hit: the coach prompt forbids supplement protocols, `coach/prompts.ts:68`) | No | No [V] |
| Race-week checklist, race-day mode | No | No | No [V] |

### 2.2 Fitness, prediction and race day

| Capability | TS core | Kotlin engine | Android UI |
|---|---|---|---|
| Current VDOT resolver with provenance, detraining, condition normalisation | Yes (`science/vdot-resolver.ts`) | Yes (`vdot/VdotResolver.kt`) | Yes: VDOT card and evidence table [V] |
| VDOT history and 80% band to race day | Yes (`science/vdot-history.ts`) | Yes | Yes (`VdotCard.kt`, `fitness_vdot_*`) [V] |
| Race predictions: VDOT, Riegel, Vickers 1/2, Tanda, fused median + 80% range | Yes (`science/predictions.ts`, `marathon.ts`) | Yes (`vdot/Predictions.kt`, `Marathon.kt`) | Yes ("Race predictions — estimates"; "Goal X needs VDOT Y") [V] |
| Goal rating: realistic / stretch / unrealistic | Yes (`predictions.ts:595`) | Yes (`Predictions.kt:476`) | **No**: `assessGoal` has no caller outside its own file [V] |
| Time trials as a VDOT source | Yes (`time-trials.ts`, CLI, API) | Resolver accepts them (`VdotResolver.kt:136, 393`) | **No**: nothing passes `timeTrials`; no Room table, no screen [V] |
| Altitude adjustments (race time, training paces) | Yes (`daniels-adjust.ts:332, 410`) | Yes (`vdot/DanielsAdjust.kt`) | **No** caller outside the file [V] |
| Heat: percent slowdown from temperature + dew point | Yes (`science/heat.ts:87`) | Partly: `heatAdjustmentPct` only (`heat/Heat.kt:47`) | **No** [V] |
| Heat: adjusted pace, and swapping a hard session when hard running is not recommended | Yes (`heat.ts:122`, `planner.ts:386-435`) | **No** (`heatAdjustPace` absent) | No [V] |
| Race-day pacing plan: even / negative split, per-km and per-mile splits that sum exactly | Yes (`science/pacing.ts:281`) | **No** | No [V] |
| Course elevation from GPX with Minetti grade cost | Yes (`pacing.ts:421, 458`) | **No** | No [V] |
| Race-morning form projection (TSB +5..+25 window) | Yes (`pacing.ts:508`) | **No** | No [V] |
| Race detection, race list, personal records | Yes | Yes | Yes (`RacesScreen.kt`) [V] |
| Readiness score (resting HR trend + TSB + ACWR) | Yes (`science/readiness.ts:170-192`) | Yes | Yes (Today). Note: HRV and sleep are shown as tiles but do not enter the score [V] |
| PMC, ACWR, weekly volume, intensity split, streaks, calendar heatmap | Yes | Yes | Yes (Progress hub, 13 metric tiles in `MetricCatalogue.kt:275-332`) [V] |
| Efficiency factor and aerobic decoupling per run | Yes (`science/efficiency.ts`) | Yes (`MetricsPass.kt:278-279`) | Per run only (`run_efficiency_*`, `run_decoupling_*`); **no trend, not a metric tile** [V] |
| Shoe mileage and retire warnings | Yes (`shoes/index.ts`, built on Strava gear) | **No** | No; Android stores no gear field (`Entities.kt`) [V] |
| Execution scoring against pace targets | **No**: matching uses distance/time coverage (80% / 40%, `matching.ts:54, 61`) and a 3-level intensity ladder | Same | No [V] |
| Weather on activities | No | No | No; no temperature column in `ActivityEntity` [V] |

### 2.3 Cheapest wins (in the engine, not on Android)

1. Marathon plan info and advisories: already computed in Kotlin on every marathon build, discarded one line before the UI (`PlanBuilder.kt:241`).
2. Goal rating: `assessGoal` exists in Kotlin, unused.
3. Taper summary: `taperSummaryOf` exists in Kotlin, unused by any screen.
4. Heat percent: in Kotlin; the pace wrapper and session swap need a small port.
5. Time trials: the Kotlin resolver takes them; needs a table and a form.
6. Altitude adjustments: in Kotlin, unused.
7. Quality days and unavailable days: in the Kotlin model, missing from the form.
8. Race-day pacing, GPX and race-morning form: TS only; a 580-line pure module to port with a golden.
9. Shoes: TS only, and it depends on Strava gear, so on Android it needs a new data source (manual entry or Garmin gear [U]).

---

## 3. Marathon needs judged against the inventory

| Need | State | Judgement |
|---|---|---|
| Plan quality | Strong | Daniels 2Q with evidence-based long-run bounds and volume-aware M pace. Every constant is labelled as Daniels, evidence or "engineering default". The Daniels tables are still unverified against print (PLAN-006, noted in `docs/science/daniels.md` "Limits"). |
| Adaptation | Strong | Re-plan, checkpoints, gap, illness and readiness all on Android. Rule "never add load" is tested (`neverAddsLoad`, `disruptions.ts:515`). |
| Marathon-pace long runs | Good | M runs, M with T surges, split M, T-L-T. M capped at the lesser of 29 km and 20% of the week and 110 min. No fast-finish or progression long run; that is a method choice, not a defect. |
| Long-run progression | Good in the plan, invisible to the runner | The plan follows the rules but the app never shows "your longest run in the last 10 weeks is X; 30 km runs done: n of 3". The readiness warning uses planned runs, not completed ones. |
| Goal feasibility | Computed, hidden | Rating and the advisories ("your goal is faster than the volume-aware estimate") never reach the screen. |
| Race prediction | Strong | Fused range, honest about VDOT optimism. |
| Tune-up races | Missing | A race result does feed the VDOT checkpoint after the fact, but a tune-up cannot be scheduled, so there is no mini-taper before it and no enforced easy days after it. |
| Fuelling and gut training | Missing | The largest gap for marathon performance outside training. |
| Hydration | Missing | |
| Pacing plan with GPX | TS only | Not ported, no Android screen. |
| Heat | TS only in practice | A summer build or a warm race gets no help on Android. |
| Taper | Good in the plan | No adherence view and no race-morning form projection on Android. |
| Race-week checklist | Missing | |
| Race-day mode | Missing | |
| Post-race recovery | Missing | The plan ends on race day; "14 days of easy running" is one sentence. |
| Missed training | Strong | Detected and handled; cost estimate (Feely 2023) is in the engine. |
| Injury warning signs | Partial | Illness check-in and red-flag keywords exist. Pain is only a keyword warning (`safety.ts:50-56`); there is no pain check-in and no rule that eases the plan for pain. |
| Shoe rotation | TS only | Weak evidence; low priority. |
| Durability / decoupling / aerobic efficiency | Per run only | No trend, no long-run filter. Decoupling is computed on any run, including intervals, where it means little [V: `efficiency.ts:28-58` has no steady-state gate]. |
| Execution scoring | Missing | "Completed" means 80% of the distance at the right intensity level. Nothing says whether the M-pace block was on pace. |

---

## 4. Evidence check

| Topic | Source | What it supports | Strength |
|---|---|---|---|
| Carbohydrate during the race | Jeukendrup 2014, *Sports Med* (https://pmc.ncbi.nlm.nih.gov/articles/PMC4008807); Jeukendrup 2013 review (https://pubmed.ncbi.nlm.nih.gov/23846824/); Burke et al. 2011, *J Sports Sci* (https://pubmed.ncbi.nlm.nih.gov/21660838/) | About 60 g/h for 2–3 h efforts; up to 90 g/h beyond 2.5 h with glucose + fructose blends | Strong for the ranges. I confirmed the 60 and 90 g/h figures from the 2013 review abstract; I did **not** confirm Burke's carb-loading figure (10–12 g/kg/day for 36–48 h) from the primary text. Verify before coding it. |
| Gut training | Costa et al. 2017, *Appl Physiol Nutr Metab* (https://research.monash.edu/en/publications/gut-training-the-impact-of-two-weeks-repetitive-gut-challenge-dur/); Miall et al. 2018, *Scand J Med Sci Sports* (https://pubmed.ncbi.nlm.nih.gov/28508559/); 2023 systematic review (https://link.springer.com/content/pdf/10.1007/s40279-023-01841-0.pdf) | Two weeks of repeated feeding during runs cut gut symptoms by about 60% | Moderate: small trials; the review reports one of three studies found no change in malabsorption. |
| Hydration | ACSM 2007 position stand (https://pubmed.ncbi.nlm.nih.gov/17277604/); Hew-Butler et al. 2015 EAH consensus, *BJSM* (https://bjsm.bmj.com/content/49/22/1432.long) | ACSM: individual plans from measured sweat rate. EAH consensus: drink to thirst; over-drinking can cause hyponatraemia | **Conflicting guidance.** Any feature must never push fluid above measured sweat loss. |
| Late-race collapse | Smyth 2021, *PLOS ONE* (https://pmc.ncbi.nlm.nih.gov/articles/PMC8133477) | Hitting the wall is common in recreational runners (reported 28% of men, 17% of women) | Strong on prevalence (millions of records); observational on causes. The percentages came from a search excerpt. |
| Heat and marathon time | Ely et al. 2007, *MSSE* 39(3) (https://experts.umn.edu/en/publications/impact-of-weather-on-marathon-running-performance/) | Progressive slowing as WBGT rises from 5 to 25 °C; slower runners lose more | Strong for direction. Stride's temperature + dew point table is a coaching rule of thumb, which the repo already says (`heat.ts:7-9`, `daniels.md` "Limits"): **weak** for exact percentages. |
| Taper | Smyth & Lawlor 2021, *Front Sports Act Living* (https://pmc.ncbi.nlm.nih.gov/articles/PMC8506252); Bosquet 2007 (already cited in the repo) | A strict 3-week taper was associated with a median 2.6% faster finish than a minimal taper; 64% of runners taper loosely | Moderate: 158,000 runners, observational. |
| Missed training | Feely et al. 2023, *Front Sports Act Living* (https://pmc.ncbi.nlm.nih.gov/articles/PMC9871827) | Gaps of 7+ days in the last 12 weeks: about 5–8% slower | Moderate: observational; the cause of the gap is unknown. Already used in the engine. |
| Durability | Smyth et al. 2022, *Sports Med* (https://link.springer.com/article/10.1007/s40279-022-01680-5) | Less HR-to-pace decoupling late in a marathon goes with faster times; adding it cut prediction error from 6.45% to 5.16% | Moderate: measured **in races**, not in training long runs, and confounded by heat and dehydration. Using training decoupling as a readiness signal is an extrapolation. |
| Long run and volume | Fokkema 2020 (in the repo); meta-regression of 85 studies, *J Sci Med Sport* 2020 (https://pubmed.ncbi.nlm.nih.gov/31704026/) | More weekly distance and longer long runs go with faster marathons | Moderate, associations. |
| Single-run spike | Frandsen et al. 2025, *BJSM* (https://pmc.ncbi.nlm.nih.gov/articles/PMC12421110) | A run more than 10% longer than the longest of the last 30 days raises overuse injury rate; week-to-week change did not | Moderate: one cohort of 5,205, described as exploratory. Already a guardrail. |
| ACWR | Impellizzeri et al. 2020, *IJSPP* (https://pmc.ncbi.nlm.nih.gov/articles/PMC7534938) | No evidence that managing ACWR reduces injury | The ACWR tile and the "spike associated with elevated injury risk" wording (`safety.ts:128`) rest on **contested** evidence. Keep it as a load description, not an injury predictor. |
| Shoe rotation | Malisoux et al. 2015, *Scand J Med Sci Sports* (https://pubmed.ncbi.nlm.nih.gov/24286345/) | Using more than one pair in parallel: hazard ratio 0.61 | **Weak**: one observational cohort; the figure came from a secondary summary. |
| Post-marathon recovery | Biomarker study (https://pubmed.ncbi.nlm.nih.gov/31045685/); Daniels' rule of one easy day per 3 km raced | Inflammation markers still raised 8 days after | **Weak** for any specific return protocol. "Reverse taper" is coaching convention; I found no controlled trial. |
| Tune-up races, M-pace long runs, execution scoring | Coaching texts (Daniels; Pfitzinger [not checked here]) | Practice, not trials | **Weak / convention.** |

---

## 5. Ranked recommendations

Impact H/M/L is for a marathoner; effort S/M/L is engine plus Android work. All numbers come from tested engine functions with goldens; the coach only writes prose about them. Nothing here is medical advice, and each feature keeps the existing disclaimer and red-flag halt.

### 1. Race cockpit: show what the engine already knows — H / S

- **Problem:** the runner cannot see whether the goal is realistic, whether the long runs are on track, or what the taper will do.
- **How:** one "Race" section on Plan (and a compact card on Today): goal rating with reason, fused prediction and range, the marathon advisories, long-run tracker (planned 30 km runs and, from plan progress, completed ones), training-VDOT steps, taper summary (weeks, volume cut per week), days to race.
- **Data:** the saved plan, plan progress, predictions. All present.
- **Engine:** yes. Carry `marathon` through `PlanBuildOutcome.Built` (`PlanBuilder.kt:241`), call `assessGoal` and `taperSummaryOf`. New: a completed-long-run count from matched sessions (TS first, then Kotlin, with a golden).
- **Guardrail:** display only. Test that the screen model equals the engine output; test that the readiness warning uses completed runs once the weeks have passed; test that an "unrealistic" rating never changes paces (training VDOT stays at or below current).

### 2. Race-day pacing plan with course GPX, heat and a pace band — H / M

- **Problem:** going out too fast is the common marathon failure; hills and heat make an even-pace band wrong.
- **How:** port `pacing.ts` to Kotlin. Screen: target (from goal or prediction), even or negative split, import a GPX with the system file picker, optional temperature and dew point, split table per km or mile with an elevation strip, export as a FIT workout or a printable band.
- **Data:** goal or prediction, a GPX file, typed weather.
- **Engine:** TS yes (`pacingPlan`, `parseGpxProfile`, `resampleProfile`); Kotlin no.
- **Guardrail:** existing tests (splits sum exactly to the target; grade clamp; no splits above the heat limit). Add: a warning, not a block, when the target is faster than the fast end of the 80% range; first-5-km pace never faster than the average in either strategy.

### 3. Fuelling and gut-training plan — H / M–L

- **Problem:** fuelling is trainable and is a main cause of late-race collapse, and the app says nothing about it.
- **How:** an engine module that gives each long run over about 90 minutes a carbohydrate target that steps up over the build toward the runner's chosen race rate, turns it into a schedule ("one 25 g gel every 25 min"), and builds the race-day schedule on top of the pacing plan's split times. After each fuelled run a two-tap log (grams taken, gut comfort) drives the next step: hold or step back after a bad run. Carb-load amounts for the last days from body mass.
- **Data:** body mass (already in `daily_wellness.weightKg`), product carb content (typed), the per-run log (new table).
- **Engine:** none. New TS module first, Kotlin port, golden.
- **Guardrail:** target clamped to 0–90 g/h; step-up of at most a fixed amount per week and never after a poor-tolerance log; no prescription at all when onboarding health flags are set, only a pointer to a dietitian; no supplements, sodium doses or caffeine doses. Verify the loading figures against Burke 2011 before coding.

### 4. Execution scoring against the session's targets — H / M

- **Problem:** "Done" does not say whether the M block was at M pace or the easy run was too fast, which matters more than volume for marathon training.
- **How:** align the run's laps or streams to the planned steps and report per step: time in the pace range, mean pace against target, rep-to-rep consistency, HR drift in M and T blocks. Show a plain summary on the run and the plan day ("M block 6 s/km fast; easy km in range 82%"). Feed two facts back: repeated easy-too-fast flags, and quality sessions that count toward the "+1 after 4 good weeks" checkpoint only when on target.
- **Data:** laps and streams (in Room), plan steps with pace ranges (in the plan), heat percent when entered.
- **Engine:** no. Matching gives coverage and a 3-level intensity only.
- **Guardrail:** scoring never adds load and never raises VDOT on its own (only a race or time trial proves more, as now); running faster than target is reported as off-target, not as better. Thresholds are engineering defaults and must be labelled so.

### 5. Long-run and durability tracker — H / M

- **Problem:** the marathon is decided after 30 km; the runner cannot see whether late-run fade is improving.
- **How:** a Progress tile and detail page for long runs: longest run per week against the 25 km and 30 km lines, M-pace distance accumulated, and decoupling and efficiency factor restricted to steady runs over 75–90 minutes, as a trend. Add a last-third against first-third pace and HR comparison for long runs.
- **Data:** streams, already stored; metrics already computed per run.
- **Engine:** partly (`efficiencyFactor`, `aerobicDecoupling`). New: a steady-run gate, the trend, the tile (catalogue entry, methods text, golden).
- **Guardrail:** "insufficient data" under a minimum count; label it an association from race data (Smyth 2022), sensitive to heat; it never changes the plan.

### 6. Race week and race-day mode — H / M

- **Problem:** the last seven days are where runners improvise.
- **How:** from seven days out Today becomes a race-week view: countdown, the day's taper session, race-morning form projection (`raceDayReadiness`), taper adherence (planned against actual volume per week), carb-load days (from item 3), a kit and logistics checklist the runner edits, weather entry, the pace band (item 2) and "send race plan to watch". On race day: start time, the band and the fuelling schedule on one screen, usable offline.
- **Data:** plan, PMC, pacing plan, checklist (new local table).
- **Engine:** `raceWeek` and the taper exist in Kotlin; `raceDayReadiness` is TS only; the checklist is static content.
- **Guardrail:** existing taper validation; the form projection is labelled an estimate; a too-fatigued verdict may only suggest easing, never adding.

### 7. Post-race recovery block — M–H / S–M

- **Problem:** the plan stops at the finish line, where injury and illness risk are high.
- **How:** when the race is done (matched or confirmed), generate a 2–4 week recovery block: `easyDaysAfterRace` days (14 for a marathon) of rest and easy running only, then a stepped return using the `returnToRunPlan` shape, with the readiness and illness checks active. Offer "what next" at the end (build plan or a new race).
- **Data:** race result, peak weekly volume.
- **Engine:** the two numbers exist; the block builder is new and small.
- **Guardrail:** no quality session inside the easy-day window; weekly volume capped as a fraction of the pre-race peak; existing spike rule. Evidence for exact durations is weak; label it Daniels' rule.

### 8. Tune-up races inside the plan — H / M–L

- **Problem:** most marathon builds include a half marathon or 10 km; today it collides with the planned long run.
- **How:** let the runner add a secondary race with a date and distance. The builder gives that week a short "ordinary" race week (`RaceImportance.ORDINARY` exists), replaces the quality session, and holds easy days after it. The result then feeds the existing VDOT checkpoint and the prediction.
- **Data:** race date and distance.
- **Engine:** parts exist (importance, `easyDaysAfterRace`, checkpoints, race detection). The schema and builder do not take secondary races; this touches the season builder and re-plan, hence the effort.
- **Guardrail:** tests that no quality lands inside the post-race easy days, that the race counts in the week's load, that hard-day spacing and the long-run cap still hold, and that at most one tune-up falls inside the last three weeks.

### 9. Heat-adjusted paces on Today and plan sessions — M / S

- **Problem:** in warm weather the target paces are wrong and the runner fails sessions that were fine by effort.
- **How:** a temperature and dew point entry on Today (typed, never stored, as on the CLI); show adjusted pace ranges, and swap a hard session for easy when hard running is not recommended. Reuse in items 2 and 4.
- **Engine:** TS yes; Kotlin has the percent only. Port `heatAdjustPace` and the planner swap.
- **Guardrail:** existing heat tests; adjustment only ever slows; above the limit there is no pace. Rule of thumb, labelled as such. Whether to fetch weather automatically is a product decision (the app is offline-first), not assumed here.

### 10. Time trials and race conditions on Android — M / S

- **Problem:** without a recent race the VDOT goes stale and every pace with it.
- **How:** a "log a time trial" form (distance, time, date, optional altitude and weather) and a table; pass it to the resolver.
- **Engine:** yes in both; Android has no storage or form.
- **Guardrail:** existing resolver tests (a time trial never outranks a stronger race; conditions normalisation bounds).

### 11. Pain check-in — M / M

- **Problem:** the early sign of a marathon-build injury is pain, and the app only has an illness check-in.
- **How:** extend the check-in with a pain path: where, 0–10, whether it changes the stride. A rule table defers quality and shortens the long run above a threshold, and points to a clinician when it persists or alters gait.
- **Engine:** new rule alongside `adaptForIllness`.
- **Guardrail:** never adds load; never names a diagnosis or a rehab protocol; severe or gait-altering pain halts hard sessions. Stop describing ACWR as an injury predictor (Impellizzeri 2020).

### 12. Shoe mileage and rotation — L–M / M

- **Problem:** race shoes need some miles but not too many; trainers wear out mid-build.
- **How:** manual shoes with a per-run pick, mileage and retire limits, "race shoe has n km" in race week.
- **Engine:** TS module exists but is tied to Strava gear; needs a source-neutral model and a Kotlin port.
- **Guardrail:** mileage arithmetic tests only. Evidence for rotation is weak; present as bookkeeping.

### Small additions

- Quality days and unavailable days in the plan form (model exists): M / S.
- Altitude-adjusted paces for training camps (engine exists): L / S.
- Show the "gap cost" and "consider moving the race" advice prominently if it is not already (see uncertain list): M / S.

---

## 6. Suggested order

1. Items 1, 9, 10 and the small additions: mostly wiring existing Kotlin to screens.
2. Item 2, then item 6 on top of it.
3. Items 4 and 5 together (they share step alignment and stream work).
4. Item 3 (new engine module; needs the evidence figures verified first).
5. Items 7, 8, 11, 12.

---

## 7. Uncertain or not checked

- No builds or tests were run; Android behaviour is read from code and strings, not observed.
- Whether the 7+ day gap advice (wider prediction, move the race) reaches the Android screen: not found by name in `core/shared/plan` or `feature/plan`, but it may be inside the adaptation reasons.
- Whether race importance is exposed on the CLI or API.
- Whether the web dashboard shows the marathon advisories and goal rating.
- Whether Garmin's Personal API or FIT files expose gear or usable temperature.
- Burke 2011 carb-loading figures, Ely 2007 percent slowdowns, Smyth 2021 prevalence figures and Malisoux's hazard ratio came from abstracts or secondary summaries, not full texts.
- Thresholds proposed for execution scoring, the durability gate, fuelling step-ups and the recovery block have no published source and would be engineering defaults.
- Daniels' tables in the engine are still awaiting the printed-copy check (PLAN-006).
