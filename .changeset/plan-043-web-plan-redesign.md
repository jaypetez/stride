---
"@stride/core": minor
"@stride/api": minor
"@stride/web": minor
---

Web plan redesign, "lanes and splits" (PLAN-043). New core `coach/plan-view.ts` (`planView`) gathers the PLAN-040 view models (season strip, workout glyphs, intensity vs caps, accessible summary) with per-day lanes: steps text, pace ranges, progress status and the today flag; `plan-view-data.ts` loads it for the demo season or the store. `GET /plan` gains additive `visuals` and `disclaimer` fields and a read-only `?demo=true` (the 12-week demo season); `POST /plan` gains `visuals`. The web "Training plan" card loads the saved plan on mount (an empty state invites generation), draws a season strip (phase bands, hollow planned and solid completed bars, quality letters, race and today lines) over the week table, then one week in detail with day lanes, caps bars and a leaned today marker, and adds goal time, run days and long-run day to the generate form.
