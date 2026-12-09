---
"@stride/core": patch
---

Add plan visual data for the "Lanes and splits" plan views (PLAN-040), in `coach/plan-visuals.ts`. `workoutGlyph(steps)` draws a session's shape as an SVG path: width is time, height one of six fixed levels (jog/walk, E, M, T, I, R), with `null` when there are no steps. `seasonStrip(plan, progress, asOf)` gives each week's Daniels phase, planned and completed km, quality letters, today and race-week flags, plus phase bands. `weekIntensityVsCaps(week)` sets each zone's km and share against Daniels' per-session caps, using the guardrail's own cap functions (new export `sessionEffectiveCaps`). `paceLadder(vdot, units)` places the five Daniels paces per km or mile and per 400 m on one shared axis. `planA11ySummary(plan, progress, asOf)` returns the computed accessible sentence. New golden file `contracts/science-golden/plan-visuals.json` (not ported to Kotlin yet); the Kotlin-pinned goldens are unchanged.
