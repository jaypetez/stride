---
"@stride/core": minor
---

Daniels training paces from VDOT (PLAN-001). Core `danielsPaces(vdot)` returns the E range, M, T, I and R paces (sec/km, sec/mile, sec/400 m) plus T 400/1000/mile, I 400/1000/1200/mile and R 200/300/400/600/800 splits, reproducing Daniels' Running Formula Table 5.2 (VDOT 30-85) and Table 5.3 (M below 30). Splits the book leaves blank for the bout limits are `null`; VDOT outside 20-85 is clamped and flagged `outOfTable`. Also exports `velocityAtVo2`, the inverse of `vo2FromVelocity`. `trainingSpeeds` is unchanged and now `@deprecated` in favour of `danielsPaces`. New `contracts/science-golden/daniels-paces.json` (not ported to Kotlin yet).
