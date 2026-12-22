package org.stride.core.science

/**
 * Kotlin port of `packages/core/src/science` (ADR 0010). Every public function
 * mirrors a TypeScript function and is parity-tested against the goldens in
 * `contracts/science-golden/`.
 */
object Science {
    /**
     * Bumped whenever the port changes in a way that requires recomputing stored metrics.
     * 2: race results and the PR ledger (RACE-016), filled for existing runs by a full recompute.
     * 3: one threshold-anchor precedence rule and break-aware race recalibration (PLAN-004).
     * 4: plans come from the Daniels season builder (PLAN-049); stored legacy plans still load.
     * 5: Daniels easy, recovery and long runs are paced from the E range, not legacy ratios (PLAN-028).
     * 6: a race week's targetDistanceKm counts the race, whether or not a guardrail repair re-totalled it (PLAN-029).
     * 7: each run's easy / moderate / hard seconds are stored for the Progress hub (NAV-005).
     */
    const val ENGINE_VERSION = 7
}
