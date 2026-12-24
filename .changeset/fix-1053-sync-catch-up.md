---
"@stride/core": patch
"@stride/cli": patch
"@stride/api": patch
---

A sync now catches up when more than 400 activities are waiting: before, it read the same two pages each time and never moved on. A normal sync still makes one list request. East of UTC, a race or a personal record from that morning is now counted in the same sync instead of being taken for a run in the future.
