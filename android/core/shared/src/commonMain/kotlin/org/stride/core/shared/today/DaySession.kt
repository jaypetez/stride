package org.stride.core.shared.today

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.model.ActivityStreams
import org.stride.core.model.DailyLoadPoint
import org.stride.core.model.RaceGoal
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.asShown
import org.stride.core.science.vdot.VdotResolution
import org.stride.core.science.wellness.ReadinessV2Input
import org.stride.core.shared.coach.CoachFacts
import org.stride.core.shared.coach.ReadinessFacts
import org.stride.core.shared.coach.planFacts
import org.stride.core.shared.coach.readinessForCoach
import org.stride.core.shared.fuel.FuelHub
import org.stride.core.shared.fuel.FuelHubs
import org.stride.core.shared.fuel.FuelInputs
import org.stride.core.shared.fuel.FuelPage
import org.stride.core.shared.fuel.FuelledRun
import org.stride.core.shared.fuel.RunFuel
import org.stride.core.shared.fuel.RunFuelPage
import org.stride.core.shared.metrics.resolveAthleteProfile
import org.stride.core.shared.metrics.zoneOrNull
import org.stride.core.shared.morning.MorningReport
import org.stride.core.shared.morning.morningReport
import org.stride.core.shared.plan.AdaptInputs
import org.stride.core.shared.plan.AdaptPlan
import org.stride.core.shared.plan.AdaptRows
import org.stride.core.shared.plan.AdaptState
import org.stride.core.shared.plan.AdaptationLog
import org.stride.core.shared.plan.FitnessSource
import org.stride.core.shared.plan.PlanAdapt
import org.stride.core.shared.plan.PlanCalendar
import org.stride.core.shared.plan.PlanDayLog
import org.stride.core.shared.plan.PlanPaces
import org.stride.core.shared.plan.PlanPage
import org.stride.core.shared.plan.PlanSeason
import org.stride.core.shared.plan.PlanWeekModel
import org.stride.core.shared.plan.SafetyChange
import org.stride.core.shared.plan.SessionModel
import org.stride.core.shared.plan.WatchSession
import org.stride.core.shared.plan.WatchWorkouts
import org.stride.core.shared.plan.currentVdot
import org.stride.core.shared.plan.datedIn
import org.stride.core.shared.plan.fair
import org.stride.core.shared.plan.fitnessSource
import org.stride.core.shared.plan.recoverySources
import org.stride.core.shared.plan.sources
import org.stride.core.shared.plan.sportLoads
import org.stride.core.shared.plan.withoutPainWords
import org.stride.core.shared.race.PacingAhead
import org.stride.core.shared.race.PacingPage
import org.stride.core.shared.race.RaceEntries
import org.stride.core.shared.race.RaceHub
import org.stride.core.shared.race.RacePage
import org.stride.core.shared.race.RacePlanInputs
import org.stride.core.shared.race.RaceSession
import org.stride.core.shared.race.RaceState
import org.stride.core.shared.race.RaceWeekAhead
import org.stride.core.shared.race.RaceWeekPage
import org.stride.core.shared.race.raceDate
import org.stride.core.shared.readiness.ReadinessScreenModel
import org.stride.core.shared.session.SessionScreenModel
import org.stride.core.shared.session.SessionScreenState
import org.stride.core.shared.widget.RaceCountdowns
import org.stride.core.shared.widget.TodayWidget
import org.stride.core.shared.widget.TodayWidgets

/**
 * The stored rows today is worked out from, for an app that hands them over at once (iOS). [DaySession] refuses one without
 * [AdaptRows.recovery] and `loads`, with a [now] of another day than [today] or with a zone it does not know.
 */
@Serializable
data class DayRequest(
    /** The [AdaptState] stored with the plan; null without a plan. */
    val stateJson: String? = null,
    val rows: AdaptRows = AdaptRows(),
    /** YYYY-MM-DD in the phone's zone. */
    val today: String,
    /** The current instant in the phone's zone: its first ten characters are read as the day. */
    val now: String,
    val zone: String,
    /** What the runner entered about the plan's race; null when nothing is stored. */
    val racePlan: RacePlanInputs? = null,
    /** The run the runner said did not replace today's session. */
    val stillToDoFor: Long? = null
)

/** The race Today counts down to. */
@Serializable
data class TodayRace(
    /** YYYY-MM-DD. */
    val date: String,
    /** Whole days left; 0 on race day. */
    val daysToGo: Int
)

/**
 * What Today shows around the answer. For the app's own screen only, and empty ([NOTHING]) while training is stopped or today
 * could not be worked out.
 */
@Serializable
data class TodayBeside(
    /** Nothing is stored yet, no run and no plan: the first start. */
    val isEmpty: Boolean,
    val hasPlan: Boolean,
    /** There is a run today already: a suggestion is for the next one. */
    val ranToday: Boolean,
    val lastRun: TodayRunCard?,
    /** The newest day with readings; what was not measured has no tile, never a zero. */
    val body: TodayWellnessSection?,
    /** [body] is today's: last night is in. */
    val bodyIsToday: Boolean,
    /** Null without a race ahead, and when a check-in holds it. */
    val race: TodayRace?,
    /** The race, of the plan or the profile, is today and a check-in holds it: the page says so in place of a countdown. */
    val raceHeldToday: Boolean
) {
    companion object {
        val NOTHING = TodayBeside(
            isEmpty = false,
            hasPlan = false,
            ranToday = false,
            lastRun = null,
            body = null,
            bodyIsToday = false,
            race = null,
            raceHeldToday = false
        )
    }
}

/** What Today shows around [DayPicture.answer]. [profileGoal] is the race of the profile, for a plan without one ahead. */
internal fun DayPicture.beside(profileGoal: RaceGoal?): TodayBeside {
    if (hold.stopped || answer.kind == TodayAnswerKind.HALTED) return TodayBeside.NOTHING
    val screen = todayScreen(data, imperial)
    // A race date that does not read is no reason to stop training: there is nothing to count down to.
    val race = runCatching {
        RaceCountdowns.build(data.today, plan, profileGoal, imperial, halted = false, held = ::raceHeld)
    }.getOrNull()
    return TodayBeside(
        isEmpty = data.isEmpty && plan == null,
        hasPlan = plan != null,
        ranToday = data.ranToday,
        lastRun = screen.lastRun,
        body = screen.wellness,
        bodyIsToday = screen.wellness?.date == data.today,
        race = race?.takeIf { !it.held }?.let { TodayRace(it.raceDate, it.daysToGo) },
        raceHeldToday = race?.let { it.held && it.daysToGo == 0 } == true
    )
}

/** Today for the app's own screens. It says what was answered, which leaves the phone nowhere (ADR 0011). */
@Serializable
data class DayReport(
    val answer: TodayAnswer,
    val week: TodayWeekProgress,
    /** Null when today could not be worked out. */
    val readiness: ReadinessScreenModel?,
    val checkIn: CheckInSummary,
    /** A run today is not matched to the plan: ask whether it replaced the session before offering that. */
    val askIfDone: Boolean,
    /** The race is today and a check-in holds it: nothing may offer it. */
    val noRacing: Boolean,
    /** A check-in holds the plan's race, still to be run, or training is stopped: no countdown, target or splits for it. */
    val raceHeld: Boolean,
    /** The plan's race was run. */
    val raceRun: Boolean,
    val beside: TodayBeside
)

/** [SessionScreenState] as one flat model. */
@Serializable
data class SessionPage(
    val kind: Kind,
    /** Only for [Kind.SESSION]. */
    val model: SessionScreenModel? = null,
    /** Why training is stopped; only for [Kind.HALTED]. */
    val messages: List<String> = emptyList(),
    /** Set when a check-in rules the session out. */
    val reason: String? = null,
    /** [DayPicture.watchWeek] has the workout of these very steps: only then may the page offer to send it. */
    val onWatch: Boolean = false
) {
    @Serializable
    enum class Kind {
        @SerialName("session")
        SESSION,

        @SerialName("halted")
        HALTED,

        @SerialName("none")
        NONE,

        @SerialName("waiting")
        WAITING
    }

    companion object {
        fun of(state: SessionScreenState, week: List<WatchSession>): SessionPage = when (state) {
            is SessionScreenState.Session -> SessionPage(Kind.SESSION, state.model, onWatch = week.any { it.sends(state.model) })
            is SessionScreenState.Halted -> SessionPage(Kind.HALTED, messages = state.messages)
            is SessionScreenState.None -> SessionPage(Kind.NONE, reason = state.reason)
            is SessionScreenState.Waiting -> SessionPage(Kind.WAITING)
        }

        private fun WatchSession.sends(page: SessionScreenModel): Boolean =
            key == page.key && workout == WatchWorkouts.workout(page.session.session)
    }
}

/**
 * Today over [request], the saved [plan] and what is [kept] of the check-ins, put together by the rules Android's screens use
 * ([dayPicture]). Add the streams of [streamIds], then read [picture]. What cannot be read, is half filled or is about two days
 * throws: [DayReader] turns that into a stop.
 *
 * With a [dayLog], what is shown of the plan until today counts nothing against the runner on a day that a check-in or tired readings
 * eased ([fair]). An app that keeps no log gives none.
 */
class DaySession(
    private val request: DayRequest,
    state: AdaptState,
    plan: TrainingPlan?,
    private val kept: CheckInAnswers,
    private val imperial: Boolean,
    private val dayLog: PlanDayLog? = null
) {
    private val today: LocalDate = LocalDate.parse(request.today)
    internal val zone: TimeZone = requireNotNull(zoneOrNull(request.zone)) { "unknown zone" }
    private val nowEpochSec: Long = kotlin.time.Instant.parse(request.now).epochSeconds

    init {
        require(request.now.startsWith(request.today)) { "now is not today" }
        requireNotNull(request.rows.recovery) { "no wellness days" }
        requireNotNull(request.rows.loads) { "no activity loads" }
    }

    /** The day this is about. */
    internal val date: String get() = request.today

    private val rows = request.rows.copy(
        activities = request.rows.activities.sortedWith(compareBy({ it.startEpochSec }, { it.id }))
    )
    private val streams = mutableMapOf<Long, ActivityStreams>()
    private val stored = plan?.datedIn(zone)?.let {
        AdaptPlan(it, state.context ?: PlanGuardrailContext(), state.adaptation, state.safety, state.marathon)
    }
    private val inputs = stored?.let {
        PlanAdapt.inputs(it.plan, rows.sources(it.plan, request.today, zone), request.today, request.now)
    }

    /** Activities whose streams the week's intensity split reads: started in the last 7 days, with streams. */
    val streamIds: List<Long> = rows.activities.filter { it.startEpochSec >= nowEpochSec - TODAY_WEEK_SEC && it.hasStreams }.map { it.id }

    /** The race in the runner's profile. An app leaves it out of its demo: it is not the demo's. */
    internal val profileGoal: RaceGoal? get() = rows.profile.raceGoal

    /** What the adaptation loop has done to the plan. */
    internal val log: AdaptationLog? get() = stored?.log

    /** The saved plan's progress as it is stored, and what was really run of it. */
    internal val done: PlanDone get() = PlanDone(inputs?.progress, inputs?.ran)

    /** What was changed to keep the plan safe as it was built; null when that is not known. */
    internal val safety: List<SafetyChange>? get() = stored?.safety

    /** The plan's resolved VDOT, for the coach's facts. */
    internal val vdot: VdotResolution? get() = inputs?.resolved

    /** What pace colours are judged by; null when nothing is known. */
    internal val currentVdot: Double? by lazy { rows.currentVdot(request.today, zone) }

    private val hold: CheckInHoldState by lazy {
        if (stored == null || inputs == null) kept.state(date) else kept.state(date, stored, inputs, imperial, request.now)
    }
    private val view: Result<TodayAdaptation>? by lazy {
        stored?.let { plan -> inputs?.let { with -> runCatching { viewOf(plan, with, hold) } } }
    }

    fun addStreams(activityStreams: ActivityStreams) {
        streams[activityStreams.activityId] = activityStreams
    }

    /** Everything about today, computed on first use, after the streams are in. */
    val picture: DayPicture by lazy { compute() }

    private fun compute(): DayPicture {
        val day = request.today
        val insights = todayInsights(todayRows(), rows.sportLoads(zone), rows.recoverySources(day))
        val lastRun = rows.activities.lastOrNull { it.sport.isRun }
        return dayPicture(
            DayParts(
                insights = insights.inRecovery(race?.recoveryDay()),
                wellness = rows.recovery.orEmpty().maxByOrNull { it.date },
                lastRun = lastRun?.let { run -> TodayLastRun(run, rows.loads.orEmpty().firstOrNull { it.activityId == run.id }?.load) },
                noActivities = rows.activities.isEmpty(),
                saved = stored?.plan,
                hasPlan = stored != null,
                view = view?.getOrNull(),
                viewFailed = view?.isFailure == true,
                done = PlanDone(shownProgress(), inputs?.ran),
                hold = hold,
                imperial = imperial,
                stillToDoFor = request.stillToDoFor
            )
        )
    }

    private fun viewOf(plan: AdaptPlan, with: AdaptInputs, hold: CheckInHoldState): TodayAdaptation =
        adaptedToday(plan, with, hold.spell(), with.ran, request.today, request.now) { hold.painPhase }

    private fun todayRows() = TodayRows(
        activities = rows.activities,
        loads = rows.loads.orEmpty().associate { it.activityId to it.load },
        dailyLoads = rows.dailyLoads.map { DailyLoadPoint(it.date, it.load, it.ctl, it.atl, it.tsb) },
        restingHr = restingHr(rows.recovery.orEmpty(), today),
        profile = resolveAthleteProfile(rows.profile, rows.activities, today, zone),
        today = today,
        now = request.now,
        zone = zone,
        streams = streams::get
    )

    /** [log] with what this day asks of the runner, to keep in its place; unchanged without a plan. */
    internal fun noted(log: PlanDayLog): PlanDayLog {
        val plan = stored ?: return log
        return kept.noted(log.begunOn(request.today), plan, inputs ?: return log, request.today, request.now)
    }

    /** [log] with today when this day eases, rests or stops it: it may not be noted yet. Unchanged when that is not known. */
    internal fun withToday(log: PlanDayLog): PlanDayLog {
        val eased = runCatching { request.today in noted(log).excused }.getOrDefault(false)
        return if (eased) log.copy(excused = log.excused + request.today) else log
    }

    /** The plan's progress for showing. */
    private fun shownProgress(): PlanProgress? {
        val all = inputs?.progress ?: return null
        val log = dayLog ?: return all
        val now = withToday(log)
        return all.fair(kept.notJudged(now, request.today, rows.activities, zone), now, request.today, stored?.plan)
    }

    /** The goal race of the plan from the same rows; null without a plan or a race in it. */
    private val race: RaceSession? by lazy {
        val with = inputs
        stored?.takeIf { it.plan.raceDate() != null }?.let { plan ->
            with?.let { RaceSession(plan, it, rows, request.racePlan, hold, date, nowEpochSec, zone, imperial) }
        }
    }

    /** Where the runner stands with their goal race, with what they entered for it. */
    internal fun raceHub(entries: RaceEntries): RaceHub =
        race?.hub(entries, picture, view?.getOrNull()) ?: RaceHub.NoRace(hasPlan = stored != null, halted = halted)

    private val halted: Boolean get() = hold.stopped || picture.answer.kind == TodayAnswerKind.HALTED

    /** The Fuel page: for the race before and after it, and the runner's own log without one. */
    internal fun fuelHub(entries: RaceEntries): FuelHub = FuelHubs.build(fuelInputs(entries), recentRuns())

    /** The fuel log on the page of run [activityId]. */
    internal fun runFuel(entries: RaceEntries, activityId: Long): RunFuel = FuelHubs.run(fuelInputs(entries), recentRuns(), activityId)

    private fun fuelInputs(entries: RaceEntries): FuelInputs = race?.fuelInputs(entries, halted) ?: FuelInputs(
        today = date,
        plan = stored?.plan,
        products = entries.products,
        logs = entries.fuelLog,
        hasHealthFlags = entries.hasHealthFlags,
        halted = halted,
        chosenGPerHour = entries.gPerHour
    )

    private fun recentRuns(): List<FuelledRun> = FuelHubs.recentRuns(rows.activities, inputs?.progress, date, zone)

    /** The wellness rows the morning report finds last night's sleep in. */
    internal val wellness get() = rows.recovery.orEmpty()
}

/** Said when the saved plan or the rows could not be read. It names no answer: there may be none. */
const val DAY_UNREADABLE = "Stride could not work out your training for today, so it shows none. Close Stride and open it again."

/**
 * Today for an app that must never show a workout it is not sure of. Whatever cannot be worked out is a stop: a request or a
 * plan that cannot be read, a rule that fails. Nothing here throws, and no text says what was answered except [report].
 *
 * [report], [session], [plan] and [planWeek] are for the app's own screens. Everything else may leave it (a widget, a
 * notification, Siri, a calendar, a watch, a service) and says "rest" or "easy" and never why.
 */
@Suppress("TooManyFunctions") // one per surface
class DayReader(
    private val today: String,
    private val savedPlan: TrainingPlan?,
    private val kept: CheckInAnswers,
    private val imperial: Boolean,
    read: () -> DaySession
) {
    private val session: DaySession? = runCatching(read).getOrNull()?.takeIf { it.date == today }

    val streamIds: List<Long> get() = session?.streamIds.orEmpty()

    fun addStreams(streams: ActivityStreams) {
        session?.addStreams(streams)
    }

    /**
     * Null as well when only today's session is not known, and no check-in says to rest: there is nothing to wait for. When the
     * screen cannot be drawn from it, nothing else is: no surface offers a run on a day the app says it could not work out.
     */
    private val worked: DayPicture? by lazy {
        session?.let { s -> runCatching { s.picture.also { reportOf(it, unread = false) } }.getOrNull() }
            ?.takeIf { it.answer.kind != TodayAnswerKind.WAITING }
    }
    private val stopped: DayPicture by lazy { stoppedDay() }

    /** [work] on today, and on a stopped day when that fails. */
    private fun <T> of(work: (DayPicture) -> T): T = runCatching { work(worked ?: stopped) }.getOrElse { work(stopped) }

    /**
     * A page about the race, for the app's own screen only: [work] on the race with what the runner entered for it, else [stop].
     * A page that cannot be worked out is a stop, as today is: no target, split or serving shows on a day the app is not sure of.
     */
    private fun <T> race(stop: (List<String>) -> T, work: (DaySession, List<String>) -> T): T {
        val day = worked ?: return stop(stopped.answer.messages)
        return runCatching { work(checkNotNull(session), day.answer.messages) }.getOrElse { stop(listOf(DAY_UNREADABLE)) }
    }

    private fun haltedRace(messages: List<String>) = RacePage.halted(messages, hasPlan = savedPlan != null)

    /** The race page. */
    fun racePage(entries: RaceEntries): RacePage =
        race(::haltedRace) { day, messages -> RacePage.of(day.raceHub(entries), messages) }

    /** The race pacing page. */
    fun pacingPage(entries: RaceEntries): PacingPage = race({ PacingPage(RaceState.of(haltedRace(it))) }) { day, messages ->
        val hub = day.raceHub(entries)
        val state = RaceState.of(RacePage.of(hub, messages))
        PacingPage(state, (hub as? RaceHub.Ahead)?.takeIf { state.kind == RacePage.Kind.AHEAD }?.let { PacingAhead.of(it, imperial) })
    }

    /** Race week and race day. */
    fun raceWeek(entries: RaceEntries): RaceWeekPage = race({ RaceWeekPage(RaceState.of(haltedRace(it))) }) { day, messages ->
        val hub = day.raceHub(entries)
        val state = RaceState.of(RacePage.of(hub, messages))
        RaceWeekPage(state, (hub as? RaceHub.Ahead)?.takeIf { state.kind == RacePage.Kind.AHEAD }?.let { RaceWeekAhead.of(it, day.zone) })
    }

    /** The Fuel page. */
    fun fuelPage(entries: RaceEntries): FuelPage = race(FuelPage::halted) { day, messages -> FuelPage.of(day.fuelHub(entries), messages) }

    /** The fuel log on the page of run [activityId]; what was logged stays when nothing else can be worked out. */
    fun runFuel(entries: RaceEntries, activityId: Long): RunFuelPage =
        race({ RunFuelPage(logged = entries.fuelLog.firstOrNull { it.activityId == activityId }) }) { day, _ ->
            RunFuelPage.of(day.runFuel(entries, activityId))
        }

    fun report(): DayReport = of { reportOf(it, unread = worked == null) }

    /**
     * A check-in rests today or stops training, or today could not be worked out, which every page shows as a stop: what is
     * said of a run already done has no advice for the next ones then.
     */
    val resting: Boolean get() = worked?.hold?.rests ?: true

    /** The VDOT a past run's pace colours are judged by, also while training is stopped; null when it is not known. */
    val currentVdot: Double? get() = session?.let { s -> runCatching { s.currentVdot }.getOrNull() }

    private fun reportOf(day: DayPicture, unread: Boolean) = DayReport(
        answer = day.answer,
        week = day.week,
        readiness = day.readiness.takeIf { !unread },
        checkIn = if (unread) summaryUnread() else CheckInSummary.of(day.hold),
        askIfDone = day.askIfDone,
        noRacing = day.answer.noRacing,
        raceHeld = day.plan?.raceDate()?.let { (day.hold.stopped && !day.raceRun) || day.raceHeld(it) } == true,
        raceRun = day.raceRun,
        beside = if (unread) TodayBeside.NOTHING else day.beside(session?.profileGoal)
    )

    /**
     * The app's [log] of the plan's days with this one noted, whenever it was worked out; unchanged when it could not be. For
     * the app to store and nothing else: it shows which days were held (ADR 0011).
     */
    fun noted(log: PlanDayLog): PlanDayLog = runCatching { if (worked == null) log else session?.noted(log) }.getOrNull() ?: log

    /** The page of session [index] on [date]. */
    fun session(date: String, index: Int): SessionPage = of { SessionPage.of(it.session(date, index), it.watchWeek) }

    /** The saved plan as every screen draws it. Never save it: the days a check-in holds are eased in it. Null without a plan. */
    val plan: TrainingPlan? get() = of { it.weekPlan }

    /** One week of [plan] with what was done, the week of today without a [number]; null without a plan or such a week and while training is stopped. */
    fun planWeek(number: Int?): PlanWeekModel? = of { it.planWeek(number) }

    /** The Plan tab's This week view of [plan]; null without one and while training is stopped. */
    fun planPage(): PlanPage? = of { it.planPage(session?.log) }

    /** The Plan tab's Season view of [plan]; null without one and while training is stopped. */
    fun planSeason(): PlanSeason? = of { it.planSeason(session?.safety) }

    /** The Plan tab's Paces view of [plan]; null without one that has paces and while training is stopped. */
    fun planPaces(): PlanPaces? = of { it.planPaces() }

    /** The runner's fitness score today and what it was measured by; null when nothing is known and while training is stopped. */
    fun fitnessSource(): FitnessSource? = of { day -> session?.vdot?.takeIf { day.exported != null }?.fitnessSource(imperial) }

    /** The session with [key] (`<date>.<index>`) of [plan]; null when it has none and while training is stopped. */
    fun planSession(key: String): SessionModel? = of { it.planSession(key) }

    /** The widget's snapshot and the Siri answer. */
    fun widget(): TodayWidget = of { TodayWidgets.build(it.shownData, it.plan, it.progress, imperial) }

    fun morningReport(): MorningReport = of { morningReport(it.shownData, session?.wellness.orEmpty(), imperial) }

    /** The plan as a calendar file, stamped at [now] (an ISO-8601 instant); null without one and while training is stopped. */
    fun ics(timeZone: String?, now: String): String? =
        of { day -> day.exported?.let { PlanCalendar.heldIcs(it, timeZone, now, imperial, day.progress) } }

    /** The plan whose sessions become calendar events; null without one and while training is stopped. */
    fun exportedPlan(): TrainingPlan? = of { it.exported?.plan?.withoutPainWords()?.asShown(it.progress) }

    /** The coming week for the watch; empty without a plan and while training is stopped. */
    fun watchWeek(): List<WatchSession> = of { it.watchWeek }

    /** The coach's facts about the plan; null without one and while training is stopped: then nothing is asked. */
    fun coachPlanFacts(): CoachFacts? = of { day ->
        day.plan?.takeIf { !day.hold.stopped && day.answer.kind != TodayAnswerKind.HALTED }
            ?.let { day.planFacts(it, today, if (imperial) UnitSystem.IMPERIAL else UnitSystem.METRIC, session?.vdot) }
    }

    /** Readiness for the coach, without the runner's own answers; null under any check-in and when it is not worked out. */
    fun coachReadiness(): ReadinessFacts? = of { day -> if (worked == null) null else day.readinessForCoach() }

    private fun summaryUnread(): CheckInSummary =
        (runCatching { CheckInSummary.of(kept.state(today)) }.getOrNull() ?: CheckInSummary.STOPPED).withPlanUnreadable()

    /** A stop with [savedPlan] at rest, or without the plan when even that fails. */
    private fun stoppedDay(): DayPicture =
        runCatching { stoppedDay(savedPlan).also { it.shownPlan } }.getOrElse { stoppedDay(null) }

    private fun stoppedDay(saved: TrainingPlan?): DayPicture {
        val state = runCatching { kept.state(today) }.getOrNull()
        val stops = state != null && state.stopped
        val none = TodayVolume(0.0, 0.0, 0.0, 0)
        val day = dayPicture(
            DayParts(
                insights = TodayInsights(today, null, null, null, null, none, none, null, readinessInput = NO_READINGS.copy(asOf = today)),
                wellness = null,
                lastRun = null,
                noActivities = true,
                saved = saved,
                hasPlan = saved != null,
                view = null,
                viewFailed = true,
                done = PlanDone(null, null),
                hold = if (stops) state else CheckInHoldState(unreadable = true),
                imperial = imperial
            )
        )
        if (stops) return day
        val said = listOf(DAY_UNREADABLE)
        return day.copy(
            data = day.data.copy(plan = day.data.plan?.copy(reasons = said)),
            answer = day.answer.copy(messages = said)
        )
    }

    private companion object {
        val NO_READINGS = ReadinessV2Input("", emptyList(), emptyList())
    }
}
