---
"@stride/web": minor
---

Split the web dashboard into Today, Plan, Progress and You behind hash routes
(`#today`, `#plan`, `#progress`, `#you`), with a side nav on wide screens and a
bottom bar on narrow ones. Only the visible section fetches its data; old links
redirect and unknown ones open Today (NAV-010).
