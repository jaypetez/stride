---
"@stride/core": minor
"@stride/cli": minor
"@stride/api": minor
"@stride/mcp": minor
---

Goal time and custom distance on every plan surface (PLAN-025). `stride plan --goal-time <h:mm:ss> [--race custom --distance-m <m>]`, `POST /plan` body `goalTimeSec` / `customDistanceM`, and the MCP `generate_plan` args of the same names. Core `resolvePlanGoal` folds them into the stored goal, so a later call without them keeps the stored values (while the race stays the same) instead of dropping them; a custom race without a distance, a distance on a standard race and goal fields on a build plan are rejected (400 `{ error, requestId }` on the API). Every plan response gains an additive `goalAssessment` (`assessGoal`, plus `suggestedGoalSec` = the predicted time when the goal is unrealistic); the CLI prints it as a warning line. The plan itself does not use the goal time yet.
