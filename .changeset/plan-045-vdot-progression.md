---
"@stride/core": minor
"@stride/api": minor
"@stride/cli": minor
"@stride/web": minor
---

VDOT progression chart with a prediction band to race day (PLAN-045). New core `science/vdot-history.ts`: `vdotHistory` builds a step series that changes only on evidence (races, time trials, checkpoints, training breaks; each step is `resolveCurrentVdot` as of its day and carries its evidence), an 80% band from the fused goal-distance prediction that widens toward race day (`estimate: true`), and a shared VDOT / goal-time axis. `predictionRangeAt` exposes the fused range at any distance. New read-only API `GET /vdot?demo=true[&weeks=N]`, a web "VDOT progression" card (step line, evidence dots, band, dashed goal line, screen-reader tables), and `stride predict` prints the step history (`--json` adds `vdotHistory`). New `contracts/science-golden/vdot-history.json` (not ported to Kotlin yet).
