package org.stride.core.science.golden

import kotlin.test.Test
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.stride.core.science.coach.classifyIllness
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanMethodology
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WellnessDay
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.AthletePlanParams
import org.stride.core.science.plan.CheckpointFlag
import org.stride.core.science.plan.DanielsPlanInputsParams
import org.stride.core.science.plan.DayReadiness
import org.stride.core.science.plan.DisruptionOptions
import org.stride.core.science.plan.DisruptionResult
import org.stride.core.science.plan.GapCurrentVdot
import org.stride.core.science.plan.GapOptions
import org.stride.core.science.plan.GivenVdot
import org.stride.core.science.plan.HAND
import org.stride.core.science.plan.HeldDays
import org.stride.core.science.plan.IllnessOptions
import org.stride.core.science.plan.PlanHistoryRun
import org.stride.core.science.plan.REPLAN_START
import org.stride.core.science.plan.ReadinessPlanOptions
import org.stride.core.science.plan.ReplanOptions
import org.stride.core.science.plan.ReplanScenario
import org.stride.core.science.plan.TodayAdaptationInput
import org.stride.core.science.plan.TrainingGap
import org.stride.core.science.plan.adaptForGap
import org.stride.core.science.plan.adaptForIllness
import org.stride.core.science.plan.adaptForInjury
import org.stride.core.science.plan.adaptForMissedLongRuns
import org.stride.core.science.plan.adaptPlanForToday
import org.stride.core.science.plan.applyReadinessToPlan
import org.stride.core.science.plan.buildAthletePlan
import org.stride.core.science.plan.checkpointFor
import org.stride.core.science.plan.checkpointVdot
import org.stride.core.science.plan.danielsPlanInputs
import org.stride.core.science.plan.detectGap
import org.stride.core.science.plan.detectRunningGap
import org.stride.core.science.plan.disruptionDanielsPlan
import org.stride.core.science.plan.disruptionHandPlan
import org.stride.core.science.plan.disruptionLived
import org.stride.core.science.plan.effectiveWeekLoads
import org.stride.core.science.plan.evaluateCheckpoint
import org.stride.core.science.plan.extraLongRunsReplaced
import org.stride.core.science.plan.gapBand
import org.stride.core.science.plan.gapReturnDays
import org.stride.core.science.plan.illnessHeld
import org.stride.core.science.plan.livedPlan
import org.stride.core.science.plan.planSessions
import org.stride.core.science.plan.planTrainingVdot
import org.stride.core.science.plan.readinessFlags
import org.stride.core.science.plan.replanHistory
import org.stride.core.science.plan.restoreLongRuns
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.toFixed
import org.stride.core.science.vdot.ResolveVdotInput
import org.stride.core.science.vdot.TrainingDay
import org.stride.core.science.vdot.VdotAdjustmentKind
import org.stride.core.science.vdot.VdotResolverAdjustment
import org.stride.core.science.vdot.VdotSource
import org.stride.core.science.vdot.detrainingFactor
import org.stride.core.science.vdot.resolveCurrentVdot

/**
 * checkpoints.json (PLAN-032) and disruptions.json (PLAN-033), ported in PLAN-061. Part of the golden parity suite;
 * kept in its own class (as PlanVisualsGoldenTest is) so parallel ports do not edit GoldenParityTest.kt.
 */
class AdaptationGoldenTest {
    /**
     * The checkpoints golden plan carries only what checkpoints read (a session's type, date and vdot): fill the
     * schema fields it leaves out so the strict decoder accepts it. None of them is read.
     */
    private fun completePlan(e: JsonElement): TrainingPlan {
        fun JsonObject.with(defaults: Map<String, JsonElement>, edit: (String, JsonElement) -> JsonElement = { _, v -> v }) =
            JsonObject(defaults.filterKeys { it !in this } + mapValues { (k, v) -> edit(k, v) })
        val session = mapOf("title" to JsonPrimitive(""), "description" to JsonPrimitive(""), "rationale" to JsonPrimitive(""))
        val plan = e.jsonObject.with(emptyMap()) { k, v ->
            if (k != "weeks") {
                v
            } else {
                JsonArray(
                    v.jsonArray.map { w ->
                        w.jsonObject.with(mapOf("phase" to JsonPrimitive("build"), "focus" to JsonPrimitive(""))) { wk, wv ->
                            if (wk != "days") {
                                wv
                            } else {
                                JsonArray(
                                    wv.jsonArray.map { d ->
                                        d.jsonObject.with(emptyMap()) { dk, dv ->
                                            if (dk == "sessions") JsonArray(dv.jsonArray.map { it.jsonObject.with(session) }) else dv
                                        }
                                    }
                                )
                            }
                        }
                    }
                )
            }
        }
        return goldenJson.decodeFromJsonElement(TrainingPlan.serializer(), plan)
    }

    /** scripts/science-golden.mts#cpPlan(50): 6 weeks of a T session (Tue) and a long run (Sat) at VDOT 50. */
    private fun cpPlan(): TrainingPlan {
        val start = "2026-06-01"
        val weeks = (0 until 6).map { w ->
            fun session(type: WorkoutType, d: Int): PlanDay {
                val date = DateKeys.addDays(start, w * 7 + d - 1)
                val s = WorkoutSuggestion(type = type, title = "", description = "", rationale = "", date = date, vdot = 50.0)
                return PlanDay(d, sessions = listOf(s))
            }
            PlanWeek(w + 1, PlanPhase.BUILD, "", days = listOf(session(WorkoutType.THRESHOLD, 2), session(WorkoutType.LONG, 6)))
        }
        return TrainingPlan(
            id = "cp",
            createdAt = "2026-05-31T00:00:00Z",
            methodology = PlanMethodology.DANIELS,
            goal = RaceGoal(name = "10k", date = DateKeys.addDays(start, 41)),
            startDate = start,
            endDate = DateKeys.addDays(start, 41),
            weeks = weeks
        )
    }

    @Test
    fun checkpointsGolden() {
        runGoldenFile(
            "checkpoints.json",
            mapOf(
                "planTrainingVdot" runs { c -> encode(planTrainingVdot(completePlan(c.input.getValue("plan")), c.arg("asOf"))) },
                "evaluateCheckpoint" runs { c ->
                    val asOf: String = c.arg("asOf")
                    val e = evaluateCheckpoint(
                        completePlan(c.input.getValue("plan")),
                        c.arg<PlanProgress?>("progress"),
                        resolveCurrentVdot(c.arg<ResolveVdotInput>("resolver")),
                        asOf,
                        c.arg<List<CheckpointFlag>>("flags")
                    )
                    buildJsonObject {
                        put("evaluation", encode(e))
                        put("checkpoint", encode(checkpointFor(e, asOf)))
                    }
                },
                "checkpointVdot" runs { c ->
                    val p = cpPlan()
                    val res = resolveCurrentVdot(c.arg<ResolveVdotInput>("resolver"))
                    encode(checkpointVdot(evaluateCheckpoint(p, null, res, c.arg("asOf")), res))
                },
                "readinessFlags" runs { c ->
                    encode(readinessFlags(c.arg<List<WellnessDay>>("wellness"), c.arg("from"), c.arg("to")))
                }
            )
        )
    }

    /** scripts/science-golden.mts#disruptionSummary. */
    private fun summary(r: DisruptionResult, progress: PlanProgress, asOf: String): Map<String, JsonElement> {
        val plan = r.plan
        return mapOf(
            "reasons" to encode(r.reasons),
            "changes" to encode(r.changes),
            "changed" to JsonPrimitive(r.changed),
            "halted" to JsonPrimitive(r.halted),
            "flags" to encode(r.flags),
            "revision" to encode(plan?.revision),
            "phases" to encode(plan?.weeks?.map { it.phase }),
            "weekLoads" to encode(
                plan?.let { p ->
                    effectiveWeekLoads(p, progress, asOf).map {
                        mapOf(
                            "weekNumber" to it.weekNumber.toDouble(),
                            "km" to toFixed(it.km, 3),
                            "tss" to toFixed(it.tss, 2),
                            "quality" to it.quality.toDouble()
                        )
                    }
                }
            )
        )
    }

    private fun obj(vararg parts: Map<String, JsonElement>): JsonObject = JsonObject(parts.fold(emptyMap()) { a, b -> a + b })

    /** The longer marathon long runs (#1219) go first after a break, an illness or an injury, and when out of reach. */
    private fun longerLongRunsCase(c: GoldenCase): JsonElement {
        val moved: Int? = c.arg("raceMoved")
        val lived = livedPlan(c.arg("scenario")).let { l ->
            // A race date the weeks no longer end on cannot be re-planned.
            val goal = l.plan.goal.let { g -> g.copy(date = g.date?.let { DateKeys.addDays(it, moved ?: 0) }) }
            if (moved == null) l else l.copy(plan = l.plan.copy(goal = goal))
        }
        val note: String? = c.arg("note")
        val days: Int = c.arg("gapDays")
        val opts = DisruptionOptions(lived.asOf, lived.runs)
        val r = when {
            days > 0 -> {
                val first = DateKeys.addDays(lived.asOf, -days)
                val gap = TrainingGap(days, gapBand(days), first, DateKeys.addDays(lived.asOf, -1), false, emptyList())
                val at = GapCurrentVdot(lived.vdot.vdot!!, VdotSource.RACE)
                adaptForGap(lived.plan, lived.progress, gap, GapOptions(opts, AthleteProfile(), at)).result
            }

            note == "head cold" -> adaptForIllness(lived.plan, lived.progress, IllnessOptions(opts, note)).result

            note != null -> adaptForInjury(lived.plan, lived.progress, opts, note)

            else -> adaptForMissedLongRuns(lived.plan, lived.progress, opts)
        }
        fun marks(p: TrainingPlan?) = encode(p?.weeks?.filter { it.extraLongRun == true }?.map { it.weekNumber })
        return obj(mapOf("before" to marks(lived.plan), "after" to marks(r.plan)), summary(r, lived.progress, lived.asOf))
    }

    private fun illnessHeldCase(c: GoldenCase): JsonElement {
        val base = DisruptionOptions(c.arg<String>("asOf"))
        val opts = IllnessOptions(base, c.arg("note"), sickSince = c.arg("sickSince"), symptomFreeSince = c.arg("symptomFreeSince"))
        return encode(illnessHeld(opts))
    }

    private fun longRunsOf(plan: TrainingPlan): JsonElement = encode(
        plan.weeks.filter { it.extraLongRun == true }.map { w ->
            val longs = w.days.flatMap { it.sessions }.filter { it.type == WorkoutType.LONG }
            listOf(w.weekNumber.toDouble()) + longs.map { it.targetDistanceM ?: 0.0 }
        }
    )

    /** An undo puts the plan back, not its longer long runs that are too soon or too long. */
    private fun restoreLongRunsCase(c: GoldenCase): JsonElement {
        val s = livedPlan(c.arg("scenario"))
        val daysAgo: Int? = c.arg("easedDaysAgo")
        val paused: Boolean = c.arg("paused")
        val opts = ReplanOptions(
            s.asOf,
            AthleteProfile(),
            s.runs,
            easedUntil = daysAgo?.let { DateKeys.addDays(s.asOf, -it) },
            held = listOf(HeldDays(s.asOf, s.asOf, stop = false)).filter { paused }
        )
        val r = restoreLongRuns(s.plan, s.plan, s.progress, opts)
        return obj(mapOf("reasons" to encode(r.reasons), "notUntil" to encode(r.plan.longRunsNotUntil), "longRuns" to longRunsOf(r.plan)))
    }

    /** A new plan, with days off before it and the last day without a longer long run the caller knows. */
    private fun newPlanLongerLongRunsCase(c: GoldenCase): JsonElement {
        val off: List<Int>? = c.arg("off")
        val told: Int? = c.arg("told")
        val weeks: Int = c.arg("weeks")
        val runs = replanHistory(c.arg("km")).filter { r ->
            off == null || DateKeys.daysBetween(r.date, REPLAN_START) !in off[0]..off[1]
        }
        val inputs = danielsPlanInputs(
            DanielsPlanInputsParams(AthleteProfile(), runs, DateKeys.addDays(REPLAN_START, -1), GivenVdot(c.arg("vdot"), VdotSource.RACE))
        )
        val goal = RaceGoal(
            distance = RaceDistance.MARATHON,
            name = "marathon",
            date = DateKeys.addDays(REPLAN_START, weeks * 7 - 1),
            preferences = PlanPreferences(runDaysPerWeek = 5, longRunDay = 7, extraLongRuns = true)
        )
        val params = AthletePlanParams(
            goal = goal,
            startDate = REPLAN_START,
            weeks = weeks,
            asOf = REPLAN_START,
            planId = "g",
            extraLongRunsNotUntil = told?.let { DateKeys.addDays(REPLAN_START, it) }
        )
        val r = buildAthletePlan(inputs, params).result
        return obj(
            mapOf("on" to encode(r.extraLongRuns?.on), "notUntil" to encode(r.plan.longRunsNotUntil), "longRuns" to longRunsOf(r.plan))
        )
    }

    /** A new plan made just after, or just before, a longer long run of the plan it replaces. */
    private fun newPlanAfterLongerLongRunCase(c: GoldenCase): JsonElement {
        val scenario: ReplanScenario = c.arg("scenario")
        val weeks: Int = c.arg("weeks")
        val s = livedPlan(scenario)
        val start = if (scenario.asOfDay < 62) DateKeys.addDays(s.asOf, 2) else s.asOf
        val done = extraLongRunsReplaced(s.plan, s.runs, s.asOf)
        val params = AthletePlanParams(
            goal = s.plan.goal.copy(date = DateKeys.addDays(start, weeks * 7 - 1)),
            startDate = start,
            weeks = weeks,
            asOf = s.asOf,
            planId = "g",
            extraLongRunsDone = done
        )
        val r = buildAthletePlan(danielsPlanInputs(DanielsPlanInputsParams(AthleteProfile(), s.runs, s.asOf, s.vdot)), params).result
        return obj(
            mapOf(
                "replaced" to encode(done?.replaced),
                "normalM" to encode(done?.normalM),
                "on" to encode(r.extraLongRuns?.on),
                "notUntil" to encode(r.plan.longRunsNotUntil),
                "longRuns" to longRunsOf(r.plan),
                "weekKm" to encode(r.plan.weeks.take(3).map { it.targetDistanceKm })
            )
        )
    }

    /** A runner who is never exactly on plan, over 18 weeks, checked every morning. */
    private fun longerLongRunsSeasonCase(c: GoldenCase): JsonElement {
        val lived = livedPlan(c.arg("scenario"))
        val shares: List<Double> = c.arg("shares")
        val easy: Double? = c.arg("easy")
        val off: List<Int>? = c.arg("off")
        var plan = lived.plan
        val runs = lived.runs.toMutableList()
        val entries = mutableListOf<PlanProgressEntry>()
        val changes = mutableListOf<String>()
        for (d in 0 until plan.weeks.size * 7 - 1) {
            val asOf = DateKeys.addDays(lived.asOf, d)
            val r = adaptForMissedLongRuns(plan, PlanProgress("g", asOf, entries.toList()), DisruptionOptions(asOf, runs.toList()))
            r.plan?.takeIf { r.changed }?.let {
                plan = it
                changes += "$asOf: ${r.reasons.joinToString(" ")}"
            }
            for (s in planSessions(plan).filter { it.date == asOf && (it.session.targetDistanceM ?: 0.0) > 0 }) {
                if (off != null && d in off[0]..off[1]) {
                    entries += PlanProgressEntry(s.key, s.date, s.index, PlanSessionStatus.MISSED, source = PlanProgressSource.MATCHER)
                    continue
                }
                val marked = s.session.type == WorkoutType.LONG && plan.weeks[d / 7].extraLongRun == true
                val share = shares[entries.size % shares.size]
                val ran = s.session.targetDistanceM!! * if (marked) share else easy ?: share
                runs += PlanHistoryRun(asOf, ran, "run")
                entries += PlanProgressEntry(
                    s.key,
                    s.date,
                    s.index,
                    PlanSessionStatus.COMPLETED,
                    activityId = "a-${s.key}",
                    actualDistanceM = jsRound(ran),
                    source = PlanProgressSource.MATCHER
                )
            }
        }
        return obj(
            mapOf(
                "changes" to encode(changes.toList()),
                "longRuns" to longRunsOf(plan),
                "ranM" to encode(jsRound(runs.maxOf { it.distanceM }))
            )
        )
    }

    /** The rides of the case are training, but not running. */
    private fun runningGapCase(c: GoldenCase): JsonElement {
        val asOf: String = c.arg("asOf")
        val lived = disruptionLived(disruptionHandPlan(c.arg("spec")), 40.0, asOf, c.arg("missed"))
        val rode = c.arg<List<Int>>("rideDays").map { TrainingDay(DateKeys.addDays(asOf, -it), 5400.0) }
        return encode(detectRunningGap(lived.progress, lived.dailyLoads + rode, lived.dailyLoads, asOf))
    }

    /** The resolver's factor covers the rest days, the break from running is longer: one factor in all. */
    private fun gapVdotAfterRidesCase(c: GoldenCase): JsonElement {
        val asOf: String = c.arg("asOf")
        val days: Int = c.arg("days")
        val rested: Int = c.arg("rested")
        val factor = detrainingFactor(rested.toDouble())
        val hand = disruptionHandPlan(HAND)
        val plan = hand.copy(goal = hand.goal.copy(goalTimeSec = 2400.0))
        val gap = TrainingGap(days, gapBand(days), DateKeys.addDays(asOf, -days), DateKeys.addDays(asOf, -1), false, emptyList())
        val applied = VdotResolverAdjustment(VdotAdjustmentKind.DETRAINING, applied = true, factor = factor, gapDays = rested, note = "")
        val current = GapCurrentVdot(
            toFixed(c.arg<Double>("vdot") * factor, 1),
            VdotSource.RACE,
            if (rested > 0) listOf(applied) else emptyList()
        )
        val r = adaptForGap(plan, null, gap, GapOptions(DisruptionOptions(asOf), AthleteProfile(), current))
        return obj(
            mapOf(
                "vdot" to encode(r.vdot),
                "suggestedGoalSec" to encode(r.suggestedGoalSec),
                "reason" to encode(r.result.reasons.first())
            )
        )
    }

    @Test
    fun disruptionsGolden() {
        val low = DayReadiness(ReadinessLevel.LOW, 40)
        runGoldenFile(
            "disruptions.json",
            mapOf(
                "gapBand" runs { c -> encode(gapBand(c.arg("days"))) },
                "gapReturnDays" runs { c -> encode(gapReturnDays(c.arg("days"))) },
                "classifyIllness" runs { c -> encode(classifyIllness(c.arg<String>("text"))) },
                "detectGap" runs { c ->
                    val plan = disruptionHandPlan(c.arg("spec"))
                    val asOf: String = c.arg("asOf")
                    val lived = disruptionLived(plan, 40.0, asOf, c.arg("missed"))
                    encode(detectGap(lived.progress, lived.dailyLoads, asOf))
                },
                "detectRunningGap" runs ::runningGapCase,
                "gapVdotAfterRides" runs ::gapVdotAfterRidesCase,
                "adaptForGap" runs { c ->
                    val hand = c.arg<String>("kind") == "hand"
                    val asOf: String = c.arg("asOf")
                    val plan = if (hand) disruptionHandPlan(HAND) else disruptionDanielsPlan()
                    val lived = disruptionLived(plan, if (hand) 40.0 else 50.0, asOf, c.arg("missed"))
                    val gap = detectGap(lived.progress, lived.dailyLoads, asOf)
                    val r = adaptForGap(
                        plan,
                        lived.progress,
                        gap,
                        GapOptions(
                            base = DisruptionOptions(asOf, lived.runs),
                            profile = AthleteProfile(),
                            currentVdot = GapCurrentVdot(50.0, VdotSource.RACE)
                        )
                    )
                    obj(
                        mapOf(
                            "gap" to encode(gap),
                            "vdot" to encode(r.vdot),
                            "predictionWidenPct" to encode(r.predictionWidenPct),
                            "suggestedGoalSec" to encode(r.suggestedGoalSec),
                            "moveRace" to encode(r.moveRace),
                            "returnPhases" to encode(r.returnPlan?.phases)
                        ),
                        summary(r.result, lived.progress, asOf)
                    )
                },
                "adaptForIllness" runs { c ->
                    val asOf: String = c.arg("asOf")
                    val plan = disruptionHandPlan(HAND)
                    val lived = disruptionLived(plan, 40.0, asOf, 0)
                    val r = adaptForIllness(
                        plan,
                        lived.progress,
                        IllnessOptions(
                            base = DisruptionOptions(asOf),
                            note = c.arg("note"),
                            sickSince = c.arg("sickSince"),
                            symptomFreeSince = c.arg("symptomFreeSince")
                        )
                    )
                    obj(
                        mapOf("kind" to encode(r.kind), "qualityFrom" to encode(r.qualityFrom)),
                        summary(r.result, lived.progress, asOf)
                    )
                },
                "adaptPlanForToday" runs { c ->
                    val asOf: String = c.arg("asOf")
                    val plan = disruptionHandPlan(c.arg("spec"), easyMin = c.arg("easyMin"))
                    val lived = disruptionLived(plan, 40.0, asOf, c.arg("missed"))
                    val r = adaptPlanForToday(
                        TodayAdaptationInput(
                            plan = plan,
                            progress = lived.progress,
                            gap = GapOptions(
                                DisruptionOptions(asOf, lived.runs),
                                AthleteProfile(),
                                GapCurrentVdot(45.0, VdotSource.RACE)
                            ),
                            dailyLoads = lived.dailyLoads,
                            note = c.arg("note"),
                            readiness = emptyMap(),
                            sickSince = c.arg("since"),
                            symptomFreeSince = c.arg("since")
                        )
                    )
                    obj(mapOf("reasons" to encode(r.reasons), "changes" to encode(r.changes), "today" to encode(r.today)))
                },
                "illnessHeld" runs { c -> illnessHeldCase(c) },
                "adaptForInjury" runs { c ->
                    val asOf: String = c.arg("asOf")
                    val plan = disruptionHandPlan(HAND)
                    val lived = disruptionLived(plan, 40.0, asOf, c.arg("missed"))
                    val r = adaptForInjury(plan, lived.progress, DisruptionOptions(asOf), c.arg("note"))
                    obj(summary(r, lived.progress, asOf))
                },
                "longerLongRuns" runs { c -> longerLongRunsCase(c) },
                "longerLongRunsSeason" runs { c -> longerLongRunsSeasonCase(c) },
                "restoreLongRuns" runs { c -> restoreLongRunsCase(c) },
                "newPlanLongerLongRuns" runs { c -> newPlanLongerLongRunsCase(c) },
                "newPlanAfterLongerLongRun" runs { c -> newPlanAfterLongerLongRunCase(c) },
                "applyReadinessToPlan" runs { c ->
                    val asOf: String = c.arg("asOf")
                    val phases = c.arg<List<PlanPhase>>("phases")
                    val spec = if (phases.isNotEmpty()) listOf("REQEERL", "REQEERX") else listOf("REQEERL", "REQEERL", "REQEERL", "REEEERX")
                    val plan = disruptionHandPlan(spec, phases)
                    val lived = disruptionLived(plan, 40.0, asOf, c.arg("missed"))
                    val readiness = c.arg<List<String>>("lowDays").associateWith { low }
                    val r = applyReadinessToPlan(plan, lived.progress, ReadinessPlanOptions(DisruptionOptions(asOf), readiness))
                    obj(
                        mapOf("deferred" to encode(r.deferred), "deload" to JsonPrimitive(r.deload)),
                        summary(r.result, lived.progress, asOf)
                    )
                }
            )
        )
    }
}
