---
"@stride/core": patch
---

An old "Undo" on Android no longer takes back a newer plan change. When you undid a change and made another one, the first "Undo" could still match it. Now nothing is undone, and the app says that your plan has changed since (#1336).
