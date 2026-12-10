---
"@stride/core": patch
"@stride/cli": patch
---

Daniels plans pace easy, recovery and long runs from the E range (PLAN-028). They used the legacy planner's intensity ratios (easy 0.75, long 0.72 of threshold speed), which put both targets slower than Daniels' E range, so the plan contradicted its own pace ladder. They now run at the slow end of `danielsPaces(vdot).easy` (`E_RUN_PACE_POINT`, an engineering default listed in `docs/science/daniels.md`). The minutes for a given distance, and so planned TSS, come down a little. Guardrail repairs, taper and race-week runs that re-derive an easy or long run keep the E pace. Legacy plans and the legacy planner are unchanged. Ported to the Android `core:science` engine in the same change (`ENGINE_VERSION` 5).
