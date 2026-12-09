---
"@stride/schemas": patch
"@stride/core": patch
---

Add evidence-based load guardrails for Daniels plans (PLAN-013). `TrainingPlan` gains optional `methodology: "daniels"`, `PlanWeek` optional `allowBackToBackQ`, and `GuardrailViolation` optional `evidence` (`strong` | `moderate` | `weak`); legacy plans parse and validate unchanged. For `methodology: "daniels"` plans, `validatePlan`/`repairPlan` add a single-run spike rule (a run may be at most 10% longer than the longest run of the previous 30 days, or +1 km, counting `ctx.recentRuns` and the plan's own runs; repaired by capping the run; Frandsen 2025), hard-day spacing (48 h between I/R sessions, no back-to-back Q days except Daniels' race-week I-then-T pattern, no long run the day after a quality session; repaired by downgrading to easy; Stanley 2013), and weak-evidence warnings for two-week volume, deload cadence and Z1 time share. Every number sits in `LOAD_GUARDRAIL_POLICY` with its evidence rating. ACWR is not used to fail or repair a plan. New golden: `contracts/science-golden/daniels-guardrail.json`.
