---
"@stride/core": patch
"@stride/mcp": patch
---

MCP answers now start with the safety flags, as the CLI does: a note about chest pain no longer comes back headlined as a valid plan, and a pain or illness warning is no longer only in the data. `get_recent_activities` returns up to 50 activities when asked instead of stopping at 10, and `analyze_workout` says so when nothing has been synced.
