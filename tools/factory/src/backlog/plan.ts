import type { WorkstreamBacklog } from '../types.ts';
import { PLAN_README } from './plan-readme.ts';

/**
 * Race planning · Daniels VDOT (decided 2026-12-09).
 *
 * Today Stride has a correct Daniels–Gilbert VDOT kernel (`packages/core/src/science/vdot.ts`)
 * but the planner ignores it: paces are threshold × fixed fractions, every race distance gets
 * the same base/build/peak/taper template, sessions are one pace for one duration, and none of
 * Daniels' per-session volume caps exist. This workstream rebuilds race planning on Jack
 * Daniels' *Daniels' Running Formula*, 4th ed. (Human Kinetics, 2022; "DRF4"), backed by the
 * peer-reviewed literature where Daniels is silent or contradicted (Frandsen 2025 single-run
 * spike rule, Bosquet 2007 / Wang 2023 taper, Vickers & Vertosick 2016 marathon realism).
 *
 * Evidence discipline: Daniels table values are pinned with tolerances and spot-checked by a
 * human against the printed book (PLAN-006), because they were transcribed from page images.
 * Weak-evidence numbers (engineering defaults) are named constants with a comment saying so,
 * never silent hard rules.
 *
 * Kotlin parity strategy: new functions write NEW golden files that `GoldenParityTest.kt` does
 * not read yet, so TS work lands without touching Android. Only PLAN-004 and PLAN-049 change
 * Kotlin-pinned goldens, and they port Kotlin in the same PR. The legacy `buildPlanSkeleton`
 * stays (Android parity, ENGINE-003) until PLAN-049 cuts Android over.
 *
 * Look: "Lanes and splits" on the Night track brand. Plan = cyan #22D3EE, done/race = lime
 * #A3E635, caution/hard = amber #F59E0B, easy/neutral = slate #94A3B8, zones = the existing
 * `chart.zones[0..4]` tokens (E, M, T, I, R). Barlow Condensed 700 for hero numerals only,
 * Inter with `tabular-nums` for everything else. Never colour alone (letters, position or
 * height carry the meaning). Never Strava orange (#FC5200) as a brand colour (GOAL.md §4).
 *
 * Phase is MVP so the dispatcher (FOCUS_PHASE = MVP) hands these out; all of it is
 * local-first and offline-testable.
 */
const GATE = '`pnpm check` and `pnpm verify` green';
const WEB_GATE =
  '`pnpm --filter @stride/web e2e` green (Playwright + axe WCAG 2.1 AA, light and dark)';
const ANDROID_GATE =
  'Android CI green (`pnpm check:android`); Roborazzi baselines re-recorded on Linux CI via the `record-screenshots` workflow input, never on Windows';
const GOLDEN =
  'New cases added to `scripts/science-golden.mts`; `pnpm science:golden` regenerated and `pnpm science:golden --check` passes';
const STRAVA_ATTR =
  'Every new UI that shows Strava-sourced data keeps "View on Strava" links and the "Powered by Strava" attribution (GOAL.md §4)';
const PINNED =
  'Kotlin-pinned goldens read by `GoldenParityTest.kt` (`vdot.json`, `anchors.json`, `race.json`, `planner.json`, `seed.json`, `guardrail.json`, `readiness.json`, `calendar.json`, `load.json`, `pmc.json`, `zones.json`) are byte-identical to `main`; the new golden file gets a row in `contracts/science-golden/README.md` marked "not ported to Kotlin yet"';
const GUARDRAIL_TEST =
  'Ships with a guardrail test (AGENTS.md rule 2): a property-style case in `packages/core/test/guardrail.test.ts` (or a `*.guardrail.test.ts`) proves every plan this feature can produce passes `validatePlan`';
const DEFAULTS_RULE =
  'Every engineering default or weak-evidence number is a named exported constant whose comment says "engineering default" and cites its source; Daniels table values cite chapter and table';
const SCHEMA_RULE =
  'Schema changes are additive and optional: a `plan.json` written by `main` (committed fixture) still parses, no enum value is added, removed or renamed (`PlanPhase`, `WorkoutType`, `IntensityLabel` feed stored plans, the LLM structured-output schema and Android), and Android `StoredPlan` (`PlanRepository.kt:33`, `ignoreUnknownKeys = true`) still decodes it';
const DETERMINISM = 'Demo output is byte-identical across two runs with `STRIDE_NOW` pinned';

export const backlog: WorkstreamBacklog = {
  workstream: {
    key: 'PLAN',
    title: 'Race planning · Daniels VDOT',
    area: 'race-plan',
    description:
      "Rebuild Stride's race planning on Jack Daniels' VDOT method (Daniels' Running Formula, 4th ed.) and the peer-reviewed evidence around it. One authoritative current VDOT with provenance; Daniels' E/M/T/I/R paces pinned to his tables; structured workouts (warm-up, reps, recoveries, cool-down) from his workout library; per-session intensity caps, the single-run spike rule and an evidence-based progressive taper as guardrails; distance-specific seasons built from Daniels' Phases I–IV and the marathon 2Q plan, shaped by the runner's available days and goal time; plans that adapt to new races, missed training, illness and readiness without ever adding load; and a \"Lanes and splits\" experience (season strip, pace ladder, workout shape glyphs, caps bars, VDOT chart with a prediction band) on web, CLI, MCP and Android, with full Android parity including the adaptive plan. Every number is computed and tested in `packages/core` (compute-in-code, reason-in-LLM); every plan feature ships with a guardrail test.",
    readme: PLAN_README,
  },
  epics: [
    {
      key: 'PLAN-E1',
      title: 'Daniels engine',
      phase: 'MVP',
      summary:
        "The numbers everything else stands on: Daniels training paces (E as a range, M as predicted marathon pace, T, I, R by his offset rule) pinned to Table 5.2, the detraining/return/recovery/altitude tables, one authoritative current-VDOT resolver with provenance replacing four conflicting definitions, and a realistic marathon prediction range (individual Riegel exponent, Vickers–Vertosick, Tanda) instead of Daniels' optimistic point estimate.",
    },
    {
      key: 'PLAN-E2',
      title: 'Structured workouts & guardrails',
      phase: 'MVP',
      summary:
        "Sessions become structured (warm-up, work, recovery, cool-down, reps, pace ranges) via an additive `steps` field, generated from a deterministic Daniels workout library (Tables 4.1–4.4). The guardrail learns Daniels' per-session caps (T ≤ 10%, I ≤ min(8%, 10 km) with ≤ 5-min bouts, R ≤ min(5%, 8 km) with ≤ 2-min bouts, M ≤ min(20%, 29 km), long run ≤ 25–30% and 150 min) and the evidence-based load rules (Frandsen 2025 single-run spike, 48 h between hard sessions).",
    },
    {
      key: 'PLAN-E3',
      title: 'Season builder',
      phase: 'MVP',
      summary:
        "Distance-specific seasons: Daniels Phases I–IV allocated by his 24-slot priority list for any plan length, stepwise mileage (hold 3+ weeks, then +1 mile per weekly run), the runner's available days and long-run day, 5k/10k/half plans and the marathon 2Q plan, an evidence-based progressive taper, and the goal time carried end to end with a realism check. TS surfaces cut over to it; the coach narrates the structured sessions without breaking the cached prompt prefix.",
    },
    {
      key: 'PLAN-E4',
      title: 'Adaptive plan',
      phase: 'MVP',
      summary:
        "The plan stops being a one-shot snapshot. Activities are matched to sessions and progress is stored durably; remaining weeks can be re-planned while completed history stays untouched; new races or time trials re-derive paces no more often than Daniels allows; missed days, illness and breaks apply Daniels' return tables; readiness defers hard sessions but never adds load.",
    },
    {
      key: 'PLAN-E5',
      title: 'Lanes & splits',
      phase: 'MVP',
      summary:
        'The plan drawn the way a timing company draws a night track meet: a season strip, week lanes with workout shape glyphs, a pace ladder, intensity bars against Daniels caps and a VDOT step chart with a prediction band, on web and Android, plus rich CLI output, structured ICS, a methods page with citations behind every "why this pace?" link, and Kotlin ports for golden parity.',
    },
    {
      key: 'PLAN-E6',
      title: 'Android: adaptive plan & parity',
      phase: 'MVP',
      summary:
        'Everything the web gets, the Solo Garmin Android app gets too, computed on device. Kotlin ports (golden-exact) of activity matching, re-planning, VDOT checkpoints and disruption handling; durable plan progress in Room filled at Garmin sync; checkpoints, gaps and Garmin resting-HR readiness evaluated after every sync and applied through re-plan with one-level undo; day statuses, mark done/skipped, re-plan banner, illness check-in and deferred sessions in the UI; the VDOT progression chart with a prediction band; Daniels-aware coach facts and "why this pace?"; and calendar export with structured steps.',
    },
    {
      key: 'PLAN-E7',
      title: 'Sessions on the watch without a cable',
      phase: 'Next',
      summary:
        "Solo work after v1: get the day's Daniels session onto a Garmin watch with no USB copy. Starts with the PLAN-070 spike, a Connect IQ watch app fed by the Stride phone app over the Connect IQ Mobile SDK; the FIT workout files (PLAN-068/069) stay the fallback.",
    },
  ],
  issues: [
    // ── PLAN-E1 Daniels engine ───────────────────────────────────────────────
    {
      key: 'PLAN-001',
      epic: 'PLAN-E1',
      title: 'Daniels training paces from VDOT, pinned to Table 5.2',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** \`trainingSpeeds(vdot)\` (\`packages/core/src/science/vdot.ts:53-62\`) uses fixed fractions E 70 / M 84 / T 88 / I 98 / R 110 % of VDOT and is dead code in production (only the golden script and the Kotlin parity test call it). The planner instead uses threshold speed × \`INTENSITY[type].paceIf\` (\`packages/core/src/coach/planner.ts:59-70,111\`), which at VDOT 50 gives easy 5:40, "tempo" 4:44, interval 4:10, repetition 3:52 /km against Daniels' E 4:56–5:34, M 4:31, T 4:15, I 3:55, R 87 s/400. E is a single value, M is 6 s/km too fast at VDOT 50 (25 s/km at VDOT 30), and I/R contradict \`zones.ts:37-48\`.

**Rules** (DRF4 ch. 5, Table 5.2; reproduce all 56 rows VDOT 30–85 within the tolerances below):
- \`velocityAtVo2(x)\` m/min = (−0.182258 + √(0.182258² + 4·0.000104·(x + 4.6))) / (2·0.000104) — the inverse of \`vo2FromVelocity\`.
- **T** = velocityAtVo2(0.88·VDOT). **I** per km = velocityAtVo2(0.975·VDOT); I per 400 m = velocityAtVo2(0.98·VDOT).
- **E** is a range: slow end velocityAtVo2(0.63·VDOT); fast end velocityAtVo2((0.717 + 0.00028·VDOT)·VDOT).
- **M** = \`predictRaceTimeSec(VDOT, 42195)\` / 42.195 s/km plus a low-VDOT offset (s/km): 30→11, 31→11, 32→9, 33→8, 34→7, 35→6, 36→5, 37→5, 38→4, 39→4, 40→2.5, 41→2, 42→2, 43→1.4, 44→1.3, 45→0.9, ≥46→0, linear between. Below VDOT 30 use Table 5.3 (M/km: VDOT 20 9:34, 25 8:10, 30 7:03).
- **R** per 400 = I per 400 − 6 s (VDOT ≥ 50), − 7 s (48–49), − 8 s (≤ 47). R200 = R400/2, R300 = 0.75·R400, R600 = 1.5·R400, R800 = 2·R400, rounded to whole seconds.
- **Bout limits** (D1/D2): an I rep never exceeds 5 min and an R rep about 2 min, so the split is \`null\` where the book leaves it blank: I 1000 first at VDOT 37, I 1200 at 46, I mile at 66; R 400 at 34, R 600 at 56, R 800 at 77.
- Valid VDOT 20–85; outside, clamp and set \`outOfTable: true\`.

**Fixture rows** (Table 5.2, metric, m:ss or seconds; transcribed from page images — PLAN-006 has a human check them against the printed book):

| VDOT | E /km | M /km | T 400 | T /km | I 400 | I /km | R 200 | R 400 |
|---|---|---|---|---|---|---|---|---|
| 30 | 7:27–8:14 | 7:03 | 2:33 | 6:24 | 2:22 | – | 67 | – |
| 35 | 6:36–7:21 | 6:10 | 2:16 | 5:40 | 2:05 | – | 58 | 1:57 |
| 40 | 5:56–6:38 | 5:29 | 2:02 | 5:06 | 1:52 | 4:42 | 52 | 1:44 |
| 45 | 5:23–6:03 | 4:57 | 1:51 | 4:38 | 1:42 | 4:16 | 47 | 94 |
| 50 | 4:56–5:34 | 4:31 | 1:41 | 4:15 | 93 | 3:55 | 43 | 87 |
| 51 | 4:52–5:29 | 4:27 | 1:40 | 4:11 | 92 | 3:51 | 43 | 86 |
| 55 | 4:34–5:10 | 4:10 | 94 | 3:56 | 87 | 3:37 | 40 | 81 |
| 60 | 4:15–4:49 | 3:52 | 88 | 3:40 | 81 | 3:23 | 37 | 75 |
| 65 | 3:59–4:31 | 3:37 | 82 | 3:26 | 76 | 3:10 | 35 | 70 |
| 70 | 3:44–4:15 | 3:24 | 77 | 3:14 | 71 | 2:59 | 32 | 65 |
| 75 | 3:32–4:01 | 3:12 | 74 | 3:04 | 67 | 2:49 | 30 | 61 |
| 80 | 3:21–3:49 | 3:01 | 70 | 2:54 | 64 | 2:41 | 29 | 58 |
| 85 | 3:11–3:38 | 2:52 | 66 | 2:46 | 61 | 2:33 | 27 | 55 |

Per mile at VDOT 50: E 7:57–8:58, M 7:17, T 6:50. I 1200: VDOT 50 4:40, VDOT 60 4:03. R 600 at VDOT 60: 1:52.

**Tolerances:** T and I ±1 s/km and ±1 s/400; E bounds ±2 s/km; M ±1 s/km; R by the offset rule exactly.

**Constraints.** Do **not** change \`trainingSpeeds\` or \`thresholdSpeedFromVdot\`: \`vdot.json\` is Kotlin-pinned. Mark \`trainingSpeeds\` \`@deprecated\` pointing at \`danielsPaces\`. ENGINE-004 (#253) says "paces from VDOT trainingSpeeds"; leave a note in the PR that it should use \`danielsPaces\`.`,
      acceptance: [
        '`packages/core/src/science/daniels.ts` exports `velocityAtVo2`, `danielsPaces(vdot)` returning E range, M, T, I, R as sec/km, sec/mile and sec/400 m, plus R 200/300/400/600/800, I 400/1000/1200/mile and T 400/1000/mile splits (`null` where the bout limit blanks them), and `outOfTable`',
        'Every fixture row above passes within the stated tolerances; the VDOT 51 worked example (E 4:52–5:29, M 4:27, T 4:11, I 3:51, R 86/400) passes',
        'Bout-limit blanks match the book (I 1000 from VDOT 37, I 1200 from 46, I mile from 66, R 400 from 34, R 600 from 56, R 800 from 77)',
        'Low-VDOT M offset and Table 5.3 handling covered at VDOT 20, 25, 30, 35, 40, 45, 46',
        '`trainingSpeeds` unchanged and marked `@deprecated`',
        'New `contracts/science-golden/daniels-paces.json`',
        GOLDEN,
        PINNED,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/daniels-paces.test.ts`: table-driven over the fixture rows with explicit tolerances; monotonicity property (higher VDOT → every pace faster) for VDOT 20–85 in 0.5 steps',
        '`pnpm --filter @stride/core exec vitest run daniels-paces`',
        '`pnpm science:golden --check`',
        GATE,
      ],
      files: [
        'packages/core/src/science/daniels.ts',
        'packages/core/src/science/vdot.ts',
        'packages/core/src/science/index.ts',
        'packages/core/test/daniels-paces.test.ts',
        'scripts/science-golden.mts',
        'contracts/science-golden/daniels-paces.json',
        'contracts/science-golden/README.md',
      ],
    },
    {
      key: 'PLAN-002',
      epic: 'PLAN-E1',
      title: 'Daniels adjustment tables: breaks, return load, post-race days, altitude',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** Stride never lowers VDOT after time off, has no return-to-running prescription, no post-race recovery rule and no altitude model (\`planner.ts:275-313\` handles heat for the next workout only). Daniels publishes all four as tables. These are pure functions consumed by the resolver (PLAN-003), the season builder and the adaptive plan (PLAN-033).

**Table 9.1 — VDOT after a break** (DRF4 ch. 9). FVDOT-1 = no leg-based aerobic cross-training; FVDOT-2 = with it. Closed forms, exact on every row:
- FVDOT1(d) = d ≤ 5 ? 1 : max(0.800, 1 − 0.0030·(d − 5))
- FVDOT2(d) = d ≤ 5 ? 1 : max(0.900, floor to 3 decimals of (1 − 0.0015·(d − 5)))
- Rows (days: F1/F2): 6: .997/.998, 7: .994/.997, 10: .985/.992, 14: .973/.986, 21: .952/.976, 28: .931/.965, 35: .910/.955, 42: .889/**.944** (the V.O2 web page's .994 is an erratum; the book and its text say .944), 49: .868/.934, 56: .847/.923, 63: .826/.913, 70: .805/.902, ≥72: .800/.900.
- Weight adjustment before the factor (Figure 9.2): vdot × preBreakKg / currentKg (book example 50 × 60 / 63.1 = 47.5).

**Table 9.2 — load on return** (all E running; load = % of pre-break weekly distance; the return period lasts as long as the break):
- ≤ 5 days: 5 days E at ≤ 100%.
- 6–28 days: first half at 50%, second half at 75% (6 d → 3 + 3; 28 d → 14 + 14).
- 29–56 days: thirds at 33%, 50%, 75% + strides (29 d → 9 + 10 + 10; 56 d → 18 + 19 + 19).
- > 8 weeks: five 3-week blocks: 33% (≤ 48 km/wk), 50% (≤ 64), 70% + strides (≤ 97), 85% + strides and R (≤ 121), 100% + strides, T and R (≤ 145).
- Book example: 6 weeks off with cross-training, 60 mi/week before → VDOT × 0.944 and two weeks each at 20, 30 and 45 mi/week.

**Post-race recovery** (DRF4 ch. 8, 13, 15, 16): \`easyDaysAfterRace = round(distanceM / 3000)\` → 5k 2, 10k 3, 15k 5, half 7, marathon 14. Easy days before a race: 2 ordinary, 3 important (ch. 11, 13, 16).

**Altitude** (DRF4 ch. 6, Table 6.1, acclimatised runners; seconds added to a sea-level race of 5/10/20/30 min):
- 1000 m: 1.5 / 4.25 / 9.75 / 15.25
- 1500 m: 3.75 / 12.5 / 30.0 / 47.5
- 2000 m: 6.0 / 21.0 / 51.0 / 81.0
- 2250 m: 7.75 / 25.5 / 61.0 / 96.5
- Above 5 min the added time is linear: A5 + rate·(t − 5), rates 0.55 / 1.75 / 3.0 / 3.55 s per race minute. Bilinear interpolation inside the table; 0 below 750 m (engineering default); clamp above 2250 m with \`outsideSource: true\`; beyond 30 min extend linearly with \`extrapolated: true\`; races ≤ 800 m are not slowed.
- Training paces at about 2100–2250 m: E and L by feel (unchanged), R unchanged (lengthen recoveries), I +3–4 s/400, T +8–10 s/km. Scale linearly from 0 at 750 m (engineering default).

**Heat cross-check only.** Daniels' Table 6.2 is marathon-only and temperature-only: +0.278% of time per °C above 12.8 °C (valid to 32.2 °C). Stride's temperature + dew-point model (\`packages/core/src/science/heat.ts\`, RACE-022) stays primary. Add \`danielsMarathonHeatFactor\` as a documented cross-check in tests only; nothing applies both.

**Conditions normalisation:** \`normalizeVdotForConditions(raw, { altitudeM?, tempC? })\` returns \`{ raw, normalized, adjustments[] }\` and never replaces the raw value (DRF4 ch. 5: compare like conditions).`,
      acceptance: [
        '`packages/core/src/science/daniels-adjust.ts` exports `detrainingFactor(days, { crossTraining })`, `weightAdjustedVdot`, `returnToRunPlan(breakDays, preBreakWeeklyKm)` (per-day load fractions and caps), `easyDaysAfterRace(distanceM)`, `altitudeRaceAdjustmentSec(raceSec, altitudeM)`, `altitudeTrainingPaceAdjust(paces, altitudeM)`, `normalizeVdotForConditions`',
        'Every Table 9.1 row in both columns is exact, including 42 days → 0.944 with cross-training; the book example (6 weeks, 60 mi/week, cross-training) reproduces 0.944 and 20/30/45 mi weeks',
        'Table 9.2 split examples (6, 28, 29, 56 days) reproduce exactly; `easyDaysAfterRace` gives 2/3/5/7/14 for 5k/10k/15k/half/marathon',
        'All Table 6.1 cells reproduce to 0.01 s; interpolation, clamp and extrapolation flags tested',
        'A test documents that `danielsMarathonHeatFactor` and the existing dew-point model agree within 1% for a marathon at dew point ≤ 5 °C; no code path applies both',
        'New `contracts/science-golden/daniels-adjust.json`',
        DEFAULTS_RULE,
        GOLDEN,
        PINNED,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/daniels-adjust.test.ts` (table-driven for 9.1, 9.2, 6.1; property: factors monotonically non-increasing in days)',
        '`pnpm science:golden --check`',
        GATE,
      ],
      files: [
        'packages/core/src/science/daniels-adjust.ts',
        'packages/core/src/science/index.ts',
        'packages/core/test/daniels-adjust.test.ts',
        'scripts/science-golden.mts',
        'contracts/science-golden/daniels-adjust.json',
        'contracts/science-golden/README.md',
      ],
    },
    {
      key: 'PLAN-003',
      epic: 'PLAN-E1',
      title: 'One authoritative current-VDOT resolver with provenance and time trials',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**Why.** Stride has four conflicting definitions of "current VDOT":
1. Profile anchor: best-ever whole-activity VDOT, no recency or decay (\`packages/core/src/science/anchors.ts:46-74\`; applied only if threshold/LTHR are missing, \`sync.ts:285-298\`).
2. Race recalibration: best confirmed race in 56 days, only if it beats the anchor, so the anchor never goes down (\`science/race.ts:444-467\`, called each sync \`sync.ts:350-360\`).
3. Plan seed: best VDOT of any run ≥ 10 min and ≥ 3 km in 56 days, from whole-run average pace, so it underestimates (\`science/seed.ts:26-33,65-68\`), preferred over the profile (\`planner.ts:614-616\`).
4. Predictions: most recent race ≤ 120 days, else the profile anchor (\`science/predictions.ts:234-303\`).

Build one resolver that every new PLAN feature uses. PLAN-004 later routes the Kotlin-pinned anchor/race paths through it.

**Rules** (DRF4 ch. 2, 5, 10, 16; numbers marked [default] are engineering defaults — Daniels says only "recent" and "current"):
- Valid inputs: 1500 m to 44.3 km and 3.5–300 min (below 3.5 min the fraction curve is extrapolating). Lab VO2max is never an input (ch. 5).
- Recency [default]: full weight ≤ 56 days; \`stale\` 57–112 days; > 112 days only when nothing else exists, then \`freshness: 'expired'\` and a "make a conservative estimate" reason (ch. 16).
- Selection: highest VDOT among valid in-window candidates after \`normalizeVdotForConditions\` (ch. 5 "it is usually just fine to use your highest value"). For a marathon goal restrict to races ≥ 10 km when any exist (ch. 16: "a race distance of at least 10K. The longer and more recent the race, the better").
- Time trials: accepted with \`source: 'time_trial'\`; a time trial never lowers an in-window race VDOT (solo efforts underperform races) [default].
- Training-run estimate (today's \`fitnessSeed\` VDOT) only when no race, time trial or user-entered profile value exists, flagged \`underestimate: true\`.
- Apply \`detrainingFactor\` (PLAN-002) for the current gap with no running of ≥ 6 days, computed from the durable daily-load series.
- Never lower VDOT because of one slower race (ch. 2 "prove to me in a race"); lower only via the break factor or an expired source.

**Time trials.** Add a durable \`TimeTrial\` record (date, distanceM, timeSec, optional altitudeM/tempC, note) in \`packages/schemas\` and the local store (\`time-trials.json\`), with CLI \`stride time-trial add --distance <m> --time <m:ss> [--date] [--altitude] [--temp]\` and \`POST /time-trials\` (writes unless \`demo: true\`, like \`POST /wellness\`). Demo fixtures get no time trial, so existing demo output does not move.`,
      acceptance: [
        '`packages/core/src/science/vdot-resolver.ts` exports `resolveCurrentVdot(input)` returning `{ vdot, raw, source: race|time_trial|profile|training, sourceRef, ageDays, freshness: fresh|stale|expired, underestimate, adjustments[], candidates[] }` with a rejection reason per unused candidate',
        'Table-driven tests: newest-vs-highest selection, marathon ≥ 10 km restriction, stale/expired windows, time trial below an in-window race is ignored, time trial above it wins, 3.4-min effort rejected, 21-day break applies 0.952 (0.976 with cross-training), training estimate only as last resort',
        '`TimeTrial` schema, store file, CLI command and `POST /time-trials` (demo read-only, `{ error, requestId }` on bad input)',
        'Profile anchors, race recalibration, `fitnessSeed` and `predictRaces` behaviour is unchanged in this PR (PLAN-004 and PLAN-005 switch them)',
        'New `contracts/science-golden/vdot-resolver.json`',
        DEFAULTS_RULE,
        GOLDEN,
        PINNED,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/vdot-resolver.test.ts`',
        '`apps/cli/test/time-trial.test.ts`, `apps/api/test/time-trials.test.ts` (scratch `STRIDE_DATA_DIR`)',
        '`packages/schemas` test that a store without `time-trials.json` loads',
        GATE,
      ],
      files: [
        'packages/core/src/science/vdot-resolver.ts',
        'packages/schemas/src/race.ts',
        'packages/core/src/store/index.ts',
        'apps/cli/src/commands/time-trial.ts',
        'apps/cli/src/index.ts',
        'apps/api/src/app.ts',
        'scripts/science-golden.mts',
        'contracts/science-golden/vdot-resolver.json',
      ],
      dependsOn: ['PLAN-002'],
    },
    {
      key: 'PLAN-004',
      epic: 'PLAN-E1',
      title: 'Route anchors and race recalibration through the resolver (TS and Kotlin)',
      phase: 'MVP',
      priority: 'medium',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**Why.** After PLAN-003 the resolver exists but the profile anchor still disagrees with it:
- Precedence is inconsistent: \`resolveThresholdSpeed\` prefers \`thresholdSpeedMps\` over \`vdot\` (\`packages/core/src/science/anchors.ts:26-30\`) while \`currentAnchorVdot\` prefers \`vdot\` (\`science/race.ts:421-425\`).
- \`DEMO_PROFILE\` contradicts itself: threshold 3.33 m/s but VDOT 50, which implies 3.92 m/s (\`packages/core/src/fixtures.ts:26,30\`).
- Race recalibration only ever raises the anchor (\`race.ts:444-467\`), so detraining never shows.
- Android: \`ScienceMetricsRecomputer.kt:72-82\` builds the profile from user values + \`estimateAnchors\`; \`recalibrateAnchorsFromRaces\` is ported (\`android/core/science/.../race/Race.kt:509\`) but has no production caller.

This PR changes Kotlin-pinned goldens (\`anchors.json\`, \`race.json\`, possibly \`planner.json\`/\`seed.json\` through the demo profile), so it **ports the resolver to Kotlin in the same PR** and keeps \`GoldenParityTest\` green.

**Decisions to implement:**
- One precedence rule everywhere: a user-entered threshold pace wins (source \`user\`); otherwise threshold speed = \`thresholdSpeedFromVdot(resolved VDOT)\`.
- Recalibration follows the resolver, including the break factor (it may go down after a layoff, never because of one slow race).
- Fix \`DEMO_PROFILE\` so threshold and VDOT agree. Regenerate every golden and snapshot this moves (\`coach-golden\` snapshot, smoke expectations) and explain each diff in the PR.
- Android: port \`resolveCurrentVdot\` (+ \`detrainingFactor\`) to \`core:science\` and call recalibration from \`ScienceMetricsRecomputer\` after Garmin sync.
- Bump \`Science.ENGINE_VERSION\` (\`android/core/science/.../Science.kt:13\`) so cached derived metrics recompute.`,
      acceptance: [
        '`anchors.ts` and `race.ts` use `resolveCurrentVdot`; one documented precedence rule, tested in both orders',
        '`DEMO_PROFILE` threshold equals `thresholdSpeedFromVdot(vdot)` within 0.01 m/s',
        'A 6-week layoff in a test fixture lowers the anchor by the Table 9.1 factor; one slow race in window does not',
        'Kotlin `resolveCurrentVdot` / `detrainingFactor` match `vdot-resolver.json` and `daniels-adjust.json` in `GoldenParityTest.kt`; `anchors.json` and `race.json` parity still passes',
        'Android recalibrates anchors from confirmed races after sync (Robolectric test); `ENGINE_VERSION` bumped',
        'Every regenerated golden/snapshot diff is listed and justified in the PR description',
        GOLDEN,
        ANDROID_GATE,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/science.test.ts` / `race.test.ts` extended for precedence and layoff',
        '`GoldenParityTest.kt` extended; `ScienceMetricsRecomputerTest` for the recalibration call',
        '`pnpm science:golden --check`; `pnpm check:android` (trust Ubuntu CI over Windows)',
        GATE,
      ],
      files: [
        'packages/core/src/science/anchors.ts',
        'packages/core/src/science/race.ts',
        'packages/core/src/fixtures.ts',
        'packages/core/test/**',
        'contracts/science-golden/*.json',
        'android/core/science/src/main/kotlin/org/stride/core/science/**',
        'android/core/data/**/ScienceMetricsRecomputer.kt',
        'android/core/science/src/test/kotlin/org/stride/core/science/golden/GoldenParityTest.kt',
      ],
      dependsOn: ['PLAN-003'],
    },
    {
      key: 'PLAN-005',
      epic: 'PLAN-E1',
      title: 'Marathon realism: individual Riegel, Vickers–Vertosick, Tanda, fused range',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**Why.** \`predictRaces\` (\`packages/core/src/science/predictions.ts:234-339\`) uses VDOT equivalence with a Riegel 1.06 cross-check (\`RIEGEL_EXPONENT\`, :44) and gives a point estimate; the marathon has only a caveat note (:85-88). VDOT is **more** optimistic than Riegel for slower marathoners (implied half→marathon exponent 1.037 at VDOT 30, 1.059 at 50), and Riegel itself predicts marathons about 10 min too fast for half of runners (Vickers & Vertosick 2016, BMC Sports Sci Med Rehabil 8:26, n = 2,303). Daniels concedes this: his M paces below VDOT 46 are slower than his own race table, and his marathon plans start 2–3 VDOT below the goal (DRF4 ch. 16). Training volume is ignored entirely.

**Estimators** (distances m, times s, mileage in miles/week; constants from the papers):
- **Individual Riegel exponent** (Blythe & Király 2016, PLoS One 11:e0157257: median 1.12, 5th–95th 1.10–1.15, elites ≈ 1.08): with ≥ 2 maximal races at different distances within 6 months, k = ln(t2/t1)/ln(d2/d1), clamped 1.02–1.20, shrunk k' = (n·k + 2·1.08)/(n + 2) [default]. Use Riegel only up to the half (default 1.06); never raw Riegel for the marathon.
- **Vickers Model 1** (one race + mileage): vR = 42195 / (t1 · (42195/d1)^1.07); v = 0.16018617 + 0.83076202·vR + 0.06423826·(miles/10) m/s; marathon = 42195/v.
- **Vickers Model 2** (two races, r2 longer): k = ln(t2/t1)/ln(d2/d1); kM = 1.4510756 − 0.23797948·k − 0.01410023·(miles/10); marathon = t2·(42195/d2)^kM. Coefficients are reprinted in Dracopoulos 2017; verify against the paper's Additional file 1 if reachable.
- **Tanda 2011** (J Hum Sport Exerc 6:511-520): Pm (s/km) = 17.1 + 140.0·exp(−0.0053·K) + 0.55·P, K = mean weekly km and P = mean training pace s/km over the 8 weeks ending 7 days before the race. Use only when K is 30–150 km/week and the result is 2:45–3:40; otherwise suppress.
- **Fusion** [defaults]: log-time inverse-variance with relative SDs: recent race within 2× target distance 3%, Riegel beyond 2× 6%, Vickers 6.5%, Tanda 3% in range else 7%; +0.5% per month of race age; inflate assuming correlation 0.5; floor 2.5%; +2 points for a first marathon or < 40 km/week. Report median and 80% interval exp(μ ± 1.28σ). VDOT time is reported as the **optimistic bound**, not the estimate.
- **Marathon training pace** for runners under 80 km/week: max(Daniels M, Vickers pace) [default] — exported for PLAN-024.

**Fixtures** (computed): half 1:45:00 @ 30 mi/wk → VDOT 3:37:50, Vickers M1 3:54:10; @ 50 mi/wk → 3:44:34; half 1:30:00 @ 40 → 3:20:24; half 2:00:00 @ 20 → 4:29:41; half 1:15:00 @ 70 → 2:42:47; 10k 45:00 + half 1:40:00 @ 40 (Model 2) → 3:40:24. Tanda: K 50, P 330 → 3:35:12; K 70, P 300 → 3:16:00; K 100, P 270 → 2:54:25.

Weekly mileage comes from the durable daily-load series (activities are pruned at 7 days). \`predictions.json\` is not Kotlin-pinned. Keep \`RacePredictions\` additive (new optional \`range\`, \`estimators[]\`); the existing web \`RacePredictionsCard\` should show the range (median + 80% band) with "estimate" wording. \`assessGoal\` compares the goal with the fused median.`,
      acceptance: [
        '`packages/core/src/science/marathon.ts` exports `individualRiegelExponent`, `vickersModel1`, `vickersModel2`, `tandaMarathon`, `fusePredictions`, `marathonTrainingPaceSecPerKm`; every fixture above reproduces within 1 s',
        '`predictRaces` returns an additive `range: { medianSec, lowSec, highSec, coverage: 0.8 }` and `estimators[]` per distance; marathon never uses raw Riegel; `RIEGEL_EXPONENT` remains only as the population default ≤ half',
        '`assessGoal` uses the fused median; existing rating thresholds unchanged',
        'Web predictions card shows the 80% band; CLI `predict` and MCP `get_race_predictions` include the range',
        'Back-test on the demo fixtures documents the 80% interval coverage in the test file',
        DEFAULTS_RULE,
        GOLDEN,
        PINNED,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/marathon.test.ts` (fixtures, clamp/shrink, Tanda suppression outside range)',
        '`packages/core/test/predictions.test.ts` extended; `apps/web/src/components/RacePredictionsCard.test.tsx` updated',
        '`pnpm science:golden --check`',
        GATE,
      ],
      files: [
        'packages/core/src/science/marathon.ts',
        'packages/core/src/science/predictions.ts',
        'packages/schemas/src/**',
        'apps/web/src/components/RacePredictionsCard.tsx',
        'apps/cli/src/commands/predict.ts',
        'apps/mcp/src/predictions.ts',
        'scripts/science-golden.mts',
        'contracts/science-golden/predictions.json',
        'contracts/science-golden/marathon.json',
      ],
      dependsOn: ['PLAN-003'],
    },
    {
      key: 'PLAN-006',
      epic: 'PLAN-E1',
      title: 'Spot-check transcribed Daniels tables against a printed 4th edition',
      phase: 'MVP',
      priority: 'medium',
      size: 'S',
      type: 'test',
      agent: false,
      context: `**Human-only.** The Daniels tables behind PLAN-001, PLAN-002, PLAN-012 and PLAN-020 were transcribed from rendered page images of *Daniels' Running Formula*, 4th ed. (Human Kinetics, 2022). Transcription slips are possible, and an agent cannot open the printed book. A maintainer with a physical or licensed copy checks a sample before the fixtures are trusted.

Check, at minimum:
- **Table 5.2:** rows VDOT 30, 40, 50, 51, 60, 70, 85 (E range, M, T 400/km, I 400/km, R 200/400) against \`packages/core/test/daniels-paces.test.ts\`.
- **Table 5.1:** marathon and 10K at VDOT 30, 50, 85 (4:49:17 / 63:46; 3:10:49 / 41:21; 2:01:10 / 26:19).
- **Table 5.3:** VDOT 20 and 25 M pace.
- **Table 9.1:** both columns at 14, 28 and 42 days (42 days with cross-training must be 0.944).
- **Table 6.1:** the 2000 m row.
- **Figure 10.2:** the 24-slot priority list (\`season.ts\`).
- **Ch. 4 caps text:** T ≤ 10%; I ≤ min(10 km, 8%); R ≤ min(8 km, 5%); M ≤ min(18 mi, 20%); long run ≤ 25%/30% and 150 min.

Record the result in \`docs/science/daniels-verification.md\`: date, edition/printing, each cell checked, and matches or corrections. A wrong cell becomes a follow-up agent issue (fix the fixture and constant, regenerate goldens).`,
      acceptance: [
        '`docs/science/daniels-verification.md` lists every checked cell with the printed value, the fixture value and match/mismatch, plus edition and printing',
        'Every mismatch has a linked follow-up issue, or the fixture is corrected in the same PR with goldens regenerated',
        'PR signed off (DCO) by the maintainer who checked the book',
      ],
      testPlan: [
        'Manual comparison against the printed book; `pnpm check` green if any fixture changed',
      ],
      files: ['docs/science/daniels-verification.md', 'packages/core/test/daniels-*.test.ts'],
      dependsOn: ['PLAN-001', 'PLAN-002', 'PLAN-012', 'PLAN-020'],
    },

    // ── PLAN-E2 Structured workouts & guardrails ─────────────────────────────
    {
      key: 'PLAN-010',
      epic: 'PLAN-E2',
      title: 'Add structured workout steps to sessions with totals, text and points',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** \`WorkoutSuggestion\` (\`packages/schemas/src/coach.ts:109-124\`) has one distance, one duration and one pace; the structure is prose ("3-4 × 8 min at T pace, 90s jog", \`planner.ts:165-184\`), and \`targetDistanceM\` = speed × duration (\`planner.ts:120\`) overstates kilometres because warm-up/cool-down are counted at work pace. Caps, glyphs, ICS steps and matching all need real structure.

**Schema (additive only).** On \`WorkoutSuggestion\` add optional:
- \`steps?: WorkoutStep[]\` where a step is \`{ kind: 'warmup' | 'work' | 'recovery' | 'cooldown' | 'steady'; intensity: 'E' | 'M' | 'T' | 'I' | 'R' | 'jog' | 'walk' | 'rest'; distanceM?; durationSec?; paceRange?: { fastSecPerKm, slowSecPerKm }; note? }\` or a repeat block \`{ repeat: count, steps: WorkoutStep[] }\` (one level of nesting is enough for Daniels' sets, e.g. 2 × (6 × 200 R w/200 jg) w/400 jg). Use a **new** \`StepIntensity\` enum; do not touch \`IntensityLabel\` or \`WorkoutType\`.
- \`vdot?: number\` and \`thresholdSpeedMps?: number\`: \`thresholdFromSession\` (\`planner.ts:142-147\`) inverts \`paceIf\` today, which breaks once per-intensity Daniels paces exist. It must prefer the explicit field, and repair and heat (\`applyHeatToWorkout\`) keep working.
- \`libraryId?: string\` and \`source?: string\` (citation, e.g. "DRF4 Table 4.2 B3"), filled by PLAN-011.

**Pure helpers** in \`packages/core/src/coach/steps.ts\`:
- \`flattenSteps\`
- \`sessionTotals(steps) → { distanceM, durationSec, byIntensity: Record<StepIntensity, { distanceM, durationSec }> }\`, deriving distance from time × pace-range midpoint and vice versa
- \`describeSteps(steps, units)\`: deterministic, Daniels notation, e.g. "2 km E + 5 × 1 km I w/3 min jg + 2 km E"
- \`danielsPoints(steps)\`: DRF4 Figure 4.5 points per minute E 0.2, M 0.4, T 0.6, 10K 0.8, I 1.0, R 1.5, FR 2.0; jog recoveries 0.2

When \`steps\` are present, \`targetDistanceM\`/\`targetDurationSec\` equal the totals.`,
      acceptance: [
        '`WorkoutStep`, `StepIntensity` and the optional `WorkoutSuggestion` fields exist in `packages/schemas`; Zod rejects a step with neither distance nor duration and nesting deeper than one repeat level',
        '`thresholdFromSession` prefers `thresholdSpeedMps`/`vdot` when present; legacy sessions behave exactly as before (proved by unchanged `planner.json`/`guardrail.json`)',
        '`sessionTotals`, `describeSteps` (km and miles) and `danielsPoints` are table-tested, including the DRF4 sanity check: a 40 mi week at VDOT 50 with 5.5 h E, 20 min T and 16 min I ≈ 94 points',
        'Legacy `plan.json` fixture parses; the LLM structured-output schema (`LlmPlanDay`) is unchanged',
        'New `contracts/science-golden/steps.json`',
        SCHEMA_RULE,
        GOLDEN,
        PINNED,
        GATE,
      ],
      testPlan: [
        '`packages/schemas/test/steps.test.ts`; `packages/core/test/steps.test.ts`',
        '`packages/core/test/planner.test.ts` case: explicit `thresholdSpeedMps` round-trips through `repairPlan` and `applyHeatToWorkout`',
        GATE,
      ],
      files: [
        'packages/schemas/src/coach.ts',
        'packages/schemas/src/enums.ts',
        'packages/schemas/test/**',
        'packages/core/src/coach/steps.ts',
        'packages/core/src/coach/planner.ts',
        'packages/core/test/steps.test.ts',
        'scripts/science-golden.mts',
        'contracts/science-golden/steps.json',
      ],
    },
    {
      key: 'PLAN-011',
      epic: 'PLAN-E2',
      title: 'Deterministic Daniels workout library from Tables 4.1–4.4',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**Why.** Planned sessions today are a type plus a duration. Daniels prescribes concrete sessions per weekly-mileage bracket (DRF4 ch. 4, Tables 4.1–4.4). The season builders (PLAN-023/024) pick from this library; the LLM may choose a library id but never invents structure (compute-in-code).

**API.** \`danielsWorkout(id, { vdot, weeklyKm, units })\` → \`WorkoutSuggestion\` with \`steps\` (PLAN-010), paces from \`danielsPaces\` (PLAN-001), \`libraryId\`, \`source\`, \`vdot\`, \`thresholdSpeedMps\`. Plus \`workoutsFor(type, weeklyKm)\` listing eligible ids. Warm-up is 10 min E + a few strides unless the table says otherwise.

**Catalogue** (ids follow the book; miles converted to km; "w/" = recovery):
- **M (Table 4.1):** A1–A3 15/35/60 min E + 50 M + 10 E; B1–B3 15/35/55 E + 60 M + 15 E; C1–C3 15/35/45 E + 75 M + 15 E; D1 15 E + 30 M + 5 T + 30 M + 5 T + 5 M + 10 E; E1–E4 60 E + 30/40/50/60 M + 10 E.
- **T (Table 4.2):** ≤ 64 km/wk A1 steady 20 min. 66–113: B1 5–6 × 6 min w/1; B2 2 × 12 w/2 + 2 × 5 w/1; B3 3 × 12 w/2; B4 2 × 15 w/3; B5 15 + 3' + 10 + 2' + 5; B6 20 + 4' + 10. 114–137: C1 8 × 5 w/1; C2 5 × 8 w/90 s; C3 4 × 10 w/2; C4 20 + 3' + 2 × 10 w/2 + 5. 138–160: D1–D4 (48–50 min). Cruise intervals 5 × 1 mi w/1 min and 3 × 2 mi w/2 min (work:rest ≈ 5:1).
- **I/H (Table 4.3):** ≤ 48 km/wk A1 5–6 × 2 min H w/1, A2 4 × 3 w/2, A3 3 × 4 w/3, A4 4–5 × 800 w/2. 48–64: B1 7–8 × 2 w/1, B2 5 × 3 w/2, B3 4 × 4 w/3, B4 5–6 × 800 w/2, B5 4–5 × 1000 w/3. 64–72: C1 6 × 800 w/2, C2 6 × 3 w/2, C3 5 × 1000 w/3, C4 4–5 × 1200 w/3, C5 3–4 × 5 min w/4. 74–88: D1 5–6 × 1000 w/3, D2 4–5 × 1200 w/3, D3 4 × 1 mi (or 5 min) w/4, D4 5 × 4 w/3, D5 7 × 3 w/2, D6 10 × 2 w/1. 90–113: E1 6–8 × 1000 w/3, E2 5–6 × 1200 w/3, E3 5 × 5 w/4.
- **R (Table 4.4):** ≤ 48 km/wk A1 8 × 200 w/200 jg, A4 4 × 300 w/300 + 1 × 400, A5 4 × 400 w/400. 50–64: B1 2 × (6 × 200 w/200) w/400, B4 6 × 400 w/400. 66–80: C1 2 × (8 × 200) w/800, C5 8 × 400 w/400, C4 4 × 400 + 8 × 200. 82–96: D1 2 × (10 × 200), D6 10 × 400 w/400, D12 5 × 800 w/800.
- **Combinations:** E+T+E (2 E + 3 × 1 mi T w/1 + 2 E); T then R finish (20 min T + 4 × 200 R); R+T+R; T-L-T (2 E + 2 × (1 mi T w/1) + 30–60 min E + 2 × (1 mi T w/1) + 2 E); M with T surges (3 E + 4 M + 1 T + 1 M + 2 E); split M (1 E + 8 M + 1 E + 6 M + 1 E, miles); I + R (6 E + 5 × (3 min I w/2 jg) + 4 × (1 min R w/2 jg) + 2 E); strides 6–8 × 15–20 s w/45–60 s.

**Rules:**
- Distance reps that would break the bout limit at this VDOT (I > 5 min, R > 2 min) switch to the time ("H") version (D1/D2).
- Ranges (5–6 ×) resolve deterministically: the lower count below the bracket midpoint, else the upper [default]. Daniels' "equal time under stress" means a slower runner gets fewer reps (6 × 400 rather than 8 × 400).
- Every session's work volume must already satisfy the PLAN-012 caps at the bracket's lower bound (asserted by a test once PLAN-012 lands).
- Table values were transcribed from page images; cite the table id in \`source\`.`,
      acceptance: [
        '`packages/core/src/coach/workouts.ts` exports `DANIELS_WORKOUTS` (id → definition with bracket, citation, steps template) and `danielsWorkout`/`workoutsFor`; ≥ 40 library entries spanning M, T, I/H, R, combinations and strides',
        'Output includes `steps` with pace ranges from `danielsPaces`, `libraryId`, `source`, `vdot`, `thresholdSpeedMps`; totals equal `sessionTotals(steps)`',
        'Bout-limit fallback tested: 1000 m I reps at VDOT 35 become 4–5 min H reps; 600 m R reps at VDOT 45 are not offered',
        'Deterministic: same inputs → identical output (snapshot of every library id at VDOT 40, 50, 60 in km and miles)',
        'New `contracts/science-golden/workouts.json`',
        GOLDEN,
        PINNED,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/workouts.test.ts` (table-driven per id; bracket eligibility; bout-limit fallback)',
        '`pnpm science:golden --check`',
        GATE,
      ],
      files: [
        'packages/core/src/coach/workouts.ts',
        'packages/core/test/workouts.test.ts',
        'scripts/science-golden.mts',
        'contracts/science-golden/workouts.json',
      ],
      dependsOn: ['PLAN-001', 'PLAN-010'],
    },
    {
      key: 'PLAN-012',
      epic: 'PLAN-E2',
      title: 'Enforce Daniels per-session intensity caps in the guardrail with repairs',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**Why.** \`packages/core/src/coach/guardrail.ts\` checks ramp, back-to-back hard days, rest days and longest session ≤ 45% of weekly duration (\`LONG_RUN_MAX_FRACTION\`, :25, :241-256), but has none of Daniels' caps, and couldn't, because sessions had no work-segment structure (PLAN-010 fixes that). AGENTS.md rule 2: every plan feature ships with a guardrail test.

**Caps** (DRF4 ch. 4 and 16; "weekly" = the week's planned distance; work volume comes from \`sessionTotals(steps).byIntensity\`):
- **Long run:** ≤ 30% of weekly when weekly < 64 km, else ≤ 25%; always ≤ 150 min ("even if preparing for a marathon").
- **M:** a session's M ≤ min(29 km, 20% of weekly; 30% when weekly < 64 km) and ≤ 110 min.
- **T:** ≤ 10% of weekly, but anyone may do a steady 20 min (30 min as cruise intervals); never above 24 km. Cruise rest ≈ 1 min per 5–6 min of T.
- **I/H:** ≤ min(10 km, 8% of weekly); bouts ≤ 5 min (H time counts 5 min = 1 mile for volume, D4); recovery ≤ work duration ("never longer"); at most 2 I sessions per week.
- **R:** ≤ min(8 km, 5% of weekly); bouts ≤ about 2 min; recovery 2–3 × work time or the same distance jogged.
- **Combined I and R** in one session: each ≤ half its stand-alone cap.
- **E runs:** ≥ 30 min. A warning, not an error.
- Daniels: "perfectly fine to go a little outside the recommended ranges now and then" (D3) → 10% tolerance on bout lengths [default].

**Scope rule (keeps Kotlin parity):** the new checks apply only to sessions with \`steps\` and, for the long-run 25–30%/150 min rule, only to plans with \`methodology: 'daniels'\` (new optional \`TrainingPlan\` field, set by PLAN-023/024). Legacy plans keep \`LONG_RUN_MAX_FRACTION = 0.45\`, so \`guardrail.json\` stays byte-identical. New cases go to a new \`daniels-guardrail.json\`.

**Repairs** (\`repairPlan\`, :371-499): reduce rep count first, then rep length, never pace; trim the long run to the cap and move the excess to E days; keep weekly distance within 5%. Violation codes are stable strings, e.g. \`daniels.t_cap\`, \`daniels.i_bout\`, \`daniels.long_cap\`.`,
      acceptance: [
        'Each cap above has an error code, a failing fixture and a passing boundary fixture (exactly at the cap passes, just over fails) in km and miles',
        'Long-run cap: 60 km week → 18 km; 80 km week → 20 km; 150-min ceiling binds for slow runners',
        '`repairPlan` fixes every Daniels violation it reports, and the repaired plan validates (property test over the workout library × weekly 30–140 km × VDOT 30–70)',
        'Legacy plans without `steps`/`methodology` produce identical validation results (`guardrail.json` unchanged)',
        '`TrainingPlan.methodology?: "daniels"` added (optional)',
        GUARDRAIL_TEST,
        SCHEMA_RULE,
        GOLDEN,
        PINNED,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/guardrail.daniels.test.ts` (per-cap fixtures, repair property test)',
        '`packages/core/test/guardrail.test.ts` unchanged and green',
        '`pnpm science:golden --check` (new `daniels-guardrail.json`; `guardrail.json` unchanged)',
        GATE,
      ],
      files: [
        'packages/core/src/coach/guardrail.ts',
        'packages/core/src/coach/guardrail-daniels.ts',
        'packages/schemas/src/coach.ts',
        'packages/core/test/guardrail.daniels.test.ts',
        'scripts/science-golden.mts',
        'contracts/science-golden/daniels-guardrail.json',
      ],
      dependsOn: ['PLAN-010', 'PLAN-011'],
    },
    {
      key: 'PLAN-013',
      epic: 'PLAN-E2',
      title: 'Evidence-based load guardrails: single-run spike and hard-day spacing',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** Stride's ramp guard is weekly (TSS ×1.35 or CTL rise caps, \`guardrail.ts:22,170-203\`, \`acwr.ts:88-97\`). The evidence does not support weekly rules: the 10% rule did not prevent injury (Buist 2008, n = 532), and in Garmin-RUNSAFE (Frandsen et al. 2025, Br J Sports Med 59:1203-10, 588,071 sessions) **weekly** ratios and ACWR showed no positive association while a **single session** longer than the longest run in the previous 30 days by > 10% raised injury hazard (HRR 1.64 for +10–30%, 2.28 for > +100%). Separately, the guardrail lets a long run follow a quality day (\`guardrail.ts:207-228\`).

**Rules** (apply to \`methodology: 'daniels'\` plans; legacy checks untouched so \`guardrail.json\` is stable):
- **Single-run spike (moderate evidence → error with repair):** every planned run ≤ 1.10 × the longest run in the preceding 30 days, counting completed history (from the daily-load series / plan progress when present) and the plan's own earlier sessions. Small-number floor: +1 km allowed when 10% < 1 km [default]. After a layoff the rule rebuilds the long run gradually by itself.
- **Hard-day spacing (moderate):** ≥ 48 h between Z3 (I/R) sessions, ≥ 24 h after Z2 (M/T) (Stanley et al. 2013, Sports Med 43:1259-77). A long run counts as hard when it exceeds 90 min or contains M/T work [default]. No long run the day after a quality session. Daniels' back-to-back Q days (I then T, DRF4 ch. 10) remain allowed as an explicit pattern \`allowBackToBackQ\` used only in race weeks.
- **Two-week volume (weak → warning):** 2-week volume ≤ 1.30 × the prior 2 weeks (Nielsen 2014, HR 1.59, p = 0.07).
- **Deload cadence (weak → warning):** no more than 3 consecutive loading weeks without a week ≥ 15% lower [default].
- **Intensity distribution (weak → warning):** Z1 time ≥ 70% of the week (time-in-zone; Seiler; Rosenblat 2025 found polarized ≈ pyramidal).
- Do **not** gate on ACWR; if shown, it is descriptive.

Put the strength rating next to each constant in a \`GuardrailPolicy\` object so a later PR can tune warnings without touching errors.`,
      acceptance: [
        'Spike rule: a 21 km long run after a 30-day max of 18 km fails (+16.7%); 19.8 km passes; 5 km after 4.2 km passes via the +1 km floor; repair caps the session at the limit',
        'Spacing: I on Tue + R on Wed fails; I Tue + long run Wed fails; T Tue + I Thu passes; an explicit race-week back-to-back Q pair passes',
        'Warnings (not errors) for 2-week volume, deload cadence and Z1 share, each with its evidence rating in the message metadata',
        'ACWR is not used to fail or repair any plan',
        GUARDRAIL_TEST,
        DEFAULTS_RULE,
        GOLDEN,
        PINNED,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/guardrail.load.test.ts`',
        '`pnpm science:golden --check` (cases appended to `daniels-guardrail.json`)',
        GATE,
      ],
      files: [
        'packages/core/src/coach/guardrail.ts',
        'packages/core/src/coach/guardrail-daniels.ts',
        'packages/core/test/guardrail.load.test.ts',
        'scripts/science-golden.mts',
      ],
      dependsOn: ['PLAN-010'],
    },

    // ── PLAN-E3 Season builder ───────────────────────────────────────────────
    {
      key: 'PLAN-020',
      epic: 'PLAN-E3',
      title: 'Season skeleton: Daniels Phases I–IV allocation and stepwise mileage',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** \`phaseForWeek\` (\`planner.ts:341-354\`) splits weeks into base 35% / build / 1 peak / 2 taper, regardless of distance. Volume grows 8% per loading week (\`SEED_WEEKLY_GROWTH\`, \`planner.ts:448-463,486-526\`) with a cutback every 4th week regardless of phase (:495, :642). Daniels instead holds mileage and steps it.

**Phases** (DRF4 ch. 10): I Foundation & injury prevention (E + strides after 3 weeks); II Early quality (R); III Transition quality (I, the hardest); IV Final quality (T, a few R, races). For a season of N weeks a phase gets one week for every priority number ≤ N in its box (Figure 10.2):

| Priority → phase |
|---|
| 1 I, 2 I, 3 I, 4 IV, 5 IV, 6 IV, 7 II, 8 II, 9 II, 10 III, 11 III, 12 III, 13 I, 14 III, 15 III, 16 III, 17 IV, 18 II, 19 II, 20 II, 21 I, 22 IV, 23 I, 24 IV |

Expected allocations (I/II/III/IV): 3 → 3/0/0/0; 6 → 3/0/0/3; 8 → 3/2/0/3; 9 → 3/3/0/3; 10 → 3/3/1/3; 12 → 3/3/3/3; 14 → 4/3/4/3; 16 → 4/3/6/3; 18 → 4/4/6/4; 20 → 4/6/6/4; 22 → 5/6/6/5; 24 → 6/6/6/6. Above 24, extra weeks go to phase I [default].

**Skip rules:** phase I may be skipped by a runner with ≥ 6 weeks of regular running; someone whose last 3–4 weeks held demanding work may start in phase III. After a break of ≥ 4 weeks, phase I lasts 4–6 weeks.

**Schema (additive):** \`PlanWeek.danielsPhase?: 'I' | 'II' | 'III' | 'IV'\`. The legacy \`phase\` keeps the existing enum through a fixed mapping: I → base, II → build, III → build, IV → peak, taper weeks → taper, recovery/return weeks → recovery. Document the mapping.

**Mileage** (DRF4 ch. 4, 13; rejects the weekly 10% rule):
- Hold a level ≥ 3 weeks (default 3, configurable 3–4).
- Then add min(16 km, 1.6 km × runs per week).
- Never exceed the runner's chosen peak.
- Phase II weekly distance ≤ the last 3 weeks of phase I + 16 km.
- Marathon plans vary 0.8–1.0 of peak (DRF4 ch. 16).

Expose \`progressWeeklyKm(history, runsPerWeek, peakKm)\`. These rules are distance-first. Kilometres are the primary unit; minutes are derived.`,
      acceptance: [
        '`packages/core/src/coach/season.ts` exports `DANIELS_PRIORITY`, `allocateDanielsPhases(weeks, { skipPhaseI, startAtIII })`, `danielsToPlanPhase`, `progressWeeklyKm`',
        "Allocation table above reproduced for every listed N; Daniels' worked examples (6, 9, 20, 23 weeks) pass",
        'Mileage: 3-week holds then +min(16 km, 1.6 × runs/week) steps; never above peak; phase II ≤ phase-I level + 16 km',
        '`PlanWeek.danielsPhase` optional field added',
        'New `contracts/science-golden/season.json`',
        SCHEMA_RULE,
        DEFAULTS_RULE,
        GOLDEN,
        PINNED,
        GATE,
      ],
      testPlan: ['`packages/core/test/season.test.ts`', '`pnpm science:golden --check`', GATE],
      files: [
        'packages/core/src/coach/season.ts',
        'packages/schemas/src/coach.ts',
        'packages/core/test/season.test.ts',
        'scripts/science-golden.mts',
        'contracts/science-golden/season.json',
      ],
    },
    {
      key: 'PLAN-021',
      epic: 'PLAN-E3',
      title: 'Athlete availability and Daniels week templates (Q1, Q2, L placement)',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** Templates are fixed 7-day patterns with Monday rest and 5 running days (\`planner.ts:379-425\`): no choice of days, long-run day or quality days. Runners need to fit training into their lives.

**Preferences schema (additive, stored with the goal):** \`PlanPreferences { runDaysPerWeek: 3–7; longRunDay: 1–7 (default 7 = Sunday); qualityDays?: number[]; unavailableDays?: number[]; units: 'km' | 'mi' }\`.

**Week template** \`weekTemplate(prefs, danielsPhase, distance)\` → per-day slot kinds (L, Q1, Q2, Q3, E, E+strides, rest):
- **Quality count by run days** (science §2 [default]): 1 for ≤ 3 runs, 2 for 4–6, 3 only for ≥ 7.
- **Daniels default Q days:** L on day 1 (Sunday) with Q on 2, 4, 7, or 3, 4, 7 using back-to-back days (DRF4 ch. 10). Q1 is always the most important session, so a disrupted week still delivers the phase's main stimulus.
- **Spacing:** honour PLAN-013 (≥ 48 h between I/R sessions; no long run the day after Q).
- **Strides:** 6–8 × 15–20 s on at least two E days per week from week 4 of phase I (DRF4 ch. 10, 16).
- **E days:** ≥ 30 min each, or a day off.
- **Unsatisfiable preferences** (e.g. 3 days with the long run adjacent to the only Q) relax in a documented order and return \`warnings[]\`: rest > strides > Q3 > Q2.

The template decides **slots**, not workouts. PLAN-023/024 fill them from the library.`,
      acceptance: [
        '`PlanPreferences` schema; `packages/core/src/coach/week-template.ts` exports `weekTemplate`',
        'Exhaustive test over runDays 3–7 × longRunDay 1–7 × phase I–IV: every template satisfies the PLAN-013 spacing rules and the quality count',
        'Unsatisfiable preference sets return a valid template plus warnings in the documented relaxation order',
        'Preferences persist with the goal (store) and old stores without them load (defaults applied)',
        GUARDRAIL_TEST,
        SCHEMA_RULE,
        GATE,
      ],
      testPlan: ['`packages/core/test/week-template.test.ts`', GATE],
      files: [
        'packages/core/src/coach/week-template.ts',
        'packages/schemas/src/athlete.ts',
        'packages/core/src/store/index.ts',
        'packages/core/test/week-template.test.ts',
      ],
      dependsOn: ['PLAN-010', 'PLAN-020'],
    },
    {
      key: 'PLAN-022',
      epic: 'PLAN-E3',
      title: 'Distance-specific progressive taper and Daniels race week',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** Today's taper is a fixed 125-minute template unseeded, or 0.5× seeded; it has no long run, is not progressive and ignores the race distance (\`planner.ts:575-588\`, \`SEED_TAPER_FACTOR\`).

**Evidence:**
- Bosquet et al. 2007 (Med Sci Sports Exerc 39:1358-65): 2-week taper with volume −41–60%, intensity and frequency kept.
- Wang et al. 2023 (PLoS One 18:e0282838; endurance only): 8–14 days best; −41–60% volume best; progressive > step; keeping intensity and frequency matters.
- Smyth & Lawlor 2021 (158,117 marathoners): strict 3-week taper ≈ 5.5 min faster.
- Houmard 1994: a 7-day taper improved 5 km.

**Rules** [lengths for 5k–half are weak evidence → named defaults]:
- **Length:** 5k 7 days; 10k 10 days (7–10); half 14 days (10–14); marathon 21 days when the block is ≥ 12 weeks, else 14; never > 21.
- **Volume reference:** mean of the last 2 non-deload weeks. Mean taper volume is 41–60% below it.
- **Marathon weekly cuts:** −25%, −45%, −60% (race week, excluding the race). 2-week: −40%, −60%. 1-week: −50%.
- **Shape:** strict and progressive. Each taper week is below the previous one; no rebound.
- **Intensity kept:** quality sessions keep their paces and cut rep count/duration by 40–60%.
- **Frequency:** ≥ 80% of normal runs per week. Shorten before removing.
- **Daniels race week** (DRF4 ch. 8, 10, 13, 15, 16):
  - last Q 3–5 days out (3 × 1 mile T w/2 min, or T + a few R 200s);
  - 2 E days before an ordinary race, 3 before the goal race;
  - marathon race week (2Q): −7 90 min E, −6 60 E, −5 Q2 (2 E + 5 × 800 T w/2 min + 1 E), −4 50 E, −3 30–40 E, −2 0–20 E, −1 20–30 E;
  - half/15K–30K: −6 two-thirds of normal L, −3 3 × 1 mile T w/2;
  - 5k/10k: cut L to 90 min in any of the last 4 weeks with an important race.
- Race day itself carries the goal race session at goal/predicted pace, replacing today's "race at T speed for every distance" (\`planner.ts:67,557-569\`).

**Guardrail (new, \`methodology: 'daniels'\` only):** fail a taper whose mean cut is < 30% or > 70%, that is longer than 21 days, or whose weeks do not strictly decrease.`,
      acceptance: [
        '`packages/core/src/coach/taper.ts` exports `taperLengthDays(distance, blockWeeks)`, `applyTaper(weeks, { distance, blockWeeks })`, `raceWeek(distance, importance)`',
        'Marathon 16-week block → 21-day taper at −25/−45/−60%; 5k → 7 days at −50%; quality paces unchanged and rep volume cut 40–60%; run frequency ≥ 80%',
        'Race week matches the Daniels days-out tables for marathon and half; last Q 3–5 days out; ≥ 2 (≥ 3 for goal race) E days before the race',
        'Taper guardrail errors for cut < 30% or > 70%, > 21 days and non-monotonic weeks',
        'New `contracts/science-golden/taper.json`',
        GUARDRAIL_TEST,
        DEFAULTS_RULE,
        GOLDEN,
        PINNED,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/taper.test.ts`; guardrail cases in `guardrail.daniels.test.ts`',
        GATE,
      ],
      files: [
        'packages/core/src/coach/taper.ts',
        'packages/core/src/coach/guardrail-daniels.ts',
        'packages/core/test/taper.test.ts',
        'scripts/science-golden.mts',
        'contracts/science-golden/taper.json',
      ],
      dependsOn: ['PLAN-011', 'PLAN-020'],
    },
    {
      key: 'PLAN-023',
      epic: 'PLAN-E3',
      title: 'Daniels season builder for 5k, 10k and half marathon',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**Why.** Race distance changes nothing in today's plan: \`goal.distance\` only sets the race-session length and summary (\`planner.ts:30-43,563,703\`); R never appears, I only in one peak week (\`planner.ts:379-425\`). Build \`buildDanielsPlan(params)\` in a new module. **Leave \`buildPlanSkeleton\` untouched:** Android parity (\`planner.json\`) and ENGINE-003 depend on it until PLAN-049.

**Inputs:** goal (distance, date, goalTimeSec), preferences (PLAN-021), resolved VDOT (PLAN-003), recent weekly km and 30-day longest run (daily loads), start date, weeks, \`asOf\`.

**Assembly:**
1. \`allocateDanielsPhases\` (PLAN-020).
2. Weekly km from \`progressWeeklyKm\` (hold ≥ 3 weeks then step), starting from the athlete's current level, never their peak.
3. \`weekTemplate\` slots (PLAN-021).
4. Fill Q slots from the library (PLAN-011) by phase emphasis (DRF4 ch. 13 for 5K/10K):
   - **Phase II:** R first (≤ 5% of weekly) with some T; every third week an M run and an H session.
   - **Phase III:** I primary (≤ 8%/10 km, ≤ 2 I sessions); alternate L and M weeks; the I/H day is followed next day by T or T + R.
   - **Phase IV:** T primary, R and I now and then.
5. **Half marathon:** the "alien" 2-week rotation (DRF4 ch. 15, Table 15.1).
   - Odd weeks: Q1 L, Q2 T, Q3 R.
   - Even weeks: Q1 M, Q2 T, Q3 I.
   - E + 8 strides on days 2 and 4.
   - Half long run 18–24 km, at least one > 21 km when volume allows (Fokkema 2020) [default].
6. \`applyTaper\` + \`raceWeek\` (PLAN-022).
7. Every session carries \`vdot\` and \`thresholdSpeedMps\`; \`plan.methodology = 'daniels'\`; each week gets \`danielsPhase\`, \`targetDistanceKm\` and a deterministic \`focus\` string.
8. \`validatePlan\` (with PLAN-012/013 rules) then \`repairPlan\`; the result must validate, or the builder throws with the violations.

**Units:** distance-first. \`targetDistanceKm\` is the week's step-derived total, not pace × minutes.

**No race goal (build mode, MVP-026):** Phases I–II then repeat III-lite (no taper, no "taper" text; e2e asserts this).`,
      acceptance: [
        '`packages/core/src/coach/daniels-plan.ts` exports `buildDanielsPlan`; deterministic for the same inputs and `asOf`',
        '5k/10k/half plans for 6, 8, 12, 16 and 18 weeks differ by distance as specified (phase emphasis, half alien rotation, long-run targets)',
        'Every generated plan passes `validatePlan` with zero errors: property test over distance × weeks 4–24 × runDays 3–7 × VDOT 30–70 × starting weekly km 20–100',
        'Build mode produces no taper weeks and no "taper" text',
        'New `contracts/science-golden/daniels-plan.json` (a representative 10k and half case)',
        GUARDRAIL_TEST,
        GOLDEN,
        PINNED,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/daniels-plan.test.ts`; `packages/core/test/daniels-plan.guardrail.test.ts` (property grid)',
        GATE,
      ],
      files: [
        'packages/core/src/coach/daniels-plan.ts',
        'packages/core/src/coach/index.ts',
        'packages/core/test/daniels-plan*.test.ts',
        'scripts/science-golden.mts',
        'contracts/science-golden/daniels-plan.json',
      ],
      dependsOn: ['PLAN-003', 'PLAN-011', 'PLAN-012', 'PLAN-013', 'PLAN-021', 'PLAN-022'],
    },
    {
      key: 'PLAN-024',
      epic: 'PLAN-E3',
      title: 'Marathon 2Q plan with long-run rules and goal-VDOT progression',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**Why.** Marathon plans need the most care: the current long run reaches ~44% of the week (\`LONG_RUN_MAX_FRACTION\` 0.45) and there are no M runs. Daniels' marathon programmes have no named phases. Extend \`buildDanielsPlan\` (PLAN-023) with the **2Q programme** (DRF4 ch. 16, Table 16.3) for runners with ≥ 6 weeks of running.

**2Q structure:**
- Two Q sessions a week: Q1 Sunday or the race day-of-week, Q2 Wed/Thu; 2–3 E days between.
- Weekly distance is a fraction of the chosen peak P: 0.8–1.0 P.
- 6–8 strides on ≥ 2 E days.
- 18-week template, up to 64 km/week, per week to race (Q1 | Q2, distances in miles):
  - 18: 3E + 4M + 1T + 1M + 2E | 5E + 2T + 2' + 1E + 2 × (1T w/1') + 2E
  - 17: T-L-T | 3E + 6 × (2' I w/2' jg) + 4 × (1' R w/2' jg) + 2E
  - 16: steady E 90–110 min | 5E + 4 × (1T w/1') + 2E
  - …continues through week 2 with the same pattern.
- Q1 rotates M-run → T-L-T → steady long E on a 3-week cycle; Q2 rotates T → I+R → T.
- Higher brackets keep the pattern and scale volumes (e.g. 41–55 mi: week 6 Q1 = 2E + 14M + 1E).
- For plans shorter than 18 weeks, take the **last N weeks** of the template, after ≥ 3 weeks of phase-I-style base if the runner lacks 6 weeks of running [default].

**Long run** (Fokkema 2020, Scand J Med Sci Sports 30:1692-704: < 25 km longest run +13.4 min vs 30–35 km; > 35 km no measurable gain; Daniels: never > 150 min):
- Target 30–35 km (default 32), never above 35 km or 150 min, whichever binds first; the PLAN-012 25–30% cap and the PLAN-013 spike rule still apply.
- Count of runs ≥ 30 km in the last 12 weeks: default 3, bounds 2–5; the last one 3–4 weeks before race day [weak, default].
- Show a readiness warning when the longest run in the final 10 weeks is < 25 km.

**Training VDOT** (DRF4 ch. 16, U5): weeks 18–13 use min(current VDOT, goal-marathon VDOT − 2); weeks 12–7 +1; weeks 6–1 +1 more, never above current VDOT unless a race proves it (PLAN-032 handles mid-plan races). M pace for runners < 80 km/week is \`marathonTrainingPaceSecPerKm\` (PLAN-005: max of Daniels M and Vickers).

**Race week:** PLAN-022 marathon table. Post-race 14 E days are noted in the summary.

**Volume advisories:** < 40 km/week is "low-volume" (prediction widened); ≥ 65 km/week is the performance tier.`,
      acceptance: [
        'Marathon plans of 12, 16 and 18 weeks follow the 2Q Q1/Q2 rotation; an 18-week, ≤ 64 km/week plan matches Table 16.3 session shapes and peak fractions in a fixture test',
        'Long runs: max 35 km and 150 min; ≥ 2 runs ≥ 30 km when the plan is ≥ 12 weeks and peak ≥ 50 km/week; the last one 3–4 weeks out',
        'Training VDOT follows goal-2 / +1 / +1 thirds and never exceeds current VDOT without a race; M pace uses the Vickers-aware training pace under 80 km/week',
        'Every marathon plan passes `validatePlan` (property grid: weeks 8–24 × runDays 4–7 × VDOT 30–70 × peak 40–130 km)',
        GUARDRAIL_TEST,
        DEFAULTS_RULE,
        GOLDEN,
        PINNED,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/marathon-plan.test.ts`; `packages/core/test/marathon-plan.guardrail.test.ts`',
        GATE,
      ],
      files: [
        'packages/core/src/coach/daniels-plan.ts',
        'packages/core/src/coach/marathon-plan.ts',
        'packages/core/test/marathon-plan*.test.ts',
        'scripts/science-golden.mts',
        'contracts/science-golden/daniels-plan.json',
      ],
      dependsOn: ['PLAN-023', 'PLAN-005'],
    },
    {
      key: 'PLAN-025',
      epic: 'PLAN-E3',
      title: 'Carry goal time and custom distance through CLI, API and MCP',
      phase: 'MVP',
      priority: 'high',
      size: 'S',
      type: 'feature',
      agent: true,
      context: `**Why.** \`RaceGoal.goalTimeSec\` and \`customDistanceM\` exist (\`packages/schemas/src/athlete.ts:58-68\`), but no TS surface can set them, and the surfaces that rebuild the goal **drop** them:
- CLI: \`apps/cli/src/commands/plan.ts:79-84,128\`
- API: \`apps/api/src/app.ts:105-130\` (request schema), \`:547-551,581\`
- MCP: \`generate_plan\`, \`apps/mcp/src/server.ts:106-125\`

Android collects goal time (\`PlanGeneration.kt:36,120\`), but the planner ignores it. \`assessGoal\` (\`science/predictions.ts:356-400\`) is never called by plan generation.

**Scope:**
- CLI \`stride plan --goal-time <h:mm:ss> [--distance-m <m>]\` (with \`--race custom\`).
- API \`POST /plan\` body \`goalTimeSec\`, \`customDistanceM\`.
- MCP \`generate_plan\` optional args \`goalTimeSec\`, \`customDistanceM\`.
- All persist them in \`goal.json\` (live) and never drop them when rebuilding the goal. \`POST /plan\` still writes unless \`demo: true\`.
- Responses gain an additive \`goalAssessment\` (rating, gapSec, requiredVdot, and a \`suggestedGoalSec\` = predicted time when unrealistic) computed by \`assessGoal\`. CLI prints it as a warning line.
- The plan itself does not change in this PR. PLAN-023/024 consume the goal.`,
      acceptance: [
        'CLI flags, API body fields and MCP args accepted and validated (400 / `{ error, requestId }` on bad input, e.g. custom race without distance)',
        'A live call stores `goalTimeSec`/`customDistanceM` in `goal.json`; re-running without them keeps the stored values (regression test for the drop bug)',
        '`goalAssessment` returned by `POST /plan`, `stride plan --json` and `generate_plan`; unrealistic goals include `suggestedGoalSec`',
        'Smoke: `POST /plan {"demo":true,"goalTimeSec":2460}` returns a `goalAssessment`; demo calls stay read-only',
        DETERMINISM,
        GATE,
      ],
      testPlan: [
        '`apps/cli/test/plan.test.ts`, `apps/api/test/plan.test.ts`, `apps/mcp/test/plan.test.ts` (scratch `STRIDE_DATA_DIR`)',
        '`scripts/smoke.mjs` assertion',
        GATE,
      ],
      files: [
        'apps/cli/src/commands/plan.ts',
        'apps/cli/src/index.ts',
        'apps/api/src/app.ts',
        'apps/mcp/src/server.ts',
        'packages/core/src/coach/tools.ts',
        'scripts/smoke.mjs',
      ],
    },
    {
      key: 'PLAN-026',
      epic: 'PLAN-E3',
      title: 'Cut CLI, API, MCP and web plan generation over to the Daniels builder',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** With PLAN-023/024 done, every TS surface that generates a race or build plan should use \`buildDanielsPlan\`. Surfaces: CLI \`stride plan\`, API \`POST /plan\`, MCP \`generate_plan\`, web PlanCard (via the API), and \`generatePlan\` in \`packages/core/src/coach/coach.ts\`. The LLM path (model proposes phase + type per day, code assigns durations: \`planner.ts:714-730,745-816\`, \`coach.ts:392-423\`) keeps working by materializing through the Daniels builder's slots; PLAN-027 updates the prompt.

**Must keep working:**
- \`scripts/smoke.mjs:180-201,571-609\`: a valid 6-week demo plan and byte-identical plan + ICS reruns with \`STRIDE_NOW\` pinned.
- Web e2e selectors (\`apps/web/e2e/smoke.spec.ts:90-142\`, \`a11y.spec.ts:53-78,130-133\`, \`safety.spec.ts:28-37\`): card title "Training plan"; buttons "Generate plan" / "Generate build plan" / "Build fitness"; the "Weeks" spinbutton; one \`table tbody tr\` per week; \`.seed-summary\`; \`.disclaimer\`; "Add to calendar"; no "taper" text in build mode.
- \`PlanCard.test.tsx\` and \`coach-golden.test.ts\` (regenerate the 10k snapshot deliberately and explain the diff).
- POST /plan still 422s on guardrail failure.

**Not in scope:** \`buildPlanSkeleton\` stays as is (Kotlin parity + ENGINE-003); mark it \`@deprecated\` for new callers and note that ENGINE-003 (#252) should build on \`buildDanielsPlan\`. The goal comes through PLAN-025; preferences (PLAN-021) are accepted on all three surfaces (\`--run-days\`, \`--long-run-day\`, body/args fields).`,
      acceptance: [
        'CLI, API, MCP and `generatePlan` produce `methodology: "daniels"` plans with steps, Daniels phases and per-session VDOT; preferences accepted on all three surfaces',
        'Smoke: demo 6-week plan valid; plan and ICS byte-identical across reruns',
        'All listed e2e selectors still pass unchanged (or are migrated in the same PR with equivalent assertions, listed in the PR)',
        '`coach-golden` snapshot regenerated with a justified diff; `planner.json`/`guardrail.json` unchanged',
        GUARDRAIL_TEST,
        WEB_GATE,
        PINNED,
        DETERMINISM,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/build-plan.test.ts`, `coach-golden.test.ts`; `apps/*/test/plan*.test.ts`',
        '`pnpm verify`; `pnpm --filter @stride/web e2e`',
        GATE,
      ],
      files: [
        'packages/core/src/coach/coach.ts',
        'packages/core/src/coach/planner.ts',
        'apps/cli/src/commands/plan.ts',
        'apps/api/src/app.ts',
        'apps/mcp/src/**',
        'apps/web/src/components/PlanCard.tsx',
        'packages/core/test/**',
        'scripts/smoke.mjs',
      ],
      dependsOn: ['PLAN-023', 'PLAN-024', 'PLAN-025'],
    },
    {
      key: 'PLAN-027',
      epic: 'PLAN-E3',
      title: 'Coach and MCP narrate Daniels sessions; append pace and plan tools',
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** The plan prompt never mentions Daniels (\`packages/core/src/coach/prompts.ts:198-213\`), and the LLM proposal schema only knows phase + workout type. The coach must narrate the structured Daniels sessions using computed facts only (compute-in-code, reason-in-LLM).

**Constraints:**
- The cached system prompt prefix (\`prompts.ts:11-24\`) must stay byte-identical. New Daniels context goes **after** the cache breakpoint as per-request facts.
- The coach tool list (\`packages/core/src/coach/tools.ts:133-186\`) and the MCP tool list (\`apps/mcp/src/server.ts\`, 11 tools today) are **append-only**: new tools go last and existing names/schemas don't change.
- MCP stdout is the wire: never \`console.log\`.
- Strava API policy: tool results are derived numbers, not raw Strava data.

**Scope:**
- Prompt facts: phase I–IV name and purpose, Q1/Q2 \`describeSteps\` text, paces with zone letters, the cap usage of the week and the goal assessment. The LLM may choose among library ids that the code offers for a slot; it never emits numbers.
- New read-only tools appended:
  - \`get_training_paces\`: resolver VDOT + provenance + \`danielsPaces\`, \`{ "demo": true }\` supported.
  - \`get_plan_week\`: one week of the stored plan with steps and cap usage.
- Update AGENTS.md (MCP tool count and list) and the coach eval fixtures.`,
      acceptance: [
        'A test asserts the cached prefix is byte-identical to `main` and the tool list is a strict prefix-extension of the previous list',
        'Fake-LLM test: plan narration request contains Daniels facts (phase, steps text, paces) and the LLM response cannot change any number in the plan',
        '`get_training_paces` and `get_plan_week` work over MCP stdio with `{ "demo": true }`; smoke calls both',
        'AGENTS.md MCP section updated (tool count and names)',
        DETERMINISM,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/coach-llm.test.ts`, `context.test.ts` extended; `apps/mcp/test/tools.test.ts`',
        '`scripts/smoke.mjs` MCP `tools/call` assertions',
        GATE,
      ],
      files: [
        'packages/core/src/coach/prompts.ts',
        'packages/core/src/coach/tools.ts',
        'packages/core/src/coach/coach.ts',
        'apps/mcp/src/**',
        'scripts/smoke.mjs',
        'AGENTS.md',
      ],
      dependsOn: ['PLAN-026'],
    },

    {
      key: 'PLAN-028',
      epic: 'PLAN-E3',
      title: 'Pace Daniels easy and long runs from the E range, not legacy ratios',
      phase: 'MVP',
      priority: 'high',
      size: 'S',
      type: 'task',
      agent: true,
      context: `**Why.** Found during PLAN-046 (#663). The Daniels builder still paces easy and long runs with the legacy planner's intensity ratios: \`packages/core/src/coach/planner.ts:70\` (\`easy: { paceIf: 0.75 }\`) and \`:71\` (\`long: { paceIf: 0.72 }\`), reached through \`runOfDistance\`/\`speedOf\` in \`packages/core/src/coach/daniels-plan.ts\` and the taper's easy/long runs in \`taper.ts\`. At VDOT 48.4 (threshold 262 s/km) that gives easy 349 s/km and long 364 s/km, while \`danielsPaces(48.4)\` puts E at 304–343 s/km. The slow end of E is threshold / 0.764, so both ratios fall **outside** E.

**Effect:** easy and long runs show a target that contradicts the pace ladder and "why this pace?", and because distance is turned into minutes at that slower speed, planned time (and so TSS and the long run's 150-minute check) is overstated by ~2% (easy) and ~6% (long).

**Scope:**
- Daniels-plan easy, recovery and long runs take their pace from \`danielsPaces(vdot).easy\` (pick and document one point in E, e.g. the slow end for long runs and the middle for easy). Legacy plans and the legacy planner are unchanged.
- Regenerate the affected goldens (\`daniels-plan.json\`, \`taper.json\`, \`plan-inputs.json\`, any others) **and port the change to Kotlin in the same PR**: those goldens are read by \`GoldenParityTest.kt\` since PLAN-049 (#662).
- Update \`docs/science/daniels.md\` if the E-pace rule or a constant changes.`,
      acceptance: [
        'For every session of a Daniels plan whose type is easy, recovery or long, the target pace lies inside `danielsPaces(vdot).easy` (property test over the builder grid)',
        'Legacy planner output and its golden are byte-identical',
        'Regenerated goldens pass `GoldenParityTest` on Android in the same PR',
        DETERMINISM,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/daniels-plan.guardrail.test.ts`: E-range property',
        '`android/core/science` GoldenParityTest',
        GATE,
      ],
      files: [
        'packages/core/src/coach/daniels-plan.ts',
        'packages/core/src/coach/taper.ts',
        'packages/core/src/coach/marathon-plan.ts',
        'android/core/science/**',
        'contracts/science-golden/**',
      ],
      dependsOn: ['PLAN-049'],
    },

    {
      key: 'PLAN-029',
      epic: 'PLAN-E3',
      title: 'Count the race consistently in race-week distance, repaired or not',
      phase: 'MVP',
      priority: 'medium',
      size: 'S',
      type: 'task',
      agent: true,
      context: `**Why.** Found during PLAN-028 (#671): a race week's total distance includes the race itself when the plan has been through \`repairPlan\`, and leaves it out otherwise. The same plan can therefore report two different race-week totals, which feeds the week-over-week ramp, the taper's step-down and minimum-cut checks, the season strip's planned km and the caps bars' week share.

**Scope:**
- Pick one rule (Daniels counts race-day running in the week; the race itself is a session) and apply it everywhere a week total is computed: the builder, \`applyTaper\`, \`repairPlan\`, \`danielsWeekTotals\`, plan-visuals and plan-text.
- Add a property test: for every generated plan, the race week's total is the same before and after \`repairPlan\` when repair changes nothing else.
- Regenerate the affected goldens and port the change to Kotlin in the same PR (the planner, taper and replan goldens are read by \`GoldenParityTest\`).`,
      acceptance: [
        'One documented rule for counting the race in race-week distance, applied by every week-total computation in core and Kotlin',
        'Property test: race-week total is invariant under a no-op `repairPlan`',
        'Regenerated goldens pass `GoldenParityTest` on Android in the same PR',
        DETERMINISM,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/daniels-plan.guardrail.test.ts`, `taper.test.ts`',
        '`android/core/science` GoldenParityTest',
        GATE,
      ],
      files: [
        'packages/core/src/coach/daniels-plan.ts',
        'packages/core/src/coach/taper.ts',
        'packages/core/src/coach/guardrail.ts',
        'android/core/science/**',
        'contracts/science-golden/**',
      ],
      dependsOn: ['PLAN-028'],
    },

    // ── PLAN-E4 Adaptive plan ────────────────────────────────────────────────
    {
      key: 'PLAN-030',
      epic: 'PLAN-E4',
      title: 'Match activities to planned sessions and store plan progress durably',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** The plan is a one-shot \`plan.json\` snapshot with no notion of completed or missed sessions (audit §6). Adaptation needs progress.

**Relationship to ENGINE-006 (#255).** ENGINE-006 specifies \`matchActivityToSession\` in \`packages/core/src/coach/matching.ts\` for the cloud. It is phase P3 and blocked on cloud work, and the factory validator forbids MVP issues from depending on later phases. So **this issue implements the pure core matcher to ENGINE-006's spec, in that exact file**:
- same local date ±1 day;
- closest distance/duration;
- intensity from the zone distribution or step structure;
- statuses \`completed | partial | missed\`, plus \`skipped\` for user-marked sessions;
- re-ingesting does not double-count.

ENGINE-006 then only wires cloud ingestion and its override endpoint. Note this on #255 in the PR description.

**Tolerances** [defaults, named constants]: \`completed\` when actual distance or duration ≥ 80% of planned and intensity matches; \`partial\` 40–80% or intensity one zone lower; \`missed\` after the session's day ends with no match. One activity matches at most one session; the earliest unmatched session of the closest type wins ties.

**Durability.** Strava activities are pruned at 7 days, so persist \`PlanProgress\` (\`plan-progress.json\`: planId, session key = date + index, status, activityId, actual distance/duration/avg pace, matchedAt) at sync time. User override (CLI \`stride plan mark <date> done|skipped|unlink\`, \`PATCH /plan/progress/:key\`, writes unless demo) always wins over the matcher. Expose \`GET /plan/progress?demo=true\` and add an additive \`progress\` summary to \`GET /plan\`. Demo fixtures get a deterministic progress state with \`STRIDE_NOW\` pinned.`,
      acceptance: [
        '`matchActivityToSession` / `matchPlan(plan, activities, overrides, asOf)` in `packages/core/src/coach/matching.ts`, table-tested: same-day, ±1 day, two runs one day, partial, missed, re-sync idempotence, override precedence',
        '`PlanProgress` schema and durable store updated at sync; survives the 7-day prune',
        'CLI `stride plan mark`, `PATCH /plan/progress/:key`, `GET /plan/progress` (demo read-only); `GET /plan` gains an additive `progress` summary',
        'New `contracts/science-golden/matching.json`',
        SCHEMA_RULE,
        DEFAULTS_RULE,
        GOLDEN,
        PINNED,
        DETERMINISM,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/matching.test.ts`; `packages/core/test/sync.plan-progress.test.ts`',
        '`apps/cli/test/plan-mark.test.ts`, `apps/api/test/plan-progress.test.ts`',
        GATE,
      ],
      files: [
        'packages/core/src/coach/matching.ts',
        'packages/schemas/src/coach.ts',
        'packages/core/src/store/index.ts',
        'packages/core/src/sync.ts',
        'apps/cli/src/**',
        'apps/api/src/app.ts',
        'scripts/science-golden.mts',
        'contracts/science-golden/matching.json',
      ],
      dependsOn: ['PLAN-010'],
    },
    {
      key: 'PLAN-031',
      epic: 'PLAN-E4',
      title: 'Re-plan remaining weeks while preserving completed history',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** Every adaptation (new VDOT, missed days, illness) needs one safe primitive: regenerate the future from the athlete's current state without rewriting the past.

\`replan(plan, progress, { asOf, reason, vdot?, gap? })\`:
- **Past is immutable.** Weeks and days before \`asOf\` keep their sessions and progress byte-for-byte. The current week keeps completed sessions and regenerates only the remaining days.
- **Start state** comes from reality: resolver VDOT (PLAN-003), the actual recent weekly km, and the 30-day longest run including completed sessions (feeds the PLAN-013 spike rule).
- **Season continuity:** the remaining weeks keep the race date and re-run \`allocateDanielsPhases\` over the weeks left, so the taper is intact. Never compress missed load into later weeks; the weekly and session caps still apply (Feely et al. 2023).
- **Guardrails:** the full suite re-runs on the regenerated plan (science §11 guardrail test).
- **Versioning (additive):** \`TrainingPlan.revision?\`, \`replannedFrom?\`, \`replanReason?\`. The previous revision is kept as \`plan.prev.json\` (one level of undo).
- **Surfaces:** CLI \`stride plan --replan [--reason <text>]\`, API \`POST /plan/replan\` (writes unless \`demo: true\`; 422 on guardrail failure), MCP \`replan\` is **not** added (action tools stay limited).`,
      acceptance: [
        'Property test: for random `asOf` inside a plan, every day before `asOf` is unchanged and completed sessions this week are unchanged',
        'Race date and taper preserved; remaining weeks re-allocated; no week exceeds its caps after a missed-load scenario',
        'Every replanned plan passes `validatePlan` (grid over asOf × distance × missed-days patterns)',
        'CLI/API replan with one-level undo; demo calls read-only',
        GUARDRAIL_TEST,
        SCHEMA_RULE,
        DETERMINISM,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/replan.test.ts`; `packages/core/test/replan.guardrail.test.ts`',
        '`apps/cli/test/plan-replan.test.ts`, `apps/api/test/plan-replan.test.ts`',
        GATE,
      ],
      files: [
        'packages/core/src/coach/replan.ts',
        'packages/schemas/src/coach.ts',
        'packages/core/src/store/index.ts',
        'apps/cli/src/commands/plan.ts',
        'apps/api/src/app.ts',
      ],
      dependsOn: ['PLAN-026', 'PLAN-030'],
    },
    {
      key: 'PLAN-032',
      epic: 'PLAN-E4',
      title: 'VDOT checkpoints re-derive paces no more often than every third week',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** VDOT never changes during a plan; paces are baked at generation (\`planner.ts:626\`). A new race updates the anchor but not the plan (audit §6).

**Rules** (DRF4 ch. 2, 11, 13, 16, plus science §11; [default] = engineering default):
- **Race-proven raise:** a new race or time trial (normal conditions, heat/altitude normalised) whose resolver VDOT differs from the plan's training VDOT by > 2% triggers a checkpoint [default threshold]. Raise to the new VDOT, capping any single change at 3% [default]. No raise more often than **every 3rd week** (DRF4 ch. 13: "don't increase your VDOT any more often than every 3rd week").
- **Unproven raise:** with no race in 4–6 weeks, +1 VDOT allowed after ≥ 4 weeks at the current level when ≥ 80% of Q sessions in those weeks are \`completed\` (PLAN-030) and readiness was never flagged. DRF4 ch. 2 says intensity "can be increased slightly" after 4–6 weeks without rising stress; "one unit" is from a secondary source, so the step is a named weak default. Never more than +1 without a race.
- **Marathon:** PLAN-024's goal-2 / +1 / +1 schedule is the ceiling unless a race proves more (DRF4 ch. 16, U5/U6).
- **Never lower** for one slower race. A slower result with a readiness or illness flag triggers a deload week, not a downgrade. Lowering happens only through the break factor (PLAN-033) or an expired source.
- **Applying:** \`replan\` (PLAN-031) with the new VDOT re-derives paces for sessions from the checkpoint date on. Completed history keeps the paces it was run at.

Every checkpoint is recorded on the plan (additive \`checkpoints[]\`: date, from, to, source, reason) for the VDOT chart (PLAN-045) and the coach. Runs at sync and on \`stride plan --replan\`.`,
      acceptance: [
        '`packages/core/src/coach/checkpoints.ts` exports `evaluateCheckpoint(plan, progress, resolved, asOf)` returning `{ action: none|raise|deload, to?, reason }`',
        'Tests: race +4% raises by 3% (cap); a second faster race 2 weeks later is deferred to week 3; +1 unproven step only after 4 weeks with ≥ 80% Q completion; slower race never lowers; slower race + readiness flag → deload',
        'Checkpoints recorded on the plan; earlier sessions keep their paces',
        'New `contracts/science-golden/checkpoints.json`',
        GUARDRAIL_TEST,
        DEFAULTS_RULE,
        GOLDEN,
        PINNED,
        GATE,
      ],
      testPlan: ['`packages/core/test/checkpoints.test.ts`', '`pnpm science:golden --check`', GATE],
      files: [
        'packages/core/src/coach/checkpoints.ts',
        'packages/core/src/sync.ts',
        'packages/schemas/src/coach.ts',
        'packages/core/test/checkpoints.test.ts',
        'scripts/science-golden.mts',
        'contracts/science-golden/checkpoints.json',
      ],
      dependsOn: ['PLAN-003', 'PLAN-031'],
    },
    {
      key: 'PLAN-033',
      epic: 'PLAN-E4',
      title: 'Missed days, illness, breaks and low readiness: defer, never add load',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**Why.** Today a STOP symptom yields one rest week (\`packages/core/src/coach/coach.ts:337-370\`) and nothing else adapts. Readiness (RACE-023, \`science/readiness.ts\`) only affects next-workout advice, never the plan.

**Missed consecutive days** (engineering defaults anchored on Feely et al. 2023, Front Sports Act Living 4:1096124, n = 509,979 marathons: 7–13-day disruptions cost ≈ 4.25%, worse when 3–7 weeks out; Daniels Tables 9.1/9.2 via PLAN-002):

| Gap | Action |
|---|---|
| 1–2 days | Carry on. Don't make up volume; reschedule one missed Q only if 48 h spacing holds |
| 3–6 days | Resume at about 80% of the planned week, E only for the first 2 days |
| 7–13 days | Resume at 60–70% via \`returnToRunPlan\`; VDOT × \`detrainingFactor\`; widen the prediction (+4%) |
| 14–27 days | Resume at 50%, rebuild over 2–3 weeks, VDOT × factor; offer a goal downgrade (\`suggestedGoalSec\`) |
| ≥ 28 days | Regenerate from current fitness; recommend moving the race if it is < 8 weeks away |

The PLAN-013 spike rule governs the returning long run in every case. Never compress missed load into later weeks.

**Illness** (self-reported via \`--note\` / check-in; safety layer \`coach/safety.ts\` screens first):
- **Above the neck, no fever:** E only, ≤ 45 min, no M/T/I/R until symptom-free for 24 h.
- **Fever, chest, body aches or GI:** no running until 24–48 h symptom-free, then easy days equal to the sick days (minimum 2) before any quality.
- **Chest pain, palpitations, fainting or disproportionate breathlessness:** halt and refer through the safety layer; generate no return plan.

These are clinical rules of thumb (neck check), labelled as such.

**Readiness defers, never adds** (Vesterinen 2016, Med Sci Sports Exerc 48:1347-54; meta-analyses show no superiority, only fewer hard sessions):
- Low readiness on the day of a planned Z2/Z3 session swaps in E of the same or shorter duration and moves the session 1–2 days forward when spacing allows.
- At most 2 deferrals of the same session. A third trigger, or ≥ 5 out-of-band days in 7, converts the week to a deload and asks about illness.
- Suspended during the taper.
- Good readiness never upgrades anything.

All adaptations go through \`replan\` (PLAN-031) and are explained with reasons for the UI and coach.`,
      acceptance: [
        '`packages/core/src/coach/disruptions.ts` exports `detectGap(progress, dailyLoads, asOf)`, `adaptForGap`, `adaptForIllness`, `applyReadinessToPlan`, each returning the replanned plan plus `reasons[]`',
        'Table-driven tests for every gap band including VDOT factor and return-load fractions; never-compress property (no week after a gap exceeds its pre-gap planned volume)',
        'Illness: above-neck → E ≤ 45 min only; fever → no running then ≥ 2 easy days; cardiac red flags halt with the safety message and no plan',
        'Readiness: never adds intensity or volume (property test); ≤ 2 deferrals then deload; no swaps inside the taper',
        'CLI `stride next` and API `/next` show the deferred session with its reason',
        GUARDRAIL_TEST,
        DEFAULTS_RULE,
        GOLDEN,
        PINNED,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/disruptions.test.ts`; `packages/core/test/disruptions.guardrail.test.ts`; `safety.test.ts` extended',
        '`pnpm science:golden --check` (new `disruptions.json`)',
        GATE,
      ],
      files: [
        'packages/core/src/coach/disruptions.ts',
        'packages/core/src/coach/safety.ts',
        'packages/core/src/coach/planner.ts',
        'apps/cli/src/commands/next.ts',
        'apps/api/src/app.ts',
        'scripts/science-golden.mts',
        'contracts/science-golden/disruptions.json',
      ],
      dependsOn: ['PLAN-002', 'PLAN-031'],
    },

    // ── PLAN-E5 Lanes & splits ───────────────────────────────────────────────
    {
      key: 'PLAN-040',
      epic: 'PLAN-E5',
      title: 'Core visual data: workout glyphs, season strip, caps bars, pace ladder',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** Art direction "Lanes and splits" (design research 2026-12-09) needs data that must not be computed in components (compute-in-code), and web and Android must draw identical shapes. One golden-pinned module serves both.

**Functions** (\`packages/core/src/coach/plan-visuals.ts\`):
- \`workoutGlyph(steps, { width: 64, height: 20 })\` → SVG path \`d\` string plus segment list. Width is time, height is one of six fixed levels (jog/walk, E, M, T, I, R), with a 1-unit gap between segments. A pure function of \`steps\`: no steps → \`null\` (no canned glyph per type; that would be decoration posing as data).
- \`seasonStrip(plan, progress?, asOf)\` → per-week \`{ weekNumber, danielsPhase, plannedKm, completedKm, qualityLetters: ('T'|'I'|'R'|'M')[], isToday, isRaceWeek }\` plus phase bands \`{ phase, fromWeek, toWeek }\`.
- \`weekIntensityVsCaps(week)\` → per zone \`{ km, sharePct, capKm, status: under|at|over }\` using the PLAN-012 cap functions (no duplicated cap maths).
- \`paceLadder(vdot, units)\` → five lanes E/M/T/I/R with \`/km\` (or \`/mi\`) and \`/400 m\` labels and positions on a shared axis (E as a range).
- \`planA11ySummary(plan, progress, asOf)\` → the computed sentence, e.g. "Week 9 of 17, phase III, 58 of 62 km done, two quality sessions."

Formatting follows the design rules: \`m:ss\`, en dash for ranges, units separate from numerals.`,
      acceptance: [
        'All five functions exported and table-tested; `workoutGlyph` output is identical for identical steps and returns `null` without steps',
        '`weekIntensityVsCaps` reuses the guardrail cap functions (a test fails if caps drift between the two)',
        'New `contracts/science-golden/plan-visuals.json` (glyphs for every library id at VDOT 50; a 17-week strip)',
        GOLDEN,
        PINNED,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/plan-visuals.test.ts`',
        '`pnpm science:golden --check`',
        GATE,
      ],
      files: [
        'packages/core/src/coach/plan-visuals.ts',
        'packages/core/test/plan-visuals.test.ts',
        'scripts/science-golden.mts',
        'contracts/science-golden/plan-visuals.json',
      ],
      dependsOn: ['PLAN-001', 'PLAN-012', 'PLAN-020', 'PLAN-030'],
    },
    {
      key: 'PLAN-041',
      epic: 'PLAN-E5',
      title: 'Extend the vendored Phosphor icon subset for race planning',
      phase: 'MVP',
      priority: 'medium',
      size: 'S',
      type: 'chore',
      agent: true,
      context: `**Why.** The plan screens need icons the vendored Phosphor v2.0.8 subset (\`assets/brand/icons/phosphor/\`, MIT) lacks. This is the only new third-party art recommended for this workstream: no second icon family (a second stroke style hurts the look), and no illustration packs (Open Peeps, Humaaans and the like are the startup-landing-page look this direction rejects).

Add these (all verified to exist in v2.0.8): \`flag-checkered\`, \`flag-pennant\`, \`road-horizon\`, \`chart-line-up\`, \`steps\`, \`gauge\`, \`target\`, \`repeat\`, \`pulse\`, \`ruler\`, \`bed\`, \`hourglass-medium\`, \`watch\`, \`wave-sine\`. \`ranking\`, \`speedometer\`, \`track\` and \`stopwatch\` do **not** exist; use \`timer\`.

Every file under \`assets/brand/\` must be in \`manifest.json\` and \`THIRD_PARTY_NOTICES.md\`; \`scripts/brand-tokens.test.ts\` enforces it. Android gets vector drawables through \`scripts/brand-android.mjs\`.`,
      acceptance: [
        'The 14 SVGs vendored from the pinned v2.0.8 tarball, byte-identical to upstream',
        '`assets/brand/manifest.json` and `THIRD_PARTY_NOTICES.md` updated; `scripts/brand-tokens.test.ts` passes',
        'Web `Icon` component and Android designsystem expose the new names (vector drawables regenerated by `scripts/brand-android.mjs`)',
        ANDROID_GATE,
        GATE,
      ],
      testPlan: [
        '`scripts/brand-tokens.test.ts`; `apps/web/src/components/Icon.test.tsx` extended',
        ANDROID_GATE,
        GATE,
      ],
      files: [
        'assets/brand/icons/phosphor/**',
        'assets/brand/manifest.json',
        'THIRD_PARTY_NOTICES.md',
        'apps/web/src/components/Icon.tsx',
        'android/core/designsystem/src/main/res/drawable/**',
      ],
    },
    {
      key: 'PLAN-042',
      epic: 'PLAN-E5',
      title: 'Write docs/science/daniels.md, the methods page behind "why this pace?"',
      phase: 'MVP',
      priority: 'medium',
      size: 'S',
      type: 'docs',
      agent: true,
      context: `**Why.** GOAL.md §3 says Stride is honest about its limits. Every pace, cap and taper the UI shows needs a plain-language explanation with citations, and the UI's "why this pace?" links need stable anchors.

**Page** \`docs/science/daniels.md\` (linked from \`docs/README.md\`), with these stable anchors: \`#vdot\`, \`#paces\`, \`#caps\`, \`#season\`, \`#taper\`, \`#predictions\`, \`#adaptation\`, \`#limits\`. Content per section:
- **What the rule is:** link the implementing function in \`packages/core\`.
- **Source:** DRF4 chapter/table, or the paper with DOI.
- **Evidence strength:** Daniels table / strong / moderate / weak / engineering default.

**Required citations:**
- Daniels, *Daniels' Running Formula*, 4th ed., Human Kinetics 2022 (ch. 2, 4, 5, 6, 9, 10, 13, 15, 16).
- Vickers & Vertosick 2016, doi:10.1186/s13102-016-0052-y.
- Tanda 2011, doi:10.4100/jhse.2011.63.05.
- Blythe & Király 2016, PLoS One 11:e0157257.
- Frandsen et al. 2025, doi:10.1136/bjsports-2024-109380.
- Bosquet et al. 2007, Med Sci Sports Exerc 39:1358-65.
- Wang et al. 2023, doi:10.1371/journal.pone.0282838.
- Smyth & Lawlor 2021, doi:10.3389/fspor.2021.735220.
- Fokkema et al. 2020, doi:10.1111/sms.13725.
- Feely et al. 2023, doi:10.3389/fspor.2022.1096124.
- Stanley et al. 2013, doi:10.1007/s40279-013-0083-4.
- Vesterinen et al. 2016, Med Sci Sports Exerc 48:1347-54.
- Scudamore et al. 2018, J Strength Cond Res 32:1137-43 (VDOT validation: T pace well supported, I pace may be slow for recreational runners).

**#limits section** must say plainly:
- VDOT is not VO2max.
- The curves come from trained runners.
- VDOT marathon predictions are optimistic, which is why Stride shows a range.
- Low-VDOT paces were revised by Daniels' team in 2019.
- Heat and altitude models are narrow.
- Daniels' tables were transcribed and human-verified (PLAN-006, \`daniels-verification.md\`).

Write in plain English, short sentences.`,
      acceptance: [
        '`docs/science/daniels.md` exists with the eight anchors, each linking the implementing core function and its citations',
        'Each engineering default named in core (search for "engineering default") appears in the page with its value',
        '`docs/README.md` links the page',
        'A root vitest (`scripts/science-docs.test.ts`) fails if an anchor the web/Android UI links to is missing from the page',
        GATE,
      ],
      testPlan: ['`scripts/science-docs.test.ts`', GATE],
      files: ['docs/science/daniels.md', 'docs/README.md', 'scripts/science-docs.test.ts'],
      dependsOn: [
        'PLAN-001',
        'PLAN-002',
        'PLAN-003',
        'PLAN-005',
        'PLAN-012',
        'PLAN-013',
        'PLAN-022',
      ],
    },
    {
      key: 'PLAN-043',
      epic: 'PLAN-E5',
      title: 'Web plan redesign: season strip, week lanes with glyphs, today marker',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**Why.** \`apps/web/src/components/PlanCard.tsx\` is the plainest card: a Race/Build toggle, a weeks input, and a 5-column table (Week, Phase chip, TSS, km, session titles joined with " · "; \`styles.css:584,818-852,1074-1113\`). It has no day view, paces, workout structure, phase timeline or today marker, and it isn't persisted: there's no \`GET /plan\` client (\`apps/web/src/api.ts:86-94\`).

**Art direction "Lanes and splits":**
- Lane lines are 1 px hairlines in \`border\`.
- A tick rule replaces gridlines.
- Split plates: small uppercase label, big condensed numeral, hairline, muted unit.
- Hollow = planned (cyan outline), solid = done (lime fill).
- The −12° lean is used once per screen (the today marker).
- One display-size numeral per card.
- Drop the page-level radial glows behind the plan card's section.
- Zone colours come from \`chart.zones\` and always carry their letter; stacked segments have a 2 px \`surface\` gap. Under deuteranopia, T/I and I/R are nearly indistinguishable.

**Build:**
- Load the stored plan via \`GET /plan\` on mount.
- **Season strip:** Recharts \`ComposedChart\` with Bar, ReferenceArea phase bands in alternating \`surface\`/\`surfaceRaised\`, ReferenceLine for the race; quality letters under bars. Data from \`seasonStrip\` (PLAN-040).
- **Week detail:** one lane per day with the \`workoutGlyph\` SVG (\`aria-hidden\`), title, \`describeSteps\` text and pace ranges, with week km as the hero numeral.
- **Intensity-vs-caps:** a stacked bar plus T/I/R bullet rows with cap markers (from \`weekIntensityVsCaps\`). Not a donut.
- **Today marker** with the lean; the race flag uses \`flag-checkered\` (PLAN-041).
- **Generate form:** goal time, run days and long-run day (PLAN-025/026).
- **Accessibility:** three layers — the computed sentence from \`planA11ySummary\` as the accessible name, a real table/list, and the drawing \`aria-hidden\`/\`role="img"\`. Keep \`accessibilityLayer\`. Touch targets 44 px. Respect reduced motion (Recharts animation is JS; disable it explicitly).

**Keep the e2e contract** (\`smoke.spec.ts:90-142\`, \`a11y.spec.ts:53-78,130-133\`, \`safety.spec.ts:28-37\`): card title "Training plan"; buttons "Generate plan" / "Generate build plan" / "Build fitness"; the "Weeks" spinbutton; one \`table tbody tr\` per week (keep the week table as the accessible data layer); \`.seed-summary\`; \`.disclaimer\`; "Add to calendar"; no "taper" text in build mode. Migrations must be equivalent and listed in the PR. Add the new card states to the axe scans in both themes.`,
      acceptance: [
        'Plan persists across reloads via `GET /plan`; empty state invites generation',
        'Season strip with phase bands, planned (hollow) vs completed (solid) bars, quality letters and race line; week lanes with glyphs, steps text and pace ranges; caps bars with cap markers; today marker',
        'All listed e2e selectors still pass; new Playwright spec `apps/web/e2e/plan.spec.ts` covers generate → week detail → today marker; axe clean in light and dark',
        'No number is computed in a component (all from core via the API)',
        'Respects `prefers-reduced-motion`, including Recharts animation',
        STRAVA_ATTR,
        WEB_GATE,
        GATE,
      ],
      testPlan: [
        '`apps/web/src/components/PlanCard.test.tsx` updated; new `SeasonStrip.test.tsx`, `WeekLanes.test.tsx`, `CapsBars.test.tsx`, `WorkoutGlyph.test.tsx`',
        '`apps/web/e2e/plan.spec.ts` + existing `smoke`/`a11y`/`safety` specs',
        WEB_GATE,
        GATE,
      ],
      files: [
        'apps/web/src/components/PlanCard.tsx',
        'apps/web/src/components/plan/**',
        'apps/web/src/api.ts',
        'apps/web/src/styles.css',
        'apps/web/e2e/**',
        'apps/api/src/app.ts',
      ],
      dependsOn: ['PLAN-026', 'PLAN-040', 'PLAN-041'],
    },
    {
      key: 'PLAN-044',
      epic: 'PLAN-E5',
      title: 'Pace ladder on web and CLI with GET /paces and "why this pace?" links',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** The pace ladder is the signature piece: five lanes E/M/T/I/R on one shared pace axis, so the gaps between intensities are visible at a glance, with E drawn as a range. It answers "what are my paces and where do they come from?"

**Build:**
- **API** \`GET /paces?demo=true[&units=mi]\`: resolver output (VDOT, source, date, freshness, adjustments) + \`paceLadder\` (PLAN-040) + per-400 splits. Read-only.
- **CLI** \`stride paces [--demo] [--json] [--miles]\`: an aligned table (letter, name, /km or /mi, /400 m) and a provenance line ("VDOT 50.3 from Saturday parkrun 5k, 19:52, 12 days ago").
- **Web "Paces" card:** the ladder as a real \`<table>\`; the lane drawing is a decorative cell (\`aria-hidden\`). Paces in Barlow Condensed 700; check its tabular figures with a column of \`1:11\` over \`4:44\`, and fall back to Inter \`tnum\` if they misalign. Zone colour + letter, never colour alone. A provenance split plate ("VDOT · from 10K · 12 days ago") with a stale/expired badge.
- **"Why this pace?"** links to \`docs/science/daniels.md#paces\` (and \`#vdot\` for provenance). A time-trial entry point links to the PLAN-003 time-trial form/CLI hint.`,
      acceptance: [
        '`GET /paces` (demo read-only) and `stride paces` return/print the ladder and provenance; JSON validated by a schema',
        'Web Paces card renders the ladder as an accessible table with decorative lanes; E shown as a range; stale/expired badge; "why this pace?" links resolve to existing anchors (checked by `scripts/science-docs.test.ts`)',
        'Smoke asserts `/paces?demo=true`; e2e `apps/web/e2e/paces.spec.ts` + axe in both themes',
        DETERMINISM,
        STRAVA_ATTR,
        WEB_GATE,
        GATE,
      ],
      testPlan: [
        '`apps/api/test/paces.test.ts`, `apps/cli/test/paces.test.ts`, `apps/web/src/components/PaceLadder.test.tsx`',
        '`apps/web/e2e/paces.spec.ts`; `scripts/smoke.mjs`',
        WEB_GATE,
        GATE,
      ],
      files: [
        'apps/api/src/app.ts',
        'apps/cli/src/commands/paces.ts',
        'apps/cli/src/index.ts',
        'apps/web/src/components/PaceLadder.tsx',
        'apps/web/src/App.tsx',
        'apps/web/e2e/paces.spec.ts',
        'scripts/smoke.mjs',
      ],
      dependsOn: ['PLAN-003', 'PLAN-040', 'PLAN-042'],
    },
    {
      key: 'PLAN-045',
      epic: 'PLAN-E5',
      title: 'VDOT progression chart with a prediction band to race day',
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** Runners want to see fitness moving toward the goal. No VDOT history series or prediction band exists in core (design research §1).

**Core** \`vdotHistory(raceResults, timeTrials, breaks, checkpoints?, asOf, raceDate?)\`:
- A **step** series: VDOT changes only on evidence (race, time trial, checkpoint, break factor), and each step carries its evidence.
- Plus a forward band to race day from the fused prediction (PLAN-005), widening with time and labelled \`estimate: true\`.
- The right axis maps VDOT to goal-distance finish time via \`predictRaceTimeSec\`.
- ENGINE-008 (#257, cloud \`/v1/users/:id/stats/vdot\` 12-week trend) should reuse \`vdotHistory\`; note this in the PR.

**Surfaces:**
- API \`GET /vdot?demo=true[&weeks=N]\`.
- Web chart: Recharts \`Line type="stepAfter"\` with a dot per evidence point, a range \`Area\` for the band, a dashed lime goal line from \`goalTimeSec\`, and a tick-rule axis. Hero numeral: predicted time. \`sr-only\` table beside the chart per \`chart-kit.tsx\`; \`role="img"\` with a computed \`aria-label\`.
- CLI \`stride predict\` prints the step history compactly.`,
      acceptance: [
        '`packages/core/src/science/vdot-history.ts` exports `vdotHistory`; steps only at evidence dates; band widens monotonically toward race day; `estimate: true`',
        '`GET /vdot` (demo read-only); web chart with step line, evidence dots, band, goal line, sr-only table; CLI history lines',
        'New `contracts/science-golden/vdot-history.json`',
        GOLDEN,
        PINNED,
        STRAVA_ATTR,
        WEB_GATE,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/vdot-history.test.ts`; `apps/api/test/vdot.test.ts`; `apps/web/src/components/VdotChart.test.tsx`',
        'e2e + axe for the chart card',
        WEB_GATE,
        GATE,
      ],
      files: [
        'packages/core/src/science/vdot-history.ts',
        'apps/api/src/app.ts',
        'apps/web/src/components/VdotChart.tsx',
        'apps/cli/src/commands/predict.ts',
        'scripts/science-golden.mts',
        'contracts/science-golden/vdot-history.json',
      ],
      dependsOn: ['PLAN-003', 'PLAN-005', 'PLAN-041'],
    },
    {
      key: 'PLAN-046',
      epic: 'PLAN-E5',
      title: 'Rich CLI plan output and ICS events with structured steps',
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** \`printPlan\` (\`apps/cli/src/ui.ts:131-161\`) prints one line per week with session titles: no days, paces or structure. \`planToIcs\` (\`packages/core/src/coach/ics.ts:128-168\`) writes one all-day event per session with a prose description.

**CLI:**
- Header split plate (race, date, goal, VDOT and source).
- A season strip in Unicode block characters (planned vs done, phase labels I–IV).
- Then per week: one row per day with a text glyph built from \`workoutGlyph\` segment levels (▁▂▄▆▇█), the title, \`describeSteps\` text and pace ranges.
- \`--week <n>\` shows one week; \`--miles\` uses miles. Colour via the existing CLI palette, with letters always present. \`--json\` stays the plan object (additive fields only).

**ICS:**
- DESCRIPTION lists the steps one per line with pace ranges, VDOT and the "why this pace?" docs URL.
- SUMMARY = title + total distance.
- Keep RFC 5545 escaping, CRLF, 75-octet folding (multi-byte safe), stable UIDs and DTSTAMP from the injected clock.

Smoke requires byte-identical \`plan\` and \`plan --ics\` reruns with \`STRIDE_NOW\` (\`scripts/smoke.mjs:571-609\`).`,
      acceptance: [
        '`stride plan --demo` prints header, strip and per-day rows with glyphs, steps and paces; `--week` and `--miles` work; output snapshot-tested',
        'ICS events carry step lines and pace ranges; folding correct for multi-byte glyph-free text; parser round-trip test passes',
        'Smoke byte-identical reruns for `plan` and `plan --ics` still pass',
        DETERMINISM,
        GATE,
      ],
      testPlan: [
        '`apps/cli/test/plan-print.test.ts` (snapshot); `packages/core/test/ics.test.ts` extended',
        '`pnpm verify`',
        GATE,
      ],
      files: [
        'apps/cli/src/ui.ts',
        'apps/cli/src/commands/plan.ts',
        'packages/core/src/coach/ics.ts',
        'packages/core/test/ics.test.ts',
      ],
      dependsOn: ['PLAN-026', 'PLAN-040'],
    },
    {
      key: 'PLAN-047',
      epic: 'PLAN-E5',
      title: 'Kotlin port: Daniels paces, adjustment tables and workout steps model',
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** The Solo Garmin Android app (ADR 0010) computes everything on device and must match TS exactly. Port the PLAN-E1/E2 foundations to \`android/core/science\` and add their goldens to \`GoldenParityTest.kt\` (\`android/core/science/src/test/kotlin/org/stride/core/science/golden/\`; \`Golden.kt\` uses \`ignoreUnknownKeys = false\`, so models must include every emitted field).

**Port:**
- \`danielsPaces\` + \`velocityAtVo2\` → \`vdot/Daniels.kt\`
- \`daniels-adjust\` → \`vdot/DanielsAdjust.kt\`
- \`WorkoutStep\`/\`StepIntensity\` and the optional \`WorkoutSuggestion\` fields (\`steps\`, \`vdot\`, \`thresholdSpeedMps\`, \`libraryId\`, \`source\`) → \`model/Models.kt\`
- \`sessionTotals\`, \`describeSteps\`, \`danielsPoints\` → \`plan/Steps.kt\`
- \`thresholdFromSession\`'s explicit-field preference

\`StoredPlan\` (\`android/core/data/.../plan/PlanRepository.kt:33\`) must still decode plans saved by the current app. Use \`util/Js.kt\` helpers for JS-identical rounding/formatting. Don't bump \`ENGINE_VERSION\` unless a pinned output changes.`,
      acceptance: [
        '`GoldenParityTest.kt` reads `daniels-paces.json`, `daniels-adjust.json` and `steps.json`; all cases match exactly',
        '`Models.kt` gains the optional fields with defaults; a `PlanRepositoryTest` case decodes a plan JSON saved before this change',
        '`contracts/science-golden/README.md` rows updated to "ported to Kotlin"',
        ANDROID_GATE,
      ],
      testPlan: [
        '`GoldenParityTest.kt` extended; `PlanRepositoryTest` back-compat case',
        ANDROID_GATE,
      ],
      files: [
        'android/core/science/src/main/kotlin/org/stride/core/science/vdot/**',
        'android/core/science/src/main/kotlin/org/stride/core/science/model/Models.kt',
        'android/core/science/src/main/kotlin/org/stride/core/science/plan/Steps.kt',
        'android/core/science/src/test/kotlin/org/stride/core/science/golden/**',
        'android/core/data/src/test/kotlin/org/stride/core/data/PlanRepositoryTest.kt',
        'contracts/science-golden/README.md',
      ],
      dependsOn: ['PLAN-001', 'PLAN-002', 'PLAN-010'],
    },
    {
      key: 'PLAN-048',
      epic: 'PLAN-E5',
      title: 'Kotlin port: Daniels workout library and guardrail caps',
      phase: 'MVP',
      priority: 'medium',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**Why.** Second Android parity step: the workout library (PLAN-011), the Daniels caps (PLAN-012) and the evidence-based load rules (PLAN-013) in \`android/core/science\`, matching \`workouts.json\` and \`daniels-guardrail.json\` exactly. The Kotlin \`Guardrail.kt\` (\`plan/Guardrail.kt\`) keeps its legacy behaviour for plans without \`steps\`/\`methodology\`, so \`guardrail.json\` parity is unchanged. Violation codes and messages must be the same strings as TS (parity compares them).`,
      acceptance: [
        'Kotlin `DanielsWorkouts` and `danielsWorkout` match every case in `workouts.json`',
        'Kotlin guardrail Daniels checks and repairs match every case in `daniels-guardrail.json`; legacy `guardrail.json` parity still passes',
        'README rows updated to "ported to Kotlin"',
        ANDROID_GATE,
      ],
      testPlan: ['`GoldenParityTest.kt` extended', ANDROID_GATE],
      files: [
        'android/core/science/src/main/kotlin/org/stride/core/science/plan/**',
        'android/core/science/src/test/kotlin/org/stride/core/science/golden/**',
        'contracts/science-golden/README.md',
      ],
      dependsOn: ['PLAN-047', 'PLAN-011', 'PLAN-012', 'PLAN-013'],
    },
    {
      key: 'PLAN-049',
      epic: 'PLAN-E5',
      title: 'Kotlin port of the Daniels season builder and Android plan cutover',
      phase: 'MVP',
      priority: 'medium',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**Why.** Android plan generation (\`android/core/data/.../plan/PlanGeneration.kt\`) still uses the legacy skeleton (\`PlanSkeleton.kt\`, \`coach/Planner.kt\`). It collects goal time (\`PlanGeneration.kt:36,120\`) but ignores it.

**Port** (matching the TS goldens):
- \`season.ts\`, \`week-template.ts\`, \`taper.ts\`, \`daniels-plan.ts\`, \`marathon-plan.ts\` → \`season.json\`, \`taper.json\`, \`daniels-plan.json\`
- \`vdot-resolver\` is already ported by PLAN-004
- \`marathon.ts\` estimators, needed for the marathon training pace → \`marathon.json\`
- \`plan-visuals.ts\` → \`plan-visuals.json\`

**Then cut Android over:**
- \`PlanGeneration\` calls the Daniels builder with goal time, run days and long-run day (add the two preference inputs to the plan screen's form in PLAN-050; this PR may use defaults).
- Bump \`Science.ENGINE_VERSION\` (\`Science.kt:13\`).
- Stored legacy plans keep loading and display (\`StoredPlan\`, \`ignoreUnknownKeys = true\`); regenerating replaces them.

**Legacy cleanup:** if no TS caller of \`buildPlanSkeleton\` remains besides goldens and ENGINE-003's planned use, keep it and its \`planner.json\` parity; do not delete.`,
      acceptance: [
        'Kotlin season/taper/builder/marathon/visuals match `season.json`, `taper.json`, `daniels-plan.json`, `marathon.json`, `plan-visuals.json` exactly',
        'Android generates `methodology = daniels` plans that pass the Kotlin guardrail for every case in the TS property grid sample committed to `daniels-plan.json`',
        'Old stored plans still load (test); `ENGINE_VERSION` bumped; maestro `plan.yaml` ("Create plan", "Delete plan", "Training plan") still passes',
        ANDROID_GATE,
      ],
      testPlan: [
        '`GoldenParityTest.kt` extended; `PlanGenerationTest`, `PlanRepositoryTest`, `PlanViewModelTest` updated',
        ANDROID_GATE,
      ],
      files: [
        'android/core/science/src/main/kotlin/org/stride/core/science/**',
        'android/core/data/src/main/kotlin/org/stride/core/data/plan/**',
        'android/core/science/src/test/kotlin/org/stride/core/science/golden/**',
        'contracts/science-golden/README.md',
      ],
      dependsOn: ['PLAN-048', 'PLAN-004', 'PLAN-026', 'PLAN-040', 'PLAN-005'],
    },
    {
      key: 'PLAN-050',
      epic: 'PLAN-E5',
      title: 'Android plan UI: season strip, week agenda with glyphs, pace ladder',
      phase: 'MVP',
      priority: 'medium',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**Why.** \`android/feature/plan/.../PlanScreen.kt\` is already the best plan surface: distance chips, date picker, goal time (:250-277), per-week cards with a phase pill, day rows with duration · distance · pace, a today highlight and scroll to the current week. It still shows single paces, no structure and no phases I–IV. Bring "Lanes and splits" to it.

**Build:**
- **Season strip** at the top from \`seasonStrip\`: a Vico column layer, with phase bands drawn on a Canvas behind it if Vico 3.3.1 has no vertical band decoration.
- **Week agenda:** a vertical list with one sticky header per week (not a 7-column grid; phone width leaves no room for glyphs). Each day row has its \`workoutGlyph\` drawn as a Compose \`Path\`, title, steps text and pace ranges.
- **Pace ladder** section (a \`Row\` per lane, Canvas lane) and **caps bars** (extend \`core/designsystem/.../chart/\` \`ZoneBars\` with a cap marker).
- **Today marker** with the −12° lean.
- **Form:** run days and long-run day inputs.
- **Accessibility:** extend \`ChartSummary\` with phrases for phase bands and caps; gate entry animations on \`LocalReduceMotion\`; 48 dp touch targets; TalkBack descriptions use \`planA11ySummary\` wording.
- **Keep:** maestro \`android/maestro/plan.yaml\` strings ("Create plan", "Delete plan", "Training plan"). Re-record Roborazzi baselines on Linux CI only; local Windows Android checks are unreliable.`,
      acceptance: [
        'Plan screen shows season strip, sticky-week agenda with glyphs, steps and pace ranges, pace ladder, caps bars and today marker',
        'TalkBack descriptions for strip, ladder and caps; reduced motion honoured; font scale 150/200% and RTL screenshots pass',
        'Maestro `plan.yaml` passes unchanged; Roborazzi baselines re-recorded on CI and reviewed in the PR',
        ANDROID_GATE,
      ],
      testPlan: [
        '`PlanScreenshotTest.kt` new states; `PlanViewModelTest.kt`; Robolectric a11y tests for `ChartSummary` phrases',
        ANDROID_GATE,
      ],
      files: [
        'android/feature/plan/**',
        'android/core/designsystem/src/main/kotlin/org/stride/core/designsystem/chart/**',
        'android/maestro/plan.yaml',
      ],
      dependsOn: ['PLAN-049', 'PLAN-041'],
    },

    // ── PLAN-E6 Android: adaptive plan & parity ──────────────────────────────
    {
      key: 'PLAN-060',
      epic: 'PLAN-E6',
      title: 'Kotlin port: activity matching and re-plan with golden parity',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**Why.** The Solo Garmin app (ADR 0010) computes everything on device, so the adaptive core from PLAN-030 and PLAN-031 must exist in Kotlin and match TS exactly. Without it Android plans stay one-shot snapshots while web plans adapt.

**Port** into \`android/core/science\`:
- \`matchActivityToSession\` / \`matchPlan\` (\`packages/core/src/coach/matching.ts\`) → \`plan/Matching.kt\`. Same tolerances (named constants), statuses \`completed | partial | missed | skipped\`, override precedence and re-sync idempotence.
- \`replan\` (\`packages/core/src/coach/replan.ts\`) → \`plan/Replan.kt\`. Past days immutable, completed sessions this week kept, remaining weeks re-allocated with \`allocateDanielsPhases\` (ported by PLAN-049), race date and taper preserved, never compress missed load, full Kotlin guardrail re-run.
- Additive \`TrainingPlan.revision\`, \`replannedFrom\`, \`replanReason\` and the \`PlanProgress\` model in \`model/Models.kt\`. \`Golden.kt\` uses \`ignoreUnknownKeys = false\`, so models must include every emitted field.

**Goldens.** \`matching.json\` exists from PLAN-030. PLAN-031 has no golden file, so **add \`contracts/science-golden/replan.json\`** in this PR: new cases in \`scripts/science-golden.mts\` covering asOf × distance × missed-day patterns. Both files flip to "ported to Kotlin" in the README.

Use \`util/Js.kt\` helpers for JS-identical rounding and date maths. Don't bump \`ENGINE_VERSION\` unless a pinned output changes.`,
      acceptance: [
        '`GoldenParityTest.kt` reads `matching.json` and the new `replan.json`; every case matches exactly',
        'Kotlin property test: for random `asOf`, days before it are unchanged and completed sessions this week are unchanged; every replanned plan passes the Kotlin guardrail',
        '`StoredPlan` still decodes a plan saved before this change (`PlanRepositoryTest` back-compat case)',
        '`contracts/science-golden/README.md` rows updated to "ported to Kotlin"',
        GOLDEN,
        ANDROID_GATE,
        GATE,
      ],
      testPlan: [
        '`GoldenParityTest.kt` extended; `android/core/science/src/test/.../plan/ReplanPropertyTest.kt`',
        '`pnpm science:golden --check` (new `replan.json`)',
        ANDROID_GATE,
      ],
      files: [
        'android/core/science/src/main/kotlin/org/stride/core/science/plan/Matching.kt',
        'android/core/science/src/main/kotlin/org/stride/core/science/plan/Replan.kt',
        'android/core/science/src/main/kotlin/org/stride/core/science/model/Models.kt',
        'android/core/science/src/test/kotlin/org/stride/core/science/**',
        'scripts/science-golden.mts',
        'contracts/science-golden/replan.json',
        'contracts/science-golden/README.md',
      ],
      dependsOn: ['PLAN-030', 'PLAN-031', 'PLAN-049'],
    },
    {
      key: 'PLAN-061',
      epic: 'PLAN-E6',
      title: 'Kotlin port: VDOT checkpoints and disruption adaptations',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**Why.** Second Android adaptive step: the rules that decide *when* to re-plan, ported from PLAN-032 and PLAN-033 so a Garmin-only runner gets the same Daniels behaviour as web.

**Port** into \`android/core/science\`, matching \`checkpoints.json\` and \`disruptions.json\` exactly:
- \`evaluateCheckpoint\` → \`plan/Checkpoints.kt\`. Race-proven raise (> 2% trigger, 3% cap), no raise more often than every 3rd week (DRF4 ch. 13), the +1 unproven step after ≥ 4 weeks with ≥ 80% Q completion, never lower for one slower race, deload on a slower race plus a readiness flag. Additive \`checkpoints[]\` on the plan model.
- \`detectGap\`, \`adaptForGap\`, \`adaptForIllness\`, \`applyReadinessToPlan\` → \`plan/Disruptions.kt\`. The gap bands (1–2 / 3–6 / 7–13 / 14–27 / ≥ 28 days, Feely et al. 2023), Daniels' detraining factor (already ported by PLAN-047), the neck-check illness rules, and readiness that defers but never adds load.
- Every \`reasons[]\` string identical to TS: parity compares them, and the UI and coach show them.

**Safety.** The cardiac red-flag path (chest pain, palpitations, fainting) must halt with the same safety message as TS \`coach/safety.ts\` and produce no plan; check against the Android port of the safety screen, if there is one, or add a minimal Kotlin port of just these red flags with its own golden cases.`,
      acceptance: [
        '`GoldenParityTest.kt` reads `checkpoints.json` and `disruptions.json`; every case, including `reasons[]` strings, matches exactly',
        'Kotlin property tests: readiness never adds intensity or volume; no week after a gap exceeds its pre-gap planned volume',
        'Cardiac red flags halt with no plan (test)',
        '`contracts/science-golden/README.md` rows updated to "ported to Kotlin"',
        ANDROID_GATE,
      ],
      testPlan: [
        '`GoldenParityTest.kt` extended; `DisruptionsPropertyTest.kt`; `CheckpointsTest.kt`',
        ANDROID_GATE,
      ],
      files: [
        'android/core/science/src/main/kotlin/org/stride/core/science/plan/Checkpoints.kt',
        'android/core/science/src/main/kotlin/org/stride/core/science/plan/Disruptions.kt',
        'android/core/science/src/main/kotlin/org/stride/core/science/model/Models.kt',
        'android/core/science/src/test/kotlin/org/stride/core/science/**',
        'contracts/science-golden/README.md',
      ],
      dependsOn: ['PLAN-032', 'PLAN-033', 'PLAN-060'],
    },
    {
      key: 'PLAN-062',
      epic: 'PLAN-E6',
      title: 'Android plan progress in Room, matched at every Garmin sync',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** On web, progress is matched at Strava sync and stored in \`plan-progress.json\` (PLAN-030). Android needs the same durable record, fed by Garmin rather than Strava.

**Build:**
- **Room storage:** a \`plan_progress\` entity (planId, session key = date + index, status, activityId, actual distance/duration/avg pace, matchedAt, overridden) and a DAO in \`android/core/database\`, with a schema version bump, an exported schema JSON and a migration covered by \`MigrationTest\`.
- **Sync hook:** after \`GarminSyncer\` (\`android/core/data/.../sync/GarminSyncer.kt\`) finishes its recompute, run Kotlin \`matchPlan\` (PLAN-060) over the activities that changed and the stored plan, then upsert progress. Garmin activities stay in Room, so there is no 7-day prune, but re-sync must still be idempotent.
- **Overrides:** \`PlanProgressRepository.mark(key, done | skipped | unlink)\`; user overrides always beat the matcher, including on later syncs.
- **Lifecycle:** progress is keyed by planId, so deleting or regenerating a plan clears its rows.

Local Windows Android checks are unreliable for Room \`MigrationTest\`; trust Ubuntu CI.`,
      acceptance: [
        '`plan_progress` entity, DAO and Room migration with exported schema; `MigrationTest` covers it',
        'Sync runs the matcher after recompute and upserts progress; a second identical sync changes nothing (test with `core/data-testing` fakes)',
        'User overrides survive later syncs; deleting the plan clears its progress',
        ANDROID_GATE,
      ],
      testPlan: [
        '`PlanProgressRepositoryTest.kt`; `GarminSyncerTest.kt` extended; Room `MigrationTest`',
        ANDROID_GATE,
      ],
      files: [
        'android/core/database/src/main/kotlin/org/stride/core/database/**',
        'android/core/database/schemas/**',
        'android/core/data/src/main/kotlin/org/stride/core/data/plan/**',
        'android/core/data/src/main/kotlin/org/stride/core/data/sync/GarminSyncer.kt',
        'android/core/data/src/test/kotlin/org/stride/core/data/**',
      ],
      dependsOn: ['PLAN-060'],
    },
    {
      key: 'PLAN-063',
      epic: 'PLAN-E6',
      title: 'Android adaptation loop: checkpoints, gaps and readiness after sync',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** With progress stored (PLAN-062) and the rules ported (PLAN-061), Android needs the orchestration that web gets in \`sync.ts\`: decide after each sync whether the plan should change, then apply it safely.

**\`PlanAdaptation\` use case** in \`android/core/data/.../plan/\`, run after progress matching in the sync pipeline (\`SyncWorker\` / \`GarminSyncer\`) and on app open when the last run was on an earlier day:
1. \`evaluateCheckpoint\` against the resolver VDOT (PLAN-004 port) → raise or deload through \`replan\`.
2. \`detectGap\` over daily load → \`adaptForGap\`.
3. **Readiness** from Garmin resting HR (\`core/science/.../wellness/Readiness.kt\`, RACE Garmin wellness): low readiness on a Z2/Z3 day → \`applyReadinessToPlan\`, which defers and never adds. Suspended during the taper.
4. Illness comes only from the user's check-in (PLAN-064), never inferred.

**Applying a change:** store the new revision, keep the previous one for a single undo (\`StoredPlan.previous\`, additive), and record the reasons for the UI banner. Never apply more than one re-plan per day automatically; the rest queue up as reasons. Deterministic, with an injected clock.`,
      acceptance: [
        '`PlanAdaptation` runs after sync and on first open of a new day; each path (checkpoint raise, deload, gap band, readiness defer) has a test using fakes',
        'One automatic re-plan per day at most; undo restores the previous revision exactly',
        'Readiness never adds load (test); no adaptation inside the taper except illness and gap',
        'Stored plans written before this change still load',
        ANDROID_GATE,
      ],
      testPlan: ['`PlanAdaptationTest.kt`; `PlanRepositoryTest.kt` undo cases', ANDROID_GATE],
      files: [
        'android/core/data/src/main/kotlin/org/stride/core/data/plan/**',
        'android/core/data/src/main/kotlin/org/stride/core/data/sync/**',
        'android/core/data/src/test/kotlin/org/stride/core/data/**',
      ],
      dependsOn: ['PLAN-061', 'PLAN-062', 'PLAN-004'],
    },
    {
      key: 'PLAN-064',
      epic: 'PLAN-E6',
      title: 'Android adaptive plan UI: day status, mark done, re-plan, illness check-in',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**Why.** Adaptation only helps if the runner can see it and steer it. This brings the PLAN-E4 experience to the Android plan and Today screens, in the "Lanes and splits" style set by PLAN-050.

**Plan screen** (\`android/feature/plan\`):
- Each day row carries a status mark: completed (lime check), partial (half-filled lane), missed (slate strike), skipped. Always a glyph plus text, never colour alone.
- A long press or overflow menu offers **Mark done / Skipped / Unlink** through \`PlanProgressRepository\`.
- A **re-plan banner** above the current week lists the adaptation reasons with **Undo** (snackbar plus a banner action), and a **Re-plan now** action.
- Checkpoint events appear as lime ticks on the season strip.

**Illness check-in:** a bottom sheet reached from the plan screen and Today, using the neck-check questions (above the neck without fever / fever, chest, aches or GI / cardiac red flags). It feeds \`adaptForIllness\`; cardiac red flags show the safety message with no plan and no "continue" button.

**Today** (\`android/feature/today\`): a deferred session shows its reason ("Moved to Thursday: resting HR 7 bpm above baseline").

**Keep:** maestro \`plan.yaml\` strings; Roborazzi baselines re-recorded on Linux CI only; TalkBack labels for every status and action; 48 dp targets; \`LocalReduceMotion\` respected.`,
      acceptance: [
        'Day rows show status glyph and text; mark done/skipped/unlink persists and survives sync',
        'Re-plan banner with reasons and undo; "Re-plan now" works; checkpoint ticks on the season strip',
        'Illness sheet drives `adaptForIllness`; cardiac red flags show only the safety message (test)',
        'Today shows the deferred session with its reason',
        'TalkBack, font scale 150/200% and RTL screenshots pass; maestro `plan.yaml` unchanged and green',
        ANDROID_GATE,
      ],
      testPlan: [
        '`PlanScreenshotTest.kt` and `TodayScreenshotTest.kt` new states; `PlanViewModelTest.kt`; Robolectric a11y tests; new maestro flow `android/maestro/plan-adapt.yaml`',
        ANDROID_GATE,
      ],
      files: ['android/feature/plan/**', 'android/feature/today/**', 'android/maestro/**'],
      dependsOn: ['PLAN-063', 'PLAN-050'],
    },
    {
      key: 'PLAN-065',
      epic: 'PLAN-E6',
      title: 'Android VDOT progression chart with prediction band and marathon range',
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** Web gets the VDOT step chart (PLAN-045) and the fused marathon range (PLAN-005). Android's Fitness screen still predicts from the best-ever anchor (\`android/core/data/.../insights/Insights.kt:283-285\`), so the two apps disagree.

**Build:**
- Port \`vdotHistory\` (\`packages/core/src/science/vdot-history.ts\`) → \`core/science/.../vdot/VdotHistory.kt\`, matching \`vdot-history.json\` exactly.
- Fitness predictions switch to the resolver VDOT (PLAN-004) and the fused range (\`marathon.json\` port from PLAN-049): show a range, not a point, for the half and marathon.
- **Chart** in \`android/feature/fitness\`: a Vico step line with a dot per evidence point (race, time trial, checkpoint, break), the forward band to race day (drawn on Canvas if Vico has no range-area layer), a dashed lime goal line and a hero numeral for the predicted time in Barlow Condensed. \`ChartSummary\` phrases for TalkBack.`,
      acceptance: [
        '`GoldenParityTest.kt` reads `vdot-history.json`; all cases match',
        'Fitness predictions use the resolver VDOT and show the fused range; numbers equal the TS demo for the same fixture',
        'Chart with step line, evidence dots, band and goal line; TalkBack summary; reduced motion honoured',
        ANDROID_GATE,
      ],
      testPlan: [
        '`GoldenParityTest.kt`; `FitnessViewModelTest.kt`; `FitnessScreenshotTest.kt` new states',
        ANDROID_GATE,
      ],
      files: [
        'android/core/science/src/main/kotlin/org/stride/core/science/vdot/VdotHistory.kt',
        'android/core/data/src/main/kotlin/org/stride/core/data/insights/**',
        'android/feature/fitness/**',
        'android/core/designsystem/src/main/kotlin/org/stride/core/designsystem/chart/**',
        'contracts/science-golden/README.md',
      ],
      dependsOn: ['PLAN-045', 'PLAN-049', 'PLAN-061'],
    },
    {
      key: 'PLAN-066',
      epic: 'PLAN-E6',
      title: 'Android coach narrates Daniels sessions; "why this pace?" on device',
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** PLAN-027 teaches the TS coach to narrate structured Daniels sessions, and PLAN-042/044 put a "why this pace?" link next to every pace. The Android coach (\`android/feature/coach\`: \`CoachFacts.kt\`, \`CoachFactsSource.kt\`, \`NumberCheck.kt\`, \`AnthropicClient.kt\`) only knows legacy single-pace sessions.

**Build:**
- \`CoachFacts\` gains the current VDOT and its provenance, the E range and M/T/I/R paces, today's session steps, the season phase (I–IV), and any adaptation reasons (PLAN-063). Compute-in-code: the model gets facts, never asks for numbers.
- \`NumberCheck\` accepts pace and VDOT numbers that appear in the facts and rejects invented ones (extend its tests).
- Keep the prompt changes consistent with the TS prompt from PLAN-027 (same wording for the Daniels instructions).
- **"Why this pace?"** next to each pace on the plan and pace ladder opens the matching \`docs/science/daniels.md\` anchor: bundle the page as an asset rendered in-app (offline-first) and use the same anchor ids as web. Extend \`scripts/science-docs.test.ts\` (PLAN-042) to check the Android anchor list too.`,
      acceptance: [
        '`CoachFacts` includes VDOT and provenance, paces, steps, phase and adaptation reasons; tests pin the facts JSON for a fixture plan',
        '`NumberCheck` rejects a pace not present in the facts (test)',
        '"Why this pace?" opens the bundled methods page at the right anchor offline; the anchor test covers Android ids',
        ANDROID_GATE,
        GATE,
      ],
      testPlan: [
        '`CoachFactsTest.kt`, `NumberCheckTest.kt` extended; Robolectric test for the methods-page link',
        '`scripts/science-docs.test.ts` extended',
        ANDROID_GATE,
      ],
      files: [
        'android/feature/coach/**',
        'android/feature/plan/**',
        'scripts/science-docs.test.ts',
      ],
      dependsOn: ['PLAN-027', 'PLAN-042', 'PLAN-050'],
    },
    {
      key: 'PLAN-067',
      epic: 'PLAN-E6',
      title: 'Android plan calendar export with structured steps (.ics share)',
      phase: 'MVP',
      priority: 'low',
      size: 'S',
      type: 'feature',
      agent: true,
      context: `**Why.** Web and CLI export the plan as \`.ics\` with structured steps (PLAN-046, \`packages/core/src/coach/ics.ts\`). Android has no export.

**Build:**
- Port \`planToIcs\` → \`core/science/.../plan/Ics.kt\`, byte-identical to TS for the same plan. Add \`contracts/science-golden/ics.json\` (plan in, ICS text out) via \`scripts/science-golden.mts\`.
- An **Add to calendar** action on the plan screen writes the file to the cache dir and shares it through \`FileProvider\` with an \`ACTION_SEND\` / \`ACTION_VIEW\` chooser (\`text/calendar\`). No calendar permission: the user's calendar app imports it.
- Regenerating after a re-plan exports the new revision; event UIDs stay stable per session key, so calendar apps update events rather than duplicating them.`,
      acceptance: [
        '`GoldenParityTest.kt` reads the new `ics.json`; output is byte-identical to TS',
        'Share intent with `text/calendar` via `FileProvider`; no new permissions in the manifest (test)',
        'Stable UIDs across re-plans (test)',
        GOLDEN,
        ANDROID_GATE,
      ],
      testPlan: [
        '`GoldenParityTest.kt`; Robolectric intent test in `PlanScreenTest.kt`',
        '`pnpm science:golden --check`',
        ANDROID_GATE,
      ],
      files: [
        'android/core/science/src/main/kotlin/org/stride/core/science/plan/Ics.kt',
        'android/feature/plan/**',
        'android/app/src/main/AndroidManifest.xml',
        'scripts/science-golden.mts',
        'contracts/science-golden/ics.json',
      ],
      dependsOn: ['PLAN-046', 'PLAN-049'],
    },
    {
      key: 'PLAN-068',
      epic: 'PLAN-E2',
      title: 'Export plan sessions as Garmin FIT workout files (core, CLI, API)',
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** Every planned session already carries structured steps (PLAN-010: warm-up, reps with pace ranges, recoveries, cool-down), but the runner has to read them off a screen. A Garmin watch runs a structured workout with pace alerts and lap prompts if it gets a **FIT workout file**. The Garmin Personal API Stride uses is read-only and has no workout push (\`docs/garmin/personal-api.md\`, Known gaps; ADR 0010), and the Connect Developer Program's Training API is for businesses. A FIT file copied to the watch over USB (\`GARMIN/NewFiles\`) needs neither: the watch moves it to Training → Workouts.

**Build:**
- \`packages/core/src/coach/fit-workout.ts\`: \`sessionToFitWorkout(session, opts): Uint8Array\`, a pure, deterministic encoder (no clock, no randomness): \`file_id\` (type \`workout\`, a fixed manufacturer/product and a \`time_created\` taken from the session date), \`workout\` (sport running, name ≤ 15 chars from the session, \`num_valid_steps\`), one \`workout_step\` per leaf step and a \`repeat_until_steps_cmplt\` step per \`RepeatStep\`. Duration: \`distance\` (cm) or \`time\` (ms) from the step; target: \`speed\` with \`custom_target_speed_low/high\` (mm/s) from \`paceRange\`, else \`open\`; \`intensity\` warmup/active/rest/recovery/cooldown from the step. Header and file CRC per the FIT protocol. Use \`@garmin/fitsdk\`'s \`Encoder\` if it encodes workouts byte-stably; otherwise a small hand encoder, with \`@garmin/fitsdk\`'s \`Decoder\` as a dev-only test oracle.
- Sessions without steps (rest, cross-training) produce no file; a race session produces a single open "race" step at race pace.
- Every number (speeds, distances, times) comes from the plan's own steps: nothing is recomputed in the encoder.
- **CLI:** \`stride plan --fit-workouts <dir> [--week n] [--demo]\` writes \`YYYY-MM-DD-<slug>.fit\` per session with steps and prints the copy-to-watch instructions (\`GARMIN/NewFiles\`; MTP on newer watches). Read-only unless a path is given.
- **API:** \`GET /plan/workouts/:date.fit[?demo=true]\` (\`application/vnd.ant.fit\`, 404 when that day has no steps); read-only.
- **Golden:** \`contracts/science-golden/fit-workout.json\`: for a set of sessions (easy, threshold cruise intervals, I-pace repeats, long run with M-pace finish, race), the decoded messages and the file as base64. PLAN-069 and the iOS app reproduce it.
- Docs: a "Run your plan on a Garmin watch" section in \`docs/\` and the CLI help.`,
      acceptance: [
        '`@garmin/fitsdk` `Decoder` reads every generated file with no errors and `checkIntegrity()` true; decoded steps, repeats, durations and speed targets equal the session steps (test)',
        'Repeat blocks encode as `repeat_until_steps_cmplt` pointing at the first step of the block with the repeat count (test)',
        'The same session gives byte-identical bytes across runs (no clock); demo CLI output is byte-identical with `STRIDE_NOW` pinned',
        '`stride plan --demo --fit-workouts <dir> --week 1` writes one file per session with steps and none for rest days (test)',
        '`GET /plan/workouts/:date.fit?demo=true` returns the file with `application/vnd.ant.fit`; a rest day is 404; nothing is written (test)',
        GOLDEN,
        'A maintainer copies one threshold and one interval workout to a real Garmin watch and confirms it runs with the pace alerts (recorded in the PR)',
        GATE,
      ],
      testPlan: [
        '`packages/core/test/fit-workout.test.ts` (decode round-trip, repeats, CRC, determinism)',
        '`apps/cli/test` and `apps/api/test` route tests for the export',
        '`pnpm science:golden --check`',
        GATE,
      ],
      files: [
        'packages/core/src/coach/fit-workout.ts',
        'packages/core/test/fit-workout.test.ts',
        'apps/cli/src/commands/plan.ts',
        'apps/api/src/app.ts',
        'scripts/science-golden.mts',
        'contracts/science-golden/fit-workout.json',
        'docs/**',
      ],
      dependsOn: ['PLAN-010', 'PLAN-026'],
    },
    {
      key: 'PLAN-069',
      epic: 'PLAN-E6',
      title: 'Android: send a session to a Garmin watch as a FIT workout',
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** PLAN-068 makes FIT workout files on web, CLI and API. On the phone the runner wants it from the session itself.

**Build:**
- Port \`sessionToFitWorkout\` to Kotlin in \`core:shared\` (common code, so iOS gets it through the \`StrideEngine\` facade), writing the same messages; \`GoldenParityTest\` reads \`fit-workout.json\` and compares the decoded messages (and the bytes, if the encoders match byte for byte).
- In \`core:garmin\`'s tests, decode the Kotlin output with the FIT Java SDK already in the build (\`com.garmin:fit\`) as the oracle.
- A **Send to watch** action on a session with steps (Today and the plan's day sheet): writes the file to the cache dir and shares it through \`FileProvider\` (\`application/vnd.ant.fit\`), with a short sheet explaining the USB copy to \`GARMIN/NewFiles\`. No new permissions.
- iOS follows with a facade entry and a share sheet (separate IOS issue).`,
      acceptance: [
        '`GoldenParityTest.kt` reproduces `fit-workout.json`; the FIT Java SDK decodes every file with a valid CRC (test)',
        'Share intent with `application/vnd.ant.fit` via `FileProvider`; no new manifest permissions (Robolectric test)',
        'Sessions without steps show no Send to watch action (test)',
        ANDROID_GATE,
      ],
      testPlan: [
        '`core:shared` `commonTest` golden parity; `core:garmin` decode test',
        'Robolectric intent test in the plan and Today screens',
        ANDROID_GATE,
      ],
      files: [
        'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/plan/FitWorkout.kt',
        'android/core/garmin/src/test/**',
        'android/feature/plan/**',
        'android/feature/today/**',
        'android/app/src/main/AndroidManifest.xml',
      ],
      dependsOn: ['PLAN-068', 'PLAN-049'],
    },
    {
      key: 'PLAN-070',
      epic: 'PLAN-E7',
      title: "Spike: a Connect IQ watch app that gets today's session from the Stride phone app",
      phase: 'Next',
      priority: 'low',
      size: 'M',
      type: 'spike',
      agent: false,
      context: `**Why.** PLAN-068/069 need a USB copy. A Connect IQ app on the watch can get the session over Bluetooth with no cable and no Garmin business approval: the Stride phone app talks to it through the Connect IQ Mobile SDK (Android \`ConnectIQ\` / iOS \`ConnectIQ.framework\`), relayed by the Garmin Connect Mobile app the runner already has.

**Answer, timeboxed (≤ 2 days):**
- Can a Connect IQ **watch app** (Monkey C) take steps sent from the phone (\`Communications.registerForPhoneAppMessages\`) and run them with pace alerts, or does it have to use \`Toybox.ActivityRecording\` plus its own step logic? Can a **workout step data field** (CIQ 3.2+ \`Activity.getCurrentWorkoutStep\`) only read native workouts?
- Which watches and CIQ API levels it covers; the background/phone-not-nearby story (cache the week on the watch).
- Store review, signing keys and how the app is distributed (Connect IQ Store, sideload for development).
- Whether recorded runs still sync to Garmin Connect and come back into Stride through the existing Personal API sync (they should: the watch saves a normal activity).
- Record the outcome as an ADR (go / no-go, scope of a first version) and, if go, backlog items.`,
      acceptance: [
        'An ADR in `docs/adr/` records the decision, the device and API-level coverage and the distribution path',
        'A throwaway prototype (not merged) shows a phone-to-watch message reaching the simulator, or the ADR says why not',
      ],
      testPlan: ['Connect IQ simulator run recorded in the ADR'],
      files: ['docs/adr/**'],
      dependsOn: ['PLAN-068'],
    },
  ],
};
