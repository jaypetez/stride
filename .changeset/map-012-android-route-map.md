---
"@stride/core": minor
---

Full-screen Android route map and runs-list thumbnails (MAP-012). Core adds `trimRouteTrack(track, metres)`, the part of a timed track the privacy trim keeps (exactly `trimRoute`'s points, with distance and time interpolated at the new ends), and `trimmedRouteSplitMarkers(track, unit, metres)`, the whole-run km/mile markers that lie on that part, so pace colours and markers honour "Hide start and finish". Ported to the shared Kotlin engine (`RouteTracks`) and pinned by new cases in `contracts/science-golden/route-trim.json`. On Android, tapping the route card opens a full-screen map (OpenFreeMap tiles, or the offline drawing) with km or mile markers, the pace-coloured line with a legend and a plain-line toggle; the runs list shows a small offline route thumbnail beside each GPS run.
