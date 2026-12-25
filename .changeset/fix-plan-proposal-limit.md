---
"@stride/core": patch
---

Claude's session explanations no longer go missing from long plans. The answer for a plan of about 16 weeks or more could exceed the 4096-token output limit, and a cut-off answer was dropped whole. The limit is now 16,000.
