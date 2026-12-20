---
'@stride/core': minor
'@stride/api': minor
'@stride/web': minor
---

NAV-011: web Progress hub and metric pages. Core adds `metricHubView` and `metricDetailView` (every tile and detail word and number as text, metric or imperial), the API serves them at `GET /metrics` and `GET /metrics/:id?range=`, and the web `#progress` section opens with the 13 metric tiles; each opens `#progress/metric/<id>` with a range switch, the series chart, what it means, how Stride works it out and related tiles.
