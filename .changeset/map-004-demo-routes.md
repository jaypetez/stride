---
"@stride/core": minor
---

Synthetic demo GPS routes (MAP-004). Core `demoRoute(seq, distanceM)` draws a made-up loop or out-and-back around an invented park (no real location or person), scaled to the run's distance, jittered like GPS and simplified with MAP-001's `simplifyRoute`; `withDemoRoutes(activities)` sets it as `summaryPolyline` on every outdoor demo run and none on treadmill runs or other sports. `demoRoutePolyline()` (the web and API demo run's map) now draws from it. The shared Kotlin demo season (`DemoRoutes`, `DemoActivity.route`) uses the same function, `contracts/science-golden/demo-season.json` pins every demo run's route, and a TypeScript test replays each one, so web, Android and iOS draw identical routes.
