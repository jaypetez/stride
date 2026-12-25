# 06 — Beyond the plan: strength, cross-training, recovery, habits and the AI coach

Scope: everything around the running plan. Read-only research; no builds or tests were run, so every code claim
below comes from reading the source. "Verified" = read in the file cited. "Inferred" = follows from the code but not
executed. Paths are relative to the repo root.

---

## 1. What exists (verified in code)

### 1.1 Non-run activities

| Stage | What happens | Where |
|---|---|---|
| Sport model | 9 sports: RUN, TRAIL_RUN, TREADMILL_RUN (isRun), WALK, HIKE, CYCLE, SWIM, STRENGTH, OTHER | `android/core/model/src/commonMain/kotlin/org/stride/core/model/Activity.kt:23-33` |
| Garmin import | All activity types are listed and stored. Six cycling keys, three swim keys, `strength_training`, walking and hiking are named; everything else (yoga, pilates, rowing, elliptical, HIIT, skiing, indoor climbing...) becomes OTHER | `android/core/shared/src/commonMain/kotlin/org/stride/core/shared/garmin/GarminMappers.kt:46-56` |
| Garmin streams | FIT files are downloaded for runs only (`RUN_SPORTS`), so a ride, swim or gym session never has an HR stream, laps or zones | `android/core/data/src/main/kotlin/org/stride/core/data/sync/GarminSyncer.kt:182, 383` |
| Health Connect import | Runs only: any `ExerciseSessionRecord` that is not RUNNING / RUNNING_TREADMILL is dropped | `android/core/data/src/main/kotlin/org/stride/core/data/healthconnect/HealthConnectReader.kt:104-105, 161-164` |
| FIT file import | Run, cycle (2), swim (5), walk (11), hike (17); others OTHER; no sport = run | `android/core/shared/src/commonMain/kotlin/org/stride/core/shared/fit/FitImport.kt:34-40, 56` |
| Engine mapping | CYCLE, SWIM, STRENGTH and OTHER all collapse to science `OTHER`; WALK and HIKE keep their own type | `android/core/shared/src/commonMain/kotlin/org/stride/core/shared/metrics/ScienceMapping.kt:29-36` |
| Load | **Yes, every sport counts toward CTL/ATL/TSB and ACWR.** `MetricsPass.finish` sums all activities of a day into the daily load | `android/core/shared/src/commonMain/kotlin/org/stride/core/shared/metrics/MetricsPass.kt:299-316` |
| Load method | Fallback chain: rTSS from pace (skipped for manual, treadmill and science-OTHER) → hrTSS from HR stream → hrTSS from average HR → duration × IF 0.65² (≈ 42 load per hour) | `android/core/science/src/commonMain/kotlin/org/stride/core/science/load/Load.kt:63, 176-250` |
| Display | Activities list shows every sport (pace only for runs). Weekly volume, last run, VDOT, intensity split are runs only | `android/feature/activities/.../ActivitiesScreen.kt:172`; `shared/coach/CoachTrend.kt:77-87`; `shared/today/TodayData.kt:232`; `shared/fitness/FitnessInsights.kt:103, 121` |
| Plan | `WorkoutType.CROSS_TRAINING` exists in the enum and the legacy planner, but the Daniels plan never schedules it (week slots are L, Q, E, E_STRIDES, REST) and watch/FIT export skips it | `android/core/science/.../model/Enums.kt:140`; `plan/DanielsPlan.kt:231`; `shared/plan/WatchWorkout.kt:137` |
| Break detection | Any sport's training day ends a "break" (`trainingDays` is sport-blind), documented as a known limitation | `shared/today/TodayPlan.kt:134-139`; `docs/science/daniels.md:751` |
| Detraining | Daniels' leg-based cross-training floor (0.9) exists as a constant in the VDOT break adjustment | `android/core/science/.../vdot/DanielsAdjust.kt:20, 37` |

There is no strength, mobility, drills or nutrition content anywhere in the Android app, the shared engine, `docs/science/daniels.md` or the backlog titles (grep over `tools/factory/src/backlog/*.ts` for strength / mobility / nutrition / fuel / cross-train returned nothing).

### 1.2 Wellness, readiness, check-ins

- **Stored per day** (`DailyWellness`): resting HR, HRV last night, HRV weekly average, HRV status, sleep seconds, sleep score, stress average, Body Battery high/low, steps, weight (`android/core/model/.../Wellness.kt:7-22`).
- **Garmin** reads daily summaries, sleep, HRV, stress and weight; each endpoint is optional and a failure is logged and skipped (`android/core/garmin/.../OkHttpGarminClient.kt:136-180`).
- **Health Connect** reads resting HR, HRV (RMSSD) and sleep sessions with stages (`HealthConnectReader.kt:92-102`).
- **Readiness score** (0–100): `100 − RHR penalty (45 if elevated) − TSB penalty (0/10/20/35) − ACWR penalty (15/30)`; high ≥ 75, moderate ≥ 60, else low. RHR "elevated" = latest or 7-day mean above `30-day baseline + min(5 bpm, 2 × max(sd, 1.5))`. Without 5 baseline readings the score is a neutral 50 with level UNKNOWN (`android/core/science/.../wellness/Readiness.kt:20-35, 153-235`).
- **HRV and sleep are not inputs to readiness.** They have their own Progress tiles: HRV 7-day mean vs 30-day baseline ± max(1 sd, 2 ms) → low / balanced / high; sleep 7-day mean vs a fixed 7.0 h target → enough / short (`shared/metrics/MetricTiles.kt:275-317`; `MetricCatalogue.kt:240-246`).
- **Today screen** shows a readiness card with score, level and plain-sentence reasons, plus wellness tiles (RHR, HRV + Garmin status, sleep + score, Body Battery, stress) (`shared/today/TodayScreen.kt:26, 85, 198-212`).
- **Readiness changes the plan**: low readiness defers or eases a quality session (max 2 deferrals, 2 days, deload factor 0.7, easy cap 40 min); never adds load (`android/core/science/.../plan/Disruptions.kt:121-136`).
- **Illness check-in**: a four-option "neck check" (none / above neck / systemic / cardiac). Cardiac halts coaching. It is read-only and never saved (`android/core/model/.../CheckIn.kt:25-56`).
- **Morning report notification**: "Readiness 82 · High" + last night's sleep + today's session, posted once sleep arrives (`shared/morning/MorningReport.kt:35-68`).
- **PAR-Q** screening at onboarding, 7 questions (`android/core/science/.../coach/Safety.kt:19-27`; `feature/onboarding/.../OnboardingScreen.kt:165`).

### 1.3 Goals, streaks, records, shoes

- Race goals: 5k, 10k, half, marathon, custom distance (`Enums.kt:177+`). No non-race goal (general fitness, base building, weight, consistency, first-time distance without a date).
- Streaks: run-day and active-week streaks from daily loads (`android/core/science/.../calendar/Calendar.kt:206-234`); a `streak` metric tile.
- Personal records / best efforts and race detection exist (`MetricsPass.kt:262, 334-338`).
- Shoes: tracked in the TS core and CLI/API only. No shoe code in `android/` (grep found only a shoe illustration icon).

### 1.4 The coach

**Android (and iOS) coach — verified:**

| Aspect | Finding | Where |
|---|---|---|
| Shape | One-shot "explain this" button. No free-text question, no conversation, no memory, no tools, no streaming | `android/feature/coach/.../AnthropicClient.kt:64-66, 158-164`; `CoachViewModel.kt:396-425` |
| Subjects | Activity, fitness trend, plan (today), one Progress metric | `CoachViewModel.kt:28, 380-385` |
| Model | `claude-haiku-5-5`, `max_tokens` 1024, `output_config.effort: "low"`, API version `2023-06-01`. The id is current and supports effort (checked against the bundled Claude API reference, cached 2026-12-10: $0.10 in / $0.50 out per MTok) | `AnthropicClient.kt:144-164` |
| Prompt | 10-line system prompt: explain only FACTS JSON, never state other numbers, no medical advice, under 180 words | `android/core/shared/.../coach/CoachPrompt.kt:10-20` |
| Facts | Activity: date, sport, distance, duration, pace, HR, load + method, IF, zone minutes, VDOT, EF, decoupling. Trend: CTL, ATL, TSB + band, ACWR + flag, this/last week (runs only), VDOT. Plan: week, phase, VDOT + source, paces, today's sessions + steps, adaptation reasons. Metric: value, status, change, series summary | `shared/coach/CoachFacts.kt:52-90`; `PlanFacts.kt:93-123`; `feature/coach/.../CoachFactsAndroid.kt:49-121` |
| Number check | Reply split into sentences; any sentence with a digit-number, date or clock time not in FACTS is dropped; reply rejected if more than half goes. Shared Kotlin, golden-pinned | `shared/coach/NumberCheck.kt:21-134` |
| Transparency | "What Stride sends" card lists every fact before the call | `CoachFactsAndroid.kt:49-91` |
| Key | User pastes own Anthropic key; stored encrypted (`SecretStore`), validated as printable ASCII, never logged (no logging interceptor); Disable deletes it | `CoachViewModel.kt:116-162`; `AnthropicClient.kt:93-117` |
| Consent | Off by default; an explicit caveat about Garmin's developer terms and AI must be accepted | `feature/coach/src/main/res/values/strings.xml:7-8` |
| Errors | Invalid key, rate limit, overloaded, network, refusal, model unavailable (404 / 400 naming the model) all mapped to messages | `AnthropicClient.kt:24-60, 122-135, 173` |
| Offline | Nothing is shown without network; there is no deterministic fallback text on Android | `CoachViewModel.kt:196` |
| Cost | No usage parsing, no per-call or monthly cost shown (`MessagesResponse` has no `usage` field) | `AnthropicClient.kt:83-87` |
| Safety screening | None in the coach path: there is no free text to screen. Safety lives in the plan (check-in, red flags) | `Safety.kt:96-144` |

**TypeScript coach (CLI / API / MCP) — verified, richer but not on the phone:** three model tiers (`claude-opus-4-8` plan, `claude-sonnet-5` chat, `claude-haiku-4-5` classify; `packages/core/src/config.ts:67-69`), a long evidence-based system prompt with an "Explainer" rule and hard scope limits (`packages/core/src/coach/prompts.ts:24-72`), cached system prefix, adaptive thinking per tier (`anthropic.ts:90-145`), 13 fact tools shared with MCP (`tools.ts:219`), free-text note screening with STOP / WARNING keywords (`safety.ts`, mirrored in `Safety.kt:50-78`), an LLM audit log with usage (`llm-log.ts`), and a deterministic fallback when the model fails.

**Backlog:** `tools/factory/src/backlog/coach.ts` is entirely the parked Groups coach (phase P5, Cloudflare Worker, `@coach` in group chat). There is no backlog item for a conversational, proactive solo coach on the phone, nor for strength, mobility, multi-sport load or nutrition.

---

## 2. Gaps, wrong assumptions and likely bugs

### B1. Coach explains the wrong "today" after a readiness deferral or check-in (likely bug, inferred)
`RepositoryCoachFactsSource.plan()` builds plan facts from the **saved** plan and passes no adaptations (`android/feature/coach/.../CoachFactsSource.kt:70-82`; `buildPlanFacts(plan, today, units, resolution)` leaves `adaptations` at its empty default, `PlanFacts.kt:161-166`). The Today screen instead shows the plan **after** the disruption rules, which are computed read-only and never saved (`core/data/.../PlanAdaptation.kt:69-70`).
**Failing scenario:** resting HR is elevated, readiness is low, Today shows "Intervals moved to Thursday — easy 40 min today". The runner taps the coach on the plan: FACTS still contain the interval session and no adaptation reason, so the coach explains why to run intervals today. Same for an above-neck illness check-in. The iOS bridge does accept `adaptations` (`EngineBridge.kt:301`), so the two apps may also differ. Not executed; needs a test with a deferring `TodayAdaptation`.

### B2. Hikes and walks are scored as slow runs (wrong assumption, verified)
`paceIsTrusted` only excludes science-`OTHER` (`Load.kt:176-177`), and WALK / HIKE are not OTHER (`ScienceMapping.kt:33-34`). So a hike gets rTSS from average speed against **running threshold speed**.
**Failing scenario:** a 5-hour mountain hike at 4 km/h (1.11 m/s) with average HR 130, runner's threshold speed 4.0 m/s, LTHR 165. Pace path: IF = 0.28, load = 0.28² × 5 × 100 ≈ **39**. HR path would give IF ≈ 0.74 (79% LTHR), load ≈ **270**. The next day's readiness, TSB and ACWR all treat a very hard day as a recovery jog. (Garmin hikes have no streams, so no grade adjustment is applied either.)

### B3. Strength, swims and unknown sports get a flat or HR-only guess (wrong assumption, verified)
- No HR (pool swim, strap-less gym): 42 load/hour regardless of content. An hour of heavy squats and an hour of yoga are identical, and both equal an easy hour of running.
- With HR: hrTSS from average HR against the **running** LTHR. Strength training has low average HR but high neuromuscular and eccentric cost, so load is understated exactly where next-day leg freshness matters. Cycling HR at a given effort runs lower than running HR, so rides are understated too.
- Yoga, pilates, rowing, elliptical, HIIT, skiing all fall to OTHER (`GarminMappers.kt:55`), so the app cannot tell leg-loading from non-leg-loading work.

### B4. One load number hides which kind of stress it is (design gap)
CTL built from cycling + running is used as "fitness" for a running plan, and the ACWR/ramp guardrails read the same blended series. A runner who adds three rides a week sees rising "fitness" and possibly an ACWR "high" flag that defers a run session, while running-specific tissue load did not change. Conversely, an injured runner who replaces running with cycling shows no break (documented at `daniels.md:751`) although impact load fell to zero.

### B5. Health Connect drops all non-run sessions (verified)
A user whose only source is Health Connect (non-Garmin watch) gets **no** cross-training at all (`HealthConnectReader.kt:104-105`), so their load is systematically lower than a Garmin user's for the same week.

### B6. Readiness is narrower than its name and partly circular (design gap, verified)
- Inputs are resting HR, TSB and ACWR only. HRV, sleep, stress, Body Battery and how the runner feels are collected and shown next to the score but do not affect it. A runner who slept 4 hours with HRV far below baseline can see "Readiness 100 · High".
- TSB and ACWR are both functions of the same load series, so load is counted twice and both are model outputs, not recovery measurements.
- In a normal marathon build TSB sits between −10 and −30, so the score is capped at 80–90 by design and falls to 50–65 in any hard week (TSB < −20 plus ACWR high = 65; TSB < −30 plus ACWR high = 50 → low → quality deferred). The score then mostly restates the plan's own load back to the runner.
- With fewer than 5 baseline RHR readings the level is UNKNOWN and never gates anything, even at TSB −40 (`Readiness.kt:191-201`).
- No subjective input exists except the illness check-in, which is not stored, so there is no history of soreness, mood, perceived effort or niggles.
- The sleep "target" is a fixed 7.0 h for everyone (`MetricCatalogue.kt:246`); HRV uses the raw ms value rather than ln(RMSSD), and Garmin's own `hrvStatus` is shown beside Stride's differently-computed status.

### B7. Number check is value-only, so it can pass invented prescriptions (verified by reading, not run)
`matchesFact` accepts any number equal to **any** fact, with sign ignored and ×100 allowed for every fact (`NumberCheck.kt:88-96`), and only digit numbers are checked (`NUMBER` regex, line 35).
- **Scenario 1:** FACTS has `this_week.runs: 4` and `fitness_ctl: 42`. The reply "Aim for 4 more weeks at about 42 km a week" passes: both numbers exist, though as different quantities.
- **Scenario 2:** fact `acwr: 0.9` also whitelists "90" (×100), so "hold 90 minutes on Sunday" passes.
- **Scenario 3:** "Add ten percent next week and take two rest days" has no digits and passes untouched.
The check is a real safeguard against fabricated metrics, but it does not prevent a new prescription built from existing values. A unit-aware check (number + adjacent unit must match the fact's key) would close most of this.

### B8. Smaller issues
- hrTSS is stored and sent to the coach as `"trimp"` (`MetricsPass.kt:270-274`); a true Banister TRIMP is also stored in a separate column. The coach is told a load is TRIMP when it is hrTSS.
- The "run-day streak" counts any day with any activity (`Calendar.kt:209-211`), and a daily streak rewards never resting, which works against the plan's own rest days.
- Shoes exist in the TS core but not on Android.
- The coach system prompt on the phone is 10 lines; the methodology, Explainer rule and scope limits of the TS prompt are not there, and at ~200 tokens it is far below any cacheable prefix.
- Coach cost is invisible to the user even though it is their key.

---

## 3. Evidence check

| Topic | What the evidence says | Strength | Sources |
|---|---|---|---|
| Strength training → running economy / performance | Heavy resistance (≥ 80% 1RM) improves running economy, more at higher speeds; plyometrics help at ≤ ~12 km/h; combined may be best; programmes should run ≥ 10 weeks, 2–3 sessions/week. Time-trial benefit exists but certainty is very low to moderate | Moderate for economy, low for performance; small trials | Llanos-Lagos 2024 (31 studies, 652 runners) https://pmc.ncbi.nlm.nih.gov/articles/PMC11052887/ ; Eihara 2022 https://pmc.ncbi.nlm.nih.gov/articles/PMC9653533/ ; Llanos-Lagos 2024 performance https://link.springer.com/article/10.1007/s40279-024-02018-z ; Balsalobre-Fernández 2016 https://pubmed.ncbi.nlm.nih.gov/26694507/ |
| Strength / exercise programmes → fewer running injuries | Pooled RCTs (9 trials, 1,904 runners) show **no significant reduction** in injury risk or rate; supervised programmes may do better (compliance). | Weak / null. Do not sell strength work as injury prevention | Wu 2024 https://pmc.ncbi.nlm.nih.gov/articles/PMC11127851/ ; knee-injury RCT review https://pubmed.ncbi.nlm.nih.gov/36150753/ |
| Concurrent training interference | 2021 meta-analysis: no interference for maximal strength or hypertrophy from adding aerobic work, regardless of order or frequency (explosive strength may suffer when same-session). No study found isolating same-day order for runners. The common "hard days hard, easy days easy" rule is coaching practice, not trial evidence | Moderate for no-interference; scheduling rules are practice-based | Schumann 2021 https://link.springer.com/article/10.1007/s40279-021-01587-7 ; 2023 network MA https://pmc.ncbi.nlm.nih.gov/articles/PMC10767279 |
| HRV-guided training | Matches or slightly beats predefined plans (SMD ≈ 0.2, mostly non-significant); fewer non-responders and fewer hard sessions done. Reviews overlap heavily and trials are small | Weak-to-moderate. Justifies HRV as one input that can **reduce** intensity, not as an oracle | Manresa-Rocamora 2021 https://www.ncbi.nlm.nih.gov/pmc/articles/PMC8507742/ ; Granero-Gallegos 2020 https://www.ncbi.nlm.nih.gov/pmc/articles/PMC7663087/ ; https://pubmed.ncbi.nlm.nih.gov/34489178/ |
| Subjective vs objective monitoring | Systematic review of 56 studies: self-reported measures respond to training load more sensitively and consistently than objective markers. A later review of single-item wellness questions found associations ranging from none to very large | Moderate; supports adding a 10-second self-report, with honest uncertainty | Saw 2016 https://pmc.ncbi.nlm.nih.gov/articles/PMC4789708 ; Duignan 2020 https://pmc.ncbi.nlm.nih.gov/articles/PMC7534939 |
| Sleep | Sleep deprivation moderately impairs endurance performance (SMD −0.52); sleep extension is the best-supported sleep intervention. Link between short sleep and injury in adult endurance athletes is limited / inconsistent (12 cohorts) | Moderate for performance, weak for injury | https://pubmed.ncbi.nlm.nih.gov/36472094/ ; https://pubmed.ncbi.nlm.nih.gov/29352373/ ; https://link.springer.com/article/10.1007/s40279-020-01416-3 |
| ACWR | Heavily criticised: ratio adds noise and statistical artefacts, arbitrary windows, no causal evidence; authors call for dismissing it. Defenders still cite 0.8–1.3 | Contested; treat as descriptive only | Impellizzeri 2020 https://opus.lib.uts.edu.au/handle/10453/141898 ; 2021 https://iris.univr.it/retrieve/e34cfb98-e922-4c2f-aab5-18583ab7e31b/Impellizzeri_What%20Role%20Do%20Chronic%20Workloads%20Play_SportMed_2021.pdf ; editorial https://pmc.ncbi.nlm.nih.gov/articles/PMC8138569 |
| Single-session spike | 5,205 runners, 588,071 sessions, 18 months: a run more than 10% longer than the longest run of the previous 30 days carried higher injury hazard (HRR 1.64 small, 1.52 moderate, 2.28 for > 100%). Observational, self-reported injuries, Garmin users, mean age 46 | Single large cohort; best available running-specific signal, not causal | Frandsen 2025 https://pmc.ncbi.nlm.nih.gov/articles/PMC12421110 |
| Cross-training for runners | Small, mixed studies: cycling / elliptical maintain VO2max and threshold but not time-trial performance. No validated conversion of cycling or swimming load into running load was found | Weak. Any "run-equivalent" factor is a labelled heuristic | https://core.ac.uk/outputs/149241040 ; https://pubmed.ncbi.nlm.nih.gov/29194186/ |
| Habit formation | Habits start forming around two months (medians 59–66 days) with huge individual range (4–335 days); habit interventions raise physical-activity habit strength (SMD 0.31), strongest in the first 12 weeks | Moderate, few PA-specific studies. No evidence found for or against streak counters specifically | Singh 2024 https://pmc.ncbi.nlm.nih.gov/articles/PMC11641623/ ; Ma 2023 https://pubmed.ncbi.nlm.nih.gov/37700303/ |
| Race fuelling | Guidelines: up to ~60 g/h single-source, up to 90 g/h mixed glucose + fructose; field data show marathoners average ~35 g/h. Higher intakes need gut training | Consensus guideline level | https://pmc.ncbi.nlm.nih.gov/articles/PMC6839090/ ; https://pubmed.ncbi.nlm.nih.gov/17465604/ |

Not found / not checked: session-RPE validity for strength load (search returned nothing specific); the IOC 2023 REDs consensus; implementation-intention trials for exercise. Treat anything in section 4 relying on those as unverified.

Implications for the project:
1. Stride already says ACWR is "one signal, not gospel" in the TS prompt, but the Android readiness score and STOP/WARNING text still use it as an injury-risk number ("a spike associated with elevated injury risk", `Safety.kt:131`). The single-session rule has better running-specific support and is trivial to compute.
2. Strength belongs in the product for performance (economy), with an honest note that injury prevention is unproven.
3. Readiness should combine measured recovery signals with a short self-report and show its parts; evidence does not support a single authoritative number.

---

## 4. Ranked recommendations

Impact H/M/L, effort S/M/L. All numbers come from tested engine code (TypeScript first, then Kotlin, with a golden); the LLM only words them.

### 1. Explainable readiness v2 ("Recovery" view) — Impact H, Effort M
- **Problem:** B6. The score ignores HRV and sleep, double-counts load, and gives no way to say "my legs are wrecked".
- **How:** Replace the single penalty sum with a small set of independent **signals**, each with its own value, personal baseline band, status and data age: resting HR (exists), HRV as 7-day ln(RMSSD) vs a 30–60 day band, sleep (last night and 7-day vs the runner's own typical, not a fixed 7 h), training strain (TSB only; drop ACWR from the score), and a 10-second morning self-report (legs, energy, sleep quality, niggle yes/no + location). The headline is a traffic-light with "3 of 5 signals normal" and a waterfall of what moved it; each row opens the existing metric detail page. Show "not enough data" per signal instead of a neutral 50. Rule for the plan stays one-directional: signals can only defer or ease.
- **Data:** all stored already except the self-report (new Room table; also gives the coach history).
- **Exists:** `Readiness.kt`, HRV/sleep tile engines, Today readiness card, deferral rules, morning notification.
- **Guardrail:** readiness may never add load or unlock a session (existing PLAN-033 rule); two or more signals out of band are needed to defer on non-RHR evidence; golden cases for missing data; copy says "signals, not a diagnosis".

### 2. Fix coach/plan disagreement and harden the number check — Impact H, Effort S
- **Problem:** B1 and B7.
- **How:** Build plan facts from the same `TodayAdaptation` the Today screen shows (adapted sessions + reasons + readiness reasons); add a `halted` fact so the coach refuses to explain a session on a STOP day. Make the number check unit-aware: a number followed by a unit (km, mi, min, bpm, %, weeks, days) must match a fact carrying that unit; restrict the ×100 rule to keys marked as ratios; reject digit-free quantity words next to units ("ten percent", "two more weeks").
- **Data:** none new.
- **Exists:** `PlanAdapt`, `NumberCheck.kt`, `coach-facts.json` golden.
- **Guardrail:** new golden cases for the three scenarios in B7 and for a deferred day; iOS parity test.

### 3. Sport-aware load: fix hikes/walks, add a "running load" lane — Impact H, Effort M
- **Problem:** B2, B3, B4, B5.
- **How:** (a) Stop trusting pace for WALK and HIKE; use HR, then duration with a sport-specific default intensity. (b) Keep the sport on every stored load and compute two series: **total load** (all sports, for general fatigue / readiness) and **running load** (runs only, for run fitness, ramp guardrails and long-run rules). Show them as a stacked chart by sport. (c) Carry sport through to science instead of collapsing to OTHER, add missing Garmin keys (yoga, pilates, rowing, elliptical, HIIT, skiing), and read non-run exercise sessions from Health Connect. (d) Download FIT for non-run activities with HR so zones exist. (e) Add an optional session-RPE (1–10) on any activity, used as load = RPE × minutes scaled to the runner's own history when HR is missing (strength, swims).
- **Data:** existing activities; new `sport` on daily-load rows; optional RPE.
- **Exists:** fallback chain in `Load.kt`, `SportType`, trainingDays.
- **Guardrail:** engine version bump triggers a full recompute (mechanism exists); any cross-sport factor is a documented constant in `docs/science` labelled a heuristic (evidence is weak); run guardrails read running load only; golden for the hike scenario.

### 4. Strength and mobility module that fits around hard days — Impact H, Effort L
- **Problem:** nothing exists, and it is the best-evidenced non-running lever for economy.
- **How:** A small deterministic scheduler in the engine places 2 sessions/week (1 in peak, 0–1 short maintenance in taper, none in the last 5–7 days) using the plan's own day types: prefer the same day as a quality run (later in the day) or the day after, never the day before a quality or long run, never on a full rest day unless the runner opts in. Three templates by equipment (bodyweight / dumbbells / gym) and phase (base: build load and technique; build: heavy lower-body + calf work; peak: low volume, keep intensity; taper: activation only), plus a 10-minute mobility/drills routine attachable to easy days. Sessions appear as secondary rows in the plan day, can be marked done, auto-match to a Garmin `strength_training` activity, and export to the calendar. Completion feeds the load lane from item 3.
- **Data:** equipment and experience (two profile questions); plan days (exists); Garmin strength activities (exists).
- **Exists:** `CROSS_TRAINING` workout type, plan day lanes, plan matcher, `.ics` export.
- **Guardrail:** a tested rule set (no strength < 24 h before Q or long run; cap at 2/week; removed first when readiness is low or illness is reported; dropped in race week); content is a fixed reviewed library, not LLM-generated; copy states the benefit is running economy and that injury prevention is not established.

### 5. Daily coach: conversational, grounded and proactive — Impact H, Effort L
- **Problem:** the phone coach is a single explain button with no questions, memory or initiative.
- **How:** (a) **Ask anything** chat using tool calls over the existing fact tools (`get_training_load`, `get_plan_week`, `get_training_paces`... already defined in `packages/core/src/coach/tools.ts`; port the read-only ones to `core:shared`). The model can fetch facts but never write. (b) **Screen every user message** with `detectRedFlags` before any network call; a STOP returns the fixed safety text and no LLM call. (c) **Proactive cards** triggered by deterministic rules in code, with the LLM only wording them: post-run debrief after sync, Sunday week review + week ahead, "tomorrow is your long run" prep, a readiness-changed note, a missed-session nudge that offers the existing re-plan. Each card works offline with a templated sentence and upgrades to LLM prose when a key and network exist. (d) **Proposals, not actions:** when the runner asks to move or swap a session, the coach calls the existing re-plan / defer functions in dry-run and shows a diff the user confirms; the guardrails decide. (e) Port the richer TS system prompt (methodology, Explainer rule, scope limits) and cache it; keep Haiku 5.5 as default with an optional "deeper answers" model setting; show token usage and an estimated cost per month from the response `usage`.
- **Data:** everything already computed; local conversation history (Room, user-deletable, included in export/erase).
- **Exists:** facts builders, number check, safety layer, re-plan, morning notification worker, TS tools and prompts, LLM audit log (TS).
- **Guardrail:** tool results are the only source of numbers and every reply passes the (hardened) number check; the coach cannot change the plan without a user tap and a guardrail pass; medical / nutrition-prescription / rehab questions get a fixed referral; an offline eval suite of golden prompts (the parked COACH-005 idea) gates prompt changes; the Garmin-terms caveat and "what is sent" card extend to chat; per-day request cap.

### 6. Replace ACWR-as-injury-risk with a single-run spike guard — Impact M, Effort S
- **Problem:** ACWR is contested; the readiness and red-flag copy present it as injury risk.
- **How:** Add `longestRun30d` and flag any planned or completed run more than 10% longer than it (Frandsen 2025). Use it as a plan guardrail and an explanatory tile; rename "load ratio" copy to describe load change, not injury probability; remove ACWR from the readiness score (item 1).
- **Data:** run distances (exists).
- **Exists:** long-run caps in `LoadGuardrail.kt`, ACWR series.
- **Guardrail:** guardrail test on every generated plan; copy says "associated with", cites one observational study.

### 7. Goals beyond a race, and habit design that respects rest — Impact M, Effort M
- **Problem:** only dated race goals; the daily streak rewards skipping rest.
- **How:** Add a "no race" mode (maintain / build base / return from break) reusing Daniels phase I/II weeks; make the headline streak **weeks on plan** (sessions completed ÷ planned, rest days count as kept) with a small number of "life happens" passes; show plan adherence and a consistency heat-map; let the runner pin a time-of-day cue for the morning report and a weekly review (habit research supports stable cues and the first ~8–12 weeks as the critical period).
- **Data:** plan progress (exists), calendar loads (exists).
- **Exists:** streak engine, calendar heat-map, plan progress matching.
- **Guardrail:** no mechanic may reward exceeding the plan or training through a deferral, illness or STOP day; tested.

### 8. Fuelling and long-run practice notes — Impact M, Effort S–M
- **Problem:** nutrition is absent; marathoners under-fuel in practice.
- **How:** Engine computes per-session carbohydrate **ranges** from duration using the published guideline bands (nothing under ~60–75 min; 30–60 g/h to ~2.5 h; up to 90 g/h mixed sources beyond) and marks 4–6 long runs as "practice race fuelling"; the race-day pace plan gains a gel/fluid schedule the runner edits. Presented as general guidance with sources.
- **Data:** session durations, race pace plan (exist); optional products the runner uses.
- **Exists:** pace-plan in TS core; plan sessions.
- **Guardrail:** ranges only, from a constants table with citations; no body-weight targets, calorie deficits, supplements or weight-loss advice; the coach refers such questions to a dietitian.

### 9. Shoes on Android and smaller fixes — Impact L–M, Effort S
Port the TS shoe ledger (retire-soon warning) to Android; label hrTSS correctly instead of "trimp"; personalise the sleep target from the runner's own median; use ln(RMSSD) for HRV bands and show Garmin's status only as a secondary label; store the illness check-in so the plan and coach can see "day 2 of a cold".

---

## 5. Uncertain or not verified

- B1 (coach vs adapted today) is inferred from the call sites; I did not run it. If a sync-time adaptation rewrites the saved plan for readiness deferrals, the mismatch is limited to check-ins and same-day changes.
- The number-check scenarios were derived from the regexes, not executed.
- Load figures in B2/B3 use the constants in `Load.kt` with illustrative athlete anchors.
- I did not read the Compose screens in detail (other researchers cover UX), the iOS coach, or `HealthConnectSyncer.kt` deduplication.
- Whether Garmin's Personal API returns FIT files and useful summaries for strength/yoga activities, and whether Garmin's terms caveat changes for chat-style use, was not checked.
- Cross-sport load equivalence has no validated formula; any factor is a judgement call the maintainer should make explicitly.
- Web evidence was gathered from search summaries of the cited papers, not full-text reads; effect sizes should be re-checked before being quoted in product copy.
