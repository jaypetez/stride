---
"@stride/core": patch
---

A race week's planned distance now counts the race the same way everywhere (PLAN-029). Before, a Daniels race week's `targetDistanceKm` left the race out unless a guardrail repair had re-totalled the plan, so the same plan could report two different race-week totals. One function, `weekDistanceM`, now totals every week (builder, taper, `repairPlan`, re-plan, legacy planner): every run, the race included. The taper's cuts still measure training volume without the race (`weekVolumeKm`). The Android port follows, and `Science.ENGINE_VERSION` goes to 6.
