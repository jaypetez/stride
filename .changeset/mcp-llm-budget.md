---
"@stride/core": patch
"@stride/mcp": patch
---

The MCP server answers within a minute even when Claude is slow. One tool call now spends at most 50 seconds on Claude; what Claude has not finished by then uses Stride's own text. Before, a plan could take over four minutes, and MCP clients drop a request after one.
