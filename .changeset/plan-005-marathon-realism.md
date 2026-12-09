---
"@stride/core": minor
"@stride/cli": minor
"@stride/mcp": minor
"@stride/web": minor
---

Marathon realism (PLAN-005). New core `science/marathon.ts`: `individualRiegelExponent` (Blythe & Király 2016, shrunk toward 1.08), `vickersModel1` / `vickersModel2` (Vickers & Vertosick 2016, race + weekly mileage), `tandaMarathon` (Tanda 2011, suppressed outside its calibration range), `fusePredictions` (log-time inverse-variance fusion, correlation 0.5, 80% interval) and `marathonTrainingPaceSecPerKm` (for PLAN-024). `predictRaces` adds an additive `range` (median + 80% band) and `estimators[]` per distance, reads weekly volume from the daily-load series, never uses raw Riegel 1.06 for the marathon, and reports the marathon VDOT time only as the optimistic bound. `assessGoal` rates the goal against the fused median (thresholds unchanged). CLI `predict`, MCP `get_race_predictions` and the web predictions card show the range. New `contracts/science-golden/marathon.json` (not ported to Kotlin yet).
