---
"@stride/core": minor
"@stride/schemas": minor
"@stride/api": minor
---

Detailed routes from Strava GPS streams (MAP-030). `stride sync` now asks for the `latlng` stream with the others (same read-only endpoint and scope), simplifies it in core (`activityRouteFromStreams`, MAP-001) and stores it on the cached activity as `Activity.route` (`polyline` plus an index-aligned `distanceM`/`timeSec` track for MAP-002); the raw fixes are never stored and the route expires with the activity at the 7-day cache limit. `resolveActivityRoute` picks the line to draw: the stream route, else Strava's summary polyline, else none for treadmill and manual runs. New `GET /activities/:id` (with `?demo=true`) returns an activity with its resolved `route`; `GET /analyze/:id` draws the same route, so the web map shows the detailed line. Core also gains `simplifyRouteIndices`, `gpsDistanceM` and `demoActivityRoute`.
