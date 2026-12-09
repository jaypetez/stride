---
"@stride/schemas": patch
"@stride/core": patch
"@stride/api": patch
"@stride/cli": patch
---

Track plan progress (PLAN-030). Core adds the pure matcher `matchPlan` / `matchActivityToSession` in `coach/matching.ts` (ENGINE-006's spec: same local date ±1 day, closest distance/duration, intensity from steps or the zone distribution; `completed` ≥ 80% at the planned intensity, `partial` 40-80% or a lower intensity, `missed` once the day ends, `skipped` by the user; re-ingesting never double-counts). `stride sync` stores `plan-progress.json` so matches outlive the 7-day Strava prune, and user overrides always win. New schemas `PlanProgress`, `PlanProgressEntry`, `PlanProgressOverride`, `PlanProgressSummary`, `PlanSessionStatus` and `PlanProgressAction` (additive; no stored-plan enum changed). New surfaces: `stride plan progress` and `stride plan mark <date> done|skipped|unlink`, `GET /plan/progress` and `PATCH /plan/progress/:key` (writes unless `demo`), and an additive `progress` summary on `GET /plan`. New golden: `contracts/science-golden/matching.json`.
