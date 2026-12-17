---
"@stride/core": patch
"@stride/schemas": patch
---

A day with two activities no longer loses one's training load when they leave the 7-day raw cache on different syncs (#863). Sync works out each pruned activity's load before its raw data goes, and the stored day adds it back to the load it rebuilds from the activities still cached, under a new optional `DailyLoad.prunedLoads` (activity id to its tss, duration, distance and method). An activity fetched again counts from its raw data, not twice; one deleted upstream still loses its load. Once no cached activity backs the day, it keeps its total and drops `prunedLoads`. A `daily-loads.json` written before this still reads.
