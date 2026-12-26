---
"@stride/core": patch
"@stride/api": patch
"@stride/cli": patch
"@stride/mcp": patch
---

Seven plan and fitness fixes. Weekday preferences now fall on the right weekday when the race is not on a Sunday (#1162), and race week leaves unavailable days free, without longer runs on the others (#1163). When a re-plan moves the long run to another weekday, the first two weeks are eased to what you just ran, and after a break to what you ran lately. The weeks after that climb step by step to the full plan. When no safe plan can be built, your saved plan is eased the same way, and the app says so instead of announcing faster paces. A race run to the end counts as completed whatever its heart rate (#1164). Miles are written as miles in race week (#1166). The VDOT chart no longer shows a profile value before the day it was set (#1154), nor a dot at 0 for a race without a trusted pace (#1156). On race day the taper check shows the form you start with, and gives no taper advice (#1155).
