---
"@stride/api": patch
---

`POST /pace-plan` accepts the documented 10,000 course points: that route's body limit is now 1 MiB, so a GPX course over about 150 km no longer gets a 413 (#1029). Every other route keeps the 64 KiB limit.
