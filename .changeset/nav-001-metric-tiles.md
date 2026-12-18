---
"@stride/core": minor
---

Adds the Progress hub's metric catalogue (#889, NAV-001): `metricTiles(input, asOf)` and `metricDetail(id, range, input, asOf)` in `packages/core/src/metrics/`. Thirteen fixed metrics in four groups (form and load, body, performance, history) each return a value, unit, status key, tone, change against 7 or 28 days earlier, a 28-day or 8-week sparkline, or an empty reason. A detail page adds the series for 4w/3m/1y/all, an explanation key with its numbers for a fixed text template, the Methods anchor (null where the Methods page has no section yet) and related metrics. Status keys reuse the engine's form bands, ACWR flags, resting-HR trend, VDOT freshness, prediction confidence, the 80/20 target and the weekly ramp cap. HRV and sleep (already optional on `WellnessDay`) now get tiles, and the demo check-ins carry them. New golden `contracts/science-golden/metric-tiles.json`.
