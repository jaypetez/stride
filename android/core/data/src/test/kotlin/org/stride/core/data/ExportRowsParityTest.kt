package org.stride.core.data

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import java.time.Instant
import kotlin.test.assertEquals
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.export.DataExporter
import org.stride.core.data.plan.StoredPlan
import org.stride.core.database.StrideDatabase
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.shared.plan.AdaptState

/**
 * Rows in Room against contracts/science-golden/data-export.json (IOS-113): the same rows in the iOS database
 * (`ExportRowsTests`) give the same export, so both apps leave out the same health answers.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExportRowsParityTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val json = Json { ignoreUnknownKeys = true }

    private fun cases(): List<JsonObject> {
        val dir = System.getProperty("stride.goldenDir") ?: error("stride.goldenDir is not set")
        return json.parseToJsonElement(File(dir, "data-export.json").readText()).jsonObject.getValue("cases").jsonArray.map {
            it.jsonObject
        }
    }

    @Test
    fun everyTablesRowsAreExportedAsTheGoldenSays() = check(0)

    @Test
    fun aPlanThatCannotBeRead() = check(1)

    @Test
    fun nothingEntered() = check(2)

    private fun check(index: Int) = runTest(UnconfinedTestDispatcher()) {
        val case = cases()[index]
        val input = case.getValue("input").jsonObject
        val entered = input.getValue("entered").jsonObject
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.newFolder())
        env.clock.instant = Instant.parse(input.getValue("exportedAt").jsonPrimitive.content)
        env.save(entered["plan"]?.jsonObject)
        for ((key, table) in TABLES) {
            val rows = when (val value = entered[key]) {
                null -> emptyList()
                is JsonArray -> value.map { it.jsonObject }
                else -> listOf(value.jsonObject)
            }
            // The checklist is listed in the order its rows were written; the others have an order of their own.
            (if (table == "race_checklist") rows else rows.reversed()).forEach { env.db.insert(table, it) }
        }
        val exporter = DataExporter(env.holder, env.prefs, env.clock, env.plans, env.progress, UnconfinedTestDispatcher(testScheduler))
        assertEquals(case.getValue("output").plain(), json.parseToJsonElement(exporter.exportJson()).plain())
    }

    /** The plan as its repository keeps it; a text that is no plan goes in as it is. */
    private suspend fun TestEnv.save(row: JsonObject?) {
        val text = row?.get("planJson")?.jsonPrimitive?.content ?: return
        val plan = runCatching { json.decodeFromString(TrainingPlan.serializer(), text) }.getOrNull()
        if (plan == null) {
            planStore.edit { it[stringPreferencesKey("plan_json")] = text }
            return
        }
        val state = row["stateJson"]?.let { json.decodeFromString(AdaptState.serializer(), it.jsonPrimitive.content) }
        plans.save(StoredPlan(plan, state?.context ?: PlanGuardrailContext(), adaptation = state?.adaptation))
    }

    /** Writes [row]'s columns as they are named in the golden, `carbsG` into `carbs_g`. */
    private fun StrideDatabase.insert(table: String, row: JsonObject) {
        val columns = row.keys.joinToString { "`${it.replace(Regex("[A-Z]")) { c -> "_" + c.value.lowercase() }}`" }
        val values: List<Any?> = row.values.map { value ->
            val primitive = value.jsonPrimitive
            when {
                primitive.isString -> primitive.content
                primitive.booleanOrNull != null -> if (primitive.content == "true") 1L else 0L
                else -> primitive.content.toLongOrNull() ?: primitive.doubleOrNull
            }
        }
        openHelper.writableDatabase.execSQL(
            "INSERT INTO `$table` ($columns) VALUES (${values.joinToString { "?" }})",
            values.toTypedArray()
        )
    }

    /** Without nulls, and every number a double: `7` and `7.0` are the same. */
    private fun JsonElement.plain(): JsonElement = when (this) {
        is JsonObject -> JsonObject(filterValues { it !is JsonNull }.mapValues { it.value.plain() })
        is JsonArray -> JsonArray(map { it.plain() })
        is JsonPrimitive -> doubleOrNull?.takeIf { !isString }?.let(::JsonPrimitive) ?: this
    }

    private companion object {
        /** The golden's lists and the Room tables they fill. */
        val TABLES = mapOf(
            "fuelSettings" to "fuel_settings",
            "fuelProducts" to "fuel_product",
            "fuelLog" to "fuel_log",
            "raceChecklist" to "race_checklist",
            "selfReports" to "self_report",
            "timeTrials" to "time_trial",
            "raceConditions" to "race_conditions",
            "runFeels" to "run_feel",
            "strengthPreferences" to "strength_preferences",
            "strengthLog" to "strength_log",
            "racePlans" to "race_plan",
            "shoes" to "shoe",
            "shoeDefaults" to "shoe_default",
            "runShoes" to "run_shoe",
            "planProgress" to "plan_progress",
            "planOverrides" to "plan_progress_override"
        )
    }
}
