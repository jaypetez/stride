---
"@stride/schemas": minor
"@stride/core": minor
---

Detect races (RACE-011). Core `detectRace(activity, context)` is a pure, weighted scorer (source race flag, name keywords, standard distance ±2%, VDOT vs the rolling 56-day best, HR/pace intensity for the duration, stop gap, weekend-morning start) returning `{ score, isRace, reasons }`; `isRace` at score ≥ 0.5. New `RaceResult`/`RaceOverride` schemas. Sync now persists race results durably in `race-results.json` (they outlive the 7-day raw activity prune), user verdicts set with `store.setRaceOverride(id, 'confirmed' | 'rejected')` live in `race-overrides.json` and always win, and a recent race whose VDOT beats the current anchor recalibrates `vdot`/`thresholdSpeedMps`. The demo history gains a Saturday parkrun 5k and a half marathon (replacing one Sunday long run), which changes demo PMC/plan numbers and the science goldens.
