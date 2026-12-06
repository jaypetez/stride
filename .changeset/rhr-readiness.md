---
"@stride/schemas": minor
"@stride/core": minor
"@stride/api": minor
"@stride/cli": minor
"@stride/mcp": minor
"@stride/web": minor
---

Resting heart rate trend and readiness (RACE-023). A new `WellnessDay` morning check-in (resting HR, optional HRV and sleep) is stored durably in `wellness.json`. Core `restingHrTrend` compares the 7-day window with a 30-day baseline and flags `elevated` (more than 5 bpm or 2 SD above it); `readiness` combines that flag with TSB and ACWR into a 0-100 score with reasons (neutral 50 when there is not enough data). Low readiness never yields a hard or long session from `proposeNextWorkout`, backed by a new `validateNextWorkout` guardrail. New surfaces: `GET`/`POST /wellness` (demo is read-only), `rhr` on `GET /next`, `stride wellness add` and `stride next --rhr`, a resting-HR field in the web check-in and a Readiness card with an RHR sparkline. The coach and MCP's `get_next_workout_inputs` see only the computed readiness and its reasons, never the raw series.
