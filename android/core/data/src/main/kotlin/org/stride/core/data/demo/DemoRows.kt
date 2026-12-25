package org.stride.core.data.demo

import java.time.LocalDate
import org.stride.core.database.StrideDatabase
import org.stride.core.model.ActivityRoute
import org.stride.core.science.model.TrainingPlan
import org.stride.core.shared.demo.DemoDataset

/**
 * Where [DemoRows] write: the demo database, already holding the demo's activities, wellness and computed metrics.
 * [scenario] is the debug scenario's id (`loaded`, `race-week`, ...), or null for the ordinary "Try demo" season. [plan]
 * is the scenario's running plan, saved only after the rows are in; null without one.
 */
class DemoTarget(val db: StrideDatabase, val today: LocalDate, val scenario: String?, val plan: TrainingPlan? = null)

/**
 * Demo rows of one feature (check-ins, fuel log, strength log, coach chat), so a new table is never empty in demo mode.
 * Contribute one with Hilt `@Binds @IntoSet` in the module that owns the table; it runs on every load of a demo
 * dataset, after the metrics are computed. The database is empty of your rows each time. Rules:
 *
 * - write only to [DemoTarget.db], never to preferences, files or another database (a feature that keeps something for the
 *   demo outside it, in a place of the demo's own, empties that here);
 * - be deterministic for a given day and scenario (no clock, no unseeded random);
 * - invented names only.
 *
 * docs/design/revamp/DEMO.md has an example.
 */
fun interface DemoRows {
    suspend fun load(target: DemoTarget)
}

/** One selectable demo dataset. */
interface DemoScenarioData {
    val id: String

    suspend fun dataset(today: LocalDate): DemoDataset

    /** Stored routes with timing, by activity id, for the [dataset] last returned; a missing one falls back to its line. */
    suspend fun routes(): Map<Long, ActivityRoute>

    /** The scenario's running plan, for rows that go with it; null without one. */
    suspend fun plan(): TrainingPlan?

    /** What does not live in the database (the demo plan), once the rows and metrics are in. */
    suspend fun afterLoad()

    /** The same after a process restart, when the database is still today's. */
    suspend fun afterRestore()
}

/** The debug build's scenario switch (`feature:debug`). Release builds bind none. */
interface DemoScenarios {
    /** The scenario that is on, or null for the ordinary demo or real data. */
    suspend fun active(): DemoScenarioData?

    /** Turns the scenario off: the app's preferences are the real ones again. Does nothing when none is on. */
    suspend fun leave()
}
