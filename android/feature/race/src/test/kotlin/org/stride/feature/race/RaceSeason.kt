package org.stride.feature.race

import java.io.File
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.fuel.StomachComfort
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.pacing.ElevationPoint
import org.stride.core.shared.fuel.FuelLogEntry
import org.stride.core.shared.race.RaceHub

internal const val RACE_DATE = "2027-01-31"

/** A marathon season on the demo store, run as planned up to a day, through the real engine and repositories. */
internal class RaceSeason(val data: DemoDataFixture) {
    suspend fun marathon(goalSec: Double? = GOAL_SEC) {
        data.plans.create(PlanRequest(RaceDistance.MARATHON, LocalDate.parse(RACE_DATE), goalTimeSec = goalSec))
    }

    suspend fun until(day: String, time: String = "07:00", raceSec: Double? = null) =
        data.runPlanUntil(Instant.parse("${day}T$time:00Z"), raceSec)

    suspend fun products() {
        data.fuel.saveProduct("Citrus gel", 25.0, id = "gel")
        data.fuel.saveProduct("Sports drink, 500 ml", 32.0, id = "drink")
    }

    /** Logs the long run waiting on the Fuel page. */
    suspend fun log(comfort: StomachComfort = StomachComfort.GOOD) {
        val draft = checkNotNull(data.fuelHub.observe().first().draft)
        data.fuel.saveLog(draft.toEntry(comfort).copy(id = "run-${draft.run.activityId}"))
    }

    suspend fun practice(vararg takenByDay: Pair<String, Double>) = takenByDay.forEach { (day, grams) ->
        data.fuel.saveLog(FuelLogEntry(day, day, 120.0, grams, grams, StomachComfort.GOOD))
    }

    /** A plan without a single run behind it: nothing to predict from. */
    suspend fun forgetRuns() {
        val dao = data.holder.db.activityDao()
        dao.allChronological().forEach { dao.delete(it.id) }
        data.recomputer.recompute(null, null)
    }

    /** Ten weeks on without a run since the plan was made: what the prediction rests on is old. */
    fun muchLater() {
        data.clock.instant = Instant.parse("2027-01-10T07:00:00Z")
    }

    /** Today's check-in names a heart warning sign. */
    suspend fun warningSign() {
        data.adaptation.checkIn(CheckInSymptom.CARDIAC)
    }

    /** Today's check-in reports a fever. */
    suspend fun fever() {
        data.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
    }

    suspend fun headCold() {
        data.adaptation.checkIn(CheckInSymptom.ABOVE_NECK)
    }

    /** The goal, picked although it is rated too fast. */
    suspend fun pickGoal() = data.racePlans.update(RACE_DATE) { it.copy(targetSec = GOAL_SEC) }

    suspend fun hub(): RaceHub = data.raceHub.observe().first()

    companion object {
        const val GOAL_SEC = 12_600.0

        /** 2:30:00, far beyond the demo runner from the first day. */
        const val TOO_FAST_SEC = 9_000.0

        /** A made-up rolling course. */
        val HILLS: List<ElevationPoint> = List(422) { i ->
            val x = i / 421.0
            ElevationPoint(x * 42_195.0, 40 + 28 * kotlin.math.sin(x * 9) + 12 * kotlin.math.sin(x * 31))
        }
    }
}

/** Runs [block] on a fresh season and returns its result, for tests that then render it. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T> season(dir: File, block: suspend RaceSeason.() -> T): T {
    var result: Result<T>? = null
    runTest(UnconfinedTestDispatcher()) {
        val data = DemoDataFixture(this, dir)
        data.loadDemo()
        result = Result.success(RaceSeason(data).block())
    }
    return checkNotNull(result).getOrThrow()
}
