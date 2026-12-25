package org.stride.feature.debug

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalDate
import javax.inject.Inject
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toKotlinLocalDate
import org.stride.core.data.demo.DemoRows
import org.stride.core.data.demo.DemoTarget
import org.stride.core.database.entity.RaceChecklistEntity
import org.stride.core.database.entity.RaceConditionsEntity
import org.stride.core.database.entity.RacePlanEntity
import org.stride.core.database.entity.TimeTrialEntity
import org.stride.core.science.plan.RACE_CHECKLIST

/** What the loaded athlete typed in about racing: the marathon's plan and checklist, an old time trial, one hot race. */
class ScenarioRaceRows @Inject constructor(@ApplicationContext private val context: Context) : DemoRows {
    override suspend fun load(target: DemoTarget) {
        val scenario = DemoScenario.of(target.scenario)?.takeIf { it != DemoScenario.NEW_USER } ?: return
        val today = target.today
        val race = LoadedAthlete.raceDate(today.toKotlinLocalDate(), scenario).toJavaLocalDate()
        val db = target.db
        db.racePlanDao().upsert(racePlan(race))
        checklist(race, today).forEach { db.fuelDao().upsertChecklistItem(it) }

        // Both are too old to count for today's VDOT, so the plan and its paces stay as they were.
        val trial = today.minusDays(TRIAL_DAYS_AGO)
        db.raceInputDao().upsertTimeTrial(
            TimeTrialEntity(
                id = "demo-trial",
                date = trial.toString(),
                distanceM = TRIAL_M,
                timeSec = TRIAL_SEC,
                altitudeM = null,
                tempC = null,
                dewPointC = null,
                createdAt = "${trial}T18:00:00Z"
            )
        )
        db.activityDao().allChronological().firstOrNull { it.isRaceFlagged && it.distanceM > HALF_FROM_M }?.let {
            db.raceInputDao().upsertConditions(
                RaceConditionsEntity(it.id, altitudeM = null, tempC = 23.0, dewPointC = 16.0, setAt = "${it.localDate}T14:00:00Z")
            )
        }
    }

    private fun racePlan(race: LocalDate) = RacePlanEntity(
        raceDate = race.toString(),
        targetSec = LoadedAthlete.GOAL_TIME_SEC,
        negativeSplit = false,
        startTime = "09:00",
        tempC = 12.0,
        dewPointC = 7.0,
        courseName = LoadedAthlete.MARATHON,
        course = (0..COURSE_M step COURSE_STEP_M).joinToString(" ") { "$it.0,${elevationM(it)}" },
        splitsReady = true
    )

    /** One long hill with shorter ones on it, to a tenth of a metre. */
    private fun elevationM(meters: Int): Double {
        val climb = 42 + 24 * sin(2 * PI * meters / 21_100) + 7 * sin(2 * PI * meters / 5_300)
        return Math.round(climb * 10) / 10.0
    }

    /** Everything due before today is ticked, and two things done early. */
    private fun checklist(race: LocalDate, today: LocalDate): List<RaceChecklistEntity> {
        val early = setOf("race_details", "travel")
        val ticked = RACE_CHECKLIST.filter { it.id in early || race.minusDays(it.daysBefore.toLong()) < today }.map {
            val done = minOf(race.minusDays(it.daysBefore.toLong()), today.minusDays(1))
            RaceChecklistEntity(race.toString(), it.id, doneAt = "${done}T19:00:00Z")
        }
        return ticked +
            RaceChecklistEntity(race.toString(), "own-demo-friends", text = context.getString(R.string.debug_demo_own_item), daysBefore = 2)
    }

    private companion object {
        const val TRIAL_DAYS_AGO = 200L
        const val TRIAL_M = 3_000.0
        const val TRIAL_SEC = 785.0
        const val HALF_FROM_M = 20_000.0
        const val COURSE_M = 42_200
        const val COURSE_STEP_M = 100
    }
}
