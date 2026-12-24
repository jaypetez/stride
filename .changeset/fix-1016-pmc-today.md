---
"@stride/api": patch
---

`GET /pmc` now runs through today instead of stopping at the last run (#1016), so the web's Current form card, fitness trend and weekly volume agree with `/next` and `/metrics` after days off. Demo data runs through the demo "today" (`STRIDE_NOW` when pinned).
