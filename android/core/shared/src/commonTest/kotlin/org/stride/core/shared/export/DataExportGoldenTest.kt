package org.stride.core.shared.export

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.DisruptionChange
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.PlanEditOptions
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.acceptedFindings
import org.stride.core.science.plan.painCheckIn
import org.stride.core.science.plan.validatePlan
import org.stride.core.shared.coach.PLAN_TODAY
import org.stride.core.shared.coach.Samples
import org.stride.core.shared.golden.checkKotlinGolden
import org.stride.core.shared.plan.AdaptState
import org.stride.core.shared.plan.AdaptationKind
import org.stride.core.shared.plan.AdaptationLog
import org.stride.core.shared.plan.AppliedAdaptation

/**
 * What the export says of the rows the runner filled (IOS-113). Android's `ExportRowsParityTest` puts the same rows in
 * Room and iOS's `ExportRowsTests` puts them in its database: both must write this output.
 */
class DataExportGoldenTest {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /** The plan as both apps store it after a pain check-in on [PLAN_TODAY]. */
    private val eased: TrainingPlan = assertNotNull(
        painCheckIn(
            Samples.danielsPlan.copy(createdAt = "2026-11-05T07:00:00+00:00"),
            null,
            PainReport(PainArea.KNEE, PainSeverity.SEVERE, changesStride = true),
            PlanEditOptions(PLAN_TODAY, AthleteProfile(), emptyList())
        ).plan
    )

    /** What the check-in left over the caps by easing the days around it is accepted, as both apps save it. */
    private val context = PlanGuardrailContext().let { fresh ->
        fresh.copy(accepted = assertNotNull(acceptedFindings(eased, null, PLAN_TODAY, fresh, before = Samples.danielsPlan)))
    }

    private fun change(key: String, reason: String, day: String) = AppliedAdaptation(
        key,
        AdaptationKind.MANUAL,
        PLAN_TODAY,
        eased.revision ?: 1,
        listOf(reason),
        listOf(DisruptionChange(PLAN_TODAY, "Intervals", "Rest", day))
    )

    private val state = AdaptState(
        context,
        AdaptationLog(
            lastChange = change("edit:2", "Knee pain check-in", "Rest because of the pain you reported."),
            pending = listOf("VDOT waits until you are well. Your 5 km race proved VDOT 46.3."),
            history = listOf(change("edit:1", "Moved a run.", "Moved."))
        )
    )

    /** One row or more in every table, all columns, as the databases hold them. A second plan's progress stays out. */
    private val rows = """
        {
          "fuelSettings": {"id": 1, "goalGPerHour": 60.0},
          "fuelProducts": [
            {"id": "gel", "name": "Gel", "carbsG": 25.0, "createdAt": "2026-11-01T08:00:00Z"},
            {"id": "drink", "name": "Drink mix", "carbsG": 40.5, "createdAt": "2026-11-02T08:00:00Z"}
          ],
          "fuelLog": [
            {"id": "f2", "date": "2026-12-06", "durationMin": 95.0, "plannedG": 90.0, "takenG": 80.0, "comfort": "good",
             "note": "Easy to take", "activityId": 7, "sessionKey": "2026-12-06.0", "sweatLossMlPerHour": 700},
            {"id": "f1", "date": "2026-11-29", "durationMin": 80.0, "plannedG": 75.0, "takenG": 50.0, "comfort": "unknown"}
          ],
          "raceChecklist": [
            {"raceDate": "2027-01-31", "itemId": "shoes", "hidden": false, "doneAt": "2026-12-09T08:00:00Z"},
            {"raceDate": "2027-01-31", "itemId": "own-1", "text": "Pack a hat", "daysBefore": 2, "hidden": true}
          ],
          "selfReports": [
            {"date": "2026-12-09", "energy": 4, "soreness": 2, "stress": 1, "recordedAt": "2026-12-09T07:00:00Z"},
            {"date": "2026-12-10", "energy": 2, "soreness": 5, "stress": 3, "recordedAt": "2026-12-10T07:00:00Z"}
          ],
          "timeTrials": [
            {"id": "2026-11-14-5000-1290", "date": "2026-11-14", "distanceM": 5000.0, "timeSec": 1290.0, "altitudeM": 120.0,
             "tempC": 18.5, "dewPointC": 9.5, "createdAt": "2026-11-14T10:00:00Z"}
          ],
          "raceConditions": [
            {"activityId": 7, "altitudeM": 250.0, "tempC": 21.0, "dewPointC": 12.5, "setAt": "2026-12-06T12:00:00Z"}
          ],
          "runFeels": [{"activityId": 7, "effort": 6, "note": "Heavy legs", "updatedAt": "2026-12-06T12:00:00Z"}],
          "strengthPreferences": {"id": 1, "sessionsPerWeek": 9, "equipment": "gym", "minutes": 20, "avoidDays": "1,7",
                                  "startedOn": "2026-11-01"},
          "strengthLog": [
            {"id": 1, "date": "2026-12-01", "sessionId": "strength.build.gym.20.a", "durationSec": 1200, "completed": true,
             "feel": "hard", "loggedAt": "2026-12-01T18:00:00Z"},
            {"id": 2, "date": "2026-12-08", "sessionId": "strength.build.gym.20.b", "durationSec": 400, "completed": false,
             "feel": "hurt", "loggedAt": "2026-12-08T18:00:00Z"},
            {"id": 3, "date": "2026-12-09", "sessionId": "mobility.10", "durationSec": 600, "completed": true,
             "loggedAt": "2026-12-09T18:00:00Z"}
          ],
          "racePlans": [
            {"raceDate": "2026-10-04", "negativeSplit": false, "tempC": 15.0, "course": "not a course", "splitsReady": false,
             "startedAt": "2026-10-04T08:00:03Z", "outcome": "finished", "recoveryWanted": true},
            {"raceDate": "2027-01-31", "targetSec": 6240.0, "negativeSplit": true, "mileSplits": false, "startTime": "09:30",
             "tempC": 4.0, "dewPointC": 1.5, "courseName": "River half", "course": "0.0,12.0 100.0,13.5 200.0,12.5",
             "splitsReady": true}
          ],
          "shoes": [
            {"id": "s1", "name": "Daily", "startKm": 120.0, "retireLimitKm": 700.0, "forRaces": false,
             "createdAt": "2026-10-01T08:00:00Z"},
            {"id": "s2", "name": "Race day", "startKm": 0.0, "retireLimitKm": 400.0, "forRaces": true,
             "retiredAt": "2026-12-01T08:00:00Z", "createdAt": "2026-10-02T08:00:00Z"}
          ],
          "shoeDefaults": [{"fromEpochSec": 0, "shoeId": "s1"}, {"fromEpochSec": 1796000000}],
          "runShoes": [{"activityId": 7, "shoeId": "s2"}, {"activityId": 9}],
          "planProgress": [
            {"planId": "PLAN", "sessionKey": "2026-12-07.0", "date": "2026-12-07", "sessionIndex": 0, "status": "completed",
             "activityId": "7", "actualDistanceM": 8000.5, "actualDurationSec": 2700.0, "actualPaceSecPerKm": 337.5,
             "matchedAt": "2026-12-07T12:00:00Z", "overridden": false},
            {"planId": "PLAN", "sessionKey": "2026-12-08.0", "date": "2026-12-08", "sessionIndex": 0, "status": "skipped",
             "overridden": true},
            {"planId": "another", "sessionKey": "2026-12-08.0", "date": "2026-12-08", "sessionIndex": 0, "status": "missed",
             "overridden": false}
          ],
          "planOverrides": [
            {"planId": "PLAN", "sessionKey": "2026-12-08.0", "action": "skipped", "setAt": "2026-12-08T20:00:00Z"}
          ]
        }
    """.replace("PLAN", eased.id)

    private fun planRow(planJson: String, stateJson: String?): JsonObject = buildJsonObject {
        put("slot", "current")
        put("planId", eased.id)
        put("planJson", planJson)
        if (stateJson != null) put("stateJson", stateJson)
    }

    private val everything = JsonObject(
        json.parseToJsonElement(rows).jsonObject + (
            "plan" to planRow(
                json.encodeToString(TrainingPlan.serializer(), eased),
                json.encodeToString(AdaptState.serializer(), state)
            )
            )
    )

    /** A plan of a shape no version reads, after a pain check-in. */
    private val unreadable = JsonObject(
        mapOf(
            "plan" to planRow(
                """{"weeks":"?","replanReason":"Hip pain check-in","holds":[{"from":"2026-12-10","to":"2026-12-16","kind":"rest",""" +
                    """"cause":"pain"}]}""",
                null
            )
        )
    )

    private fun request(entered: JsonObject) = buildJsonObject {
        put("exportedAt", "2026-12-10T08:00:00Z")
        put("demo", false)
        put("entered", entered)
    }

    private fun export(entered: JsonObject): StrideExport =
        DataExport.build(json.decodeFromJsonElement(DataExportRequest.serializer(), request(entered)))

    private fun case(name: String, entered: JsonObject): JsonElement = buildJsonObject {
        put("name", name)
        put("fn", "dataExport")
        put("input", request(entered))
        put("output", DataExport.JSON.parseToJsonElement(DataExport.encode(export(entered))))
    }

    @Test
    fun theExportOfEveryEnteredRow() {
        checkKotlinGolden(
            "data-export.json",
            buildJsonObject {
                put(
                    "meta",
                    buildJsonObject {
                        put("generator", "android/core/shared DataExportGoldenTest (Kotlin; no TypeScript twin)")
                        put("update", "./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true")
                        put(
                            "description",
                            "The data export of what the runner entered and the saved plan (IOS-113): DataExport.build and encode for " +
                                "database rows with every column, with a plan eased for pain and a strength session that hurt."
                        )
                    }
                )
                put(
                    "cases",
                    JsonArray(
                        listOf(
                            case("every table, a plan eased for pain, a strength session that hurt", everything),
                            case("a plan that cannot be read", unreadable),
                            case("nothing entered", JsonObject(emptyMap()))
                        )
                    )
                )
            }
        )
    }

    @Test
    fun thePlanKeepsItsEasedDaysAndNamesNoCause() {
        val check = validatePlan(eased, context)
        assertTrue(check.valid, "Android saves only a plan that passes: ${check.violations}")
        assertEquals("Knee pain check-in", eased.replanReason, "the runner's own plan says why")
        val export = export(everything)
        val plan = assertNotNull(export.plan)
        assertEquals("Check-in", plan.plan.replanReason)
        assertEquals(eased.holds?.map { Triple(it.from, it.to, it.kind) }, plan.plan.holds?.map { Triple(it.from, it.to, it.kind) })
        fun TrainingPlan.days() = weeks.flatMap { w -> w.days.flatMap { d -> d.sessions.map { it.copy(rationale = "") } } }
        assertEquals(eased.days(), plan.plan.days())
        assertEquals(listOf("2026-12-07.0", "2026-12-08.0"), plan.progress?.entries?.map { it.key }, "this plan's progress only")
        assertEquals(listOf(listOf("Moved a run.")), plan.adaptation?.history?.map { it.reasons })
    }

    @Test
    fun noHealthAnswerIsWritten() {
        for (entered in listOf(everything, unreadable)) {
            val text = DataExport.encode(export(entered))
            for (word in listOf("pain", "hurt", "knee", "hip ", "until you are well", "\"cause\"")) {
                assertFalse(word in text.lowercase(), word)
            }
        }
        val sessions = assertNotNull(export(everything).strength).sessions
        assertEquals(listOf("hard", null, null), sessions.map { it.feel }, "the sessions stay, without that one hurt")
    }

    @Test
    fun aPlanThatCannotBeReadIsKeptAsText() {
        val export = export(unreadable)
        assertNull(export.plan)
        assertTrue("2026-12-16" in assertNotNull(export.unreadablePlan))
        assertNull(export(everything).unreadablePlan)
        assertNull(export(JsonObject(emptyMap())).unreadablePlan)
    }

    @Test
    fun everyExportReadsBack() {
        for (entered in listOf(everything, unreadable, JsonObject(emptyMap()))) DataExport.summarize(DataExport.encode(export(entered)))
    }
}
