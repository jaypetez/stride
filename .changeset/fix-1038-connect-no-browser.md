---
"@stride/cli": patch
---

`stride connect` no longer crashes when there is no program to open a browser with (for example no `xdg-open`): it keeps waiting, so the printed link works (#1038).
