package org.stride.core.shared.runs

import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.shared.demo.DemoDataGenerator
import org.stride.core.shared.golden.kotlinGoldenJson
import org.stride.core.shared.metrics.SyncRecomputeGolden
import org.stride.core.shared.races.RecordsPage
import org.stride.core.shared.races.RecordsPageRequest
import org.stride.core.shared.races.StoredBestEffort
import org.stride.core.shared.races.StoredRaceResult
import org.stride.core.shared.races.recordsPage

/**
 * The runs list and the Records page (IOS-131) for the demo season after sync-recompute.json's sync, with its plan saved.
 * The iOS bridge test (RunsListBridgeTests) must build the same through the facade.
 */
object RunsListGolden {
    const val FILE = "runs-list.json"

    /** A day of the next year, when every record of the season shows its year. */
    const val NEXT_YEAR = "2027-01-15"

    /** The rows the sync stores, as both apps hand them over. */
    class Season {
        val activities = DemoDataGenerator.generate(LocalDate.parse(SyncRecomputeGolden.TODAY)).activities.map { it.activity }
        private val tables = SyncRecomputeGolden.compute()
        val progress = tables.progress
        val results = tables.races.map {
            StoredRaceResult(
                it.activityId, it.date, it.startDate, it.startEpochSec, it.name, it.sport, it.distanceM, it.movingTimeSec,
                it.elapsedTimeSec, it.vdot, it.score, it.isRace, it.reasons, it.detectedAt
            )
        }
        val efforts = tables.bestEfforts.map {
            StoredBestEffort(it.activityId, it.distance, it.meters, it.timeSec, it.activityName, it.date, it.startDate, it.startOffsetSec)
        }

        /** The runner says that one race was none and one near-miss was a race. */
        val verdicts = listOf(
            RaceVerdictRow(results.first { it.isRace }.activityId, "rejected"),
            RaceVerdictRow(results.first { !it.isRace }.activityId, "confirmed")
        )

        fun list(verdicts: List<RaceVerdictRow>, imperial: Boolean, withPlan: Boolean = true) = runsList(
            RunsListRequest(
                activities,
                results.map { RaceFlag(it.activityId, it.isRace) },
                verdicts,
                progress,
                SyncRecomputeGolden.ZONE,
                imperial
            ),
            SyncRecomputeGolden.plan.takeIf { withPlan }
        )

        fun records(verdicts: List<RaceVerdictRow>, imperial: Boolean, asOf: String = SyncRecomputeGolden.TODAY) =
            recordsPage(RecordsPageRequest(results, verdicts, efforts, asOf, imperial))
    }

    fun document(season: Season): JsonObject = buildJsonObject {
        put(
            "meta",
            buildJsonObject {
                put("generator", "android/core/shared RunsListGoldenTest (Kotlin, no TypeScript twin)")
                put("update", "./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true")
                put(
                    "description",
                    "The runs list (its filters with their months and totals, and the rows with the plan mark) and the Records " +
                        "page (IOS-131) for the demo season after the sync-recompute.json sync with its plan saved: as the scorer " +
                        "left it in km, and with a race rejected and a near-miss confirmed in miles; and the page read in " +
                        "the next year (asOf), when its records show their year. Android's parity tests hold " +
                        "its screens to the same functions; the iOS bridge test (RunsListBridgeTests) must build the same."
                )
            }
        )
        val cases = listOf(emptyList<RaceVerdictRow>() to false, season.verdicts to true).flatMap { (verdicts, imperial) ->
            val name = if (verdicts.isEmpty()) "as scored" else "with the runner's verdicts, in miles"
            fun case(fn: String, output: JsonElement) = buildJsonObject {
                put("name", name)
                put("fn", fn)
                put(
                    "input",
                    buildJsonObject {
                        put("season", "sync-recompute.json's")
                        put("overrides", JsonArray(verdicts.map { kotlinGoldenJson.encodeToJsonElement(RaceVerdictRow.serializer(), it) }))
                        put("imperial", imperial)
                    }
                )
                put("output", output)
            }
            listOf(
                case("runsList", kotlinGoldenJson.encodeToJsonElement(RunsList.serializer(), season.list(verdicts, imperial))),
                case("recordsPage", kotlinGoldenJson.encodeToJsonElement(RecordsPage.serializer(), season.records(verdicts, imperial)))
            )
        }
        val nextYear = buildJsonObject {
            put("name", "read in the next year")
            put("fn", "recordsPage")
            put(
                "input",
                buildJsonObject {
                    put("season", "sync-recompute.json's")
                    put("overrides", JsonArray(emptyList()))
                    put("imperial", false)
                    put("asOf", NEXT_YEAR)
                }
            )
            put("output", kotlinGoldenJson.encodeToJsonElement(RecordsPage.serializer(), season.records(emptyList(), false, NEXT_YEAR)))
        }
        put("cases", JsonArray(cases + nextYear))
    }
}
