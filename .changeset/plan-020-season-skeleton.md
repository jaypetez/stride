---
"@stride/core": patch
"@stride/schemas": patch
---

Add the Daniels season skeleton (PLAN-020): `allocateDanielsPhases` splits a season into phases I–IV from DRF4 Figure 10.2 (with the skip-phase-I, start-at-III and after-a-break rules), `danielsToPlanPhase` maps them onto the existing plan phases, and `progressWeeklyKm` holds weekly distance for 3 (or 4) weeks before stepping it by min(16 km, 1.6 km per run), never above the runner's peak and with phase II capped at phase I's level + 16 km. `PlanWeek` gains an optional `danielsPhase`; stored plans are unchanged. New `contracts/science-golden/season.json`.
