---
"@stride/web": patch
"@stride/api": patch
"@stride/core": patch
---

Move the web charts to Recharts (RACE-003). The PMC now draws fitness (CTL) as a filled area and fatigue (ATL) as a dashed line, with form (TSB) on its own panel over shaded fresh / optimal / overreaching bands. It has month-day axes, gridlines, a hover and arrow-key tooltip showing all three values, and a 6 weeks / 3 months / 6 months / 1 year range selector. Two new cards show weekly volume (distance or time) and time in HR zones for the analysed activity, with an 80/20 split marker. Core adds `FORM_BANDS`/`classifyForm`, `weeklyVolume` and `hrZoneBreakdown`. `GET /pmc` now returns `formBands` and `weeklyVolume`, and `GET /analyze/:id` returns `hrZones`. The charts use the brand chart tokens in both themes, respect reduced motion, keep their screen-reader data tables, and are code-split so Recharts loads in its own chunk.
