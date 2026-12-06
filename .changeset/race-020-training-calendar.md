---
"@stride/core": minor
"@stride/api": minor
"@stride/web": minor
---

Training calendar heatmap and streaks (RACE-020). Core `calendarHeatmap(dailyLoads, { weeks, throughDate })` builds a Monday-first weeks x 7 grid (default 53 weeks, at most 106) from the durable daily-load series, so it outlives the 7-day activity cache. Each active day gets a load level 1-4 from the window's load quartiles (R-7 percentiles 25/50/75; upper edges inclusive), rest days are 0 and days after the reference day are `future`. The grid also carries month labels and totals. `streaks(dailyLoads, asOf)` returns the current and longest run-day streaks and active-week (Monday-start) streaks. A day without a run yet does not break a streak until it is over. New `GET /calendar` (`?demo=true`, `weeks=1..106`), a web "Training calendar" card (streak tiles, a GitHub-style heatmap with month labels, a tooltip per day, arrow-key navigation and an sr-only summary), the Android Fitness screen's calendar card (26 weeks), the Kotlin port and `contracts/science-golden/calendar.json`.
