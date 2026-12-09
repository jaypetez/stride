---
"@stride/core": patch
"@stride/schemas": patch
---

Add athlete availability and Daniels week templates (PLAN-021). `PlanPreferences` (run days 3–7, long-run day, preferred quality days, unavailable days, units) is stored, optionally, on the goal; goals saved before it load with the defaults (5 days, Sunday long run, km), and `resolvePlanGoal` keeps it when a plan request rebuilds the goal. `weekTemplate(prefs, danielsPhase, distance)` places the long run, Q1–Q3, E and E+strides days and rest: 1 Q for <= 3 runs, 2 for 4–6, 3 for 7 (2 for a marathon), never two Q days in a row nor a Q the day before the long run, one rest day every week, strides on two E days from phase I week 4. Preferences that cannot all be met relax in a fixed order (rest > strides > Q3 > Q2) and come back as `warnings`. New store helpers `loadPlanPreferences` / `savePlanPreferences`.
