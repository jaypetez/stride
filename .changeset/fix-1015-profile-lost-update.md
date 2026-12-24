---
"@stride/core": patch
"@stride/api": patch
"@stride/cli": patch
---

A sync no longer writes back the profile it read when it started (#1015): health screening flags, units and other edits saved while it ran are kept, and it only adds the anchors it worked out. `stride profile`'s screening and `POST /profile/screening` likewise keep anchors a sync saved meanwhile. New `LocalStore.updateProfile(fn)` reads and writes the profile in one queued step.
