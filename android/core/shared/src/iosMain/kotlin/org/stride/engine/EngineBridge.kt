package org.stride.engine

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import org.stride.core.model.Activity
import org.stride.core.model.ActivityRoute
import org.stride.core.model.ActivityStreams
import org.stride.core.model.AthleteProfile
import org.stride.core.model.UnitSystem
import org.stride.core.science.coach.DISCLAIMER
import org.stride.core.science.coach.PARQ_QUESTIONS
import org.stride.core.science.coach.ReadinessScreening
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.model.DanielsPhase
import org.stride.core.science.model.EvidenceStrength
import org.stride.core.science.model.GuardrailViolation
import org.stride.core.science.model.IntensityLabel
import org.stride.core.science.model.LoadMethod
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanMethodology
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanProgressSummary
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.PlanValidation
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.PmcPoint
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.AthletePlanParams
import org.stride.core.science.plan.DanielsAllocationOptions
import org.stride.core.science.plan.DanielsPlanInputs
import org.stride.core.science.plan.DanielsPlanInputsParams
import org.stride.core.science.plan.ExtraLongRunRefusal
import org.stride.core.science.plan.MatchPlanOptions
import org.stride.core.science.plan.PlanVdotSource
import org.stride.core.science.plan.ReplanErrorCode
import org.stride.core.science.plan.ReplanException
import org.stride.core.science.plan.ReplanOptions
import org.stride.core.science.plan.ReplanResult
import org.stride.core.science.plan.buildAthletePlan
import org.stride.core.science.plan.danielsPlanInputs
import org.stride.core.science.pmc.PmcOptions
import org.stride.core.science.race.RaceDecider
import org.stride.core.science.route.LatLng
import org.stride.core.science.route.Polyline
import org.stride.core.science.route.RouteTrimOption
import org.stride.core.science.vdot.DanielsPaces
import org.stride.core.science.vdot.GoalAssessment
import org.stride.core.science.vdot.PredictionContext
import org.stride.core.science.vdot.PredictionSource
import org.stride.core.science.vdot.RIEGEL_EXPONENT
import org.stride.core.science.vdot.RacePredictions
import org.stride.core.science.vdot.VdotResolution
import org.stride.core.science.vdot.VdotSource
import org.stride.core.shared.coach.CheckedReply
import org.stride.core.shared.coach.TrendInputs
import org.stride.core.shared.coach.buildPlanFacts
import org.stride.core.shared.coach.buildTrendFacts
import org.stride.core.shared.demo.DemoDataGenerator
import org.stride.core.shared.demo.DemoDataset
import org.stride.core.shared.export.DataExport
import org.stride.core.shared.export.DataExportRequest
import org.stride.core.shared.export.ExportSummary
import org.stride.core.shared.fit.FitActivity
import org.stride.core.shared.fit.FitActivityMapper
import org.stride.core.shared.fit.FitImport
import org.stride.core.shared.fit.FitMessages
import org.stride.core.shared.fit.FitRoutes
import org.stride.core.shared.fitness.FitnessFormat
import org.stride.core.shared.fitness.FitnessRequest
import org.stride.core.shared.fitness.FitnessScreenModel
import org.stride.core.shared.fitness.FitnessSession
import org.stride.core.shared.garmin.GarminActivityPage
import org.stride.core.shared.garmin.GarminDecoder
import org.stride.core.shared.garmin.GarminWellness
import org.stride.core.shared.health.AppleHealthImport
import org.stride.core.shared.health.AppleHealthReading
import org.stride.core.shared.health.AppleHealthRun
import org.stride.core.shared.health.AppleHealthWorkout
import org.stride.core.shared.health.HealthDecision
import org.stride.core.shared.health.HealthRestingDay
import org.stride.core.shared.metrics.ActivityMetricsValues
import org.stride.core.shared.metrics.ComputedActivity
import org.stride.core.shared.metrics.DailyLoadValues
import org.stride.core.shared.metrics.MetricsPass
import org.stride.core.shared.metrics.MetricsResult
import org.stride.core.shared.metrics.PlanMatcher
import org.stride.core.shared.metrics.PlanProgressRows
import org.stride.core.shared.metrics.StoredRaceOverride
import org.stride.core.shared.metrics.toModel
import org.stride.core.shared.metrics.zoneOrNull
import org.stride.core.shared.profile.ProfileEntry
import org.stride.core.shared.profile.ProfileError
import org.stride.core.shared.profile.ProfileField
import org.stride.core.shared.profile.ProfileRaceDistance
import org.stride.core.shared.profile.ProfileRules

/** What [EngineBridge.buildPlan] returns: the plan, its validation and repairs, and the inputs it was built from. */
class EnginePlanBuild(
    val plan: TrainingPlan,
    val validation: PlanValidation,
    val repairs: List<GuardrailViolation>,
    val inputs: DanielsPlanInputs
)

/** What [EngineBridge.profileCheck] returns: the errors in form order, and the profile to store only when there are none. */
class EngineProfileCheck(val errors: List<ProfileError>, val profileJson: String?)

/**
 * The stored profile's JSON, as Android's `UserPreferences` writes it (`Json { ignoreUnknownKeys = true }`): an iOS
 * profile and an Android one are the same text.
 */
internal val storedProfileJson = Json { ignoreUnknownKeys = true }

/**
 * The Kotlin half of the iOS engine facade (ADR 0012 §4, IOS-014). The `StrideEngine` Swift package
 * (`ios/Packages/StrideEngine`) is its only caller: it turns these calls into plain Swift types, and app code may
 * import only that package, never this framework.
 *
 * Rules for this object:
 * - It only forwards to the shared engine and maps types; it computes nothing itself.
 * - Every entry point is `@Throws(Throwable::class)`, so a Kotlin `require` or a bad input becomes a Swift `throws`
 *   instead of a crash.
 * - Structured inputs arrive as JSON in the engine's wire format ([wireJson]) and are decoded by the engine's own
 *   serializers; outputs leave as the engine's typed objects, which Swift reads field by field.
 * - Names avoid `NSObject` selectors (`description`, `hash`, `zone`, `copy`, `class`): a clashing Kotlin property is
 *   read through a helper here instead (e.g. [sessionDescription]).
 */
@Suppress("TooManyFunctions") // one entry point per engine call, by design
object EngineBridge {
    // ---- VDOT and paces --------------------------------------------------------------------------------------

    /** Daniels E/M/T/I/R paces and rep splits (Table 5.2). Throws on NaN. */
    @Throws(Throwable::class)
    fun danielsPaces(vdot: Double): DanielsPaces = org.stride.core.science.vdot.danielsPaces(vdot)

    /** Velocity (m/min) whose Daniels-Gilbert oxygen cost is [vo2]. */
    @Throws(Throwable::class)
    fun velocityAtVo2(vo2: Double): Double = org.stride.core.science.vdot.velocityAtVo2(vo2)

    // ---- Predictions -----------------------------------------------------------------------------------------

    /** Riegel time for [d2M] metres from [t1Sec] over [d1M] metres; null [exponent] = the population 1.06. */
    @Throws(Throwable::class)
    fun riegelTimeSec(t1Sec: Double, d1M: Double, d2M: Double, exponent: Double?): Double =
        org.stride.core.science.vdot.riegelTimeSec(t1Sec, d1M, d2M, exponent ?: RIEGEL_EXPONENT)

    /** The goal race's distance in metres; [goalJson] is a RaceGoal. */
    @Throws(Throwable::class)
    fun goalDistanceM(goalJson: String): Double = org.stride.core.science.vdot.goalDistanceM(decode(RaceGoal.serializer(), goalJson))

    /** Race-time estimates; [requestJson] is `{ profile, raceResults, asOfDate, dailyLoads?, timeTrials? }`. */
    @Throws(Throwable::class)
    fun predictRaces(requestJson: String): RacePredictions {
        val r = decode(PredictionRequest.serializer(), requestJson)
        return org.stride.core.science.vdot.predictRaces(
            PredictionContext(r.profile, r.raceResults, r.asOfDate, r.dailyLoads, r.timeTrials)
        )
    }

    /** Rates a goal against [predictions]; [goalJson] is a RaceGoal or null. */
    @Throws(Throwable::class)
    fun assessGoal(goalJson: String?, predictions: RacePredictions): GoalAssessment =
        org.stride.core.science.vdot.assessGoal(goalJson?.let { decode(RaceGoal.serializer(), it) }, predictions)

    /** A RacePredictions document from its JSON (e.g. a stored or golden one). */
    @Throws(Throwable::class)
    fun decodePredictions(json: String): RacePredictions = decode(RacePredictions.serializer(), json)

    /** The prediction source's sentence (`description` clashes with `NSObject.description`). */
    fun sourceDescription(source: PredictionSource): String = source.description

    // ---- Load ------------------------------------------------------------------------------------------------

    /** CTL/ATL/TSB per day; [dailyLoadsJson] is a DailyLoad array, [optionsJson] a PmcOptions object. */
    @Throws(Throwable::class)
    fun buildPmcSeries(dailyLoadsJson: String, optionsJson: String): List<PmcPoint> = org.stride.core.science.pmc.buildPmcSeries(
        decode(ListSerializer(DailyLoad.serializer()), dailyLoadsJson),
        decode(PmcOptions.serializer(), optionsJson)
    )

    // ---- Plans -----------------------------------------------------------------------------------------------

    /** A Daniels plan from the athlete's history: danielsPlanInputs, then buildAthletePlan. */
    @Throws(Throwable::class)
    fun buildPlan(requestJson: String): EnginePlanBuild {
        val r = decode(PlanRequest.serializer(), requestJson)
        val inputs = danielsPlanInputs(DanielsPlanInputsParams(r.profile, r.runs, r.asOf, r.currentVdot, r.trainingVdot))
        val built = buildAthletePlan(
            inputs,
            AthletePlanParams(
                goal = r.goal,
                startDate = r.startDate,
                weeks = r.weeks,
                asOf = r.asOf,
                planId = r.planId,
                preferences = r.preferences,
                kind = r.kind,
                peakKm = r.peakKm,
                athleteContext = r.athleteContext
            )
        ).result
        return EnginePlanBuild(built.plan, built.validation, built.repairs, inputs)
    }

    /** Matches the plan's sessions to activities; [requestJson] is `{ activities, overrides, asOf, profile?, removedActivityIds? }`. */
    @Throws(Throwable::class)
    fun matchPlan(plan: TrainingPlan, requestJson: String, prior: PlanProgress?): PlanProgress {
        val r = decode(MatchRequest.serializer(), requestJson)
        return org.stride.core.science.plan.matchPlan(
            plan,
            r.activities,
            r.overrides,
            r.asOf,
            MatchPlanOptions(profile = r.profile, prior = prior, removedActivityIds = r.removedActivityIds)
        )
    }

    /** Session counts and adherence as of [asOf]. */
    @Throws(Throwable::class)
    fun summarizeProgress(plan: TrainingPlan, progress: PlanProgress?, asOf: String): PlanProgressSummary =
        org.stride.core.science.plan.summarizeProgress(plan, progress, asOf)

    /** Rebuilds the rest of the plan; throws a [ReplanException] (see [replanErrorCode]) when it cannot. */
    @Throws(Throwable::class)
    fun replan(plan: TrainingPlan, progress: PlanProgress?, optionsJson: String): ReplanResult {
        val o = decode(ReplanRequest.serializer(), optionsJson)
        return org.stride.core.science.plan.replan(
            plan,
            progress,
            ReplanOptions(
                asOf = o.asOf,
                profile = o.profile,
                runs = o.runs,
                reason = o.reason,
                currentVdot = o.currentVdot,
                trainingVdot = o.trainingVdot,
                athleteContext = o.athleteContext,
                gap = o.gap,
                held = o.held
            )
        )
    }

    /** The Monday of the week a re-plan as of [asOf] starts from. */
    @Throws(Throwable::class)
    fun replanWeekStart(plan: TrainingPlan, asOf: String): String = org.stride.core.science.plan.replanWeekStart(plan, asOf)

    /** The phase-allocation options a re-plan enters with after [pastWeeks]. */
    @Throws(Throwable::class)
    fun replanEntryOptions(pastWeeks: List<PlanWeek>): DanielsAllocationOptions = org.stride.core.science.plan.replanEntryOptions(pastWeeks)

    /** [progress] with the [regenerated] days' entries and overrides dropped. */
    @Throws(Throwable::class)
    fun replanProgress(plan: TrainingPlan, progress: PlanProgress?, regenerated: List<String>): PlanProgress? =
        org.stride.core.science.plan.replanProgress(plan, progress, regenerated.toSet())

    /** The date of [day] in [week] of [plan]. */
    @Throws(Throwable::class)
    fun planDayDate(plan: TrainingPlan, week: PlanWeek, day: PlanDay): String = org.stride.core.science.plan.planDayDate(plan, week, day)

    /** A session's text (`description` clashes with `NSObject.description`). */
    fun sessionDescription(session: WorkoutSuggestion): String = session.description

    // ---- Documents: the engine's JSON for storage and goldens ------------------------------------------------

    /** A day eased for pain says so in the plan, which a decoding error would quote. */
    @Throws(Throwable::class)
    fun decodePlan(json: String): TrainingPlan = quietly("the plan could not be read") { decode(TrainingPlan.serializer(), json) }

    fun encodePlan(plan: TrainingPlan): String = wireJson.encodeToString(TrainingPlan.serializer(), plan)

    @Throws(Throwable::class)
    fun decodeProgress(json: String): PlanProgress = decode(PlanProgress.serializer(), json)

    fun encodeProgress(progress: PlanProgress): String = wireJson.encodeToString(PlanProgress.serializer(), progress)

    @Throws(Throwable::class)
    fun decodeWeeks(json: String): List<PlanWeek> = decode(ListSerializer(PlanWeek.serializer()), json)

    @Throws(Throwable::class)
    fun decodeDay(json: String): PlanDay = decode(PlanDay.serializer(), json)

    // ---- Demo season and coach -------------------------------------------------------------------------------

    /** The synthetic demo season ending at [today] (YYYY-MM-DD); null [seed] = the default seed. */
    @Throws(Throwable::class)
    fun demoSeason(today: String, seed: Long?): DemoDataset =
        DemoDataGenerator.generate(LocalDate.parse(today), seed ?: DemoDataGenerator.DEFAULT_SEED)

    /** The coach's plan FACTS JSON; [vdotJson] is a VdotResolution or null. */
    @Throws(Throwable::class)
    fun coachPlanFacts(plan: TrainingPlan, today: String, imperial: Boolean, vdotJson: String?, adaptations: List<String>): String =
        buildPlanFacts(plan, today, units(imperial), vdotJson?.let { decode(VdotResolution.serializer(), it) }, adaptations).toJson()

    /** The coach's fitness-trend FACTS JSON; [inputsJson] is a TrendInputs object. */
    @Throws(Throwable::class)
    fun coachTrendFacts(inputsJson: String, vdot: Double?, imperial: Boolean): String =
        buildTrendFacts(decode(TrendInputs.serializer(), inputsJson), vdot, units(imperial)).toJson()

    /** Drops reply sentences whose numbers are not in [factsJson]. */
    @Throws(Throwable::class)
    fun checkReplyNumbers(reply: String, factsJson: String): CheckedReply =
        org.stride.core.shared.coach.checkReplyNumbers(reply, wireJson.parseToJsonElement(factsJson))

    // ---- Routes ----------------------------------------------------------------------------------------------

    /** The privacy trim setting's title (MAP-003). */
    fun routeTrimSettingLabel(): String = Polyline.ROUTE_TRIM_SETTING_LABEL

    /** The privacy trim setting's choices in order, with their wording (MAP-003). */
    fun routeTrimOptions(): List<RouteTrimOption> = Polyline.ROUTE_TRIM_OPTIONS

    /** The setting's value for a stored number: one of [routeTrimOptions], else Off. */
    fun routeTrimSetting(value: Int): Int = Polyline.routeTrimSetting(value)

    /** A route with [metres] hidden at each end (MAP-003); [pointsJson] is `[[lat, lng], ...]`. Empty = no map. */
    @Throws(Throwable::class)
    fun trimRoute(pointsJson: String, metres: Double): List<LatLng> = Polyline.trimRoute(
        decode(ListSerializer(ListSerializer(Double.serializer())), pointsJson).map {
            require(it.size == 2) { "a route point is [lat, lng]" }
            LatLng(it[0], it[1])
        },
        metres
    )

    /** The points of a stored route's encoded polyline (MAP-020), for drawing; `Polyline.decode`, precision 5. */
    @Throws(Throwable::class)
    fun decodePolyline(polyline: String): List<LatLng> = Polyline.decode(polyline)

    // ---- Garmin Personal API bodies (IOS-030) -------------------------------------------------------------------

    /** One activity search page (a JSON array) as core:model activities; malformed items are skipped and counted. */
    @Throws(Throwable::class)
    fun garminActivityPage(body: String): GarminActivityPage = GarminDecoder.activityPage(body)

    /** The activity detail body as a core:model activity with its IANA zone; null without a usable start time. */
    @Throws(Throwable::class)
    fun garminActivityDetail(body: String): Activity? = GarminDecoder.activityDetail(body)

    /** The wellness endpoints' bodies, merged into one core:model day per date; bodies that don't decode are named. */
    @Throws(Throwable::class)
    fun garminWellness(
        dailies: List<String>,
        sleeps: List<String>,
        hrv: List<String>,
        stress: List<String>,
        weights: List<String>
    ): GarminWellness = GarminDecoder.wellness(dailies, sleeps, hrv, stress, weights)

    // ---- FIT files (IOS-031) ----------------------------------------------------------------------------------

    /**
     * The laps and streams of one FIT file, from the messages the FIT Swift SDK decoded ([messagesJson] is a
     * FitMessages object), with the mapper Android's core:garmin uses. Null when no record has a timestamp.
     */
    @Throws(Throwable::class)
    fun fitActivity(messagesJson: String, activityId: Long, fallbackIsRun: Boolean): FitActivity? =
        FitActivityMapper.map(decode(FitMessages.serializer(), messagesJson), activityId, fallbackIsRun)

    /**
     * The route to store for a FIT file (MAP-020): the GPS fixes cleaned, simplified and encoded, with each kept
     * point's own record time and distance, exactly as Android's sync stores it ([FitRoutes]). Null when the file
     * has no usable GPS (a treadmill or indoor run), so no route row is kept.
     */
    @Throws(Throwable::class)
    fun fitRoute(activity: FitActivity): ActivityRoute? = FitRoutes.from(activity)

    // ---- FIT import (IOS-034) ----------------------------------------------------------------------------------

    /**
     * The activity an imported FIT file is stored as ([FitImport.read]): its id, start, sport and summary, source
     * FIT_IMPORT. Its laps and streams are [fitActivity] with that id and [FitImport.FALLBACK_IS_RUN]. Null when no
     * record has a usable timestamp.
     */
    @Throws(Throwable::class)
    fun fitImportSummary(messagesJson: String): Activity? = FitImport.read(decode(FitMessages.serializer(), messagesJson))?.activity

    /** The id of the stored activity an import of [candidateJson] would duplicate ([FitImport.duplicateOf]), or null. */
    @Throws(Throwable::class)
    fun fitImportDuplicate(candidateJson: String, storedJson: String): Long? =
        FitImport.duplicateOf(decode(Activity.serializer(), candidateJson), decode(ListSerializer(Activity.serializer()), storedJson))?.id

    /** Ids of stored imports that synced activities replace ([FitImport.importsReplacedBy]). */
    @Throws(Throwable::class)
    fun fitImportsReplaced(incomingJson: String, storedJson: String): List<Long> =
        FitImport.importsReplacedBy(
            decode(ListSerializer(Activity.serializer()), incomingJson),
            decode(ListSerializer(Activity.serializer()), storedJson)
        )

    // ---- Apple Health (IOS-090) ----------------------------------------------------------------------------------

    /** The id a HealthKit workout is stored under ([AppleHealthImport.activityId]), known before it is read. */
    @Throws(Throwable::class)
    fun healthActivityId(uuid: String): Long = AppleHealthImport.activityId(uuid)

    /**
     * What a HealthKit workout is stored as ([workoutJson] is an [AppleHealthWorkout]): its summary, source
     * APPLE_HEALTH, its streams and its route ([AppleHealthImport.read]).
     */
    @Throws(Throwable::class)
    fun appleHealthRun(workoutJson: String): AppleHealthRun = AppleHealthImport.read(decode(AppleHealthWorkout.serializer(), workoutJson))

    /** Whether a workout read as [candidateJson] is stored, and which poorer health copies it replaces ([AppleHealthImport.decide]). */
    @Throws(Throwable::class)
    fun healthDecision(candidateJson: String, storedJson: String): HealthDecision =
        AppleHealthImport.decide(decode(Activity.serializer(), candidateJson), decode(ListSerializer(Activity.serializer()), storedJson))

    /** Ids of stored health runs that synced or imported runs replace ([AppleHealthImport.replacedBy]). */
    @Throws(Throwable::class)
    fun healthRunsReplaced(incomingJson: String, storedJson: String): List<Long> =
        AppleHealthImport.replacedBy(
            decode(ListSerializer(Activity.serializer()), incomingJson),
            decode(ListSerializer(Activity.serializer()), storedJson)
        )

    /** Resting heart rate per day ([readingsJson] is a list of [AppleHealthReading]; [AppleHealthImport.restingHr]). */
    @Throws(Throwable::class)
    fun healthRestingHr(readingsJson: String): List<HealthRestingDay> =
        AppleHealthImport.restingHr(decode(ListSerializer(AppleHealthReading.serializer()), readingsJson))

    // ---- Sync recompute (IOS-032) ---------------------------------------------------------------------------------

    /**
     * A metrics pass over the stored activities ([requestJson] is a [MetricsPassRequest]): the profile is resolved and
     * [MetricsPass.toComputeIds] says which activities to [computeActivityMetrics] before [finishMetrics].
     */
    @Throws(Throwable::class)
    fun metricsPass(requestJson: String): MetricsPass {
        val r = decode(MetricsPassRequest.serializer(), requestJson)
        return MetricsPass(
            activities = r.activities,
            baseProfile = r.profile,
            stored = r.stored,
            changedActivityIds = r.changedActivityIds?.toSet(),
            fromDate = r.fromDate,
            today = LocalDate.parse(r.today),
            nowIso = r.now,
            zone = timeZone(r.zone)
        )
    }

    /** One activity's metrics and best efforts; [streams] from [activityStreams], null without them. */
    @Throws(Throwable::class)
    fun computeActivityMetrics(pass: MetricsPass, activityId: Long, streams: ActivityStreams?): ComputedActivity =
        pass.compute(activityId, streams)

    /** The rows to store; [overridesJson] is a StoredRaceOverride array. */
    @Throws(Throwable::class)
    fun finishMetrics(pass: MetricsPass, computed: List<ComputedActivity>, overridesJson: String): MetricsResult =
        pass.finish(computed, decode(ListSerializer(StoredRaceOverride.serializer()), overridesJson))

    /**
     * Stored streams as the engine's type. Arrays, not JSON: a missing sample is NaN, which JSON cannot carry.
     */
    fun activityStreams(
        activityId: Long,
        timeSec: DoubleArray,
        heartRate: DoubleArray?,
        speedMps: DoubleArray?,
        distanceM: DoubleArray?,
        altitudeM: DoubleArray?,
        cadenceSpm: DoubleArray?
    ): ActivityStreams = ActivityStreams(activityId, timeSec, heartRate, speedMps, distanceM, altitudeM, cadenceSpm)

    /** A plan matcher over the stored activities; [requestJson] is a [PlanMatcherRequest]. */
    @Throws(Throwable::class)
    fun planMatcher(plan: TrainingPlan, requestJson: String): PlanMatcher {
        val r = decode(PlanMatcherRequest.serializer(), requestJson)
        return PlanMatcher(plan, r.activities, r.profile, LocalDate.parse(r.today), timeZone(r.zone))
    }

    /** Adds a candidate's streams to [matcher]. */
    fun addMatcherStreams(matcher: PlanMatcher, activityId: Long, streams: ActivityStreams) =
        matcher.addStreams(activityId, streams)

    /** The plan progress rows to store; [requestJson] is a [PlanMatchRequest] (the stored rows, the instant, a mark). */
    @Throws(Throwable::class)
    fun matchPlanRows(matcher: PlanMatcher, requestJson: String): PlanProgressRows {
        val r = decode(PlanMatchRequest.serializer(), requestJson)
        return matcher.match(r.entries, r.overrides, r.asOf, r.extra?.toModel())
    }

    /** A metrics row's load (read through here: `load` is an NSObject class method name). */
    fun metricsLoad(row: ActivityMetricsValues): Double = row.load

    /** A daily row's load (as [metricsLoad]). */
    fun dailyLoad(row: DailyLoadValues): Double = row.load

    // ---- You: the data export (IOS-050) --------------------------------------------------------------------------

    /** The data export's JSON (Android's `DataExporter` document); [requestJson] is a [DataExportRequest]. */
    @Throws(Throwable::class)
    fun dataExportJson(requestJson: String): String =
        DataExport.encode(DataExport.build(decode(DataExportRequest.serializer(), requestJson)))

    /** What an export holds, read back with the strict schema; throws when [json] is not a Stride export. */
    @Throws(Throwable::class)
    fun readDataExport(json: String): ExportSummary = DataExport.summarize(json)

    private fun timeZone(id: String): TimeZone = zoneOrNull(id) ?: TimeZone.UTC

    // ---- Onboarding: the profile form, PAR-Q and the disclaimer (IOS-040) ------------------------------------

    /**
     * Checks the profile form ([entryJson] is a ProfileEntry, [today] YYYY-MM-DD) with the rules Android's form uses
     * ([ProfileRules.check]); [baseJson] is the saved profile whose other fields are kept, in the stored format.
     */
    @Throws(Throwable::class)
    fun profileCheck(entryJson: String, today: String, baseJson: String?): EngineProfileCheck {
        val base = baseJson?.let { storedProfileJson.decodeFromString(AthleteProfile.serializer(), it) } ?: AthleteProfile()
        val check = ProfileRules.check(decode(ProfileEntry.serializer(), entryJson), LocalDate.parse(today), base)
        return EngineProfileCheck(check.errors, check.profile?.let { storedProfileJson.encodeToString(AthleteProfile.serializer(), it) })
    }

    /** The form filled in from a stored profile ([profileJson], as [profileCheck] returns it), as ProfileEntry JSON. */
    @Throws(Throwable::class)
    fun profileEntry(profileJson: String): String = wireJson.encodeToString(
        ProfileEntry.serializer(),
        ProfileRules.entry(storedProfileJson.decodeFromString(AthleteProfile.serializer(), profileJson))
    )

    /** What a number field keeps of [text] as it is typed; [field] is a ProfileField name (`BIRTH_YEAR`, `MAX_HR`). */
    @Throws(Throwable::class)
    fun profileDigits(text: String, field: String): String = ProfileRules.digits(text, ProfileField.valueOf(field))

    /** The race-goal distances the form offers, in order. */
    fun profileRaceDistances(): List<ProfileRaceDistance> = ProfileRaceDistance.entries

    /** The PAR-Q questions, in order (contract text, `safety.ts#PARQ_QUESTIONS`). */
    fun parqQuestions(): List<String> = PARQ_QUESTIONS

    /** The health disclaimer every surface shows (contract text, `safety.ts#DISCLAIMER`). */
    fun healthDisclaimer(): String = DISCLAIMER

    /** The PAR-Q screening of [answers] (true = yes), `safety.ts#screenReadiness`. */
    fun screenReadiness(answers: List<Boolean>): ReadinessScreening = org.stride.core.science.coach.screenReadiness(answers)

    // ---- Fitness (IOS-044) ------------------------------------------------------------------------------------------

    /**
     * The Fitness screen's session over the stored rows; [requestJson] is a [FitnessRequest], [plan] the saved plan
     * (its goal and checkpoints feed the VDOT card, IOS-045), null without one.
     */
    @Throws(Throwable::class)
    fun fitnessSession(requestJson: String, plan: TrainingPlan?): FitnessSession =
        FitnessSession(decode(FitnessRequest.serializer(), requestJson), plan)

    /** Adds a run's streams (from [activityStreams]) for the weekly intensity split. */
    fun addFitnessStreams(session: FitnessSession, streams: ActivityStreams) = session.addStreams(streams)

    /**
     * The Fitness screen for [range] (a `FitnessRange` name) as JSON: a [FitnessScreenModel] of chart values, axis
     * ticks and formatted numbers, decoded by the Swift facade.
     */
    @Throws(Throwable::class)
    fun fitnessScreen(session: FitnessSession, range: String?, imperial: Boolean): String =
        wireJson.encodeToString(FitnessScreenModel.serializer(), session.screen(range, imperial))

    /** [value] with [decimals] decimals, as Android's `Format.number` prints it. */
    @Throws(Throwable::class)
    fun formatNumber(value: Double, decimals: Int): String = FitnessFormat.number(value, decimals)

    // ---- Enums and errors --------------------------------------------------------------------------------------

    /** The wire name of an engine enum value (`"easy"`, `"10k"`, `"time_trial"`...), as packages/schemas spells it. */
    @Suppress("CyclomaticComplexMethod") // one branch per bridged enum
    fun wire(value: Any): String = when (value) {
        is WorkoutType -> name(WorkoutType.serializer(), value)
        is IntensityLabel -> name(IntensityLabel.serializer(), value)
        is PlanPhase -> name(PlanPhase.serializer(), value)
        is DanielsPhase -> name(DanielsPhase.serializer(), value)
        is PlanMethodology -> name(PlanMethodology.serializer(), value)
        is PlanKind -> name(PlanKind.serializer(), value)
        is PlanSessionStatus -> name(PlanSessionStatus.serializer(), value)
        is PlanProgressSource -> name(PlanProgressSource.serializer(), value)
        is PlanProgressAction -> name(PlanProgressAction.serializer(), value)
        is PlanVdotSource -> name(PlanVdotSource.serializer(), value)
        is VdotSource -> name(VdotSource.serializer(), value)
        is RaceDecider -> name(RaceDecider.serializer(), value)
        is RaceDistance -> name(RaceDistance.serializer(), value)
        is EvidenceStrength -> name(EvidenceStrength.serializer(), value)
        is LoadMethod -> name(LoadMethod.serializer(), value)
        is ReplanErrorCode -> name(ReplanErrorCode.serializer(), value)
        is ExtraLongRunRefusal -> name(ExtraLongRunRefusal.serializer(), value)
        is Enum<*> -> value.name
        else -> throw IllegalArgumentException("wire: not an engine enum: $value")
    }

    /** The [ReplanErrorCode] wire name of a Kotlin exception from [replan], or null for any other error. */
    fun replanErrorCode(error: Any?): String? = (error as? ReplanException)?.code?.let(::wire)

    /** The guardrail findings a GUARDRAIL_FAILED re-plan carries. */
    fun replanErrorViolations(error: Any?): List<GuardrailViolation> = (error as? ReplanException)?.violations.orEmpty()

    /** A Kotlin exception's message. */
    fun errorMessage(error: Any?): String? = (error as? Throwable)?.let { it.message ?: it.toString() }

    private fun units(imperial: Boolean) = if (imperial) UnitSystem.IMPERIAL else UnitSystem.METRIC

    private fun <T> decode(serializer: KSerializer<T>, json: String): T = wireJson.decodeFromString(serializer, json)

    private fun <T> name(serializer: KSerializer<T>, value: T): String =
        wireJson.encodeToJsonElement(serializer, value).jsonPrimitive.content
}
