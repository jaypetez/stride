package org.stride.core.shared.metrics

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.model.CheckInSymptom
import org.stride.core.shared.golden.kotlinGoldenJson
import org.stride.core.shared.today.CheckInAnswers
import org.stride.core.shared.today.KeptCheckIn
import org.stride.core.shared.today.KeptTexts

/**
 * The redesigned Progress hub and metric pages (#1244) for the session [MetricTilesScreenGolden] builds: the lines, bands,
 * dashed values and axes Android draws from the same functions. The iOS bridge test (ProgressBridgeTests) must build the
 * same through the facade.
 */
object ProgressScreenGolden {
    const val FILE = "progress-screen.json"

    /** What a check-in of [symptom] given [today] leaves of that day. */
    fun hold(symptom: CheckInSymptom, today: String): ProgressHold =
        ProgressHold.of(CheckInAnswers.of(KeptTexts(checkIn = KeptCheckIn.of(null, today).answered(symptom))).state(today))

    /** A page without what metric-tiles-screen.json already pins. */
    private fun page(session: MetricTilesSession, id: MetricId, hold: ProgressHold, imperial: Boolean): JsonElement {
        val page = kotlinGoldenJson.encodeToJsonElement(
            MetricPage.serializer(),
            session.progressPage(id, MetricTilesScreenGolden.DETAIL_RANGE, hold, imperial)
        )
        return JsonObject(mapOf("id" to kotlinGoldenJson.encodeToJsonElement(MetricId.serializer(), id)) + (page as JsonObject) - "detail")
    }

    private fun case(name: String, fn: String, symptom: CheckInSymptom?, imperial: Boolean?, output: JsonElement) = buildJsonObject {
        put("name", name)
        put("fn", fn)
        put(
            "input",
            buildJsonObject {
                put("session", "metric-tiles-screen.json's")
                put("range", MetricTilesScreenGolden.DETAIL_RANGE.wire)
                symptom?.let { put("symptom", it.name) }
                imperial?.let { put("imperial", it) }
            }
        )
        put("output", output)
    }

    /** The golden document. */
    fun document(session: MetricTilesSession): JsonObject = buildJsonObject {
        put(
            "meta",
            buildJsonObject {
                put("generator", "android/core/shared ProgressScreenGoldenTest (Kotlin, no TypeScript twin)")
                put("update", "./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true")
                put(
                    "description",
                    "The redesigned Progress hub and metric pages (#1244) for the demo season: progressHub (tiles, their lines, " +
                        "the hero's days) and progressPage (explanation, chart) without a check-in, on a day of rest and " +
                        "while training is stopped, in km and in miles. The iOS bridge test (ProgressBridgeTests) must build the same."
                )
            }
        )
        val cases = listOf(null, CheckInSymptom.SYSTEMIC, CheckInSymptom.CARDIAC).flatMap { symptom ->
            val hold = symptom?.let { hold(it, session.asOf) } ?: ProgressHold()
            val name = symptom?.let { "with ${it.name.lowercase()} reported today" } ?: "without a check-in"
            val hub = kotlinGoldenJson.encodeToJsonElement(ProgressHub.serializer(), session.progressHub(hold))
            val pages = JsonArray(MetricId.entries.map { page(session, it, hold, imperial = false) })
            listOf(
                case("the hub $name", "progressHub", symptom, null, hub),
                case("every page $name", "progressPage", symptom, false, pages)
            )
        }
        val miles = JsonArray(MetricId.entries.map { page(session, it, ProgressHold(), imperial = true) })
        put("cases", JsonArray(cases + case("every page in miles", "progressPage", null, true, miles)))
    }
}
