---
"@stride/core": patch
---

"What it means" on a metric's page now speaks your units. It printed the engine's own numbers ("Threshold pace 309 s/km", "Estimated 21097.5 m time 7228 s", kilometres for a runner who uses miles); it now reads "Threshold pace 5:09/km" or "8:18/mi" and "Estimated half marathon time 2:00:28", on the web, Android and iOS and in what the coach is told. A race of another distance is named in your units too, and so are the races in your VDOT history (web chart, `stride predict`; `GET /vdot` adds `units`). A pace in miles is now rounded once, so the metric's page and the pace ladder show the same second, and a pace's change is the difference of the two paces shown.
