package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.escapeIcsText
import org.stride.core.shared.golden.checkKotlinGolden

/**
 * `plan-calendar.json` (IOS-049): the plan's calendar export for plans the builder makes from the demo season, on a
 * pinned clock. Kotlin-generated (no TypeScript twin: [PlanCalendar.ics] is core:science's TS-pinned `planToIcs` with
 * the app's options). Android's `PlanViewModel` exports through [PlanCalendar.ics] and the iOS facade replays every
 * case, so the file is the contract that both apps export the same `.ics` bytes.
 */
class PlanCalendarGoldenTest {
    private val json = Json {
        explicitNulls = false
        encodeDefaults = true
    }

    private fun plan(name: String): TrainingPlan {
        val request = PlanFixtures.requests.toMap().getValue(name)
        return assertIs<PlanBuildOutcome.Built>(PlanBuilder.build(request, PlanFixtures.context())).plan
    }

    private fun case(name: String, plan: TrainingPlan, timeZone: String?, now: String, imperial: Boolean): JsonObject =
        buildJsonObject {
            put("name", name)
            put("fn", "planCalendar")
            put(
                "input",
                buildJsonObject {
                    put("plan", json.encodeToJsonElement(TrainingPlan.serializer(), plan))
                    put("timeZone", timeZone?.let(::JsonPrimitive) ?: JsonNull)
                    put("now", now)
                    put("imperial", imperial)
                }
            )
            put(
                "output",
                buildJsonObject {
                    put("fileName", PlanCalendar.FILE_NAME)
                    put("ics", PlanCalendar.ics(plan, timeZone, now, imperial))
                    put(
                        "events",
                        json.encodeToJsonElement(ListSerializer(PlanCalendarEvent.serializer()), PlanCalendar.events(plan, imperial))
                    )
                }
            )
        }

    @Test
    fun planCalendarGolden() {
        val cases = listOf(
            case("10K plan, km, London", plan("10K race with a goal time"), "Europe/London", "2026-12-10T12:00:00Z", false),
            case(
                "half plan, miles, Denver",
                plan("half marathon, 4 run days, long run on Saturday"),
                "America/Denver",
                "2026-12-11T06:30:15.250Z",
                true
            ),
            case("8-week build, no time zone", plan("8-week fitness build"), null, "2026-12-10T12:00:00Z", false)
        )
        checkKotlinGolden(
            "plan-calendar.json",
            buildJsonObject {
                put(
                    "meta",
                    buildJsonObject {
                        put("generator", "android/core/shared PlanCalendarGoldenTest (Kotlin; no TypeScript twin)")
                        put("update", "./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true")
                        put(
                            "description",
                            "The plan's calendar export (IOS-049, PLAN-067): PlanCalendar.ics (the .ics both apps share) and " +
                                "PlanCalendar.events (the same sessions for EventKit) for plans the builder makes from the demo " +
                                "season, on a pinned clock and time zone."
                        )
                    }
                )
                put("cases", JsonArray(cases))
            }
        )
    }

    @Test
    fun theEventsAreTheIcsEvents() {
        val plan = plan("half marathon, 4 run days, long run on Saturday")
        for (imperial in listOf(false, true)) {
            val ics = PlanCalendar.ics(plan, "Europe/London", PlanFixtures.CREATED_AT, imperial)
            val unfolded = ics.replace("\r\n ", "").split("\r\n")
            val starts = unfolded.filter { it.startsWith("DTSTART;VALUE=DATE:") }.map { it.substringAfter(':') }
            val summaries = unfolded.filter { it.startsWith("SUMMARY:") }.map { it.substringAfter(':') }
            val descriptions = unfolded.filter { it.startsWith("DESCRIPTION:") }.map { it.substringAfter(':') }
            val events = PlanCalendar.events(plan, imperial)
            assertTrue(events.isNotEmpty())
            assertEquals(starts, events.map { it.date.replace("-", "") })
            assertEquals(summaries, events.map { escapeIcsText(it.title) })
            assertEquals(descriptions, events.map { escapeIcsText(it.notes) })
            assertTrue(events.all { it.key.startsWith("${it.date}.") })
        }
    }

    @Test
    fun milesChangeTheText() {
        val plan = plan("10K race with a goal time")
        val km = PlanCalendar.ics(plan, null, PlanFixtures.CREATED_AT, false)
        val mi = PlanCalendar.ics(plan, null, PlanFixtures.CREATED_AT, true)
        assertTrue("/km" in km && "/mi" !in km)
        assertTrue("/mi" in mi && "/km" !in mi)
        assertTrue("X-WR-TIMEZONE" !in km)
        assertTrue(km.endsWith("END:VCALENDAR\r\n"))
    }
}
