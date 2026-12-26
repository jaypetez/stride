---
"@stride/core": patch
"@stride/cli": patch
"@stride/api": patch
"@stride/mcp": patch
"@stride/web": patch
---

Claude's text in the CLI, API, web and MCP now goes through the same number check as in the phone apps. A sentence that states a pace, distance, time or other number that is not in the facts is dropped, and when too much of the text would go, Stride shows its own text instead. This covers the workout analysis, the reason for the next run, the plan summary and the reasons for the plan's sessions. Numbers the runner typed, such as a goal of 100 km weeks, do not count as facts. When the dropped sentence was a warning, Stride shows its own text too, so the go-ahead beside it never stands alone.

The check, in the phone apps too, now reads "5 min/km" as a pace, "55/100" as a score and "12 km/h" as a speed.
