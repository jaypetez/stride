---
"@stride/core": patch
"@stride/schemas": patch
"@stride/cli": patch
"@stride/api": patch
"@stride/mcp": patch
---

The next-workout suggestion no longer calls an old run "your last session" (#32). A hard run now holds back quality only on its own day and the next, by the athlete's local day (`CoachContext.today`), not a UTC clock that may already be on tomorrow. After more than 2 days off, the first 2 days back are easy, the plan's own rule (PLAN-033). Plan summaries say "An 8-week", "An 11-week" and "An 18-week". The Kotlin engine mirrors all of it.
