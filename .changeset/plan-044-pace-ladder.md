---
"@stride/schemas": minor
"@stride/core": minor
"@stride/api": minor
"@stride/cli": minor
"@stride/web": minor
---

Pace ladder on web and CLI (PLAN-044). New schema `PacesView` and core `coach/paces.ts` (`pacesView`): the resolved current VDOT (PLAN-003) with its provenance in numbers and words, the five Daniels lanes from `paceLadder` (PLAN-040) with their names and per-400 m splits, and "why this pace?" links to `docs/science/daniels.md#paces` and `#vdot`. New read-only API `GET /paces?demo=true[&units=km|mi]`, `stride paces [--demo] [--json] [--miles]` (aligned table plus a provenance line), and a web "Paces" card (an accessible table with decorative lanes on one shared pace axis, E drawn as a range, a provenance plate with a stale/expired badge and a time-trial hint). `standardDistanceLabel` moved to `science/race.ts` (still exported from `@stride/core`).
