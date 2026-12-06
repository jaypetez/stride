---
"@stride/schemas": minor
"@stride/core": minor
---

Capture race and highlight signals from Strava (RACE-010). `Activity` gains optional `stravaWorkoutType`, `isRaceFlagged`, `prCount`, `achievementCount`, `gearId` and `summaryPolyline`; the Strava mapper fills them from the summary payload it already fetches (no new scopes or endpoints), with `isRaceFlagged` true only for runs with `workout_type === 1`. Activities stored before this change still parse. On Android, Garmin's `eventType.typeKey` now maps to `Activity.isRaceFlagged` (Room schema v2).
