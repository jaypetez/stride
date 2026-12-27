---
"@stride/core": patch
"@stride/api": patch
"@stride/cli": patch
---

A race in the plan is matched only to a run of its own day, by the local start date, so an easy run on the day before no longer shows the race as done. A race can be marked done from its own day on: before that, the CLI and `PATCH /plan/progress/:key` (409) say so, and Android does not offer it. What you said about the race before that, such as leaving it out, stays. A wrong match or an early mark that is already saved is corrected at the next sync (#1280).
