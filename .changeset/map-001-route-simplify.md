---
"@stride/core": minor
---

GPS route simplification (MAP-001). Core `simplifyRoute(points, { toleranceM, maxPoints, timesSec })` runs Ramer–Douglas–Peucker on an equirectangular projection around the route's mean latitude (default 5 m), raising the tolerance until at most `maxPoints` (default 500) remain, always keeping the first and last fix. `cleanGpsFixes` drops out-of-range and null-island fixes and, with times, jumps faster than 15 m/s, and snaps fixes to 5 decimals so the encoded route round-trips exactly. `routeFromPoints` builds the storable, drawable route of raw GPS fixes. Ported to the shared Kotlin engine (`Polyline.simplifyRoute`, `cleanGpsFixes`, `routeFromPoints`) and pinned by the new `contracts/science-golden/route-simplify.json`.
