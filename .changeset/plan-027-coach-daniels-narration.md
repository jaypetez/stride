---
"@stride/schemas": minor
"@stride/core": minor
"@stride/cli": patch
"@stride/api": patch
"@stride/mcp": minor
---

The coach narrates Daniels plans, and two read-only tools are appended (PLAN-027). With an LLM, the plan proposal and plan summary prompts now carry the Daniels facts after the cached system prompt (which is byte-identical): the phase I-IV names and purposes, each quality session's step text, the E/M/T/I/R paces at the plan's VDOT, each week's cap usage and the goal assessment. For a quality slot the model may pick one of the library ids code offers for it (`danielsSlotOffers`; the slot's own T/I/R family at the week's volume and VDOT, never in taper weeks or marathon plans, at most `SLOT_OFFER_MAX`); code rebuilds the chosen session at the slot's distance and re-validates the plan, so the model never sets a number. `LlmPlanDay` gains an optional `libraryId`. New coach/MCP tools, appended after the existing ones: `get_training_paces` (resolved VDOT, provenance and Daniels paces) and `get_plan_week` (one stored-plan week with steps, step text and cap usage; demo uses the deterministic demo Daniels plan). MCP now lists 13 tools. The no-key path and every demo output are unchanged.
