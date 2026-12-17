---
"@stride/core": patch
"@stride/api": patch
"@stride/cli": patch
"@stride/mcp": patch
---

"Today" is now the athlete's local day everywhere a calendar day is decided (#864): plan progress (live views, `PATCH /plan/progress/:key`, `stride plan mark` and `stride sync`'s matching), the plan's today on `/next` and `stride next`, re-plans and VDOT checkpoints, a new plan's start date, wellness check-ins, time trials, the calendar streaks and the VDOT, paces, predictions, pace-plan and PR views. These took the UTC date before, so west of UTC in the evening today's session already counted as missed, and east of UTC in the morning a time trial dated today was rejected. New core helpers `localWallClockIso` and `resolveLocalNowIso` give the local wall-clock time written with a `Z`, the convention of `start_date_local`; a pinned `STRIDE_NOW` is used unchanged, so demo and pinned output is the same. Timestamps (`updatedAt`, race override `setAt`, the `.ics` DTSTAMP) stay true UTC.
