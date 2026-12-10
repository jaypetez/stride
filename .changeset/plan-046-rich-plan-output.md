---
"@stride/core": patch
"@stride/cli": patch
---

Rich plan output and structured calendar events (PLAN-046). `stride plan` now prints a header plate (race, dates, goal time, VDOT and where it came from), the accessible plan summary, a Unicode season strip (planned vs done bars, phase labels I-IV, quality letters, this week and race week), the pace ladder, and per week one row per day with a block-character glyph of the session's shape, its zone letter, title, totals, Daniels step text and pace ranges. New `--week <n>` (one week) and `--miles` (miles in the print-out and the calendar) flags; `--json` is unchanged. The `.ics` export (`stride plan --ics`, `GET /plan.ics`, the web download) lists each step with its pace range, the VDOT and the "why this pace?" link in the event description, and puts the total distance in the title, with the same escaping, folding and stable UIDs. The text formatting lives in core (`coach/plan-text.ts`, golden-pinned in `contracts/science-golden/plan-text.json`) so the Android export can mirror it. Plans saved by the legacy planner still print and export.
