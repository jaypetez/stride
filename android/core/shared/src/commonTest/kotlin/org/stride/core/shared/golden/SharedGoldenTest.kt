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
import org.stride.core.shared.coach.PLAN_TODAY
import org.stride.core.shared.coach.Samples
import org.stride.core.shared.coach.TrendInputs
import org.stride.core.shared.coach.buildActivityFacts
import org.stride.core.shared.coach.buildPlanFacts
import org.stride.core.shared.coach.buildTrendFacts
import org.stride.core.shared.coach.checkReplyNumbers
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
