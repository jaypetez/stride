---
'@stride/core': minor
'@stride/cli': minor
'@stride/api': minor
---

Export planned sessions as Garmin FIT workout files (PLAN-068): `sessionToFitWorkout` / `planFitWorkouts` in core (a small, deterministic FIT encoder), `stride plan --fit-workouts <dir>` in the CLI and `GET /plan/workouts/:date.fit` in the API. The watch runs the session's own steps with pace alerts after the file is copied to `GARMIN/NewFiles`.
