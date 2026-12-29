package org.stride.core.shared.today

import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.stride.core.model.DailyWellness
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.weekDistanceM
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.DisruptionChange
import org.stride.core.science.plan.GoalRaceOptions
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.goalRaceSession
import org.stride.core.science.plan.planDayDate
import org.stride.core.science.plan.sessionDistanceM
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.VdotTimeTrial
import org.stride.core.science.wellness.SelfReport
import org.stride.core.shared.demo.DemoDataGenerator
import org.stride.core.shared.metrics.PlanProgressRow
import org.stride.core.shared.metrics.SyncRecomputeGolden
import org.stride.core.shared.metrics.localDate
import org.stride.core.shared.plan.AdaptActivityLoad
import org.stride.core.shared.plan.AdaptLoadRow
import org.stride.core.shared.plan.AdaptRows
import org.stride.core.shared.plan.AdaptState
import org.stride.core.shared.plan.AdaptWellnessRow
import org.stride.core.shared.plan.AdaptationKind
import org.stride.core.shared.plan.AdaptationLog
import org.stride.core.shared.plan.AppliedAdaptation
import org.stride.core.shared.plan.MovedRuns
import org.stride.core.shared.plan.PlanModels
import org.stride.core.shared.plan.SafetyChange
import org.stride.core.shared.plan.SafetyReason
import org.stride.core.shared.race.VdotUserInputs
import org.stride.core.shared.widget.widget

/** Every kind of day today-day.json holds, put together from the demo season's rows and made-up answers. */
internal open class DayGoldenCases {
    /** One day, as the golden's `input`. */
    @Serializable
    data class Case(
        val today: String,
        val steps: List<CheckInStep> = emptyList(),
        val plan: Boolean = true,
        /** Today's own readings, in place of the season's. */
        val reading: DailyWellness? = null,
        val selfReports: List<SelfReport> = emptyList(),
        /** The state stored with the plan is damaged. */
        val damagedState: Boolean = false,
        val imperial: Boolean = false,
        /** What was stored with the plan about its changes. */
        val log: AdaptationLog? = null,
        /** What was changed to keep the plan safe as it was built. */
        val safety: List<SafetyChange>? = null,
        /** The runner's own time trials. */
        val trials: List<VdotTimeTrial> = emptyList(),
        /** The plan's race has no goal time: its pace is the one the runner's fitness predicts. */
        val predictedRace: Boolean = false,
        /** What is stored of the plan's progress beside the season's. */
        val entries: List<PlanProgressRow> = emptyList()
    )

    val json = Json {
        explicitNulls = false
        encodeDefaults = true
    }
    val plan: TrainingPlan = SyncRecomputeGolden.plan

    /** The same plan for a race without a goal time. */
    val predictedPlan: TrainingPlan = plan.copy(
        goal = plan.goal.copy(goalTimeSec = null),
        weeks = plan.weeks.map { w -> w.copy(days = w.days.map { d -> d.copy(sessions = d.sessions.map(::predicted)) }) }
    )

    fun predicted(s: WorkoutSuggestion): WorkoutSuggestion {
        if (s.type != WorkoutType.RACE) return s
        return goalRaceSession(GoalRaceOptions(assertNotNull(s.targetDistanceM), vdot = assertNotNull(s.vdot), date = s.date))
    }

    fun planOf(c: Case) = if (c.predictedRace) predictedPlan else plan
    val golden = DayGoldenOutput(json)
    val stateJson = json.encodeToString(AdaptState.serializer(), AdaptState())

    val rows: AdaptRows = seasonRows(until = DAY)

    /** What a sync of the demo season stores, without the runs and loads of [until] and later. */
    fun seasonRows(until: String = "9999"): AdaptRows {
        val season = DemoDataGenerator.generate(LocalDate.parse(DAY))
        val tables = SyncRecomputeGolden.compute()
        val before = season.activities.map { it.activity }.filter { it.localDate(TimeZone.UTC).toString() < until }
        val ids = before.map { it.id }.toSet()
        return AdaptRows(
            activities = before,
            profile = TodayGolden.request().profile,
            entries = tables.progress.filter { it.date < until },
            races = tables.races.filter { it.activityId in ids },
            wellness = season.wellness.mapNotNull { w -> w.restingHr?.let { AdaptWellnessRow(w.date, it) } },
            dailyLoads = tables.dailyLoads.filter { it.date < until }.map { AdaptLoadRow(it.date, it.load, it.ctl, it.atl, it.tsb) },
            recovery = season.wellness,
            loads = tables.metrics.filter { it.activityId in ids }.map { AdaptActivityLoad(it.activityId, it.load, it.loadMethod) }
        )
    }

    fun day(n: Int) = DateKeys.addDays(DAY, n)

    fun ill(symptom: IllnessKind, n: Int = 0) = CheckInStep(day(n), CheckInStep.Act.ILLNESS, symptom = symptom)

    fun sore(severity: PainSeverity, note: String? = null) =
        CheckInStep(DAY, CheckInStep.Act.PAIN, report = PainReport(PainArea.KNEE, severity, changesStride = false, note = note))

    val tired = DailyWellness(DAY, restingHr = 66, hrvLastNightMs = 25.0, sleepSec = 14_400)
    val great = listOf(SelfReport(DAY, energy = 5, soreness = 1, stress = 1))
    val raceDay = assertNotNull(plan.goal.date)

    fun log(changedOn: String) = AdaptationLog(
        lastChange = AppliedAdaptation(
            key = "gap",
            kind = AdaptationKind.GAP,
            date = changedOn,
            revision = 3,
            reasons = listOf("You missed 6 days up to $changedOn, so VDOT stays at 45 (DRF4 ch. 9)."),
            changes = listOf(DisruptionChange(changedOn, "Threshold run", "Easy run", "Easy days first."))
        ),
        pending = listOf("A raise waits (deferral 1 of 2)."),
        moved = MovedRuns(listOf(day(-1), day(2))),
        history = listOf(AppliedAdaptation("raise", AdaptationKind.CHECKPOINT_RAISE, day(-40), 2, listOf("A race proved VDOT 45.")))
    )

    /** A run and a week as the plan still has them, and a run that is not in it any more. */
    fun safety(): List<SafetyChange> {
        val week = plan.weeks.first { w -> w.days.any { planDayDate(plan, w, it) > DAY } }
        val long = week.days.maxBy { d -> d.sessions.sumOf(::sessionDistanceM) }
        val metres = long.sessions.sumOf(::sessionDistanceM)
        val title = long.sessions.joinToString(" and ") { PlanModels.titleOf(it) }
        val run = SafetyChange(
            weekNumber = week.weekNumber,
            date = planDayDate(plan, week, long),
            reasons = listOf(SafetyReason.LONG_JUMP, SafetyReason.WEEK_SHARE),
            beforeTitle = title,
            afterTitle = title,
            beforeM = metres + 2_000,
            afterM = metres,
            moved = true
        )
        val next = plan.weeks.first { it.weekNumber > week.weekNumber }
        val whole = weekDistanceM(next.days)
        val all = SafetyChange(next.weekNumber, reasons = listOf(SafetyReason.BUILD_UP), beforeM = whole + 5_000, afterM = whole)
        return listOf(run, all, run.copy(afterM = metres - 1_000))
    }

    /** Session [index] of [date] with [status], and no run of its own: the runner said so, unless [overridden] is false. */
    fun entry(status: String, date: String = DAY, index: Int = 0, overridden: Boolean = true) =
        PlanProgressRow(plan.id, "$date.$index", date, index, status, overridden = overridden)

    val cases: Map<String, Case> = mapOf(
        "a normal day" to Case(DAY),
        "a normal day in miles" to Case(DAY, imperial = true),
        "a hard day eased by the readings" to Case(DAY, reading = tired),
        "a hard day eased by the readings, and the runner feels great" to Case(DAY, reading = tired, selfReports = great),
        "a rest day of the plan" to Case(day(2)),
        "a session the runner marked done" to Case(DAY, entries = listOf(entry("completed"))),
        "a fever" to Case(DAY, listOf(ill(IllnessKind.SYSTEMIC))),
        "a fever, and the runner feels great" to Case(DAY, listOf(ill(IllnessKind.SYSTEMIC)), selfReports = great),
        "easy days after a fever" to Case(day(2), listOf(ill(IllnessKind.SYSTEMIC))),
        "a head cold" to Case(DAY, listOf(ill(IllnessKind.ABOVE_NECK))),
        "mild pain" to Case(DAY, listOf(sore(PainSeverity.MILD))),
        "severe pain" to Case(DAY, listOf(sore(PainSeverity.SEVERE))),
        "mild pain and tired" to Case(DAY, listOf(sore(PainSeverity.MILD)), reading = tired),
        "a head cold and pain" to Case(DAY, listOf(ill(IllnessKind.ABOVE_NECK), sore(PainSeverity.MODERATE))),
        "a cardiac sign" to Case(DAY, listOf(ill(IllnessKind.CARDIAC))),
        "the day after a cardiac sign" to Case(day(1), listOf(ill(IllnessKind.CARDIAC))),
        "a warning sign in a pain note" to Case(day(1), listOf(sore(PainSeverity.MILD, "severe pain at night"))),
        "an answer that cannot be read" to Case(DAY, listOf(CheckInStep(DAY, CheckInStep.Act.DAMAGED, stored = "not a check-in"))),
        "a plan state that cannot be read" to Case(DAY, damagedState = true),
        "a plan state that cannot be read, after a fever" to Case(DAY, listOf(ill(IllnessKind.SYSTEMIC)), damagedState = true),
        "race day" to Case(raceDay),
        "race day at the predicted pace" to Case(raceDay, predictedRace = true),
        "race day with a head cold" to Case(raceDay, listOf(ill(IllnessKind.ABOVE_NECK).copy(today = raceDay))),
        "a plan that was just changed" to Case(DAY, log = log(changedOn = day(-1))),
        "a plan that was changed three weeks ago" to Case(DAY, log = log(changedOn = day(-21))),
        "a plan that was changed to keep it safe" to Case(DAY, safety = safety()),
        "a plan that needed no change to be safe" to Case(DAY, safety = emptyList()),
        "a time trial last week" to Case(DAY, trials = trials),
        "a time trial last week, in miles, with a cardiac sign" to
            Case(DAY, listOf(ill(IllnessKind.CARDIAC)), trials = trials, imperial = true),
        "no plan" to Case(DAY, plan = false),
        "no plan, with a fever" to Case(DAY, listOf(ill(IllnessKind.SYSTEMIC)), plan = false),
        "no plan, with mild pain" to Case(DAY, listOf(sore(PainSeverity.MILD)), plan = false),
        "no plan, with a cardiac sign" to Case(DAY, listOf(ill(IllnessKind.CARDIAC)), plan = false)
    )

    val trials: List<VdotTimeTrial> get() = listOf(VdotTimeTrial("tt", day(-7), 5_000.0, 1_140.0))

    fun kept(steps: List<CheckInStep>): CheckInAnswers = steps.fold(CheckInAnswers()) { was, s ->
        when (s.act) {
            CheckInStep.Act.ILLNESS -> was.ill(assertNotNull(s.symptom), s.today, at = 0)
            CheckInStep.Act.PAIN -> was.sore(assertNotNull(s.report), s.today)
            else -> CheckInAnswers.read(assertNotNull(s.stored))
        }
    }

    fun rowsOf(c: Case): AdaptRows {
        val rows = rows.copy(vdotInputs = VdotUserInputs(c.trials), entries = rows.entries + c.entries)
        val reading = c.reading ?: return rows.copy(selfReports = c.selfReports)
        return rows.copy(
            recovery = rows.recovery.orEmpty().filter { it.date != reading.date } + reading,
            wellness = rows.wellness.filter { it.date != reading.date } + AdaptWellnessRow(reading.date, assertNotNull(reading.restingHr)),
            selfReports = c.selfReports
        )
    }

    /** Today after a sync of the whole demo season, today's run too: what an app with these rows in its database shows. */
    fun seasonReport(imperial: Boolean): DayReport {
        val streams = DemoDataGenerator.generate(LocalDate.parse(DAY)).activities
            .mapNotNull { it.streams?.let(SyncRecomputeGolden::float32) }.associateBy { it.activityId }
        val request = DayRequest(stateJson, seasonRows(), DAY, SyncRecomputeGolden.NOW, SyncRecomputeGolden.ZONE)
        val day = DayReader(DAY, plan, CheckInAnswers(), imperial) {
            DaySession(request, AdaptState(), plan, CheckInAnswers(), imperial)
        }
        for (id in day.streamIds) streams[id]?.let(day::addStreams)
        return day.report()
    }

    /** Through the texts, as an app that was closed in between does. */
    fun read(c: Case, saved: TrainingPlan? = planOf(c).takeIf { c.plan }): DayReader {
        val answers = CheckInAnswers.read(kept(c.steps).stored)
        return DayReader(c.today, saved, answers, c.imperial) {
            if (c.damagedState) error("knee pain")
            val state = json.decodeFromString(AdaptState.serializer(), stateJson).copy(adaptation = c.log, safety = c.safety)
            DaySession(DayRequest(stateJson, rowsOf(c), c.today, "${c.today}T07:00:00Z", "UTC"), state, saved, answers, c.imperial)
        }
    }

    /** No plan ahead, no workout and no advice anywhere. */
    fun assertStopped(day: DayReader, at: String, today: String = DAY) {
        assertNull(day.planWeek(null), at)
        assertNull(day.planSession("$DAY.0"), at)
        assertNull(day.ics("UTC", NOW), at)
        assertNull(day.exportedPlan(), at)
        assertTrue(day.watchWeek().isEmpty(), at)
        assertNull(day.coachPlanFacts(), at)
        assertNull(day.coachReadiness(), at)
        assertTrue(day.resting, at)
        assertTrue(day.widget().sessions.isEmpty(), at)
        val ahead = day.plan?.let(golden::sessions).orEmpty().filterKeys { it > today }.values.flatten()
        assertTrue(ahead.all { it.type == WorkoutType.REST || (it.type == WorkoutType.RACE && it.targetDurationSec == null) }, at)
    }

    companion object {
        /** The demo season's last day. */
        const val DAY = SyncRecomputeGolden.TODAY
        const val NOW = "${DAY}T07:00:00Z"
        const val SECONDS_PER_DAY = 86_400L
    }
}
