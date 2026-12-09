---
"@stride/core": patch
---

Add a deterministic Daniels workout library (PLAN-011). `packages/core/src/coach/workouts.ts` exports `DANIELS_WORKOUTS` (74 entries from DRF4 Tables 4.1-4.4 plus combination sessions and strides, each with a weekly-km bracket and a table citation), `danielsWorkout(id, { vdot, weeklyKm, units })`, which returns a `WorkoutSuggestion` with structured `steps` paced from `danielsPaces`, `libraryId`, `source`, `vdot` and `thresholdSpeedMps`, and `workoutsFor(family, weeklyKm, { vdot })`. Rep-count ranges resolve against the bracket midpoint; I distance reps over the 5 min bout limit switch to time ("H") reps, and sessions with R reps over the 2 min limit are not offered. New golden: `contracts/science-golden/workouts.json`.
