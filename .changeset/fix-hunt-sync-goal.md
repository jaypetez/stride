---
"@stride/core": patch
"@stride/api": patch
"@stride/cli": patch
"@stride/mcp": patch
---

Four fixes. A run changed to a ride on Strava loses its personal records and race result at the next sync (#1152). A logged time trial now feeds the race predictions, the goal rating and the race-day pace target (#1153). A new plan no longer reuses a race date that has passed or belongs to another race, and a race date in the past is refused (#1165). A new plan never shows the old plan's done and skipped marks (#1167).
