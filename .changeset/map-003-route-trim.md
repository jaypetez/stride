---
"@stride/core": minor
"@stride/web": minor
---

Hide the start and finish of routes (MAP-003). Core `trimRoute(points, metres)` removes everything within N metres of either end, measured along the line, and interpolates the new ends on the line so the start and finish markers sit on them; a route no longer than twice the trim leaves nothing (no map). `trimmedRoute(route, metres)` gives the drawable route with fresh bounds, `ROUTE_TRIM_OPTIONS` the setting's choices and wording (Off, 200 m, 500 m, 1 km; default Off) and `routeTrimSetting` reads a stored value. Ported to the shared Kotlin engine (`Polyline.trimRoute`, also behind the iOS `StrideEngine` facade) and pinned by the new `contracts/science-golden/route-trim.json`. The web route map has a "Hide start and finish" select, stored in localStorage; Android has it under You > Display and trims the activity route card; iOS has the stored setting and its picker for the You screen and the maps to use. Display only: stored routes and distance totals never change.
