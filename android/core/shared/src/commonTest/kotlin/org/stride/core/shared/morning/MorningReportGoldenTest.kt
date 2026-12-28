package org.stride.core.shared.morning

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.planSessions
import org.stride.core.shared.demo.DemoDataGenerator
import org.stride.core.shared.golden.checkKotlinGolden
import org.stride.core.shared.metrics.SyncRecomputeGolden
import org.stride.core.shared.today.KeptCheckIn
import org.stride.core.shared.today.TodayGolden
import org.stride.core.shared.today.TodayRequest
import org.stride.core.shared.today.TodaySession

/**
 * Writes and checks contracts/science-golden/morning-report.json (MVP-027): the demo season after a full sync (the
 * rows today-screen.json reads), with last night's sleep in and not, with the plan saved and not, and on race day with a fever,
 * in km and miles.
 * The iOS facade's `MorningReportBridgeTests` replays it.
 */
class MorningReportGoldenTest {
    /** Today's session over [request], with the week's streams (float32, as stored) added, as [TodayGolden.session]. */
    private fun session(request: TodayRequest, withPlan: Boolean): TodaySession {
        val season = DemoDataGenerator.generate(LocalDate.parse(SyncRecomputeGolden.TODAY))
        val streams = season.activities.mapNotNull { it.streams?.let(SyncRecomputeGolden::float32) }.associateBy { it.activityId }
        val session = TodaySession(request, if (withPlan) SyncRecomputeGolden.plan else null)
        session.streamIds.forEach { id -> streams[id]?.let(session::addStreams) }
        return session
    }

    /** [TodayGolden.request] with last night's sleep (the row dated today) taken out when not [sleepArrived]. */
    private fun request(sleepArrived: Boolean): TodayRequest {
        val request = TodayGolden.request()
        if (sleepArrived) return request
        val today = request.today
        return request.copy(
            wellness = request.wellness.map { if (it.date == today) it.copy(sleepSec = null, sleepScore = null) else it }
        )
    }

    private fun json(report: MorningReport): JsonObject = buildJsonObject {
        put("date", report.date)
        put("sleepArrived", report.sleepArrived)
        put("title", report.title)
        put("body", report.body)
        put("planSession", report.planSession)
        put("halted", report.halted)
    }

    /** Race day with a fever answered that morning; the demo's last night is weeks ago by then. */
    private fun raceDayWithAFever(): TodayRequest {
        val day = planSessions(SyncRecomputeGolden.plan).first { it.session.type == WorkoutType.RACE }.date
        val checkIn = KeptCheckIn.of(null, day).answered(CheckInSymptom.SYSTEMIC)
        return TodayGolden.request().copy(today = day, now = "${day}T12:00:00Z", checkIn = checkIn)
    }

    /** A fever answered on the demo day, whose session was run before it. */
    private fun feverAfterTheRun(): TodayRequest = request(sleepArrived = true).let {
        it.copy(checkIn = KeptCheckIn.of(null, it.today).answered(CheckInSymptom.SYSTEMIC))
    }

    private fun case(
        name: String,
        sleepArrived: Boolean,
        withPlan: Boolean,
        request: TodayRequest = request(sleepArrived)
    ): JsonObject {
        val session = session(request, withPlan)
        val metric = session.morningReport(imperial = false)
        assertEquals(sleepArrived, metric.sleepArrived, name)
        return buildJsonObject {
            put("name", name)
            put("fn", "morningReport")
            put(
                "input",
                buildJsonObject {
                    put("rows", "sync-recompute.json (activities, loads, daily series, races and plan progress) and the demo wellness")
                    put("today", request.today)
                    put("now", request.now)
                    put("zone", SyncRecomputeGolden.ZONE)
                    put("sleep", if (sleepArrived) "arrived" else "missing")
                    put("plan", withPlan)
                    request.checkIn?.let { put("checkIn", it) }
                }
            )
            put(
                "output",
                buildJsonObject {
                    put("metric", json(metric))
                    put("imperial", json(session.morningReport(imperial = true)))
                }
            )
        }
    }

    @Test
    fun morningReportGolden() {
        val cases = listOf(
            case("last night's sleep is in, with the coach-facts Daniels half plan saved", sleepArrived = true, withPlan = true),
            case("last night's sleep is not in yet, with the plan saved", sleepArrived = false, withPlan = true),
            case("last night's sleep is in, without a plan (the suggested workout)", sleepArrived = true, withPlan = false),
            case("race day with a fever: the race is not offered", sleepArrived = false, withPlan = true, request = raceDayWithAFever()),
            case("the demo day with a fever after its run", sleepArrived = true, withPlan = true, request = feverAfterTheRun())
        )
        val arrived = session(request(true), withPlan = true).morningReport(imperial = false)
        assertTrue(arrived.title.startsWith("Readiness "))
        assertTrue(arrived.body.contains(" sleep. Today: "))
        assertFalse(session(request(false), withPlan = true).morningReport(imperial = false).sleepArrived)
        checkKotlinGolden(
            FILE,
            buildJsonObject {
                put(
                    "meta",
                    buildJsonObject {
                        put("generator", "android/core/shared MorningReportGoldenTest (Kotlin; no TypeScript twin)")
                        put("update", "./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true")
                        put(
                            "description",
                            "The morning report notification (MVP-027) for the demo season after a full sync: whether " +
                                "last night's sleep is in, and the title and body both phone apps post (Android MVP-028, " +
                                "iOS IOS-105), in km and in miles. The iOS facade (MorningReportBridgeTests) must build the same."
                        )
                    }
                )
                put("cases", JsonArray(cases))
            }
        )
    }

    private companion object {
        const val FILE = "morning-report.json"
    }
}
