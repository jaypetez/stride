package org.stride.core.shared.widget

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.planSessions
import org.stride.core.shared.demo.DemoDataGenerator
import org.stride.core.shared.golden.checkKotlinGolden
import org.stride.core.shared.metrics.SyncRecomputeGolden
import org.stride.core.shared.plan.PlanViews
import org.stride.core.shared.today.KeptCheckIn
import org.stride.core.shared.today.TodayGolden
import org.stride.core.shared.today.TodayRequest
import org.stride.core.shared.today.TodaySession

/**
 * Writes and checks contracts/science-golden/today-widget.json (IOS-092): the Today widget's snapshot and the Siri
 * answer for the demo season after a full sync (the rows today-screen.json reads), with the plan saved and not, on the
 * demo day, on one of the plan's rest days and on race day with a fever, in km and miles. The iOS facade's
 * `TodayWidgetBridgeTests` replays it.
 */
class TodayWidgetGoldenTest {
    private val json = Json { encodeDefaults = true }

    /** Today's session over [request], with the week's streams (float32, as stored) added, as [TodayGolden.session]. */
    private fun session(request: TodayRequest, withPlan: Boolean): TodaySession {
        val season = DemoDataGenerator.generate(LocalDate.parse(SyncRecomputeGolden.TODAY))
        val streams = season.activities.mapNotNull { it.streams?.let(SyncRecomputeGolden::float32) }.associateBy { it.activityId }
        val session = TodaySession(request, if (withPlan) SyncRecomputeGolden.plan else null)
        session.streamIds.forEach { id -> streams[id]?.let(session::addStreams) }
        return session
    }

    /** The demo rows on [day] (noon UTC). */
    private fun request(day: String): TodayRequest = TodayGolden.request().copy(today = day, now = "${day}T12:00:00Z")

    /** The first day after the demo day the plan holds only rest. */
    private fun restDay(): String = SyncRecomputeGolden.plan.weeks.flatMap { it.days }
        .first { d -> d.date != null && d.date!! > SyncRecomputeGolden.TODAY && d.sessions.all { it.type == WorkoutType.REST } }
        .date!!

    private val raceDay: String = planSessions(SyncRecomputeGolden.plan).first { it.session.type == WorkoutType.RACE }.date

    private fun tree(widget: TodayWidget): JsonElement = json.encodeToJsonElement(TodayWidget.serializer(), widget)

    private fun case(
        name: String,
        day: String,
        withPlan: Boolean,
        symptom: CheckInSymptom? = null
    ): kotlinx.serialization.json.JsonObject {
        val checkIn = symptom?.let { KeptCheckIn.of(null, day).answered(it) }
        val session = session(request(day).copy(checkIn = checkIn), withPlan)
        return buildJsonObject {
            put("name", name)
            put("fn", "todayWidget")
            put(
                "input",
                buildJsonObject {
                    put("rows", "sync-recompute.json (activities, loads, daily series, races and plan progress) and the demo wellness")
                    put("today", day)
                    put("now", "${day}T12:00:00Z")
                    put("zone", SyncRecomputeGolden.ZONE)
                    put("plan", withPlan)
                    checkIn?.let { put("checkIn", it) }
                }
            )
            put(
                "output",
                buildJsonObject {
                    put("metric", tree(session.widget(imperial = false)))
                    put("imperial", tree(session.widget(imperial = true)))
                }
            )
        }
    }

    @Test
    fun todaySessionsUseThePlanScreensText() {
        val widget = session(request(SyncRecomputeGolden.TODAY), withPlan = true).widget(imperial = false)
        assertEquals(TodayWidgetKind.SESSION.wire, widget.kind)
        assertTrue(widget.planned.isEmpty(), "the demo day is not changed by the rules")
        val day = PlanViews.build(SyncRecomputeGolden.plan, SyncRecomputeGolden.TODAY, imperial = false)
            .weeks.flatMap { it.days }.first { it.isToday }
        val screen = day.sessions.filter { !it.rest }
        assertEquals(screen.map { it.title }, widget.sessions.map { it.title })
        assertEquals(screen.map { it.stepsText }, widget.sessions.map { it.stepsText })
        assertEquals(screen.map { it.detailsText }, widget.sessions.map { it.detailsText })
        assertEquals(screen.map { it.paces }, widget.sessions.map { it.paces })
        val first = widget.sessions.first()
        assertTrue(widget.answer.startsWith("Today: ${first.title}"), widget.answer)
        first.stepsText?.takeIf { it != first.title }?.let { assertTrue(widget.answer.endsWith(": $it."), widget.answer) }
        assertNotNull(widget.week.weekNumber)
        assertNotNull(widget.week.plannedText)
        val fraction = assertNotNull(widget.week.fraction)
        assertTrue(fraction in 0.0..1.0)
    }

    @Test
    fun aRestDayHasNoSession() {
        val widget = session(request(restDay()), withPlan = true).widget(imperial = false)
        assertEquals(TodayWidgetKind.REST.wire, widget.kind)
        assertTrue(widget.sessions.isEmpty())
        assertEquals("Today is a rest day.", widget.answer)
    }

    @Test
    fun withoutAPlanTheSuggestedWorkoutShows() {
        val widget = session(request(SyncRecomputeGolden.TODAY), withPlan = false).widget(imperial = false)
        assertEquals(TodayWidgetKind.SUGGESTED.wire, widget.kind)
        assertEquals("Easy run (45 min)", widget.sessions.single().title)
        assertEquals("6:33 /km", widget.sessions.single().paceText)
        assertNull(widget.week.plannedText)
        assertNull(widget.week.fraction)
        assertEquals("No plan today. Suggested: Easy run (45 min). 45 min at a conversational, aerobic pace.", widget.answer)
    }

    @Test
    fun noDataIsTheEmptyState() {
        val empty = TodayRequest(today = "2026-12-10", now = "2026-12-10T12:00:00Z", zone = "UTC")
        val widget = TodaySession(empty, plan = null).widget(imperial = false)
        assertEquals(TodayWidgetKind.EMPTY.wire, widget.kind)
        assertTrue(widget.sessions.isEmpty())
        assertEquals("0.0 km", widget.week.doneText)
        assertEquals("Nothing is planned yet. Open Stride to sync your runs or make a plan.", widget.answer)
    }

    @Test
    fun todayWidgetGolden() {
        val cases = listOf(
            case("the demo day, with the coach-facts Daniels half plan saved", SyncRecomputeGolden.TODAY, withPlan = true),
            case("a rest day of the plan", restDay(), withPlan = true),
            case("the demo day without a plan (the suggested workout)", SyncRecomputeGolden.TODAY, withPlan = false),
            case("race day with a fever: the race is not offered", raceDay, withPlan = true, symptom = CheckInSymptom.SYSTEMIC),
            case(
                "the demo day with a fever after its run: said to be run, with no pace",
                SyncRecomputeGolden.TODAY,
                withPlan = true,
                symptom = CheckInSymptom.SYSTEMIC
            )
        )
        checkKotlinGolden(
            FILE,
            buildJsonObject {
                put(
                    "meta",
                    buildJsonObject {
                        put("generator", "android/core/shared TodayWidgetGoldenTest (Kotlin; no TypeScript twin)")
                        put("update", "./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true")
                        put(
                            "description",
                            "The Today widget's snapshot and the Siri answer (IOS-092) for the demo season after a full " +
                                "sync: today's sessions after the adaptation rules in the plan screen's own words (title, " +
                                "totals, step text, pace ranges), the plan week's progress and what Siri says, in km and " +
                                "in miles. The iOS facade (TodayWidgetBridgeTests) must build the same."
                        )
                    }
                )
                put("cases", JsonArray(cases))
            }
        )
    }

    private companion object {
        const val FILE = "today-widget.json"
    }
}
