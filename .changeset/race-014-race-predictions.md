---
"@stride/core": minor
"@stride/cli": minor
"@stride/api": minor
"@stride/mcp": minor
"@stride/web": minor
---

Race predictions (RACE-014). Core `predictRaces(context)` estimates 5k/10k/half/marathon times from the most recent race result (not rejected, within 120 days), falling back to the VDOT/threshold anchors, with a Daniels VDOT time and a Riegel (exponent 1.06) cross-check per distance, the source effort, a 0-1 confidence (source age, distance gap, confirmed/auto/anchor) and `estimate: true`; with no usable data it returns an explicit `reason` instead of numbers. `assessGoal(goal, predictions)` rates the stored goal time realistic (needs at most +2% VDOT) / stretch (at most +6%) / unrealistic, with the gap in seconds and the required VDOT. New surfaces: `stride predict [--demo] [--json]`, `GET /predictions` (`?demo=true`), the MCP tool `get_race_predictions` (appended; 9 tools) and a web "Race predictions" card with an accessible goal gauge. New `contracts/science-golden/predictions.json`.
