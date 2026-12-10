---
"@stride/schemas": patch
"@stride/core": patch
"@stride/api": patch
"@stride/cli": patch
---

Re-plan the remaining weeks while keeping completed history (PLAN-031). Core adds `replan(plan, progress, { asOf, reason, profile, runs, currentVdot, athleteContext })` in `coach/replan.ts`: every day before `asOf` and every day with a completed or partial session stays byte for byte (so its progress entries stay valid); the rest is rebuilt with `buildDanielsPlan` from the resolved current VDOT, the actual weekly km and the real 30-day runs, over the weeks left to the same race day. The joined plan passes `validatePlan` against the real runs, the rebuilt season passes `validateDanielsPlan` (taper included), and the spike rule and seeded CTL ramp are checked with missed sessions counted as rest. `TrainingPlan` gains optional `revision`, `replannedFrom` and `replanReason` (additive). New surfaces: `stride plan --replan [--reason]` / `--undo-replan`, `POST /plan/replan` (writes unless `demo`, 422 on guardrail failure) and `POST /plan/replan/undo`; the previous revision is kept as `plan.prev.json`.
