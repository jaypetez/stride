---
"@stride/core": patch
---

A plan is dated on the athlete's own day (#1181). `createdAt` was written in UTC, so a plan made on an evening in America was dated tomorrow, and a race or time trial on that day never raised the plan's VDOT. It is now the local time with its offset, and plans saved earlier are read on the local day when that is earlier. The iPhone and iPad app reads "today" the same way: late in the evening in America and early in the morning in New Zealand, today's session keeps its right state.
