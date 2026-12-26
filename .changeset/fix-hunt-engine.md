---
"@stride/core": patch
"@stride/api": patch
"@stride/cli": patch
"@stride/mcp": patch
---

Seven plan and fitness fixes. Weekday preferences now fall on the right weekday when the race is not on a Sunday (#1162), and race week leaves unavailable days free (#1163). A finished race counts as completed whatever its heart rate (#1164). Miles are written as miles in race week (#1166). The VDOT chart no longer shows a profile value before the day it was set (#1154), nor a dot at 0 for a race without a trusted pace (#1156). On race day the taper check shows the form you start with, and gives no taper advice (#1155).
