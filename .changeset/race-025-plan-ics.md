---
"@stride/core": patch
---

Export the training plan to calendars as `.ics` (RACE-025): core `planToIcs` renders an RFC 5545 calendar (one all-day event per session, stable UIDs, CRLF, 75-octet folding, `DTSTAMP` from the injected clock), surfaced as `stride plan --ics <file>`, `GET /plan.ics` (`?demo=true` read-only), and an "Add to calendar" download on the web plan card.
