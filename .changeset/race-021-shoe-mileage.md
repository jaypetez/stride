---
"@stride/schemas": minor
"@stride/core": minor
"@stride/api": minor
"@stride/cli": minor
"@stride/web": minor
---

Shoe mileage tracking with retire-soon warnings (RACE-021). A new `Shoe` schema and a durable shoe ledger (`shoes.json`) are updated at every sync: the shoe list (name, primary, retired, Strava's own total) is refreshed best-effort from the `/athlete` response, and each retained run is counted into its shoe by `gearId`, keyed by activity id so a re-synced activity never double-counts and runs survive the 7-day raw prune. Strava's total wins when present; the ledger is the fallback. Shoes Strava no longer lists are dropped, and activities removed by reconciliation are un-counted. Each shoe has a retire limit (default 700 km) with `warn` at 90% or more and `retire` at 100% or more. New surfaces: `stride shoes [--demo] [--set-limit <id> <km>] [--json]`, `GET /shoes` (`?demo=true`) and `PATCH /shoes/:id` (demo is read-only), and a web Shoes card with shoe art, accessible progress bars and "View on Strava" links. Demo mode has two shoes, one near retirement.
