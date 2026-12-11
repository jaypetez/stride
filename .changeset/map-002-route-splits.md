---
"@stride/core": minor
"@stride/web": patch
---

Route split markers and pace bands (MAP-002). Core `routeSplitMarkers(track, 'km' | 'mi')` places a marker at each whole km or mile of a GPS track (points with cumulative distance and elapsed time), interpolated between the two fixes around it, with its elapsed and split time. `routePaceSegments(track, danielsPaces(vdot))` cuts the line into runs that share a pace band: `slow` (slower than easy) or the Daniels E/M/T/I/R zone the pace ladder shows (`routePaceBandLimits`), from a 200 m distance-weighted median pace, with pauses carrying the band before them. Ported to the shared Kotlin engine (`RouteTracks`) and pinned by the new `contracts/science-golden/route-splits.json`. The band colours are a new design token, `chart.<theme>.routeBands` in `assets/brand/tokens.json`, exposed as `--route-band-*` CSS variables (web `routeBandVar`), `StrideColors.routeBand(id)` on Android and `ChartColors.routeBands` on iOS.
