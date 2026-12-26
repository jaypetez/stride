---
"@stride/core": patch
"@stride/schemas": patch
"@stride/api": patch
"@stride/cli": patch
"@stride/mcp": patch
"@stride/web": patch
---

The weekly distance (the volume tile, `GET /metrics` and the web's weekly bars) counts runs only (#1182): a ride or a walk no longer adds to it, and still counts for load and time. Days synced before this version keep their old distance until `stride sync --rebuild`. The coach also gets the real weekdays of a plan whose race is not on a Sunday (#1162).
