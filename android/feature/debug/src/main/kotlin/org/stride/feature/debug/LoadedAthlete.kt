package org.stride.feature.debug

import kotlin.random.Random
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import org.stride.core.data.plan.PreviousPlan
import org.stride.core.data.plan.StoredPlan
import org.stride.core.model.Activity
import org.stride.core.model.ActivityRoute
import org.stride.core.model.AthleteProfile
import org.stride.core.model.DailyWellness
import org.stride.core.model.DataSource
import org.stride.core.model.RaceGoal
import org.stride.core.model.SportType
import org.stride.core.science.model.ExperienceLevel
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RepeatStep
import org.stride.core.science.model.SimpleStep
import org.stride.core.science.model.StepIntensity
import org.stride.core.science.model.WellnessDay
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.MatchPlanOptions
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.fitnessSeed
import org.stride.core.science.plan.matchPlan
import org.stride.core.science.plan.planHistoryRuns
import org.stride.core.science.plan.planSessions
import org.stride.core.science.vdot.predictRaceTimeSec
import org.stride.core.science.vdot.thresholdSpeedFromVdot
import org.stride.core.science.vdot.trainingSpeeds
import org.stride.core.shared.demo.DemoActivity
import org.stride.core.shared.demo.DemoDataset
import org.stride.core.shared.metrics.resolveAthleteProfile
import org.stride.core.shared.metrics.toScience
import org.stride.core.shared.plan.AdaptPlan
import org.stride.core.shared.plan.AdaptSources
import org.stride.core.shared.plan.ManualReplan
import org.stride.core.shared.plan.PlanAdapt
import org.stride.core.shared.plan.PlanBuildOutcome
import org.stride.core.shared.plan.PlanBuilder
import org.stride.core.shared.plan.PlanFormRequest

/** Everything one demo scenario shows: the rows, the routes with times, the saved plan and the athlete's profile. */
class LoadedSeason(val data: DemoDataset, val routes: Map<Long, ActivityRoute>, val plan: StoredPlan?, val profile: AthleteProfile)

/**
 * The "Loaded athlete" (debug builds only): about 18 months of a made-up runner training for a marathon, with cross
 * training, races, daily wellness and a saved plan that the real plan builder made and the real adaptation loop changed
 * after five days off sick. The runs of the plan weeks are run from the plan's own sessions, so progress, adherence and
 * paces fit together. The same day and scenario always give the same data. All names of places and races are invented.
 *
 * Separate from `DemoDataGenerator`, the season behind "Try demo", which iOS and the goldens share and must not change.
 */
object LoadedAthlete {
    const val HISTORY_WEEKS = 78
    const val PLAN_WEEKS = 18

    /** Activity ids are this plus ten times the day of the history plus the slot in the day. */
    const val ID_BASE = 9_500_000_000L

    /** Runs older than this are summaries only (races keep their samples, for the personal records). */
    const val DETAILED_DAYS = 26 * 7
    const val GOAL_TIME_SEC = 3.5 * 3600
    const val MARATHON = "Marrowby Marathon"
    const val TUNE_UP = "Quillmere Half Marathon"
    private const val MARATHON_M = 42_195.0
    private const val SEED = 1_812L

    /** Days of the plan: sick from Wednesday to Sunday of week 6, back on the Monday; a tune-up race in week 10. */
    private val SICK_DAYS = 37..41
    private const val BACK_DAY = 42
    private const val TUNE_UP_DAY = 69

    /** VDOT at the start of the history, at the start of the plan and on race day: a 5 km from about 25 to 22 minutes. */
    private const val VDOT_START = 38.5
    private const val VDOT_PLAN = 44.2
    private const val VDOT_RACE = 45.2

    /** Races before the plan, by weeks before its first day. */
    private class BaseRace(val weeksBefore: Int, val name: String, val meters: Double)

    private val BASE_RACES = listOf(
        BaseRace(56, "Brindlecote 5K", 5_000.0),
        BaseRace(47, "Thornavon 10K", 10_000.0),
        BaseRace(36, "Wrenhollow Half Marathon", 21_097.5),
        BaseRace(22, "Brindlecote 5K", 5_000.0),
        BaseRace(7, "Thornavon 10K", 10_000.0)
    )

    /** Whole plan-easy sessions skipped, and sessions cut short, by their order in the plan. */
    private val MISSED_EASY = setOf(3, 14)
    private val CUT_EASY = setOf(8)
    private val CUT_QUALITY = setOf(4)
    private const val CUT_TO = 0.6

    fun season(today: LocalDate, scenario: DemoScenario): LoadedSeason =
        if (scenario == DemoScenario.NEW_USER) newRunner(today) else Builder(today, scenario).build()

    /** Race day for [scenario]: the Sunday six weeks out, or a fixed number of days from [today]. */
    internal fun raceDate(today: LocalDate, scenario: DemoScenario): LocalDate = when (scenario) {
        DemoScenario.RACE_WEEK -> today.plusDays(3)
        DemoScenario.RACE_DAY -> today
        DemoScenario.PLAN_FINISHED -> today.plusDays(-5)
        else -> today.plusDays(42).let { it.plusDays(7 - it.dayOfWeek.isoDayNumber) }
    }

    @Suppress("TooManyFunctions") // one small function per kind of session
    private class Builder(private val today: LocalDate, private val scenario: DemoScenario) {
        private val raceDate = raceDate(today, scenario)

        /** The builder fits whole weeks that end on race day into the weeks from this Monday: always 18. */
        private val planStart = raceDate.plusDays(-(PLAN_WEEKS * 7 - 1)).monday()
        private val start = today.plusDays(-HISTORY_WEEKS * 7).monday()
        private val planDay0 = start.daysUntil(planStart)
        private val lastDone = if (scenario == DemoScenario.JUST_RAN) today else today.plusDays(-1)

        private val activities = ArrayList<DemoActivity>()
        private val routes = LinkedHashMap<Long, ActivityRoute>()
        private val raceDays = setOf(raceDate, planStart.plusDays(TUNE_UP_DAY))
        private val wellness = LoadedWellness(start, today, sickDays(), raceDays, scenario).days()

        private var easySeen = 0
        private var qualitySeen = 0

        fun build(): LoadedSeason {
            base()
            val first = createPlan()
            val plan = first?.let(::followPlan)
            if (scenario == DemoScenario.PLAN_FINISHED) recovery()
            val sorted = activities.sortedBy { it.activity.startEpochSec }
            return LoadedSeason(DemoDataset(sorted, wellness), routes, plan, profile(today))
        }

        private fun sickDays() = SICK_DAYS.map { planStart.plusDays(it) }.toSet()

        // The 60 weeks before the plan.

        private fun base() {
            val weeks = planDay0 / 7
            val raceWeeks = BASE_RACES.associateBy { weeks - it.weeksBefore }
            for (week in 0 until weeks) {
                val build = 0.68 + 0.32 * minOf(1.0, week / 34.0)
                val toPlan = weeks - week
                val volume = when {
                    // An easy month after the autumn half marathon.
                    toPlan in 32..35 -> build * 0.6

                    // Recovery every fourth week, but not right before the plan, which starts from the last month's running.
                    week % 4 == 3 && toPlan > 4 -> build * 0.74

                    else -> build
                }
                baseWeek(week, volume, raceWeeks[week])
            }
        }

        private fun baseWeek(week: Int, volume: Double, race: BaseRace?) {
            val monday = start.plusDays(week * 7)
            val rnd = random(monday, 0)
            fun maybe(day: Int, block: (LocalDate) -> Unit) {
                // The odd missed day.
                if (rnd.nextDouble() >= 0.05) block(monday.plusDays(day))
            }
            maybe(0) { cross(it, Cross.STRENGTH) }
            maybe(1) { easy(it, 9_500.0 * volume, "Easy run") }
            maybe(2) { if (week % 2 == 0) intervals(it) else tempo(it, volume) }
            maybe(3) { easy(it, 7_000.0 * volume, "Recovery run", hrFraction = 0.68, pace = 0.94) }
            maybe(4) { cross(it, if (week % 2 == 0) Cross.SWIM else Cross.YOGA) }
            if (race != null) {
                race(monday.plusDays(6), race.name, race.meters)
                return
            }
            maybe(5) {
                when {
                    week % 6 == 2 -> cross(it, Cross.RIDE)
                    week % 8 == 5 -> cross(it, Cross.HIKE)
                    week % 3 == 1 -> easy(it, 9_000.0 * volume, "Ossmoor trail loop", SportType.TRAIL_RUN, hrFraction = 0.75, pace = 0.9)
                    else -> easy(it, 7_500.0 * volume, "Easy run")
                }
            }
            maybe(6) { longRun(it, (15_000.0 + 1_800.0 * (week % 4)) * volume) }
            if (week % 3 == 0) cross(monday.plusDays(6), Cross.WALK)
        }

        private fun easy(
            date: LocalDate,
            meters: Double,
            name: String,
            sport: SportType = SportType.RUN,
            hrFraction: Double = 0.72,
            pace: Double = 1.0
        ) {
            // Every ninth easy day is on the treadmill.
            val inside = sport == SportType.RUN && start.daysUntil(date) % 9 == 4
            add(
                date,
                if (inside) "Treadmill run" else name,
                if (inside) SportType.TREADMILL_RUN else sport,
                listOf(Segment(speeds(date).easy * pace, hrFraction, meters = meters))
            )
        }

        private fun intervals(date: LocalDate) {
            val s = speeds(date)
            val reps = (1..5).flatMap { listOf(Segment(s.interval, 0.94, meters = 1000.0), Segment(s.easy * 0.75, 0.74, seconds = 150.0)) }
            add(date, "5 × 1 km intervals", SportType.RUN, listOf(warmUp(s.easy)) + reps + coolDown(s.easy))
        }

        private fun tempo(date: LocalDate, volume: Double) {
            val s = speeds(date)
            val block = Segment(s.threshold, 0.885, seconds = 720 * volume + 120)
            val float = Segment(s.easy * 0.8, 0.76, seconds = 120.0)
            add(date, "Tempo run", SportType.RUN, listOf(warmUp(s.easy), block, float, block, coolDown(s.easy)))
        }

        private fun longRun(date: LocalDate, meters: Double) =
            add(date, "Long run", SportType.RUN, listOf(Segment(speeds(date).easy * 0.98, 0.735, meters = meters)), hour = 8)

        private fun warmUp(easy: Double) = Segment(easy, 0.71, seconds = 900.0)

        private fun coolDown(easy: Double) = Segment(easy * 0.95, 0.72, seconds = 600.0)

        /** A race at the day's fitness; a marathon slows a little after 32 km. */
        private fun race(date: LocalDate, name: String, meters: Double) {
            val speed = meters / predictRaceTimeSec(vdotAt(date), meters)
            val hr = when {
                meters > 40_000 -> 0.85
                meters > 20_000 -> 0.89
                else -> 0.93
            }
            val segments = if (meters > 40_000) {
                listOf(Segment(speed * 1.01, hr, meters = 32_000.0), Segment(speed * 0.97, hr + 0.02, meters = meters - 32_000.0))
            } else {
                listOf(Segment(speed, hr, meters = meters))
            }
            add(date, name, SportType.RUN, segments, hour = 9, race = true)
        }

        // The plan and the runs that follow it.

        private fun createPlan(): AdaptPlan? {
            val asOf = planStart.plusDays(-1)
            val runs = activities.map { it.activity.toScience(null, TimeZone.UTC) }
            val outcome = PlanBuilder.buildDaniels(
                request = PlanFormRequest(
                    distance = RaceDistance.MARATHON,
                    raceDate = raceDate.toString(),
                    goalTimeSec = GOAL_TIME_SEC,
                    preferences = PlanPreferences(runDaysPerWeek = 5)
                ),
                profile = scienceProfile(asOf),
                today = asOf,
                ctx = PlanGuardrailContext(experienceLevel = ExperienceLevel.INTERMEDIATE),
                planId = "plan-demo-loaded",
                createdAt = "${asOf}T18:00:00Z",
                seed = fitnessSeed(runs, asOf.toString()),
                runs = planHistoryRuns(runs)
            )
            return (outcome as? PlanBuildOutcome.Built)?.let { AdaptPlan(it.plan, it.context) }
        }

        private fun followPlan(first: AdaptPlan): StoredPlan {
            val back = planStart.plusDays(BACK_DAY)
            runSessions(first, planStart, back.plusDays(-1))
            easy(back, 5_000.0, "Easy run, back after being ill", pace = 0.95)
            val adapted = adapt(first, back)
            runSessions(adapted, back.plusDays(1), lastDone)
            if (scenario == DemoScenario.JUST_RAN && activities.none { it.activity.startEpochSec >= today.at(0, 0) }) {
                easy(today, 8_000.0, "Easy run")
            }
            planCrossTraining()
            return StoredPlan(
                plan = adapted.plan,
                context = adapted.context,
                previous = PreviousPlan(first.plan, first.context).takeIf { adapted !== first },
                adaptation = adapted.log
            )
        }

        /** What the app's own loop does with the plan on the first day back; else what "Re-plan now" does. */
        private fun adapt(plan: AdaptPlan, asOf: LocalDate): AdaptPlan {
            val day = asOf.toString()
            val now = "${day}T12:00:00Z"
            val profile = scienceProfile(asOf)
            val done = activities.map { it.activity.toScience(it.streams, TimeZone.UTC) }
            val sources = AdaptSources(
                profile = profile,
                activities = done,
                progress = matchPlan(plan.plan, done, emptyList(), now, MatchPlanOptions(profile = profile)),
                races = emptyList(),
                wellness = wellness.filter { it.date <= day }.takeLast(PlanAdapt.WELLNESS_LOOKBACK_DAYS)
                    .mapNotNull { w -> w.restingHr?.let { WellnessDay(w.date, it.toDouble()) } },
                dailyLoads = emptyList()
            )
            val inputs = PlanAdapt.inputs(plan.plan, sources, day, now)
            PlanAdapt.decide(plan, inputs, note = null, today = day).next?.let { return it }
            val manual = PlanAdapt.replanNow(plan, inputs, "Five days off sick", day)
            return (manual as? ManualReplan.Replanned)?.next ?: plan
        }

        private fun runSessions(plan: AdaptPlan, from: LocalDate, to: LocalDate) {
            val sick = sickDays()
            for (planned in planSessions(plan.plan)) {
                val date = LocalDate.parse(planned.date)
                if (planned.index > 0 || date < from || date > to || date in sick) continue
                when {
                    planned.session.type == WorkoutType.RACE || date == raceDate -> race(date, MARATHON, MARATHON_M)

                    date == planStart.plusDays(TUNE_UP_DAY) -> race(date, TUNE_UP, 21_097.5)

                    else -> session(date, planned.session)
                }
            }
        }

        private fun session(date: LocalDate, session: WorkoutSuggestion) {
            val easy = session.type == WorkoutType.EASY || session.type == WorkoutType.RECOVERY
            val order = if (easy) ++easySeen else ++qualitySeen
            if (easy && order in MISSED_EASY) return
            val cut = order in if (easy) CUT_EASY else CUT_QUALITY
            // Easy days vary a little from the plan, as real ones do; key sessions are run as written.
            val amount = when {
                cut -> CUT_TO
                easy -> random(date, 9).nextDouble(0.95, 1.06)
                else -> 1.01
            }
            val segments = segments(session, date, amount)
            if (segments.isEmpty()) return
            val inside = easy && order % 6 == 5
            val sport = when {
                inside -> SportType.TREADMILL_RUN
                easy && order % 6 == 2 -> SportType.TRAIL_RUN
                else -> SportType.RUN
            }
            add(date, session.title, sport, segments, hour = if (session.type == WorkoutType.LONG) 8 else 6)
        }

        private fun segments(session: WorkoutSuggestion, date: LocalDate, amount: Double): List<Segment> {
            val steps = session.steps.orEmpty().flatMap { step ->
                when (step) {
                    is SimpleStep -> listOf(step)
                    is RepeatStep -> (1..step.repeat).flatMap { step.steps }
                }
            }
            if (steps.isNotEmpty()) return steps.map { segment(it, date, amount) }
            val speed = session.targetPaceSecPerKm?.takeIf { it > 0 }?.let { 1000 / it } ?: speeds(date).easy
            val meters = session.targetDistanceM
            val seconds = session.targetDurationSec
            return when {
                meters != null && meters > 0 -> listOf(Segment(speed, 0.73, meters = meters * amount))
                seconds != null && seconds > 0 -> listOf(Segment(speed, 0.73, seconds = seconds * amount))
                else -> emptyList()
            }
        }

        private fun segment(step: SimpleStep, date: LocalDate, amount: Double): Segment {
            val s = speeds(date)
            val (speed, hr) = when (step.intensity) {
                StepIntensity.E -> s.easy to 0.725
                StepIntensity.M -> s.marathon to 0.835
                StepIntensity.T -> s.threshold to 0.885
                StepIntensity.I -> s.interval to 0.94
                StepIntensity.R -> s.repetition to 0.93
                StepIntensity.JOG -> s.easy * 0.8 to 0.74
                StepIntensity.WALK -> 1.5 to 0.62
                StepIntensity.REST -> 1.0 to 0.6
            }
            val paced = step.paceRange?.let { 2_000 / (it.fastSecPerKm + it.slowSecPerKm) } ?: speed
            val seconds = step.durationSec
            return if (seconds != null && step.distanceM == null) {
                Segment(paced, hr, seconds = seconds * amount)
            } else {
                Segment(paced, hr, meters = (step.distanceM ?: 0.0) * amount)
            }
        }

        private fun planCrossTraining() {
            val sick = sickDays()
            var day = planStart
            while (day < today && day < raceDate) {
                // Lifting and hiking stop in the last ten days before the race.
                val fresh = day.daysUntil(raceDate) > 10
                if (day !in sick) {
                    val week = planStart.daysUntil(day) / 7
                    when (day.dayOfWeek) {
                        DayOfWeek.TUESDAY -> if (fresh) cross(day, Cross.STRENGTH)
                        DayOfWeek.WEDNESDAY -> if (week % 3 == 1) cross(day, Cross.SWIM)
                        DayOfWeek.FRIDAY -> cross(day, Cross.YOGA)
                        DayOfWeek.SATURDAY -> if (fresh && week % 4 == 2) cross(day, Cross.RIDE)
                        DayOfWeek.SUNDAY -> if (week % 2 == 0) cross(day, Cross.WALK)
                        else -> Unit
                    }
                }
                day = day.plusDays(1)
            }
        }

        /** The five days after the marathon: walking, yoga and one short jog. */
        private fun recovery() {
            cross(raceDate.plusDays(1), Cross.WALK)
            cross(raceDate.plusDays(2), Cross.YOGA)
            cross(raceDate.plusDays(3), Cross.WALK)
            easy(raceDate.plusDays(4), 4_000.0, "Recovery jog", hrFraction = 0.66, pace = 0.88)
        }

        // Shared pieces.

        @Suppress("LongParameterList") // what a run is
        private fun add(
            date: LocalDate,
            name: String,
            sport: SportType,
            segments: List<Segment>,
            hour: Int = 6,
            race: Boolean = false
        ) {
            val day = start.daysUntil(date)
            val rnd = random(date, 1)
            val run = RunSimulator.run(
                RunSpec(
                    id = id(day, slot = 1),
                    name = name,
                    startEpochSec = date.at(hour, rnd.nextInt(5, 40)),
                    sport = sport,
                    race = race,
                    detailed = race || date.daysUntil(today) <= DETAILED_DAYS,
                    routeSeq = day
                ),
                segments,
                rnd
            )
            activities += run.demo
            run.route?.let { routes[run.demo.activity.id] = it }
        }

        private fun cross(date: LocalDate, kind: Cross) {
            activities += kind.activity(id(start.daysUntil(date), slot = 2), date, random(date, 2))
        }

        private fun vdotAt(date: LocalDate): Double {
            val day = start.daysUntil(date)
            return if (day <= planDay0) {
                VDOT_START + (VDOT_PLAN - VDOT_START) * day / planDay0
            } else {
                VDOT_PLAN + (VDOT_RACE - VDOT_PLAN) * planStart.daysUntil(date) / planStart.daysUntil(raceDate)
            }
        }

        private fun speeds(date: LocalDate) = trainingSpeeds(vdotAt(date))

        /** The athlete as of [asOf]: anchors from the last race by then, as the app stores them after a race. */
        private fun profile(asOf: LocalDate): AthleteProfile {
            val race = activities.map { it.activity }.filter { it.isRaceFlagged && it.startEpochSec < asOf.plusDays(1).at(0, 0) }
                .maxByOrNull { it.startEpochSec }
            val vdot = race?.let { vdotAt(start.plusDays(((it.id - ID_BASE) / 10).toInt())) } ?: VDOT_START
            return AthleteProfile(
                name = "Sam Demo",
                birthYear = today.year - 38,
                maxHr = RunSimulator.MAX_HR.toInt(),
                restingHr = 48,
                thresholdHr = 168,
                thresholdPaceSecPerKm = (1000 / thresholdSpeedFromVdot(vdot)).round(1),
                raceGoal = RaceGoal(MARATHON_M, raceDate.toString(), GOAL_TIME_SEC),
                vdot = vdot.round(1),
                anchorsUpdatedAt = race?.let { "${start.plusDays(((it.id - ID_BASE) / 10).toInt())}T12:00:00Z" }
            )
        }

        private fun scienceProfile(asOf: LocalDate) =
            resolveAthleteProfile(profile(asOf), activities.map { it.activity }, asOf, TimeZone.UTC)
                .copy(experienceLevel = ExperienceLevel.INTERMEDIATE)
    }

    /** Six runs in three weeks, ten days of wellness from a new watch, no plan and an almost empty profile. */
    private fun newRunner(today: LocalDate): LoadedSeason {
        val runs = listOf(20 to 3_000.0, 16 to 3_400.0, 13 to 3_200.0, 9 to 4_100.0, 5 to 4_000.0, 2 to 5_050.0)
        val routes = LinkedHashMap<Long, ActivityRoute>()
        val done = runs.map { (daysAgo, meters) ->
            val date = today.plusDays(-daysAgo)
            val rnd = random(date, 1)
            val spec = RunSpec(id(daysAgo, 1), "Easy run", date.at(7, rnd.nextInt(0, 50)), routeSeq = daysAgo)
            val run = RunSimulator.run(spec, listOf(Segment(2.35, 0.78, meters = meters)), rnd)
            run.route?.let { routes[spec.id] = it }
            run.demo
        }
        val walk = today.plusDays(-7)
        val activities = (done + Cross.WALK.activity(id(7, 2), walk, random(walk, 2))).sortedBy { it.activity.startEpochSec }
        val days = LoadedWellness(today.plusDays(-9), today, emptySet(), emptySet(), DemoScenario.NEW_USER).days()
        return LoadedSeason(DemoDataset(activities, days), routes, null, AthleteProfile(name = "Robin Demo", birthYear = today.year - 31))
    }

    private fun id(day: Int, slot: Int) = ID_BASE + day * 10L + slot

    /** Cross training, as summaries: a watch gives these no pace samples worth keeping. */
    private enum class Cross(
        val label: String,
        val sport: SportType,
        val hour: Int,
        val minutes: IntRange,
        val speedMps: Double,
        val avgHr: Double,
        val climbPerKm: Double
    ) {
        STRENGTH("Strength for runners", SportType.STRENGTH, 18, 32..48, 0.0, 104.0, 0.0),
        YOGA("Yoga flow", SportType.OTHER, 19, 25..45, 0.0, 84.0, 0.0),
        SWIM("Pool swim", SportType.SWIM, 18, 35..50, 0.72, 126.0, 0.0),
        RIDE("Saltwick lanes ride", SportType.CYCLE, 14, 70..110, 7.1, 124.0, 9.0),
        HIKE("Ossmoor ridge hike", SportType.HIKE, 10, 150..210, 1.15, 112.0, 34.0),
        WALK("Afternoon walk", SportType.WALK, 16, 35..60, 1.4, 92.0, 4.0)
        ;

        fun activity(id: Long, date: LocalDate, rnd: Random): DemoActivity {
            val seconds = rnd.nextInt(minutes.first * 60, minutes.last * 60).toDouble()
            val hr = (avgHr + rnd.nextDouble(-4.0, 4.0)).round(0)
            val moving = speedMps > 0
            val meters = (speedMps * rnd.nextDouble(0.95, 1.05) * seconds).round(0)
            val activity = Activity(
                id = id,
                name = label,
                sport = sport,
                startEpochSec = date.at(hour, rnd.nextInt(0, 45)),
                timeZone = RunSimulator.ZONE,
                durationSec = seconds,
                movingTimeSec = seconds,
                distanceM = meters,
                elevationGainM = if (climbPerKm > 0) (meters / 1000 * climbPerKm).round(0) else null,
                avgHr = hr,
                maxHr = hr + rnd.nextInt(18, 34),
                avgSpeedMps = if (moving) (meters / seconds).round(3) else null,
                maxSpeedMps = if (moving) (meters / seconds * 1.5).round(3) else null,
                avgCadenceSpm = null,
                calories = (seconds / 60 * (hr - 45) / 11).round(0),
                source = DataSource.DEMO
            )
            return DemoActivity(activity, emptyList(), null)
        }
    }

    /** Each day and purpose has its own random numbers, so one day's change never moves another day's data. */
    internal fun random(date: LocalDate, salt: Int): Random = Random(SEED * 1_000_003 + EPOCH.daysUntil(date) * 31L + salt)

    private val EPOCH = LocalDate(1970, 1, 1)
}

internal fun LocalDate.plusDays(days: Int): LocalDate = if (days < 0) minus(-days, DateTimeUnit.DAY) else plus(days, DateTimeUnit.DAY)

/** The Monday of this date's week. */
internal fun LocalDate.monday(): LocalDate = plusDays(1 - dayOfWeek.isoDayNumber)

/** The instant of a local time on this day where the demo athlete lives. */
internal fun LocalDate.at(hour: Int, minute: Int): Long =
    LocalDateTime(this, LocalTime(hour, minute)).toInstant(TimeZone.of(RunSimulator.ZONE)).epochSeconds
