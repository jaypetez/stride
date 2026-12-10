---
"@stride/core": minor
"@stride/cli": minor
"@stride/api": minor
"@stride/mcp": minor
---

Every plan surface now builds Daniels plans (PLAN-026). `stride plan`, `POST /plan`, `GET /plan.ics?demo=true`, MCP `generate_plan` and the web plan card (through the API) call `generatePlan`, which now runs `buildDanielsPlan`: Daniels phases (or the marathon 2Q programme), structured steps and the athlete's VDOT on every session, and `methodology: "daniels"`. The plan VDOT is the resolved current VDOT; week 1 is the last 4 weeks of running, never below 20 km a week (`PLAN_MIN_START_WEEKLY_KM`); the last 30 days of runs are the single-run spike baseline; the GOAL §7 CTL ramp cap is validated and repaired with the rest. The goal time now sets race-day pace and a marathon's goal VDOT. Availability is accepted everywhere: `--run-days <3-7>` and `--long-run-day <mon..sun|1-7>` on the CLI, and `preferences` (`runDaysPerWeek`, `longRunDay`, `qualityDays`, `unavailableDays`, `units`) on the API body and MCP args, merged over the stored preferences and saved with a race goal (not by MCP, which stays read-only). With an LLM, the structural proposal can only lend rationale to the Daniels sessions it agrees with. The legacy `buildPlanSkeleton` is deprecated for new callers but unchanged (Kotlin parity); plans saved before this still load, render and track progress. New golden `plan-inputs.json` (not ported to Kotlin yet).
