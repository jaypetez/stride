package org.stride.core.science.golden

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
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
import org.stride.core.science.model.ExperienceLevel
import org.stride.core.science.model.HeatAdjustment
import org.stride.core.science.model.HrZone
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.PmcPoint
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
import org.stride.core.science.plan.DANIELS_CAP_POLICY
import org.stride.core.science.plan.DanielsWorkoutFamily
import org.stride.core.science.plan.DanielsWorkoutOptions
import org.stride.core.science.plan.LOAD_GUARDRAIL_POLICY
import org.stride.core.science.plan.LoadGuardrailContext
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.PlanSkeletonParams
import org.stride.core.science.plan.TemplatePace
import org.stride.core.science.plan.breaksBoutLimit
import org.stride.core.science.plan.buildPlanSkeleton
import org.stride.core.science.plan.danielsPoints
import org.stride.core.science.plan.danielsVolumeCaps
import org.stride.core.science.plan.danielsWorkout
import org.stride.core.science.plan.danielsWorkoutOffered
import org.stride.core.science.plan.describeSteps
import org.stride.core.science.plan.fitnessSeed
import org.stride.core.science.plan.flattenSteps
import org.stride.core.science.plan.repairPlan
import org.stride.core.science.plan.sessionCapFindings
import org.stride.core.science.plan.sessionHardZone
import org.stride.core.science.plan.sessionTotals
import org.stride.core.science.plan.sessionWorkVolume
import org.stride.core.science.plan.singleRunLimitM
import org.stride.core.science.plan.singleRunSpikes
import org.stride.core.science.plan.trimSessionToCaps
import org.stride.core.science.plan.validateDanielsCaps
import org.stride.core.science.plan.validateDanielsLoad
import org.stride.core.science.plan.validateNextWorkout
import org.stride.core.science.plan.validatePlan
import org.stride.core.science.plan.weekZoneTimeSec
import org.stride.core.science.plan.withSteps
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
import org.stride.core.science.vdot.ResolveVdotInput
import org.stride.core.science.vdot.TrainingDay
import org.stride.core.science.vdot.VdotConditions
import org.stride.core.science.vdot.altitudeRaceAdjustmentSec
import org.stride.core.science.vdot.altitudeTrainingPaceAdjust
import org.stride.core.science.vdot.danielsPaces
import org.stride.core.science.vdot.detrainingFactor
import org.stride.core.science.vdot.easyDaysAfterRace
import org.stride.core.science.vdot.easyDaysBeforeRace
import org.stride.core.science.vdot.longestTrainingGapDays
import org.stride.core.science.vdot.normalizeVdotForConditions
import org.stride.core.science.vdot.predictRaceTimeSec
import org.stride.core.science.vdot.resolveCurrentVdot
import org.stride.core.science.vdot.returnToRunPlan
import org.stride.core.science.vdot.thresholdSpeedFromVdot
import org.stride.core.science.vdot.trainingSpeeds
import org.stride.core.science.vdot.vdotFreshness
import org.stride.core.science.vdot.vdotFromEffort
import org.stride.core.science.vdot.velocityAtVo2
import org.stride.core.science.vdot.weightAdjustedVdot
import org.stride.core.science.wellness.readiness
import org.stride.core.science.wellness.restingHrTrend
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
    fun safetyTextIsByteEqual() {
        val cases = loadGolden("safety.json")
        val disclaimer = cases.single { it.fn == "DISCLAIMER" }.output.jsonPrimitive.content
        assertEquals(disclaimer, DISCLAIMER)
        val parq = cases.single { it.fn == "PARQ_QUESTIONS" }.output
        assertEquals(encode(PARQ_QUESTIONS), parq)
    }
}
