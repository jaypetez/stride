---
"@stride/schemas": minor
"@stride/core": minor
"@stride/cli": minor
"@stride/api": minor
"@stride/mcp": minor
"@stride/web": minor
---

Races everywhere (RACE-012). CLI `stride races [--demo] [--all] [--json]` lists detected races (newest first) with score and reasons, and `stride races confirm|reject <id>` stores a verdict (in memory only with `--demo`). API `GET /races` (`?demo=true` is read-only) returns `{ races, candidates, demo }`, and `PATCH /races/:id {"override":"confirmed"|"rejected"}` stores a verdict (`demo: true` applies it in memory and returns `saved: false`); an unknown id is a 404 `{ error, requestId }`. The MCP server and the coach toolset gain a read-only `get_races` tool, appended last so the existing tool order is unchanged (MCP now lists 9 tools); it returns derived numbers only (no activity names or free text). The web dashboard has a Races card: a timeline with distance badges, finish time, VDOT, medal art, the "why we think this was a race" reasons in a disclosure, confirm/reject buttons (disabled and explained in demo) and a "View on Strava" link for Strava races. Core adds `loadRaceList`, `toRaceList`, `demoRaceResults`, `coachRaceFacts`, `standardDistanceLabel` and `formatFinishTime`.
