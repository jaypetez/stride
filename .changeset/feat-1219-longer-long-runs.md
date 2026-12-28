---
"@stride/core": minor
"@stride/schemas": minor
"@stride/cli": minor
"@stride/api": minor
"@stride/mcp": minor
---

A marathon plan can have up to 3 long runs of 28 to 32 km (#1219). This is an option and it is off by default; a plan without it does not change. It is given only when your weekly distance, longest run, run days and pace allow it, else you get the normal plan and the reason. These long runs may take up to 3 hours and 40% of the week, and the week after each one is easier. After a break, illness or pain the longer runs go away first, and none comes within 14 days, also not after an undo or in a new plan. They may end up a little shorter than planned, depending on what you really run. Before each one Stride checks that you really ran enough in the last 4 weeks. Each says to stop after 3 hours, even if you have not reached the distance. In the CLI: `stride plan --race marathon --extra-long-runs`. In the API and MCP: `preferences.extraLongRuns`.
