---
"@stride/schemas": minor
"@stride/core": minor
"@stride/cli": minor
"@stride/api": minor
---

One authoritative current VDOT with provenance, and time trials (PLAN-003). Core `resolveCurrentVdot(input)` picks the current VDOT from races and time trials in a 112-day window (normalised for altitude and heat, highest wins; marathon goals prefer sources of at least 10 km), then the profile value, then the most recent expired source ("make a conservative estimate"), then the training-run estimate (`underestimate: true`), and applies the Daniels Table 9.1 break factor for the longest gap without training since the source. It returns `{ vdot, raw, source, sourceRef, ageDays, freshness, underestimate, adjustments, candidates, reasons }` with a rejection reason for every unused candidate. New durable `TimeTrial` record (`time-trials.json`), `stride time-trial add --distance <m> --time <m:ss> [--date] [--altitude] [--temp] [--dewpoint] [--note]`, and `POST /time-trials` / `GET /time-trials` (demo is read-only). Profile anchors, race recalibration, `fitnessSeed` and `predictRaces` are unchanged. New `contracts/science-golden/vdot-resolver.json` (not ported to Kotlin yet).
