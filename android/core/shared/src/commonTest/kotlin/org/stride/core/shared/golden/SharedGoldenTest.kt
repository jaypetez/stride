package org.stride.core.shared.golden

import kotlin.test.Test
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.stride.core.model.Activity
import org.stride.core.model.ActivityMetrics
import org.stride.core.model.DailyWellness
import org.stride.core.model.UnitSystem
import org.stride.core.science.plan.DanielsPlanParams
import org.stride.core.science.plan.buildDanielsPlan
import org.stride.core.science.vdot.VdotResolution
import org.stride.core.shared.coach.AllowedFacts
import org.stride.core.shared.coach.CoachFacts
import org.stride.core.shared.coach.HoldSamples
import org.stride.core.shared.coach.PLAN_TODAY
import org.stride.core.shared.coach.PaceFacts
import org.stride.core.shared.coach.Samples
import org.stride.core.shared.coach.TrainingLimit
import org.stride.core.shared.coach.TrendInputs
import org.stride.core.shared.coach.buildActivityFacts
import org.stride.core.shared.coach.buildPlanFacts
import org.stride.core.shared.coach.buildTrendFacts
import org.stride.core.shared.coach.checkReplyNumbers
import org.stride.core.shared.coach.coachUserPrompt
import org.stride.core.shared.coach.keepsToLimit
import org.stride.core.shared.coach.unverifiedNumbers
import org.stride.core.shared.demo.DemoActivity
import org.stride.core.shared.demo.DemoDataGenerator

/**
 * The Kotlin-generated goldens (IOS-013): `demo-season.json` pins the demo season and `coach-facts.json` the coach's
 * FACTS builders and the number check. Both use the `{ meta, cases: [{ name, fn, input, output }] }` shape of the
 * TypeScript goldens, so the iOS facade's bridge tests (IOS-014) can replay the inputs.
 */
class SharedGoldenTest {
    private val json = Json {
        explicitNulls = false
        encodeDefaults = true
    }

    private fun doc(description: String, cases: List<JsonObject>): JsonObject = buildJsonObject {
        put(
            "meta",
            buildJsonObject {
                put("generator", "android/core/shared SharedGoldenTest (Kotlin; no TypeScript twin)")
                put("update", "./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true")
                put("description", description)
            }
        )
        put("cases", JsonArray(cases))
    }

    private fun case(name: String, fn: String, input: JsonObject, output: JsonElement) = buildJsonObject {
        put("name", name)
        put("fn", fn)
        put("input", input)
        put("output", output)
    }

    // ---- demo-season.json ----

    private fun DoubleArray?.digest(): JsonElement = if (this == null) {
        JsonNull
    } else {
        buildJsonObject {
            put("count", size)
            put("sum", sum())
            put("first", firstOrNull())
            put("last", lastOrNull())
        }
    }

    /** One activity: its summary as stored, its laps' count and totals, and a digest of each 5 s stream. */
    private fun activityOutput(a: DemoActivity): JsonObject = buildJsonObject {
        json.encodeToJsonElement(Activity.serializer(), a.activity).jsonObject.forEach { (k, v) -> put(k, v) }
        put(
            "laps",
            buildJsonObject {
                put("count", a.laps.size)
                put("distanceM", a.laps.sumOf { it.distanceM })
                put("durationSec", a.laps.sumOf { it.durationSec })
                put("avgHrSum", a.laps.sumOf { it.avgHr ?: 0.0 })
            }
        )
        put(
            "streams",
            a.streams?.let { s ->
                buildJsonObject {
                    put("timeSec", s.timeSec.digest())
                    put("heartRate", s.heartRate.digest())
                    put("speedMps", s.speedMps.digest())
                    put("distanceM", s.distanceM.digest())
                    put("altitudeM", s.altitudeM.digest())
                    put("cadenceSpm", s.cadenceSpm.digest())
                }
            } ?: JsonNull
        )
        // MAP-004: the synthetic route and the (seq, distanceM) it is drawn from, so the TypeScript engine can
        // replay it (packages/core/test/demo-routes.test.ts).
        put(
            "route",
            a.route?.let { polyline ->
                buildJsonObject {
                    put("seq", DemoDataGenerator.routeSeq(a.activity.id))
                    put("distanceM", a.activity.distanceM)
                    put("polyline", polyline)
                }
            } ?: JsonNull
        )
    }

    private fun demoCase(name: String, today: String, seed: Long): JsonObject {
        val data = DemoDataGenerator.generate(LocalDate.parse(today), seed)
        val output = buildJsonObject {
            put("activities", JsonArray(data.activities.map(::activityOutput)))
            put("wellness", json.encodeToJsonElement(ListSerializer(DailyWellness.serializer()), data.wellness))
        }
        val input = buildJsonObject {
            put("today", today)
            put("seed", seed)
        }
        return case(name, "DemoDataGenerator.generate", input, output)
    }

    @Test
    fun demoSeasonGolden() {
        checkKotlinGolden(
            "demo-season.json",
            doc(
                "The synthetic demo season (MVP-020) both apps load in demo mode: every activity summary, lap totals, " +
                    "a digest (count, sum, first, last) of each 5-second stream, each outdoor run's synthetic route (MAP-004), " +
                    "and the daily wellness.",
                listOf(demoCase("26 weeks to a Thursday (the default seed)", "2026-12-10", DemoDataGenerator.DEFAULT_SEED))
            )
        )
    }

    // ---- coach-facts.json ----

    private fun facts(f: CoachFacts): JsonElement = Json.parseToJsonElement(f.toJson())

    private fun unitsOf(u: UnitSystem) = json.encodeToJsonElement(UnitSystem.serializer(), u)

    private fun activityCase(name: String, units: UnitSystem, zone: String): JsonObject = case(
        name,
        "buildActivityFacts",
        buildJsonObject {
            put("activity", json.encodeToJsonElement(Activity.serializer(), Samples.activity))
            put("metrics", json.encodeToJsonElement(ActivityMetrics.serializer(), Samples.metrics))
            put("units", unitsOf(units))
            put("zone", zone)
        },
        facts(buildActivityFacts(Samples.detail, units, TimeZone.of(zone)))
    )

    private fun trendCase(name: String, inputs: TrendInputs, vdot: Double?, units: UnitSystem): JsonObject = case(
        name,
        "buildTrendFacts",
        buildJsonObject {
            put("today", json.encodeToJsonElement(TrendInputs.serializer(), inputs))
            put("vdot", vdot)
            put("units", unitsOf(units))
        },
        facts(buildTrendFacts(inputs, vdot, units))
    )

    /** The plan is `buildDanielsPlan(planParams)` (pinned by daniels-plan.json); `legacy` drops its methodology. */
    private fun planCase(
        name: String,
        today: String,
        units: UnitSystem,
        vdot: VdotResolution? = null,
        adaptations: List<String> = emptyList(),
        legacy: Boolean = false
    ): JsonObject {
        val built = buildDanielsPlan(Samples.danielsParams).plan
        val plan = if (legacy) built.copy(methodology = null) else built
        return case(
            name,
            "buildPlanFacts",
            buildJsonObject {
                put("planParams", json.encodeToJsonElement(DanielsPlanParams.serializer(), Samples.danielsParams))
                put("legacy", legacy)
                put("today", today)
                put("units", unitsOf(units))
                put("vdot", vdot?.let { json.encodeToJsonElement(VdotResolution.serializer(), it) } ?: JsonNull)
                put("adaptations", JsonArray(adaptations.map(::JsonPrimitive)))
            },
            facts(buildPlanFacts(plan, today, units, vdot, adaptations))
        )
    }

    private fun checkCase(name: String, reply: String, facts: JsonElement): JsonObject {
        val checked = checkReplyNumbers(reply, facts)
        return case(
            name,
            "checkReplyNumbers",
            buildJsonObject {
                put("reply", reply)
                put("facts", facts)
            },
            buildJsonObject {
                put("text", checked.text)
                put("removed", JsonArray(checked.removed.map(::JsonPrimitive)))
                put("rejected", checked.rejected)
            }
        )
    }

    private fun unverifiedCase(name: String, sentence: String, facts: JsonElement): JsonObject = case(
        name,
        "unverifiedNumbers",
        buildJsonObject {
            put("sentence", sentence)
            put("facts", facts)
        },
        buildJsonArray { unverifiedNumbers(sentence, AllowedFacts(facts)).forEach { add(JsonPrimitive(it)) } }
    )

    /** Today's facts as the Today screen shows the day: the adapted sessions, or only the safety message. */
    private fun adaptedPlanCase(name: String, note: String? = null, tired: Boolean = false): JsonObject {
        val facts = buildPlanFacts(
            Samples.danielsPlan,
            PLAN_TODAY,
            UnitSystem.METRIC,
            Samples.vdotResolution,
            adapted = Samples.adapted(note, tired)
        )
        return case(
            name,
            "buildPlanFacts",
            buildJsonObject {
                put("planParams", json.encodeToJsonElement(DanielsPlanParams.serializer(), Samples.danielsParams))
                put("today", PLAN_TODAY)
                put("note", note)
                put("lowReadiness", tired)
            },
            buildJsonObject {
                put("facts", facts(facts))
                put("prompt", coachUserPrompt(facts).substringBefore("FACTS:\n"))
                put("safetyMessage", facts.safetyMessage())
            }
        )
    }

    @Test
    fun coachPlanTodayGolden() {
        checkKotlinGolden(
            "coach-plan-today.json",
            doc(
                "The coach's plan facts on a day Today shows differently from the saved plan: the day's sessions, what was " +
                    "planned and why it changed; after a safety stop only the safety message, which the apps show without " +
                    "asking the model.",
                listOf(
                    adaptedPlanCase("nothing changed: the saved plan's facts"),
                    adaptedPlanCase("low readiness moves the quality session", tired = true),
                    adaptedPlanCase("a cold makes the day easy", note = "runny nose"),
                    adaptedPlanCase("chest pain stops coaching", note = "chest pain on the stairs")
                )
            )
        )
    }

    @Test
    fun coachNumberCheckGolden() {
        val trend = facts(buildTrendFacts(Samples.today, 48.27, UnitSystem.METRIC))
        val lowRatio = facts(buildTrendFacts(Samples.today.copy(acwr = 0.9), 48.27, UnitSystem.METRIC))
        val run = facts(buildActivityFacts(Samples.detail, UnitSystem.METRIC, TimeZone.UTC))
        val plan = facts(buildPlanFacts(Samples.danielsPlan, PLAN_TODAY, UnitSystem.METRIC, Samples.vdotResolution))
        val tired = Json.parseToJsonElement("""{"distance_unit":"km","readiness":55,"duration_min":45}""")
        checkKotlinGolden(
            "coach-number-check.json",
            doc(
                "The unit-aware number check: a number with a unit must be a fact of that unit, number words count, and only a " +
                    "percentage may be 100 times a fraction. Outputs are the numbers that are not facts (empty: the sentence stays).",
                listOf(
                    unverifiedCase("4 runs and 52.4 fitness are not weeks or km", "Aim for 4 more weeks at 52 km a week.", trend),
                    unverifiedCase("the facts' own quantities pass", "You ran 32.4 km in 4 easy runs, about 3 hours.", trend),
                    unverifiedCase("a fraction is not minutes", "Run for 116 minutes.", trend),
                    unverifiedCase("a fraction as a percentage passes", "This week is 116% of your usual load.", trend),
                    unverifiedCase("number words with a unit", "Add ten percent next week and take two rest days.", trend),
                    unverifiedCase("number words that are facts", "Four runs this week, three runs last week.", trend),
                    unverifiedCase("ordinary words are not numbers", "One easy day is one of two good habits.", trend),
                    unverifiedCase("method windows and periods", "Your 42-day fitness rose over the past two weeks.", trend),
                    unverifiedCase("another distance unit", "You ran 10 miles at 5:00 per mile.", run),
                    unverifiedCase("the run's own numbers", "10 km in 50 minutes at 5:00 per km, 151 bpm, on 1 November.", run),
                    unverifiedCase("plan weeks", "This is week 5 of 12.", plan),
                    unverifiedCase("a plan week that is not", "Peak volume comes in week 9.", plan),
                    unverifiedCase("a load ratio of 0.9 is not 90 minutes", "Hold 90 minutes today.", lowRatio),
                    unverifiedCase("a load ratio of 0.9 is 90%", "This week is 90% of your usual load.", lowRatio),
                    unverifiedCase("ranges share their unit", "Run 9 to 10 km, 9-10 km, or between 9 and 10 km.", run),
                    unverifiedCase("compound times are one time", "That took 50 minutes, not 1 hour 20 minutes, 1h20 or 5 min 30 s.", run),
                    unverifiedCase("dates in words", "You ran on 1st Nov 2026, not on November 2 or 1 November 2025.", run),
                    unverifiedCase("another unit of the same kind", "10,000 m is not 3,000 m, and 0.8 hours is not two hours.", run),
                    unverifiedCase("long number words", "You ran one hundred and twenty minutes, then twenty-five more.", run),
                    unverifiedCase("a 400 m split is not a pace", "I reps are 1:42 per 400 m, never 1:42 per km or 4:16 per 400 m.", plan),
                    unverifiedCase("a week label is not a pointer", "Week 5 has 48 km; next week 9 is a lot.", plan),
                    unverifiedCase("reps, step text and rep distances", "Do 5 × 2 min with 1 min jogs, not 6 reps or the 800s.", plan),
                    unverifiedCase("periods that are no window", "Rest for 7 days after the last 9 weeks, not the past 14 days.", trend),
                    unverifiedCase("a score out of 100", "Your readiness is 55/100, so skip hard running today.", tired),
                    unverifiedCase("a score is not the run's minutes", "Readiness is 45/100, 45 out of 100 or 100/100.", tired),
                    unverifiedCase("minutes per km are a pace", "Reps at 2 min/km, 2 minutes per km or 2-minute kilometres.", plan),
                    unverifiedCase(
                        "a pace in minutes that is a fact",
                        "You held 5 min/km, 5 min 0 s per km or 300 seconds per km, not 5 min/mile, 5.1 min/km or 4 to 5 min/km.",
                        run
                    ),
                    unverifiedCase("a speed is not a distance", "You ran 10 km, not at 10 km/h, 10 km per hour or 10 kph.", run),
                    unverifiedCase("seconds per 400 m", "I reps are 102 seconds per 400 m, not 2 minutes per 400 m or 2 min/400 m.", plan),
                    unverifiedCase("80/20 is a name", "Keep the 80/20 balance; do not add 20%.", trend)
                )
            )
        )
    }

    private fun holdCase(name: String, limit: TrainingLimit, paces: PaceFacts?, replies: List<String>): JsonObject = case(
        name,
        "keepsToLimit",
        buildJsonObject {
            put("maxMin", limit.maxMin)
            put("paces", paces?.let { json.encodeToJsonElement(PaceFacts.serializer(), it) } ?: JsonNull)
            put("replies", JsonArray(replies.map(::JsonPrimitive)))
        },
        JsonArray(replies.map { JsonPrimitive(keepsToLimit(it, limit, paces)) })
    )

    @Test
    fun coachHoldCheckGolden() {
        val easy = with(HoldSamples) { easyAllowed + easyAllowedLength + easyBlockedHarder + easyBlockedLonger }
        val rest = HoldSamples.restAllowed + HoldSamples.restBlocked
        checkKotlinGolden(
            "coach-hold-check.json",
            doc(
                "Whether each reply keeps to the day's limit (keepsToLimit): maxMin is the longest run in minutes, 0 for a rest " +
                    "day; without the easy pace no pace or distance passes. Output: one verdict per reply, true when it may be shown.",
                listOf(
                    holdCase("a rest day", TrainingLimit.REST, HoldSamples.paces, rest),
                    holdCase("an easy day", TrainingLimit.EASY, HoldSamples.paces, easy),
                    holdCase("easy-day sentences on a rest day", TrainingLimit.REST, HoldSamples.paces, easy),
                    holdCase("rest-day sentences on an easy day", TrainingLimit.EASY, HoldSamples.paces, rest),
                    holdCase("no easy pace", TrainingLimit.EASY, null, easy),
                    holdCase("a shorter limit", TrainingLimit(30), HoldSamples.paces, easy),
                    holdCase(
                        "paces per mile",
                        TrainingLimit.EASY,
                        HoldSamples.milePaces,
                        easy + "Run 4.6 miles easy today." + "Run 4.8 miles easy today."
                    ),
                    holdCase(
                        "whole replies",
                        TrainingLimit.EASY,
                        HoldSamples.paces,
                        listOf(
                            "Your fitness is 52.4. Keep it easy today.",
                            "Your fitness is 52.4. Do your intervals today.",
                            "- Keep it easy.\n- You could add strides.",
                            ""
                        )
                    )
                )
            )
        )
    }

    @Test
    fun coachFactsGolden() {
        val trend = facts(buildTrendFacts(Samples.today, 48.27, UnitSystem.METRIC))
        val plan = facts(buildPlanFacts(Samples.danielsPlan, PLAN_TODAY, UnitSystem.METRIC, Samples.vdotResolution))
        val quiet = Samples.today.copy(form = null, band = null, acwr = null, acwrFlag = null)
        val cases = listOf(
            activityCase("a 10 km run, metric", UnitSystem.METRIC, "UTC"),
            activityCase("a 10 km run, imperial", UnitSystem.IMPERIAL, "UTC"),
            trendCase("PMC, ACWR and weekly volume with a VDOT", Samples.today, 48.27, UnitSystem.METRIC),
            trendCase("no form yet, imperial, no VDOT", quiet, null, UnitSystem.IMPERIAL),
            planCase(
                "a Daniels half plan in week 5, metric",
                PLAN_TODAY,
                UnitSystem.METRIC,
                Samples.vdotResolution,
                listOf("Re-planned after 5 days off")
            ),
            planCase("the same plan in miles, no resolved VDOT", PLAN_TODAY, UnitSystem.IMPERIAL),
            planCase("a legacy plan has no paces or VDOT", PLAN_TODAY, UnitSystem.METRIC, Samples.vdotResolution, legacy = true),
            planCase("before the plan starts: week 1", "2026-10-01", UnitSystem.METRIC),
            checkCase(
                "an invented number is dropped",
                "Your fitness (CTL) is 52.4 and fatigue is 61. Form sits at -8.7, which is neutral. You should hit 60 km next week.\n" +
                    "This week you ran 32.4 km over 4 runs.",
                trend
            ),
            checkCase("mostly invented: rejected", "Run 70 km. Do 6 x 800 m. Your fitness is 52.4.", trend),
            checkCase("number-free prose is kept", "Nice steady week. Keep the easy days easy.", trend),
            checkCase("a pace not in the facts is dropped", "Today is a threshold day. Hold 3:01 per km.", plan),
            unverifiedCase("rounded, signed and percentage variants pass", "CTL 52, form 8.7 below zero, ACWR 116%.", trend),
            unverifiedCase("zones, list markers and names are not numbers", "1. Keep most running in zone 2 and Z1 for a 10K.", trend),
            unverifiedCase("dates and clock times must be facts", "You could run a half in 1:45:00 on 2027-04-01.", trend),
            unverifiedCase("the plan's paces and VDOT pass", "Threshold at 4:38 per km from your VDOT of 45 (now 46.2).", plan)
        )
        checkKotlinGolden(
            "coach-facts.json",
            doc(
                "The coach's FACTS payloads (MVP-019, PLAN-066) and the number check that drops reply sentences whose " +
                    "numbers are not in the facts; outputs are the exact JSON both apps send and the checked reply.",
                cases
            )
        )
    }
}
