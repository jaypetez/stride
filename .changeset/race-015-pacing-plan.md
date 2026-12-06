---
"@stride/core": minor
"@stride/cli": minor
"@stride/api": minor
"@stride/web": minor
---

Race-day pacing plan (RACE-015). Core `pacingPlan({ distanceM, targetSec, strategy, profile?, tempC?, dewPointC? })` returns per-km and per-mile target splits that sum exactly to the target: `even` (same effort) or `negative` (pace factor from +1.5% to -1.5% across the race). An optional course profile (distance/elevation points, e.g. from `parseGpxProfile`) adjusts each 100 m step by `gradeAdjustFactor` (grades clamped to ±15%), so climbs get slower targets and descents faster with the same total; optional race-day temperature and dew point slow the whole target via the RACE-022 heat table (no splits above it). `raceDayReadiness(plan, pmc)` carries the PMC through the plan's remaining `targetTss` and checks race-morning TSB against the +5..+25 taper window. New surfaces: `stride pace-plan [--demo] [--strategy even|negative] [--gpx file] [--target M:SS] [--temp/--dewpoint] [--miles] [--json]`, read-only `POST /pace-plan`, and a web "Race-day pacing" card with strategy/unit toggles, a GPX upload (parsed and resampled in the browser by core) and a printable wristband. New `contracts/science-golden/pacing.json`.
