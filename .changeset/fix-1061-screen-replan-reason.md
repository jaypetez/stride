---
"@stride/core": patch
"@stride/cli": patch
"@stride/api": patch
---

The reason given for a re-plan and the note on a time trial are now checked for serious symptoms, like every other note. A re-plan whose reason mentions chest pain or fainting is refused with the stop message and leaves the plan unchanged. A time trial is still recorded, with the message shown first.
