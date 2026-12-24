---
"@stride/core": patch
---

A sync that waits out Strava's rate limit refreshes an access token that expired during the wait, instead of failing with a 401 (#1025).
