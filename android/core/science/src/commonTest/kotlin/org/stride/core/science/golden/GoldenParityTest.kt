package org.stride.core.science.golden

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.stride.core.science.anchors.estimateAnchors
import org.stride.core.science.anchors.resolveLthr
import org.stride.core.science.anchors.resolveMaxHr
import org.stride.core.science.anchors.resolveRestingHr
import org.stride.core.science.anchors.resolveThresholdAnchor
import org.stride.core.science.anchors.resolveThresholdSpeed
import org.stride.core.science.calendar.CalendarHeatmapOptions
import org.stride.core.science.calendar.calendarHeatmap
import org.stride.core.science.calendar.streaks
import org.stride.core.science.coach.DISCLAIMER
import org.stride.core.science.coach.PARQ_QUESTIONS
import org.stride.core.science.coach.RedFlagInput
import org.stride.core.science.coach.applyHeatToWorkout
import org.stride.core.science.coach.classifierWarnings
import org.stride.core.science.coach.describesInjury
import org.stride.core.science.coach.detectRedFlags
import org.stride.core.science.coach.makeSession
import org.stride.core.science.coach.proposeNextWorkout
import org.stride.core.science.coach.resolveRaceDistanceM
import org.stride.core.science.coach.screenReadiness
import org.stride.core.science.coach.shouldHalt
import org.stride.core.science.coach.thresholdFromSession
import org.stride.core.science.efficiency.aerobicDecoupling
import org.stride.core.science.efficiency.efficiencyFactor
import org.stride.core.science.load.banisterTrimp
import org.stride.core.science.load.computeActivityLoad
import org.stride.core.science.load.computeNgp
import org.stride.core.science.model.Activity
import org.stride.core.science.model.ActivityStreams
import org.stride.core.science.model.AcwrFlag
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.CoachContext
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.model.DanielsPhase
import org.stride.core.science.model.ExperienceLevel
import org.stride.core.science.model.HeatAdjustment
import org.stride.core.science.model.HrZone
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressOverride
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.PmcPoint
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.Readiness
import org.stride.core.science.model.RedFlag
import org.stride.core.science.model.RhrTrend
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.Units
import org.stride.core.science.model.WellnessDay
import org.stride.core.science.model.WorkoutStep
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.ApplyTaperOptions
import org.stride.core.science.plan.AthletePlanParams
import org.stride.core.science.plan.DANIELS_CAP_POLICY
import org.stride.core.science.plan.DANIELS_PRIORITY
import org.stride.core.science.plan.DanielsAllocationOptions
import org.stride.core.science.plan.DanielsEntryInput
import org.stride.core.science.plan.DanielsPlanInputsParams
import org.stride.core.science.plan.DanielsPlanParams
import org.stride.core.science.plan.DanielsWorkoutFamily
import org.stride.core.science.plan.DanielsWorkoutOptions
import org.stride.core.science.plan.GoalRaceOptions
import org.stride.core.science.plan.LOAD_GUARDRAIL_POLICY
import org.stride.core.science.plan.LoadGuardrailContext
import org.stride.core.science.plan.MatchPlanOptions
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.PlanHeaderOptions
import org.stride.core.science.plan.PlanSkeletonParams
import org.stride.core.science.plan.PlanToIcsOptions
import org.stride.core.science.plan.PlannedSession
import org.stride.core.science.plan.ProgressOptions
import org.stride.core.science.plan.RaceDistanceOrMetres
import org.stride.core.science.plan.RaceImportance
import org.stride.core.science.plan.ReplanScenario
import org.stride.core.science.plan.SeasonOptions
import org.stride.core.science.plan.SeasonWeekRole
import org.stride.core.science.plan.TaperDistance
import org.stride.core.science.plan.TaperSummary
import org.stride.core.science.plan.TaperSummaryOptions
import org.stride.core.science.plan.TemplatePace
import org.stride.core.science.plan.WeekTemplateDay
import org.stride.core.science.plan.WeekTemplateOptions
import org.stride.core.science.plan.activityIntensityLevel
import org.stride.core.science.plan.allocateDanielsPhases
import org.stride.core.science.plan.applyTaper
import org.stride.core.science.plan.breaksBoutLimit
import org.stride.core.science.plan.buildAthletePlan
import org.stride.core.science.plan.buildDanielsPlan
import org.stride.core.science.plan.buildPlanSkeleton
import org.stride.core.science.plan.coverageRatio
import org.stride.core.science.plan.cutQualitySession
import org.stride.core.science.plan.danielsEntryOptions
import org.stride.core.science.plan.danielsPlanInputs
import org.stride.core.science.plan.danielsPoints
import org.stride.core.science.plan.danielsToPlanPhase
import org.stride.core.science.plan.danielsVolumeCaps
import org.stride.core.science.plan.danielsWorkout
import org.stride.core.science.plan.danielsWorkoutOffered
import org.stride.core.science.plan.describeIcsSession
import org.stride.core.science.plan.describeSteps
import org.stride.core.science.plan.fitnessSeed
import org.stride.core.science.plan.flattenSteps
import org.stride.core.science.plan.glyphText
import org.stride.core.science.plan.goalRaceSession
import org.stride.core.science.plan.intensityLevelOf
import org.stride.core.science.plan.marathon2QWeek
import org.stride.core.science.plan.marathonBaseWeeks
import org.stride.core.science.plan.marathonLong30kWeeks
import org.stride.core.science.plan.marathonTrainingVdot
import org.stride.core.science.plan.marathonWeeklyKmRange
import org.stride.core.science.plan.matchActivityToSession
import org.stride.core.science.plan.matchPlan
import org.stride.core.science.plan.mileageStepKm
import org.stride.core.science.plan.phaseIICapKm
import org.stride.core.science.plan.planDayDate
import org.stride.core.science.plan.planHeaderPlate
import org.stride.core.science.plan.planSessions
import org.stride.core.science.plan.planToIcs
import org.stride.core.science.plan.plannedIntensityLevel
import org.stride.core.science.plan.progressWeeklyKm
import org.stride.core.science.plan.qualityCountForRunDays
import org.stride.core.science.plan.raceWeek
import org.stride.core.science.plan.repairPlan
import org.stride.core.science.plan.replanEntryOptions
import org.stride.core.science.plan.replanProgress
import org.stride.core.science.plan.replanWeekStart
import org.stride.core.science.plan.seasonSkeleton
import org.stride.core.science.plan.sessionCapFindings
import org.stride.core.science.plan.sessionHardZone
import org.stride.core.science.plan.sessionPaceText
import org.stride.core.science.plan.sessionStepLines
import org.stride.core.science.plan.sessionSummaryText
import org.stride.core.science.plan.sessionTotals
import org.stride.core.science.plan.sessionWorkVolume
import org.stride.core.science.plan.shortDayLabel
import org.stride.core.science.plan.singleRunLimitM
import org.stride.core.science.plan.singleRunSpikes
import org.stride.core.science.plan.stridesDue
import org.stride.core.science.plan.stripBar
import org.stride.core.science.plan.structuredSessionTss
import org.stride.core.science.plan.summarizeProgress
import org.stride.core.science.plan.taperDistanceClass
import org.stride.core.science.plan.taperLengthDays
import org.stride.core.science.plan.taperSummaryOf
import org.stride.core.science.plan.taperWeekCuts
import org.stride.core.science.plan.templateSpacingViolations
import org.stride.core.science.plan.trimSessionToCaps
import org.stride.core.science.plan.validateDanielsCaps
import org.stride.core.science.plan.validateDanielsLoad
import org.stride.core.science.plan.validateDanielsTaper
import org.stride.core.science.plan.validateNextWorkout
import org.stride.core.science.plan.validatePlan
import org.stride.core.science.plan.validateTaper
import org.stride.core.science.plan.weekEmphasis
import org.stride.core.science.plan.weekTemplate
import org.stride.core.science.plan.weekZoneTimeSec
import org.stride.core.science.plan.withSteps
import org.stride.core.science.plan.workoutGlyph
import org.stride.core.science.plan.workoutsFor
import org.stride.core.science.pmc.AcwrOptions
import org.stride.core.science.pmc.PmcOptions
import org.stride.core.science.pmc.buildAcwrSeries
import org.stride.core.science.pmc.buildPmcSeries
import org.stride.core.science.pmc.ctlRampCap
import org.stride.core.science.pmc.rampRatePerWeek
import org.stride.core.science.pmc.toDailyLoads
import org.stride.core.science.race.PersonalBestEffort
import org.stride.core.science.race.PersonalRecords
import org.stride.core.science.race.RaceAnchorRef
import org.stride.core.science.race.RaceContext
import org.stride.core.science.race.RaceEffortRef
import org.stride.core.science.race.RaceOverride
import org.stride.core.science.race.RaceResult
import org.stride.core.science.race.RaceResultsContext
import org.stride.core.science.race.activitySegmentEfforts
import org.stride.core.science.race.bestEfforts
import org.stride.core.science.race.buildPersonalRecords
import org.stride.core.science.race.currentAnchorVdot
import org.stride.core.science.race.detectRace
import org.stride.core.science.race.detectRaceResults
import org.stride.core.science.race.newPersonalRecords
import org.stride.core.science.race.raceEfforts
import org.stride.core.science.race.recalibrateAnchorsFromRaces
import org.stride.core.science.race.resolveRaceResults
import org.stride.core.science.util.gradeAdjustFactor
import org.stride.core.science.vdot.AltitudePaces
import org.stride.core.science.vdot.FusionInput
import org.stride.core.science.vdot.MaximalEffort
import org.stride.core.science.vdot.ResolveVdotInput
import org.stride.core.science.vdot.TrainingDay
import org.stride.core.science.vdot.VdotConditions
import org.stride.core.science.vdot.altitudeRaceAdjustmentSec
import org.stride.core.science.vdot.altitudeTrainingPaceAdjust
import org.stride.core.science.vdot.danielsPaces
import org.stride.core.science.vdot.detrainingFactor
import org.stride.core.science.vdot.easyDaysAfterRace
import org.stride.core.science.vdot.easyDaysBeforeRace
import org.stride.core.science.vdot.fusePredictions
import org.stride.core.science.vdot.individualRiegelExponent
import org.stride.core.science.vdot.longestTrainingGapDays
import org.stride.core.science.vdot.marathonTrainingPaceSecPerKm
import org.stride.core.science.vdot.normalizeVdotForConditions
import org.stride.core.science.vdot.predictRaceTimeSec
import org.stride.core.science.vdot.resolveCurrentVdot
import org.stride.core.science.vdot.returnToRunPlan
import org.stride.core.science.vdot.tandaMarathon
import org.stride.core.science.vdot.thresholdSpeedFromVdot
import org.stride.core.science.vdot.trainingSpeeds
import org.stride.core.science.vdot.vdotFreshness
import org.stride.core.science.vdot.vdotFromEffort
import org.stride.core.science.vdot.velocityAtVo2
import org.stride.core.science.vdot.vickersModel1
import org.stride.core.science.vdot.vickersModel2
import org.stride.core.science.vdot.weightAdjustedVdot
import org.stride.core.science.wellness.readiness
import org.stride.core.science.wellness.restingHrTrend
import org.stride.core.science.zones.PolarizedSeconds
import org.stride.core.science.zones.computeHrZones
import org.stride.core.science.zones.computePaceZones
import org.stride.core.science.zones.computeZones
import org.stride.core.science.zones.timeInHrZones
import org.stride.core.science.zones.zoneDistribution

/** Every case in contracts/science-golden must be reproduced by the Kotlin port (ADR 0010). */
class GoldenParityTest {
    private fun GoldenCase.d(key: String): Double = arg(key)
    private fun GoldenCase.activity(): Activity = arg("activity")
    private fun GoldenCase.profile(): AthleteProfile = arg("profile")
    private fun num(x: Double?): JsonElement = encode(x)

    @Test
    fun load() {
        runGoldenFile(
            "load.json",
            mapOf(
                "gradeAdjustFactor" runs { c -> num(gradeAdjustFactor(c.d("gradeFraction"))) },
                "computeNgp" runs { c -> encode(computeNgp(c.arg<ActivityStreams>("streams"))) },
                "computeActivityLoad" runs { c -> encode(computeActivityLoad(c.activity(), c.profile())) },
                "banisterTrimp" runs { c -> num(banisterTrimp(c.activity(), c.profile())) }
            )
        )
    }

    @Test
    fun pmc() {
        runGoldenFile(
            "pmc.json",
            mapOf(
                "toDailyLoads" runs { c -> encode(toDailyLoads(c.arg<List<Activity>>("activities"), c.profile())) },
                "buildPmcSeries" runs { c -> encode(buildPmcSeries(c.arg<List<DailyLoad>>("dailyLoads"), c.arg<PmcOptions>("options"))) },
                "buildAcwrSeries" runs { c ->
                    encode(buildAcwrSeries(c.arg<List<DailyLoad>>("dailyLoads"), c.arg<AcwrOptions>("options")))
                },
                "rampRatePerWeek" runs { c -> num(rampRatePerWeek(c.arg<List<PmcPoint>>("series"), c.arg<Int>("weeks"))) },
                "ctlRampCap" runs { c -> num(ctlRampCap(c.arg<ExperienceLevel>("experience"))) }
            )
        )
    }

    @Test
    fun calendar() {
        runGoldenFile(
            "calendar.json",
            mapOf(
                "calendarHeatmap" runs { c ->
                    encode(calendarHeatmap(c.arg<List<DailyLoad>>("dailyLoads"), c.arg<CalendarHeatmapOptions>("options")))
                },
                "streaks" runs { c -> encode(streaks(c.arg<List<DailyLoad>>("dailyLoads"), c.arg<String>("asOf"))) }
            )
        )
    }

    @Test
    fun zones() {
        runGoldenFile(
            "zones.json",
            mapOf(
                "computeHrZones" runs { c -> encode(computeHrZones(c.d("lthr"), c.arg<Double?>("maxHr"))) },
                "computePaceZones" runs { c -> encode(computePaceZones(c.d("thresholdSpeedMps"))) },
                "computeZones" runs { c -> encode(computeZones(c.profile())) },
                "timeInHrZones" runs { c ->
                    encode(
                        timeInHrZones(
                            c.arg<List<Double>>("hr"),
                            c.arg<List<Double>?>("time"),
                            c.arg<List<HrZone>>("zones"),
                            c.arg<List<Boolean>?>("moving")
                        )
                    )
                },
                "zoneDistribution" runs { c -> encode(zoneDistribution(c.arg<List<Activity>>("activities"), c.profile())) }
            )
        )
    }

    @Test
    fun vdot() {
        runGoldenFile(
            "vdot.json",
            mapOf(
                "vdotFromEffort" runs { c -> num(vdotFromEffort(c.d("distanceM"), c.d("timeSec"))) },
                "predictRaceTimeSec" runs { c -> num(predictRaceTimeSec(c.d("vdot"), c.d("distanceM"))) },
                "trainingSpeeds" runs { c -> encode(trainingSpeeds(c.d("vdot"))) },
                "thresholdSpeedFromVdot" runs { c -> num(thresholdSpeedFromVdot(c.d("vdot"))) }
            )
        )
    }

    @Test
    fun anchors() {
        runGoldenFile(
            "anchors.json",
            mapOf(
                "estimateAnchors" runs { c -> encode(estimateAnchors(c.arg<List<Activity>>("activities"))) },
                "resolveMaxHr" runs { c -> num(resolveMaxHr(c.profile())) },
                "resolveLthr" runs { c -> num(resolveLthr(c.profile())) },
                "resolveRestingHr" runs { c -> num(resolveRestingHr(c.profile())) },
                "resolveThresholdSpeed" runs { c -> num(resolveThresholdSpeed(c.profile())) },
                "resolveThresholdAnchor" runs { c -> encode(resolveThresholdAnchor(c.profile())) }
            )
        )
    }

    @Test
    fun efficiency() {
        runGoldenFile(
            "efficiency.json",
            mapOf(
                "efficiencyFactor" runs { c -> num(efficiencyFactor(c.activity())) },
                "aerobicDecoupling" runs { c -> num(aerobicDecoupling(c.activity())) }
            )
        )
    }

    @Test
    fun planner() {
        runGoldenFile(
            "planner.json",
            mapOf(
                "proposeNextWorkout" runs { c -> encode(proposeNextWorkout(c.arg<CoachContext>("context"), c.profile())) },
                "buildPlanSkeleton" runs { c -> encode(buildPlanSkeleton(c.arg<PlanSkeletonParams>("params"))) },
                "makeSession" runs { c ->
                    val opts = c.input["opts"]?.jsonObject ?: JsonObject(emptyMap())
                    fun opt(k: String) = opts[k]?.jsonPrimitive?.contentOrNull
                    encode(
                        makeSession(
                            c.arg<WorkoutType>("type"),
                            c.d("durationMin"),
                            c.d("thresholdSpeedMps"),
                            date = opt("date"),
                            rationale = opt("rationale"),
                            description = opt("description")
                        )
                    )
                },
                "resolveRaceDistanceM" runs { c -> num(resolveRaceDistanceM(c.arg<RaceGoal>("goal"))) }
            )
        )
    }

    @Test
    fun seed() {
        runGoldenFile(
            "seed.json",
            mapOf(
                "fitnessSeed" runs { c -> encode(fitnessSeed(c.arg<List<Activity>>("activities"), c.arg<String>("asOf"))) }
            )
        )
    }

    @Test
    fun guardrail() {
        runGoldenFile(
            "guardrail.json",
            mapOf(
                "validatePlan" runs { c -> encode(validatePlan(c.arg<TrainingPlan>("plan"), c.arg<PlanGuardrailContext>("ctx"))) },
                "repairPlan" runs { c -> encode(repairPlan(c.arg<TrainingPlan>("plan"), c.arg<PlanGuardrailContext>("ctx"))) }
            )
        )
    }

    @Test
    fun safety() {
        runGoldenFile(
            "safety.json",
            mapOf(
                "PARQ_QUESTIONS" runs { _ -> encode(PARQ_QUESTIONS) },
                "DISCLAIMER" runs { _ -> JsonPrimitive(DISCLAIMER) },
                "detectRedFlags" runs { c -> encode(detectRedFlags(c.arg<RedFlagInput>("input"))) },
                "shouldHalt" runs { c -> JsonPrimitive(shouldHalt(c.arg<List<RedFlag>>("flags"))) },
                "screenReadiness" runs { c -> encode(screenReadiness(c.arg<List<Boolean>>("answers"))) },
                "describesInjury" runs { c -> encode(describesInjury(c.arg<String>("text"))) },
                "classifierWarnings" runs { c -> encode(classifierWarnings(c.arg<List<String>>("labels"))) }
            )
        )
    }

    @Test
    fun vdotResolver() {
        runGoldenFile(
            "vdot-resolver.json",
            mapOf(
                "vdotFreshness" runs { c -> encode(vdotFreshness(c.arg<Int>("ageDays"))) },
                "longestTrainingGapDays" runs { c ->
                    encode(longestTrainingGapDays(c.arg<List<TrainingDay>>("dailyLoads"), c.arg<String?>("fromKey"), c.arg("asOf")))
                },
                "resolveCurrentVdot" runs { c -> encode(resolveCurrentVdot(c.arg<ResolveVdotInput>("input"))) }
            )
        )
    }

    @Test
    fun race() {
        runGoldenFile(
            "race.json",
            mapOf(
                "detectRace" runs { c -> encode(detectRace(c.activity(), c.arg<RaceContext>("context"))) },
                "detectRaceResults" runs { c ->
                    encode(
                        detectRaceResults(c.arg<List<Activity>>("activities"), c.arg<RaceResultsContext>("context"), c.arg("detectedAt"))
                    )
                },
                "resolveRaceResults" runs { c ->
                    encode(resolveRaceResults(c.arg<List<RaceResult>>("results"), c.arg<List<RaceOverride>>("overrides")))
                },
                "recalibrateAnchorsFromRaces" runs { c ->
                    val loads = if ("dailyLoads" in c.input) c.arg<List<TrainingDay>>("dailyLoads") else emptyList()
                    encode(recalibrateAnchorsFromRaces(c.profile(), c.arg<List<RaceAnchorRef>>("races"), c.arg("asOfDate"), loads))
                },
                "currentAnchorVdot" runs { c -> num(currentAnchorVdot(c.profile())) }
            )
        )
    }

    @Test
    fun bestEfforts() {
        runGoldenFile(
            "best-efforts.json",
            mapOf(
                "bestEfforts" runs { c -> encode(bestEfforts(c.arg<ActivityStreams>("streams"), c.arg<List<Double>>("distances"))) },
                "activitySegmentEfforts" runs { c -> encode(activitySegmentEfforts(c.activity())) },
                "raceEfforts" runs { c -> encode(raceEfforts(c.arg<List<RaceEffortRef>>("races"))) },
                "buildPersonalRecords" runs { c ->
                    val efforts = c.arg<List<PersonalBestEffort>>("efforts")
                    val window = c.arg<Int?>("newWindowDays")
                    encode(
                        if (window ==
                            null
                        ) {
                            buildPersonalRecords(efforts, c.arg("asOf"))
                        } else {
                            buildPersonalRecords(efforts, c.arg("asOf"), window)
                        }
                    )
                },
                "newPersonalRecords" runs { c ->
                    encode(newPersonalRecords(c.arg<PersonalRecords>("before"), c.arg<PersonalRecords>("after")))
                }
            )
        )
    }

    @Test
    fun readinessGolden() {
        runGoldenFile(
            "readiness.json",
            mapOf(
                "restingHrTrend" runs { c -> encode(restingHrTrend(c.arg<List<WellnessDay>>("days"), c.arg<String>("asOf"))) },
                "readiness" runs { c ->
                    encode(readiness(c.arg<RhrTrend>("rhr"), tsb = c.arg<Double?>("tsb"), acwrFlag = c.arg<AcwrFlag?>("acwrFlag")))
                },
                "proposeNextWorkout" runs { c -> encode(proposeNextWorkout(c.arg<CoachContext>("context"), c.profile())) },
                "validateNextWorkout" runs { c ->
                    encode(validateNextWorkout(c.arg<WorkoutSuggestion>("suggestion"), c.arg<Readiness?>("readiness")))
                }
            )
        )
    }

    @Test
    fun danielsPacesGolden() {
        runGoldenFile(
            "daniels-paces.json",
            mapOf(
                "velocityAtVo2" runs { c -> num(velocityAtVo2(c.d("vo2"))) },
                "danielsPaces" runs { c -> encode(danielsPaces(c.d("vdot"))) }
            )
        )
    }

    private fun GoldenCase.option(key: String): Boolean =
        input["options"]?.jsonObject?.get(key)?.jsonPrimitive?.boolean ?: false

    @Test
    fun danielsAdjustGolden() {
        runGoldenFile(
            "daniels-adjust.json",
            mapOf(
                "detrainingFactor" runs { c -> num(detrainingFactor(c.d("days"), crossTraining = c.option("crossTraining"))) },
                "weightAdjustedVdot" runs { c -> num(weightAdjustedVdot(c.d("vdot"), c.d("preBreakKg"), c.d("currentKg"))) },
                "returnToRunPlan" runs { c -> encode(returnToRunPlan(c.d("breakDays"), c.d("preBreakWeeklyKm"))) },
                "easyDaysAfterRace" runs { c -> encode(easyDaysAfterRace(c.d("distanceM"))) },
                "easyDaysBeforeRace" runs { c -> encode(easyDaysBeforeRace(important = c.option("important"))) },
                "altitudeRaceAdjustmentSec" runs { c ->
                    val distanceM = c.input["options"]?.jsonObject?.get("distanceM")?.jsonPrimitive?.contentOrNull?.toDouble()
                    encode(altitudeRaceAdjustmentSec(c.d("raceSec"), c.d("altitudeM"), distanceM))
                },
                "altitudeTrainingPaceAdjust" runs { c ->
                    encode(altitudeTrainingPaceAdjust(c.arg<AltitudePaces>("paces"), c.d("altitudeM")))
                },
                "normalizeVdotForConditions" runs { c ->
                    encode(normalizeVdotForConditions(c.d("raw"), c.arg<VdotConditions?>("conditions") ?: VdotConditions()))
                }
            )
        )
    }

    @Test
    fun stepsGolden() {
        runGoldenFile(
            "steps.json",
            mapOf(
                "flattenSteps" runs { c -> encode(flattenSteps(c.arg<List<WorkoutStep>>("steps"))) },
                "sessionTotals" runs { c -> encode(sessionTotals(c.arg<List<WorkoutStep>>("steps"))) },
                "describeSteps" runs { c ->
                    JsonPrimitive(describeSteps(c.arg<List<WorkoutStep>>("steps"), c.arg<Units?>("units") ?: Units.METRIC))
                },
                "danielsPoints" runs { c -> num(danielsPoints(c.arg<List<WorkoutStep>>("steps"))) },
                "withSteps" runs { c -> encode(withSteps(c.arg<WorkoutSuggestion>("session"), c.arg<List<WorkoutStep>>("steps"))) },
                "thresholdFromSession" runs { c -> num(thresholdFromSession(c.arg<WorkoutSuggestion>("session"))) },
                "applyHeatToWorkout" runs { c ->
                    encode(applyHeatToWorkout(c.arg<WorkoutSuggestion>("suggestion"), c.arg<HeatAdjustment?>("heat")))
                }
            )
        )
    }

    @Test
    fun workoutsGolden() {
        runGoldenFile(
            "workouts.json",
            mapOf(
                "danielsWorkout" runs { c -> encode(danielsWorkout(c.arg("id"), c.arg<DanielsWorkoutOptions>("options"))) },
                "danielsWorkoutOffered" runs { c -> JsonPrimitive(danielsWorkoutOffered(c.arg("id"), c.d("vdot"))) },
                "breaksBoutLimit" runs { c ->
                    JsonPrimitive(breaksBoutLimit(TemplatePace.valueOf(c.arg<String>("pace")), c.d("distanceM"), c.d("vdot")))
                },
                "workoutsFor" runs { c ->
                    val vdot = c.input["options"]?.jsonObject?.get("vdot")?.jsonPrimitive?.contentOrNull?.toDouble()
                    encode(workoutsFor(c.arg<DanielsWorkoutFamily>("family"), c.d("weeklyKm"), vdot))
                }
            )
        )
    }

    /** repairPlan goldens carry the repaired plan's validation alongside `{ plan, fixed }`. */
    private fun repairWithValidation(c: GoldenCase): JsonElement {
        val ctx = c.arg<PlanGuardrailContext>("ctx")
        val out = repairPlan(c.arg<TrainingPlan>("plan"), ctx)
        return JsonObject(encode(out).jsonObject + ("validation" to encode(validatePlan(out.plan, ctx))))
    }

    @Test
    fun danielsGuardrailGolden() {
        runGoldenFile(
            "daniels-guardrail.json",
            mapOf(
                "LOAD_GUARDRAIL_POLICY" runs { _ -> encode(LOAD_GUARDRAIL_POLICY) },
                "singleRunLimitM" runs { c -> num(singleRunLimitM(c.d("priorMaxM"))) },
                "singleRunSpikes" runs { c ->
                    encode(singleRunSpikes(c.arg<TrainingPlan>("plan"), c.arg<LoadGuardrailContext>("ctx")))
                },
                "sessionHardZone" runs { c -> encode(sessionHardZone(c.arg<WorkoutSuggestion>("session"))) },
                "weekZoneTimeSec" runs { c -> encode(weekZoneTimeSec(c.arg<PlanWeek>("week"))) },
                "validateDanielsLoad" runs { c ->
                    encode(validateDanielsLoad(c.arg<TrainingPlan>("plan"), c.arg<LoadGuardrailContext>("ctx")))
                },
                "validatePlan" runs { c -> encode(validatePlan(c.arg<TrainingPlan>("plan"), c.arg<PlanGuardrailContext>("ctx"))) },
                "repairPlan" runs { c -> repairWithValidation(c) },
                "DANIELS_CAP_POLICY" runs { _ -> encode(DANIELS_CAP_POLICY) },
                "danielsVolumeCaps" runs { c -> encode(danielsVolumeCaps(c.d("weeklyM"))) },
                "sessionWorkVolume" runs { c -> encode(sessionWorkVolume(c.arg<List<WorkoutStep>>("steps"))) },
                "sessionCapFindings" runs { c ->
                    encode(sessionCapFindings(c.arg<WorkoutSuggestion>("session"), c.d("weeklyM")))
                },
                "trimSessionToCaps" runs { c -> encode(trimSessionToCaps(c.arg<WorkoutSuggestion>("session"), c.d("weeklyM"))) },
                "validateDanielsCaps" runs { c -> encode(validateDanielsCaps(c.arg<TrainingPlan>("plan"))) }
            )
        )
    }

    @Test
    fun seasonGolden() {
        runGoldenFile(
            "season.json",
            mapOf(
                "DANIELS_PRIORITY" runs { _ -> encode(DANIELS_PRIORITY) },
                "allocateDanielsPhases" runs { c ->
                    encode(allocateDanielsPhases(c.arg("weeks"), c.arg<DanielsAllocationOptions?>("opts") ?: DanielsAllocationOptions()))
                },
                "danielsEntryOptions" runs { c -> encode(danielsEntryOptions(c.arg<DanielsEntryInput>("input"))) },
                "danielsToPlanPhase" runs { c -> encode(danielsToPlanPhase(c.arg<DanielsPhase>("phase"), c.arg<SeasonWeekRole?>("role"))) },
                "mileageStepKm" runs { c -> num(mileageStepKm(c.arg("runsPerWeek"))) },
                "progressWeeklyKm" runs { c ->
                    num(
                        progressWeeklyKm(
                            c.arg<List<Double>>("history"),
                            c.arg("runsPerWeek"),
                            c.d("peakKm"),
                            c.arg<ProgressOptions?>("opts") ?: ProgressOptions()
                        )
                    )
                },
                "phaseIICapKm" runs { c -> num(phaseIICapKm(c.arg<List<Double>>("phaseIWeeksKm"))) },
                "marathonWeeklyKmRange" runs { c -> encode(marathonWeeklyKmRange(c.d("peakKm"))) },
                "seasonSkeleton" runs { c -> encode(seasonSkeleton(c.arg("weeks"), c.arg<SeasonOptions>("opts"))) }
            )
        )
    }

    @Test
    fun weekTemplateGolden() {
        runGoldenFile(
            "week-template.json",
            mapOf(
                "qualityCountForRunDays" runs { c -> encode(qualityCountForRunDays(c.arg("runDays"), c.arg<RaceDistance?>("distance"))) },
                "stridesDue" runs { c -> JsonPrimitive(stridesDue(c.arg<DanielsPhase>("phase"), c.arg<Int?>("phaseWeek") ?: 1)) },
                "weekTemplate" runs { c ->
                    encode(
                        weekTemplate(
                            c.arg<PlanPreferences>("prefs"),
                            c.arg<DanielsPhase>("danielsPhase"),
                            c.arg<RaceDistance?>("distance"),
                            c.arg<WeekTemplateOptions?>("opts") ?: WeekTemplateOptions()
                        )
                    )
                },
                "templateSpacingViolations" runs { c -> encode(templateSpacingViolations(c.arg<List<WeekTemplateDay>>("days"))) }
            )
        )
    }

    @Test
    fun marathonGolden() {
        runGoldenFile(
            "marathon.json",
            mapOf(
                "vickersModel1" runs { c -> num(vickersModel1(c.d("d"), c.d("t"), c.d("miles"))) },
                "vickersModel2" runs { c -> num(vickersModel2(c.arg<MaximalEffort>("a"), c.arg<MaximalEffort>("b"), c.d("miles"))) },
                "tandaMarathon" runs { c -> num(tandaMarathon(c.d("k"), c.d("p"))) },
                "individualRiegelExponent" runs { c ->
                    encode(individualRiegelExponent(c.arg<List<MaximalEffort>>("efforts"), c.arg<String?>("asOf")))
                },
                "fusePredictions" runs { c -> encode(fusePredictions(c.arg<List<FusionInput>>("inputs"), c.arg<Double?>("extraSd"))) },
                "marathonTrainingPaceSecPerKm" runs { c ->
                    num(marathonTrainingPaceSecPerKm(c.d("vdot"), c.arg<Double?>("weeklyKm"), c.arg<Double?>("vickersMarathonSec")))
                }
            )
        )
    }

    @Test
    fun taperGolden() {
        runGoldenFile(
            "taper.json",
            mapOf(
                "taperDistanceClass" runs { c -> encode(taperDistanceClass(c.arg<RaceDistanceOrMetres>("distance"))) },
                "taperLengthDays" runs { c -> encode(taperLengthDays(c.arg<RaceDistanceOrMetres>("distance"), c.arg("blockWeeks"))) },
                "taperWeekCuts" runs { c -> encode(taperWeekCuts(c.arg("lengthDays"))) },
                "raceWeek" runs { c ->
                    encode(raceWeek(c.arg<RaceDistanceOrMetres>("distance"), c.arg<RaceImportance?>("importance") ?: RaceImportance.GOAL))
                },
                "goalRaceSession" runs { c -> encode(goalRaceSession(c.arg<GoalRaceOptions>("o"))) },
                "cutQualitySession" runs { c -> noProse(encode(cutQualitySession(c.arg<WorkoutSuggestion>("session"), c.d("q")))) },
                "applyTaper" runs { c ->
                    taperProjection(applyTaper(fromTaperRows(c.input.getValue("weeks")), c.arg<ApplyTaperOptions>("o")))
                },
                "taperSummaryOf" runs { c ->
                    encode(taperSummaryOf(fromTaperRows(c.input.getValue("weeks")), c.arg<TaperSummaryOptions>("o")))
                },
                "validateTaper" runs { c -> encode(validateTaper(c.arg<TaperSummary>("t"))) },
                "validateDanielsTaper" runs { c ->
                    val plan = c.input.getValue("plan").jsonObject
                    val shell = goldenJson.decodeFromJsonElement(
                        TrainingPlan.serializer(),
                        JsonObject(plan + ("weeks" to JsonArray(emptyList())))
                    )
                    encode(validateDanielsTaper(shell.copy(weeks = fromTaperRows(plan.getValue("weeks")))))
                }
            )
        )
    }

    @Test
    fun danielsPlanGolden() {
        runGoldenFile(
            "daniels-plan.json",
            mapOf(
                "buildDanielsPlan" runs { c -> danielsPlanView(buildDanielsPlan(c.arg<DanielsPlanParams>("params"))) },
                "weekEmphasis" runs { c ->
                    encode(
                        weekEmphasis(
                            c.arg<TaperDistance>("cls"),
                            c.arg<DanielsPhase>("phase"),
                            c.arg("phaseWeek"),
                            c.arg("rotationWeek"),
                            c.arg<Boolean?>("build") ?: false
                        )
                    )
                },
                "structuredSessionTss" runs { c -> num(structuredSessionTss(c.arg<List<WorkoutStep>>("steps"), c.d("threshold"))) },
                "marathon2QWeek" runs { c -> encode(marathon2QWeek(c.arg("weeksToRace"), c.arg<Boolean?>("extraLongRuns") ?: false)) },
                "extraLongRunRefusal" runs { c -> extraLongRunView(c.arg("check")) },
                "marathonTrainingVdot" runs { c ->
                    num(marathonTrainingVdot(c.arg("weeksToRace"), c.d("currentVdot"), c.arg<Double?>("goalVdot")))
                },
                "marathonBaseWeeks" runs { c ->
                    encode(marathonBaseWeeks(c.arg("weeks"), c.arg<DanielsAllocationOptions?>("entry") ?: DanielsAllocationOptions()))
                },
                "marathonLong30kWeeks" runs { c -> encode(marathonLong30kWeeks(c.arg("weeks"), c.arg("count"))) }
            )
        )
    }

    @Test
    fun planInputsGolden() {
        runGoldenFile(
            "plan-inputs.json",
            mapOf(
                "danielsPlanInputs" runs { c ->
                    encode(danielsPlanInputs(goldenJson.decodeFromJsonElement(DanielsPlanInputsParams.serializer(), c.input)))
                },
                "buildAthletePlan" runs { c ->
                    val (result, baseline) = buildAthletePlan(
                        danielsPlanInputs(c.arg<DanielsPlanInputsParams>("inputs")),
                        AthletePlanParams(
                            goal = c.arg<RaceGoal>("goal"),
                            startDate = "2027-01-04",
                            weeks = c.arg("weeks"),
                            asOf = "2026-07-09T00:00:00Z",
                            planId = "golden"
                        )
                    )
                    JsonObject(
                        mapOf(
                            "baseline" to encode(baseline),
                            "methodology" to encode(result.plan.methodology),
                            "weekKm" to encode(result.plan.weeks.map { it.targetDistanceKm }),
                            "danielsPhases" to encode(result.plan.weeks.map { it.danielsPhase })
                        )
                    )
                }
            )
        )
    }

    @Test
    fun matchingGolden() {
        runGoldenFile(
            "matching.json",
            mapOf(
                "intensityLevelOf" runs { c ->
                    val split = c.input.getValue("split").jsonObject
                    fun part(k: String) = split.getValue(k).jsonPrimitive.content.toDouble()
                    encode(intensityLevelOf(PolarizedSeconds(part("easy"), part("moderate"), part("hard"))))
                },
                "plannedIntensityLevel" runs { c -> encode(plannedIntensityLevel(c.arg<WorkoutSuggestion>("session"))) },
                "activityIntensityLevel" runs { c -> encode(activityIntensityLevel(c.activity(), c.profile())) },
                "coverageRatio" runs { c -> num(coverageRatio(c.arg<WorkoutSuggestion>("session"), c.d("distanceM"), c.d("durationSec"))) },
                "planSessions" runs { c -> encode(planSessions(c.arg<TrainingPlan>("plan"))) },
                "matchActivityToSession" runs { c ->
                    encode(matchActivityToSession(c.activity(), c.arg<List<PlannedSession>>("sessions"), c.profile()))
                },
                "matchPlan" runs { c ->
                    encode(
                        matchPlan(
                            c.arg<TrainingPlan>("plan"),
                            c.arg<List<Activity>>("activities"),
                            c.arg<List<PlanProgressOverride>>("overrides"),
                            c.arg("asOf"),
                            c.arg<MatchPlanOptions>("options")
                        )
                    )
                },
                "summarizeProgress" runs { c ->
                    encode(summarizeProgress(c.arg<TrainingPlan>("plan"), c.arg<PlanProgress?>("progress"), c.arg("asOf")))
                }
            )
        )
    }

    @Test
    fun planTextGolden() {
        runGoldenFile(
            "plan-text.json",
            mapOf(
                "sessionStepLines" runs { c -> encode(sessionStepLines(c.arg<List<WorkoutStep>>("steps"), c.arg<Units>("units"))) },
                "sessionPaceText" runs { c -> encode(sessionPaceText(c.arg<WorkoutSuggestion>("session"), c.arg<Units>("units"))) },
                "sessionSummaryText" runs { c -> encode(sessionSummaryText(c.arg<WorkoutSuggestion>("session"), c.arg<Units>("units"))) },
                "glyphText" runs { c -> encode(glyphText(workoutGlyph(c.arg<List<WorkoutStep>>("steps")), c.arg("cols"))) },
                "stripBar" runs { c -> encode(stripBar(c.d("km"), c.d("maxKm"))) },
                "shortDayLabel" runs { c -> encode(shortDayLabel(c.arg<String>("dateKey"))) },
                "planHeaderPlate" runs { c -> encode(planHeaderPlate(c.arg<TrainingPlan>("plan"), c.arg<PlanHeaderOptions>("opts"))) },
                "describeIcsSession" runs { c ->
                    encode(describeIcsSession(c.arg<WorkoutSuggestion>("session"), c.arg<PlanWeek>("week"), c.arg<Units>("units")))
                },
                "planToIcs" runs { c -> encode(planToIcs(c.arg<TrainingPlan>("plan"), c.arg<PlanToIcsOptions>("opts"))) }
            )
        )
    }

    @Test
    fun replanGolden() {
        runGoldenFile(
            "replan.json",
            mapOf(
                "replan" runs { c -> replanScenarioView(c.arg<ReplanScenario>("scenario")) },
                "replanWeekStart" runs { c -> encode(replanWeekStart(c.arg<TrainingPlan>("plan"), c.arg("asOf"))) },
                "replanEntryOptions" runs { c -> encode(replanEntryOptions(c.arg<List<PlanWeek>>("pastWeeks"))) },
                "replanProgress" runs { c ->
                    encode(
                        replanProgress(
                            c.arg<TrainingPlan>("plan"),
                            c.arg<PlanProgress?>("progress"),
                            c.arg<List<String>>("regenerated").toSet()
                        )
                    )
                },
                "metresRunByDay" runs { c -> metresRunView(c.arg("plan"), c.arg("progress"), c.arg("runs")) },
                "planDayDate" runs { c ->
                    encode(planDayDate(c.arg<TrainingPlan>("plan"), c.arg<PlanWeek>("week"), c.arg<PlanDay>("day")))
                }
            )
        )
    }

    /** The VCALENDAR golden is exact bytes: CRLF only, every line at most 75 UTF-8 octets, valid UTF-8 after unfolding. */
    @Test
    fun planToIcsIsExactBytes() {
        val cases = loadGolden("plan-text.json").filter { it.fn == "planToIcs" }
        assertTrue(cases.size >= 2)
        for (c in cases) {
            val actual = planToIcs(c.arg<TrainingPlan>("plan"), c.arg<PlanToIcsOptions>("opts"))
            assertEquals(c.output.jsonPrimitive.content, actual, c.name)
            assertTrue(actual.endsWith("\r\n") && !actual.replace("\r\n", "").contains('\n'), "${c.name}: CRLF line endings")
            actual.split("\r\n").forEach { line -> assertTrue(line.encodeToByteArray().size <= 75, "${c.name}: folded: $line") }
        }
    }

    @Test
    fun safetyTextIsByteEqual() {
        val cases = loadGolden("safety.json")
        val disclaimer = cases.single { it.fn == "DISCLAIMER" }.output.jsonPrimitive.content
        assertEquals(disclaimer, DISCLAIMER)
        val parq = cases.single { it.fn == "PARQ_QUESTIONS" }.output
        assertEquals(encode(PARQ_QUESTIONS), parq)
    }
}
