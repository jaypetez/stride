/**
 * GitHub Project README for the PLAN workstream ("Race planning · Daniels VDOT").
 * Set as `Workstream.readme`; `renderProjectReadme` publishes it verbatim.
 * The banner is a hand-authored SVG (all text drawn as paths) in `docs/factory/banners/`.
 * Pace and guardrail figures come from Daniels' Running Formula, 4th ed. (DRF4).
 */
export const PLAN_README = `![Race planning, Daniels VDOT: five track lanes (E, M, T, I and R) leave a staggered start and cross a 24-week season in four phases to a lime finish line, beside a results board of VDOT 50 paces per km](https://raw.githubusercontent.com/jaypetez/stride/main/docs/factory/banners/race-planning.svg)

A season is a race run in lanes. This workstream turns one race result into a VDOT, five training paces and a four-phase plan that checks itself against Daniels' limits every week.

## How to read this board

- **One lane per epic.** The six epics below are the lanes; each issue is a sub-issue of one of them.
- **Status** is the only traffic light: Backlog, Ready, In progress, In review, Done.
- **\`agent:ok\`** issues are pulled by agents with \`pnpm factory next --workstream PLAN\`; \`human-only\` issues wait for a maintainer.
- **Start from the inside lane.** The engine comes first; surfaces and art read only what core computes.

## Lanes

| Lane | Epic | Delivers |
|---|---|---|
| 1 | Daniels engine | VDOT from races, the E range, M, T, I and R paces, golden fixtures from DRF4 Table 5.2 |
| 2 | Structured workouts & guardrails | Workouts as steps, per-session and weekly intensity caps |
| 3 | Season builder | Phases I–IV, shortened seasons, the mileage step, taper |
| 4 | Adaptive plan | Re-planning after races, missed weeks and breaks |
| 5 | Lanes & splits | Pace ladder, season strip and race-week views on web and Android, plus this art |
| 6 | Android: adaptive plan & parity | Matching, re-plan, checkpoints, illness and readiness on device; VDOT chart, coach facts and calendar export, so Android gets everything web does |

## Daniels paces

| Pace | What it is | % VO2max | Typical session | Colour (\`chart.zones\`) |
|---|---|---|---|---|
| **E** Easy | Easy and long running, most of the week | 59–74% | Easy runs; long run ≤ 150 min | \`[0]\` slate \`#94A3B8\` |
| **M** Marathon | Projected marathon race pace | 75–84% | Steady M run up to 110 min | \`[1]\` cyan \`#22D3EE\` |
| **T** Threshold | Pace you could race for about 60 min | 85–88% | 20 min tempo, or cruise intervals with 1 min rest per 5 | \`[2]\` lime \`#A3E635\` |
| **I** Interval | 3K–5K race pace, at VO2max | 95–100% | 3–5 min bouts, jog recovery no longer than the work | \`[3]\` amber \`#F59E0B\` |
| **R** Repetition | Mile or 1500 m race pace | 105–110% | 200–400 m reps, rest 2–3 × the work | \`[4]\` red \`#F87171\` |

Paces are a function of VDOT, never of the model. At VDOT 50 the table gives E 5:34–4:56, M 4:31, T 4:15 and I 3:55 per km, and R 88 s per 400 m (Table 5.2). Colour never stands alone: every mark also carries its letter.

## Guardrails

- **Per session:** T ≤ 10% of weekly distance; I ≤ the lesser of 10 km and 8%; R ≤ the lesser of 8 km and 5%; M ≤ the lesser of 29 km and 20%.
- **Long run:** ≤ 30% of the week under 64 km, otherwise ≤ 25%, and never over 150 min.
- **Mileage:** hold a level for 3–4 weeks, then add about 1.6 km per weekly run, at most 16 km.
- **Single run:** flag a run more than 10% longer than the longest run of the previous 30 days.
- **Taper:** about two weeks, volume cut 41–60%, intensity kept.
- The existing ramp, rest-day and no-back-to-back-hard checks in \`packages/core/src/coach/guardrail.ts\` stay green.

## Principles

- **Compute in code, reason in the LLM.** Every pace, phase and cap is a tested function in \`packages/core\`; the coach only writes prose.
- **Offline.** Every issue proves itself with no network and no secrets.
- **Additive schemas.** New fields are optional; existing plans keep parsing.
- **Golden parity.** Run \`pnpm science:golden\` after any engine change, so the Kotlin port matches.

**Sources:** Daniels, *Daniels' Running Formula*, 4th ed. (Human Kinetics, 2022); Bosquet et al. 2007, *Med Sci Sports Exerc* 39(8) (taper); Frandsen et al. 2025, *Br J Sports Med* 59 (single-run spikes); Vickers & Vertosick 2016, *BMC Sports Sci Med Rehabil* (marathon prediction); Scudamore et al. 2018, *J Strength Cond Res* 32(4) (VDOT validity).

Runbook: \`docs/factory/README.md\`.
`;
