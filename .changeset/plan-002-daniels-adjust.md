---
"@stride/core": minor
---

Daniels adjustment tables (PLAN-002). Core `detrainingFactor(days, { crossTraining })` (Table 9.1, exact on every row) and `weightAdjustedVdot` (Figure 9.2), `returnToRunPlan(breakDays, preBreakWeeklyKm)` (Table 9.2 phases, per-day load fractions and weekly caps), `easyDaysAfterRace` / `easyDaysBeforeRace`, `altitudeRaceAdjustmentSec` (Table 6.1, bilinear, with `outsideSource` / `extrapolated` flags), `altitudeTrainingPaceAdjust`, and `normalizeVdotForConditions`, which returns a sea-level, neutral-weather VDOT next to the unchanged raw value. `danielsMarathonHeatFactor` (Table 6.2) is a test-only cross-check; the temperature + dew point model stays primary. New `contracts/science-golden/daniels-adjust.json`.
