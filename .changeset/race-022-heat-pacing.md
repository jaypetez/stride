---
"@stride/schemas": minor
"@stride/core": minor
"@stride/api": minor
"@stride/cli": minor
"@stride/web": minor
---

Heat-adjusted target paces (RACE-022). Core `heatAdjustmentPct(tempC, dewPointC)` and `heatAdjustPace(pace, tempC, dewPointC)` use the temperature + dew point (°F sum) table: 0% at or below 100 °F, interpolated through the band edges up to 10% at 180 °F, and `notRecommended` (no pace) above 180 °F. Inputs are validated (dew point not above the temperature). `applyHeatToWorkout` slows the next workout's target pace and records the % applied; when it is too hot a hard or long session becomes a short easy run by effort, backed by a new `validateNextWorkoutHeat` guardrail, and the safety layer raises a heat warning. New surfaces: `stride next --temp <c> --dewpoint <c>`, `temp`/`dewpoint` on `GET /next`, and temperature and dew point fields in the web check-in (never stored). The coach sees only the computed numbers. New `contracts/science-golden/heat.json`.
