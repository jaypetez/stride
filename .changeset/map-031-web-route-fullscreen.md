---
"@stride/core": minor
"@stride/api": minor
"@stride/web": minor
---

Full-screen web route map, pace colours and list thumbnails (MAP-031). Core `routeOverlay(track, { unit, paces, trimM })` gives a full-screen map's km (or mile) markers and pace-coloured segments with the privacy trim applied, composed from MAP-012's `trimmedRouteSplitMarkers` and `routePaceSegments(trimRouteTrack(...))` exactly as Android's route map is, so every app shares one definition. `routePaceLegend(paces)` names each pace band with its range, and `activityRoutePolyline(activity)` gives the encoded line an activity list draws (stream route, else summary line, else null). `GET /activities` adds `routePolyline` to each summary, and the demo list carries the demo season's routes. On the web, the route card has a "Full screen" control that opens a modal map with numbered split markers, a MapLibre line coloured by pace band (data-driven `line-color`), a legend and a plain/pace toggle; Escape and Close hand focus back to the control. Offline, or when tiles fail, the dialog draws the same markers and colours as SVG. The activity list shows small offline SVG route thumbnails that never load MapLibre.
