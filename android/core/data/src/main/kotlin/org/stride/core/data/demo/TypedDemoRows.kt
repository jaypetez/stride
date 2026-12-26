package org.stride.core.data.demo

import java.time.LocalDate
import javax.inject.Inject
import org.stride.core.database.entity.ActivityEntity
import org.stride.core.database.entity.FuelLogEntity
import org.stride.core.database.entity.FuelProductEntity
import org.stride.core.database.entity.FuelSettingsEntity
import org.stride.core.database.entity.RunFeelEntity
import org.stride.core.database.entity.RunShoeEntity
import org.stride.core.database.entity.SelfReportEntity
import org.stride.core.database.entity.ShoeDefaultEntity
import org.stride.core.database.entity.ShoeEntity
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.planSessions
import org.stride.core.science.shoes.DEFAULT_SHOE_RETIRE_KM

/** The debug scenario of someone who has just started: nothing typed in yet. */
internal const val NEW_USER_SCENARIO = "new-user"

private const val SEC_PER_MIN = 60.0
private const val MIN_PER_HOUR = 60.0

/** The demo's outdoor runs, oldest first. */
private suspend fun DemoTarget.runs(): List<ActivityEntity> =
    db.activityDao().allChronological().filter { it.sport == "RUN" || it.sport == "TRAIL_RUN" }

/** Three products and a practice log of the long runs, building towards the race rate. */
class FuelDemoRows @Inject constructor() : DemoRows {
    override suspend fun load(target: DemoTarget) {
        if (target.scenario == NEW_USER_SCENARIO) return
        val dao = target.db.fuelDao()
        val added = "${target.today.minusWeeks(LOG_WEEKS)}T08:00:00Z"
        listOf("Berry gel" to 25.0, "Citrus drink mix, one bottle" to 40.0, "Oat bar" to 30.0).forEachIndexed { i, (name, carbs) ->
            dao.upsertProduct(FuelProductEntity("demo-product-$i", name, carbs, added))
        }
        dao.upsertSettings(FuelSettingsEntity(goalGPerHour = GOAL_G_PER_HOUR))
        val from = target.today.minusWeeks(LOG_WEEKS).toString()
        val long = target.runs().filter { it.localDate >= from && it.durationSec >= LONG_RUN_MIN * SEC_PER_MIN }
        long.forEachIndexed { i, run ->
            val hours = run.durationSec / SEC_PER_MIN / MIN_PER_HOUR
            val planned = (minOf(FIRST_G_PER_HOUR + i * STEP_G_PER_HOUR, GOAL_G_PER_HOUR) * hours / GRAMS).toInt() * GRAMS
            val upset = i == long.size / 2
            dao.upsertLog(
                FuelLogEntity(
                    id = "demo-fuel-${run.id}",
                    date = run.localDate,
                    durationMin = run.durationSec / SEC_PER_MIN,
                    plannedG = planned,
                    takenG = if (upset) planned - GRAMS else planned,
                    comfort = if (upset) "mild" else "good",
                    note = "Took the last one on a climb".takeIf { upset },
                    activityId = run.id,
                    sessionKey = null,
                    sweatLossMlPerHour = null
                )
            )
        }
    }

    private companion object {
        const val LOG_WEEKS = 10L
        const val LONG_RUN_MIN = 80
        const val FIRST_G_PER_HOUR = 30.0
        const val STEP_G_PER_HOUR = 5.0
        const val GOAL_G_PER_HOUR = 60.0
        const val GRAMS = 5.0
    }
}

/** Three weeks of morning answers that follow the night's sleep and the day before. A debug scenario answers today too. */
class SelfReportDemoRows @Inject constructor() : DemoRows {
    override suspend fun load(target: DemoTarget) {
        if (target.scenario == NEW_USER_SCENARIO) return
        val last = if (target.scenario == null) target.today.minusDays(1) else target.today
        val from = target.today.minusDays(DAYS)
        val sleep = target.db.wellnessDao().all().associate { it.date to it.sleepScore }
        val longDays = target.runs().filter { it.durationSec >= LONG_RUN_MIN * SEC_PER_MIN }.map { LocalDate.parse(it.localDate) }.toSet()
        generateSequence(from) { it.plusDays(1) }.takeWhile { it <= last }.forEach { day ->
            val score = sleep[day.toString()] ?: GOOD_NIGHT
            target.db.selfReportDao().upsert(
                SelfReportEntity(
                    date = day.toString(),
                    energy = if (score >= GOOD_NIGHT) {
                        4
                    } else if (score >= FAIR_NIGHT) {
                        3
                    } else {
                        2
                    },
                    soreness = if (day.minusDays(1) in longDays) 3 else 2,
                    stress = if (score >= FAIR_NIGHT) 2 else 3,
                    recordedAt = "${day}T07:00:00Z"
                )
            )
        }
    }

    private companion object {
        const val DAYS = 21L
        const val LONG_RUN_MIN = 80
        const val GOOD_NIGHT = 75
        const val FAIR_NIGHT = 55
    }
}

/** How the runs of the last three months felt, with a few notes. A run from today has no answer yet. */
class RunFeelDemoRows @Inject constructor() : DemoRows {
    override suspend fun load(target: DemoTarget) {
        if (target.scenario == NEW_USER_SCENARIO) return
        val from = target.today.minusWeeks(WEEKS).toString()
        val planned = target.plan?.let(::planSessions).orEmpty().filter { it.index == 0 }.associate { it.date to it.session }
        target.runs().filter { it.localDate >= from && it.localDate < target.today.toString() }.forEachIndexed { i, run ->
            val type = typeOf(run, planned[run.localDate])
            val long = type == WorkoutType.LONG
            val effort = LOWEST_EFFORT.getValue(type) + i % 3
            val note = when {
                run.isRaceFlagged -> "Started calm and held on at the end."
                long && i % 2 == 0 -> "Legs felt good until the last part."
                type == WorkoutType.EASY && i % 7 == 3 -> "Windy, kept it relaxed."
                else -> null
            }
            target.db.runFeelDao().upsert(RunFeelEntity(run.id, effort, note, "${run.localDate}T19:00:00Z"))
        }
    }

    /** What kind of session [run] was: the plan's own word for it, else what the demo calls the run. */
    private fun typeOf(run: ActivityEntity, planned: WorkoutSuggestion?): WorkoutType = when {
        run.isRaceFlagged -> WorkoutType.RACE
        planned?.title == run.name && planned.type in LOWEST_EFFORT -> planned.type
        "intervals" in run.name -> WorkoutType.INTERVAL
        run.name.startsWith("Tempo") -> WorkoutType.TEMPO
        run.name.startsWith("Long") || run.durationSec >= LONG_RUN_MIN * SEC_PER_MIN -> WorkoutType.LONG
        else -> WorkoutType.EASY
    }

    private companion object {
        const val WEEKS = 13L
        const val LONG_RUN_MIN = 80

        /** The lowest effort (of 10) each kind of session gets; the answers vary over this and the two above it. */
        val LOWEST_EFFORT = mapOf(
            WorkoutType.EASY to 2,
            WorkoutType.RECOVERY to 2,
            WorkoutType.LONG to 4,
            WorkoutType.TEMPO to 6,
            WorkoutType.THRESHOLD to 6,
            WorkoutType.INTERVAL to 7,
            WorkoutType.REPETITION to 7,
            WorkoutType.RACE to 8
        )
    }
}

/**
 * Three pairs with their runs: the default one, close to its limit, one for long runs and one for races and fast sessions.
 * The older runs of a long season are in no shoe.
 */
class ShoeDemoRows @Inject constructor() : DemoRows {
    override suspend fun load(target: DemoTarget) {
        if (target.scenario == NEW_USER_SCENARIO) return
        val dao = target.db.shoeDao()
        // Treadmill runs too: they count for the default pair.
        val runs = target.db.activityDao().allChronological().filter { "RUN" in it.sport }.reversed()
        val fast = runs.filter { it.isRaceFlagged || it.name.startsWith("Tempo") || "intervals" in it.name }.take(FAST_RUNS)
        val long = (runs - fast.toSet()).filter { it.durationSec >= LONG_RUN_MIN * SEC_PER_MIN }.take(LONG_RUNS)
        val rest = runs - fast.toSet() - long.toSet()
        var km = 0.0
        // Newest first, for as long as they fit in what the default pair has run.
        val daily = rest.takeWhile { run ->
            km += run.distanceM / M_PER_KM
            km <= DAILY_KM
        }
        val oldest = daily.lastOrNull() ?: return
        val dailyKm = daily.sumOf { it.distanceM } / M_PER_KM
        listOf(
            ShoeEntity(DAILY, "Blue everyday pair", (DAILY_KM - dailyKm).toInt().toDouble(), DAILY_LIMIT_KM, false, null, added(oldest, 0)),
            ShoeEntity(LONG, "Soft long-run pair", 0.0, DEFAULT_SHOE_RETIRE_KM, false, null, added(oldest, 1)),
            ShoeEntity(RACE, "Light race pair", 0.0, RACE_LIMIT_KM, true, null, added(oldest, 2))
        ).forEach { dao.upsertShoe(it) }
        dao.upsertDefaults(listOf(ShoeDefaultEntity(oldest.startEpochSec, DAILY)))
        dao.upsertPicks(long.map { RunShoeEntity(it.id, LONG) } + fast.map { RunShoeEntity(it.id, RACE) })
    }

    private fun added(first: ActivityEntity, second: Int) = "${first.localDate}T06:00:0${second}Z"

    private companion object {
        const val DAILY = "demo-shoe-daily"
        const val LONG = "demo-shoe-long"
        const val RACE = "demo-shoe-race"
        const val DAILY_KM = 655.0
        const val DAILY_LIMIT_KM = 700.0
        const val RACE_LIMIT_KM = 400.0
        const val LONG_RUN_MIN = 80
        const val LONG_RUNS = 12
        const val FAST_RUNS = 12
        const val M_PER_KM = 1000.0
    }
}
