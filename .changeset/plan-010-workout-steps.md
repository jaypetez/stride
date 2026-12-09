---
"@stride/schemas": patch
"@stride/core": patch
---

Add structured workout steps to sessions (PLAN-010). `WorkoutSuggestion` gains optional `steps` (leaf steps with a `StepIntensity` and a one-level repeat block), `vdot`, `thresholdSpeedMps`, `libraryId` and `source`; legacy plans parse unchanged and no existing enum changed. Core adds `flattenSteps`, `sessionTotals`, `describeSteps` (Daniels notation, km or miles), `danielsPoints` (DRF4 Figure 4.5) and `withSteps`. `thresholdFromSession` now prefers an explicit `thresholdSpeedMps`/`vdot`, and repair, readiness and heat swaps carry those anchors; heat on a structured session slows each step's pace band and keeps the targets equal to the step totals. New golden: `contracts/science-golden/steps.json`.
