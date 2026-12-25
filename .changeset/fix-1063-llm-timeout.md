---
"@stride/core": patch
---

Calls to the Claude API now give up after a fixed time and are retried at most once, so a stalled connection no longer holds up the CLI, API or MCP server: they answer with the text computed in code. Before, the SDK's defaults (10 minutes per attempt, two retries) applied.
