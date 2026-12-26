---
"@stride/core": patch
"@stride/cli": patch
"@stride/api": patch
"@stride/mcp": patch
"@stride/web": patch
---

Claude's text in the CLI, API, web and MCP now goes through the same number check as in the phone apps. A sentence that states a pace, distance, time or other number that is not in the facts is dropped, and when too much of the text would go, Stride shows its own text instead. This covers the workout analysis, the reason for the next run, the plan summary and the reasons for the plan's sessions.
