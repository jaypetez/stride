---
"@stride/core": patch
---

Sync no longer loses runs in two cases. A run Strava has no streams for (HTTP 404, e.g. a manual entry) keeps its summary instead of failing the whole sync (#1013). When a rate-limited first import is resumed, the runs done since the first sync are fetched by the sync after it: a resumed backfill reads only older runs, so it no longer moves the `lastSyncedAt` watermark (#1014).
