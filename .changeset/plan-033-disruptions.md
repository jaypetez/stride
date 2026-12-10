---
"@stride/core": patch
"@stride/api": patch
"@stride/cli": patch
---

Missed days, illness, breaks and low readiness defer or reduce the plan, never add load (PLAN-033). Core adds `coach/disruptions.ts`: `detectGap` (the break being returned from, by band), `adaptForGap` (1-2 days carry on and may move one missed Q 48 h on; 3-6 days resume at 80%, E only for 2 days; 7+ days re-plan through `replan` at VDOT x the DRF4 Table 9.1 factor and hold the return to the Table 9.2 loads, widen predictions 4%, offer a slower goal from 14 days and recommend moving a race under 8 weeks away from 28), `adaptForIllness` (the safety layer first: a cardiac red flag halts with no plan; then the neck check) and `applyReadinessToPlan` (low readiness swaps a Q for E and defers it at most twice, then deloads; suspended in the taper). `replan` gains an optional `gap` option, and `classifyIllness` joins the safety layer (with disproportionate breathlessness as a STOP). `stride next` and `GET /next` show today's planned session after these rules as `planToday` (read-only).
