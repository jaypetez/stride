---
"@stride/web": patch
"@stride/api": patch
"@stride/core": patch
---

Show each run's route on a map (RACE-006). Core adds `decodePolyline`/`encodePolyline` (Google encoded polylines), `routeBounds`, `routeFromPolyline` and `projectRoute`, plus a deterministic `demoRoutePolyline()`. `GET /analyze/:id` now returns `route` (points, bounds, start and finish, or `null` when the activity has no GPS route) and `activity` (`id`, `name`, `source`). The web "Latest analysis" card draws the route with MapLibre GL on the keyless OpenFreeMap style (dark on Night track, positron on light) with start and finish markers and an always-visible OpenStreetMap credit. MapLibre is code-split into its own chunk. Offline, or when the style, tiles or WebGL fail, the route is drawn as an SVG on a plain background. A run without a route shows no map. On Android, the activity detail can draw a route offline on a plain Canvas (Kotlin port of the polyline maths). It stays hidden until Garmin GPS ingestion lands.
