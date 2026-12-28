package org.stride.engine

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.jsonPrimitive
import org.stride.core.science.model.GuardrailViolation
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanValidation
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.Units
import org.stride.core.science.model.WorkoutStep
import org.stride.core.science.plan.CapStatus
import org.stride.core.science.plan.FitnessSeed
import org.stride.core.science.plan.GlyphOptions
import org.stride.core.science.plan.GlyphSegment
import org.stride.core.science.plan.GlyphZone
import org.stride.core.science.plan.LongVsCap
import org.stride.core.science.plan.PaceLadder
import org.stride.core.science.plan.PaceLane
import org.stride.core.science.plan.QualityLetter
import org.stride.core.science.plan.SeasonStrip
import org.stride.core.science.plan.StripProgressEntry
import org.stride.core.science.plan.VisualZone
import org.stride.core.science.plan.WeekIntensityVsCaps
import org.stride.core.science.plan.WorkoutGlyph
import org.stride.core.science.plan.ZoneVsCap
import org.stride.core.shared.metrics.zoneOrNull
import org.stride.core.shared.plan.AdaptState
import org.stride.core.shared.plan.PlanActivityRow
import org.stride.core.shared.plan.PlanBuildContext
import org.stride.core.shared.plan.PlanBuildOutcome
import org.stride.core.shared.plan.PlanBuilder
import org.stride.core.shared.plan.PlanForm
import org.stride.core.shared.plan.PlanFormRequest
import org.stride.core.shared.plan.PlanView
import org.stride.core.shared.plan.PlanViews
import org.stride.core.shared.plan.longerLongRunsOnly
import org.stride.core.shared.today.CheckInAnswers

/** The plan form's dates and limits as of a day (YYYY-MM-DD keys). */
class EnginePlanFormDefaults(
    val planStartDate: String,
    val earliestRaceDate: String,
    val defaultRaceDate: String,
    val minRunDays: Int,
    val maxRunDays: Int,
    val minBuildWeeks: Int,
    val maxBuildWeeks: Int,
    val defaultBuildWeeks: Int
)

/**
 * What [PlanBridge.buildFormPlan] made of a request: [outcome] is "built" (with [plan], [validation] and [repairs]),
 * "invalid" (the request is unusable: [message]) or "failed" (no plan passed the guardrails: [message] has the reasons known, one a line).
 */
class EngineFormPlanBuild(
    val outcome: String,
    val plan: TrainingPlan?,
    val validation: PlanValidation?,
    val repairs: List<GuardrailViolation>,
    val message: String?,
    /** The [AdaptState] to store with a built plan: the guardrail context it passed (IOS-047) and what was changed to pass. */
    val stateJson: String? = null,
    /** Runs or weeks of the built plan were changed to keep it safe: its [AdaptState] lists them. */
    val changed: Boolean = false
)

/** The build form's summary of recent running: weekly hours ("3.5") and the longest run in minutes ("95"). */
class EngineSeedText(val weeklyHours: String, val longestRunMin: String)

/**
 * The plan builder and the "Lanes and splits" plan view for the iOS app (IOS-046), next to [EngineBridge] and under
 * the same rules: it only forwards to the shared engine (core:shared's [PlanBuilder] and [PlanViews], core:science's
 * plan visuals) and maps types; every entry point that can fail is `@Throws(Throwable::class)`.
 */
@Suppress("TooManyFunctions") // one entry point per engine call, by design
object PlanBridge {
    // ---- The builder form ----------------------------------------------------------------------------------------

    /** The form's dates and limits as of [today]. */
    @Throws(Throwable::class)
    fun formDefaults(today: String): EnginePlanFormDefaults {
        val day = LocalDate.parse(today)
        return EnginePlanFormDefaults(
            planStartDate = PlanBuilder.planStartDate(day).toString(),
            earliestRaceDate = PlanBuilder.earliestRaceDate(day).toString(),
            defaultRaceDate = PlanBuilder.defaultRaceDate(day).toString(),
            minRunDays = PlanBuilder.MIN_RUN_DAYS,
            maxRunDays = PlanBuilder.MAX_RUN_DAYS,
            minBuildWeeks = org.stride.core.science.plan.BUILD_MIN_WEEKS,
            maxBuildWeeks = org.stride.core.science.plan.BUILD_MAX_WEEKS,
            defaultBuildWeeks = PlanBuilder.DEFAULT_BUILD_WEEKS
        )
    }

    /** "1:45:00" / "45:30" / "45" to seconds, or null. */
    fun parseGoalTime(text: String): Double? = PlanBuilder.parseGoalTime(text)

    /** Seconds as "1:45:00". */
    fun formatGoalTime(seconds: Double): String = PlanBuilder.formatGoalTime(seconds)

    /** A custom race distance typed in km (mi when [imperial]) as metres, or null outside 1..100 km. */
    fun parseCustomDistance(text: String, imperial: Boolean): Double? = PlanBuilder.parseCustomDistance(text, imperial)

    /** Metres as the custom-distance field shows them. */
    fun formatCustomDistance(metres: Double, imperial: Boolean): String = PlanBuilder.formatCustomDistance(metres, imperial)

    /** The standard race (wire name) closest to [metres], or null. */
    fun raceDistanceFor(metres: Double): String? = PlanBuilder.raceDistanceFor(metres)?.wire

    /** A plan's createdAt for a whole-second instant, on the runner's day in [zone] (IANA or offset; UTC when unknown). */
    fun createdAt(epochSec: Long, zone: String): String = PlanBuilder.createdAt(epochSec, zoneOrNull(zone) ?: TimeZone.UTC)

    /** A plan's id for a whole-second instant. */
    fun planId(epochSec: Long): String = PlanBuilder.planId(epochSec)

    /** The recent running a plan starts from; [rowsJson] is a list of PlanActivityRow. Null with under 3 runs. */
    @Throws(Throwable::class)
    fun fitnessSeed(rowsJson: String, today: String): FitnessSeed? =
        PlanBuilder.fitnessSeed(decode(ListSerializer(PlanActivityRow.serializer()), rowsJson), today)

    /** A seed's numbers as the build form prints them. */
    fun seedText(seed: FitnessSeed): EngineSeedText = PlanBuilder.seedText(seed).let { (h, m) -> EngineSeedText(h, m) }

    /**
     * Builds a Daniels plan for the form; [requestJson] is a PlanFormRequest, [contextJson] a PlanBuildContext. The days a
     * [kept] check-ins hold are eased, and get no more than [before], the plan it replaces, had on them. Longer long runs wait
     * for what they, [before], its [beforeState] (an AdaptState) and its [progress] know of a break, an illness or pain (#1219).
     * Without a plan to replace, [deleted] is the one deleted last, or what [longerLongRunsOnly] kept of it, with its state and
     * progress: only longer long runs wait for it, and no day is eased for it. Of the
     * [log] of the plans' days (a PlanDayLog) they wait for the last break.
     */
    @Suppress("LongParameterList") // the form, the history and the plan it replaces, passed explicitly
    @Throws(Throwable::class)
    fun buildFormPlan(
        requestJson: String,
        contextJson: String,
        kept: EngineKeptCheckIns,
        before: TrainingPlan?,
        beforeState: String?,
        progress: PlanProgress?,
        deleted: TrainingPlan?,
        log: String?
    ): EngineFormPlanBuild {
        val form = PlanForm(
            decode(PlanFormRequest.serializer(), requestJson),
            decode(PlanBuildContext.serializer(), contextJson),
            CheckInAnswers.read(kept.stored),
            before,
            beforeState,
            progress,
            deleted,
            PlanEditBridge.read(log)
        )
        return when (val o = form.build()) {
            is PlanBuildOutcome.Built -> EngineFormPlanBuild(
                "built",
                o.plan,
                o.validation,
                o.repairs,
                null,
                wireJson.encodeToString(
                    AdaptState.serializer(),
                    AdaptState(context = o.context, safety = o.safety, marathon = o.marathon)
                ),
                o.safety.isNotEmpty()
            )

            is PlanBuildOutcome.Invalid -> EngineFormPlanBuild("invalid", null, null, emptyList(), o.message)

            is PlanBuildOutcome.Failed -> EngineFormPlanBuild("failed", null, null, emptyList(), o.reasons.joinToString("\n"))
        }
    }

    /** What to keep of a [plan] that is deleted, for the one built next: the weeks of its longer long runs; null without any. */
    fun longerLongRunsOnly(plan: TrainingPlan): TrainingPlan? = plan.longerLongRunsOnly()

    // ---- The plan view ---------------------------------------------------------------------------------------------

    /** The whole plan screen as of [today]; [progress] fills the strip's completed distance and the session status. */
    @Throws(Throwable::class)
    fun planView(plan: TrainingPlan, today: String, imperial: Boolean, progress: PlanProgress?): PlanView =
        PlanViews.build(plan, today, imperial, progress)

    // ---- core:science plan visuals (PLAN-040/050), for plan-visuals.json -------------------------------------

    /** A session's glyph from its steps ([stepsJson]: a list of WorkoutStep; [optsJson]: GlyphOptions or null). */
    @Throws(Throwable::class)
    fun workoutGlyph(stepsJson: String, optsJson: String?): WorkoutGlyph? = org.stride.core.science.plan.workoutGlyph(
        decode(ListSerializer(WorkoutStep.serializer()), stepsJson),
        optsJson?.let { decode(GlyphOptions.serializer(), it) } ?: GlyphOptions()
    )

    /** The season strip of [plan] as of [asOf], with [progress]'s entries. */
    @Throws(Throwable::class)
    fun seasonStrip(plan: TrainingPlan, progress: PlanProgress?, asOf: String): SeasonStrip =
        org.stride.core.science.plan.seasonStrip(plan, progress?.stripEntries(), asOf)

    /** One week's intensity against the Daniels caps. */
    @Throws(Throwable::class)
    fun weekIntensityVsCaps(week: PlanWeek): WeekIntensityVsCaps = org.stride.core.science.plan.weekIntensityVsCaps(week)

    // `zone` (an NSObject selector) and `long` (a C type) are read through these instead of their properties.

    /** A glyph segment's zone, "E".."R", "recovery" or "rest". */
    fun segmentZone(segment: GlyphSegment): String = visualWire(segment.zone)

    /** A caps row's zone letter. */
    fun capZone(row: ZoneVsCap): String = visualWire(row.zone)

    /** A ladder lane's zone letter. */
    fun laneZone(lane: PaceLane): String = visualWire(lane.zone)

    /** A week's long run against its cap, if it has one. */
    fun capsLong(caps: WeekIntensityVsCaps): LongVsCap? = caps.long

    /** The pace ladder at [vdot]. */
    @Throws(Throwable::class)
    fun paceLadder(vdot: Double, imperial: Boolean): PaceLadder = org.stride.core.science.plan.paceLadder(vdot, units(imperial))

    /** The plan view's accessible summary sentence. */
    @Throws(Throwable::class)
    fun planA11ySummary(plan: TrainingPlan, progress: PlanProgress?, asOf: String, imperial: Boolean): String =
        org.stride.core.science.plan.planA11ySummary(plan, progress?.stripEntries(), asOf, units(imperial))

    /** The wire name of a plan-visuals enum ("under", "recovery", "E", "metric"), as plan-visuals.json spells it. */
    fun visualWire(value: Any): String = when (value) {
        is CapStatus -> name(CapStatus.serializer(), value)
        is GlyphZone -> name(GlyphZone.serializer(), value)
        is VisualZone -> name(VisualZone.serializer(), value)
        is QualityLetter -> name(QualityLetter.serializer(), value)
        is Units -> name(Units.serializer(), value)
        else -> EngineBridge.wire(value)
    }

    private fun <T> name(serializer: KSerializer<T>, value: T): String =
        wireJson.encodeToJsonElement(serializer, value).jsonPrimitive.content

    private fun PlanProgress.stripEntries(): List<StripProgressEntry> =
        entries.map { StripProgressEntry(it.date, it.status.name.lowercase(), it.actualDistanceM) }

    private fun units(imperial: Boolean) = if (imperial) Units.IMPERIAL else Units.METRIC

    private fun <T> decode(serializer: KSerializer<T>, json: String): T = wireJson.decodeFromString(serializer, json)
}
