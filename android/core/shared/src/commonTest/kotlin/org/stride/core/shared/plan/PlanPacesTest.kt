package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.science.vdot.VdotSource
import org.stride.core.science.vdot.VdotTimeTrial
import org.stride.core.shared.coach.Samples
import org.stride.core.shared.demo.DemoDataGenerator
import org.stride.core.shared.golden.checkKotlinGolden
import org.stride.core.shared.race.ExpectedConditions
import org.stride.core.shared.race.HeatStatus
import org.stride.core.shared.race.TimeTrialCheck
import org.stride.core.shared.race.TimeTrialDistance
import org.stride.core.shared.race.TimeTrialDraft
import org.stride.core.shared.race.TimeTrialForms
import org.stride.core.shared.race.TimeTrialProblem
import org.stride.core.shared.race.TimeTrialText
import org.stride.core.shared.race.VdotUserInputs

/**
 * Plan → Paces (IOS-127): the paces and the weather, the time-trial form, and what a time trial does to the fitness score.
 * It writes contracts/science-golden/plan-paces.json, which the iOS facade replays.
 */
class PlanPacesTest {
    private val json = Json {
        explicitNulls = false
        encodeDefaults = true
    }
    private val today = "2026-11-25"
    private val trial = VdotTimeTrial("tt-2026-11-22-5012m-1310s", "2026-11-22", 5_012.0, 1_310.4, 300.0, 20.4, 12.0)
    private val usual = VdotTimeTrial("tt-2026-11-20-10000m-2700s", "2026-11-20", 10_000.0, 2_700.0)

    private fun <T> tree(serializer: KSerializer<T>, value: T): JsonElement = json.encodeToJsonElement(serializer, value)

    private fun seconds(range: String): List<Int> = range.split("–").map { p -> p.split(":").let { it[0].toInt() * 60 + it[1].toInt() } }

    @Test
    fun heatOnlyEverSlowsAPace() {
        val weathers = (10..45 step 5).flatMap { temp -> (-10..temp step 5).map { ExpectedConditions(temp.toDouble(), it.toDouble()) } }
        for (weather in weathers) {
            for (vdot in listOf(30.0, 45.3, 62.0)) {
                assertOnlySlower(PlanPacing.build(vdot, imperial = false, weather))
                assertOnlySlower(PlanPacing.build(vdot, imperial = true, weather))
            }
        }
    }

    private fun assertOnlySlower(shown: PlanPaces) {
        val weather = assertNotNull(shown.weather)
        for (row in shown.rows) {
            val inHeat = seconds(row.inHeat ?: continue)
            assertTrue(weather.heat.status != HeatStatus.TOO_HOT, "no pace when it is too hot")
            val usual = seconds(row.range)
            assertTrue(inHeat.first() >= usual.first() && inHeat.last() >= usual.last(), "${weather.conditions}: $row")
        }
    }

    @Test
    fun theWeatherStaysWithinItsLimits() {
        var c = HeatSteps.START
        assertEquals(12.0, HeatSteps.withTemp(c, 12.0).dewPointC, "never above the temperature")
        repeat(60) { c = HeatSteps.withTemp(c, c.tempC + 1) }
        assertEquals(HeatSteps.MAX_TEMP_C, c.tempC)
        repeat(60) { c = HeatSteps.withDewPoint(c, c.dewPointC + 1) }
        assertEquals(c.tempC, c.dewPointC)
        val weather = assertNotNull(PlanPacing.build(45.0, imperial = true, c).weather)
        assertTrue(!weather.canWarm && !weather.canDampen && weather.canCool && weather.canDry)
        assertEquals("113 °F", weather.tempText)
    }

    @Test
    fun whatCannotBeReadOrRunIsRefusedWithAReason() {
        fun problem(draft: TimeTrialDraft) = TimeTrialForms.check(draft, today, imperial = false).also { assertNull(it.trial) }
        assertEquals(TimeTrialProblem.DISTANCE, problem(TimeTrialDraft(today, null, "abc", "20:00")).problem)
        assertEquals(TimeTrialProblem.TIME, problem(TimeTrialDraft(today, time = "fast")).problem)
        for (draft in listOf(
            TimeTrialDraft(today, time = "0:30"),
            TimeTrialDraft(today, null, "80", "4:00:00"),
            TimeTrialDraft("2026-11-26", time = "20:00")
        )) {
            val refused = problem(draft)
            assertEquals(TimeTrialProblem.RULE, refused.problem)
            assertTrue(!refused.message.isNullOrBlank())
        }
    }

    @Test
    fun whatIsNotTouchedKeepsItsStoredValue() {
        val draft = TimeTrialForms.draft(trial, imperial = false)
        assertEquals(trial, TimeTrialForms.check(draft, today, imperial = false).trial)
        val slower = assertNotNull(TimeTrialForms.check(draft.copy(time = "21:20"), today, imperial = false).trial)
        assertEquals(trial.copy(id = slower.id, timeSec = 1_280.0), slower)
        val cooler = assertNotNull(TimeTrialForms.check(draft.copy(tempC = 8), today, imperial = false).trial)
        assertEquals(listOf(8.0, null, 300.0), listOf(cooler.tempC, cooler.dewPointC, cooler.altitudeM), "the old dew point goes")
    }

    @Test
    fun aTimeTrialSetsTheFitnessScoreAndRemovingItSetsItBack() {
        val season = DemoDataGenerator.generate(LocalDate.parse(today))
        val rows = AdaptRows(activities = season.activities.map { it.activity })
        val plan = Samples.danielsPlan
        fun source(rows: AdaptRows): FitnessSource? {
            val sources = rows.sources(plan, today, TimeZone.UTC)
            return PlanAdapt.inputs(plan, sources, today, "${today}T07:00:00Z").resolved.fitnessSource(imperial = false)
        }
        assertNull(rows.planVdot(today, TimeZone.UTC), "without one a plan is built from training")
        val before = source(rows)

        val fast = VdotTimeTrial("a", "2026-11-22", 5_000.0, 1_140.0)
        val with = rows.copy(vdotInputs = VdotUserInputs(listOf(fast)))
        val after = assertNotNull(source(with))
        assertEquals(VdotSource.TIME_TRIAL, after.source)
        assertEquals(listOf("2026-11-22", "5 km", "19:00"), listOf(after.date, after.distanceText, after.timeText))
        assertTrue(after.vdotText != before?.vdotText)
        val given = assertNotNull(with.planVdot(today, TimeZone.UTC))
        assertEquals(VdotSource.TIME_TRIAL, given.source)
        assertEquals(after.vdotText.toDouble(), assertNotNull(given.vdot), absoluteTolerance = 0.051)

        assertEquals(before, source(with.copy(vdotInputs = VdotUserInputs())))
    }

    @Test
    fun planPacesGolden() {
        val weathers = listOf(null, HeatSteps.START, ExpectedConditions(12.0, 8.0), ExpectedConditions(40.0, 28.0))
        val moves = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1, -10 to 0, 30 to 0, 0 to 30)
        val drafts = listOf(
            TimeTrialDraft(today, time = "21:50"),
            TimeTrialDraft(today, time = "21:50", tempC = 24),
            TimeTrialDraft(today, null, "3.1", "21:50"),
            TimeTrialDraft(today, null, "", "21:50"),
            TimeTrialDraft(today, time = ""),
            TimeTrialDraft(today, time = "0:30"),
            TimeTrialDraft(today, 3_000.0, time = "5:00:01"),
            TimeTrialDraft("2026-11-26", time = "21:50"),
            TimeTrialForms.draft(trial, imperial = false),
            TimeTrialForms.draft(trial, imperial = false).copy(time = "21:20", tempC = 8)
        )
        val cases = buildJsonArray {
            for (imperial in listOf(false, true)) {
                val units = if (imperial) "imperial" else "metric"
                for (c in weathers) {
                    add(
                        case("paces at 45.3, $units, ${c?.run { "$tempC/$dewPointC" } ?: "no weather"}", "planPaces", {
                            put("vdot", 45.3)
                            put("imperial", imperial)
                            put("conditions", c?.let { tree(ExpectedConditions.serializer(), it) } ?: JsonNull)
                        }, tree(PlanPaces.serializer(), PlanPacing.build(45.3, imperial, c)))
                    )
                }
                drafts.forEachIndexed { i, draft ->
                    add(
                        case("form ${i + 1}, $units", "checkTrial", {
                            put("draft", tree(TimeTrialDraft.serializer(), draft))
                            put("today", today)
                            put("imperial", imperial)
                        }, tree(TimeTrialCheck.serializer(), TimeTrialForms.check(draft, today, imperial)))
                    )
                }
                for (t in listOf(trial, usual)) {
                    val input: JsonObjectBuilder.() -> Unit = {
                        put("trial", tree(VdotTimeTrial.serializer(), t))
                        put("today", today)
                        put("imperial", imperial)
                    }
                    add(case("${t.id}, $units", "trialDraft", input, tree(TimeTrialDraft.serializer(), TimeTrialForms.draft(t, imperial))))
                    val text = tree(TimeTrialText.serializer(), TimeTrialForms.text(t, imperial))
                    add(case("${t.id} as text, $units", "trialText", input, text))
                }
            }
            for ((warmer, damper) in moves) {
                val temp = if (warmer == 0) HeatSteps.START else HeatSteps.withTemp(HeatSteps.START, HeatSteps.START.tempC + warmer)
                val moved = if (damper == 0) temp else HeatSteps.withDewPoint(temp, temp.dewPointC + damper)
                add(
                    case("the weather $warmer warmer, $damper damper", "movedConditions", {
                        put("warmer", warmer)
                        put("damper", damper)
                    }, tree(ExpectedConditions.serializer(), moved))
                )
            }
            add(
                case("the usual distances", "trialDistances", {
                }, tree(ListSerializer(TimeTrialDistance.serializer()), TimeTrialForms.distances()))
            )
        }
        checkKotlinGolden(
            "plan-paces.json",
            buildJsonObject {
                put(
                    "meta",
                    buildJsonObject {
                        put("generator", "android/core/shared PlanPacesTest (Kotlin; no TypeScript twin)")
                        put("update", "./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true")
                        put(
                            "description",
                            "Plan → Paces (IOS-127): the training paces and the same paces in the heat, how the weather is " +
                                "moved, and the time-trial form: how it is filled in, checked and shown."
                        )
                    }
                )
                put("cases", cases)
            }
        )
    }

    private fun case(
        name: String,
        fn: String,
        input: JsonObjectBuilder.() -> Unit,
        output: JsonElement
    ): JsonElement = buildJsonObject {
        put("name", JsonPrimitive(name))
        put("fn", JsonPrimitive(fn))
        put("input", buildJsonObject(input))
        put("output", output)
    }
}
