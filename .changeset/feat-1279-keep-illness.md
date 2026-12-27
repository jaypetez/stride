---
"@stride/core": minor
"@stride/schemas": minor
"@stride/cli": minor
"@stride/api": minor
"@stride/mcp": patch
"@stride/web": minor
---

The CLI and the API remember an illness you tell in a note (#1279), so it still rests or eases your training on the next days without a note, as the app does: a stop until you confirm that a clinician has cleared you, a fever for its rest and easy days, a head cold for that day. Longer marathon long runs wait 14 days after it. Only the kind and the days are kept, never your words, in a file on your computer that only you can read; it is in no calendar, workout file, log or prompt. `stride check-in` shows what holds, `stride check-in delete` deletes it, and `stride check-in cleared` ends a stop. In the API: `GET`, `POST` and `DELETE /check-in`, and `POST /check-in/cleared`. The web app reports your note once, when you check in with your own data, shows what holds, and lets you delete the answer or confirm a clearance; switching between demo and your data empties the note. After "I feel fine" or a clearance only the last day stays, until the wait of the longer long runs is over. A file that cannot be read pauses training until you answer again. The MCP server keeps to it and never mentions it. Demo keeps nothing.
