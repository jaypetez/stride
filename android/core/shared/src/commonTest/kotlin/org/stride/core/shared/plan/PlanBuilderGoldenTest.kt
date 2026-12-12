package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertIs
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.science.model.GuardrailViolation
import org.stride.core.science.model.TrainingPlan
import org.stride.core.shared.golden.checkKotlinGolden

/**
 * `plan-builder.json` (IOS-046): the plan builder form's plans and the plan screen's data, Kotlin-generated (no
 * TypeScript twin). Each `buildFormPlan` case is one kind of plan the form makes from the demo season on a pinned day;
 * each `planView` case is the screen for one of those plans. The iOS facade replays both, and Android's
 * `PlanBuilderParityTest` (core:data) builds the same plans through its own Room-side mapping, so the file is the
 * contract that the two apps make the same plan and show the same numbers.
 */
class PlanBuilderGoldenTest {
    private val json = Json {
        explicitNulls = false
        encodeDefaults = true
    }

    private fun case(name: String, fn: String, input: JsonObject, output: JsonElement) = buildJsonObject {
        put("name", name)
        put("fn", fn)
        put("input", input)
        put("output", output)
    }

    private fun built(request: PlanFormRequest, context: PlanBuildContext): PlanBuildOutcome.Built =
        assertIs<PlanBuildOutcome.Built>(PlanBuilder.build(request, context))

    private fun buildCase(name: String, request: PlanFormRequest): JsonObject {
        val context = PlanFixtures.context()
        val b = built(request, context)
        return case(
            name,
            "buildFormPlan",
            buildJsonObject {
                put("request", json.encodeToJsonElement(PlanFormRequest.serializer(), request))
                put("context", json.encodeToJsonElement(PlanBuildContext.serializer(), context))
            },
            buildJsonObject {
                put("outcome", "built")
                put("valid", b.validation.valid)
                put("repairs", json.encodeToJsonElement(ListSerializer(GuardrailViolation.serializer()), b.repairs))
                put("plan", json.encodeToJsonElement(TrainingPlan.serializer(), b.plan))
            }
        )
    }

    private fun viewCase(name: String, request: PlanFormRequest, today: String, imperial: Boolean): JsonObject {
        val context = PlanFixtures.context()
        val plan = built(request, context).plan
        return case(
            name,
            "planView",
            buildJsonObject {
                put("request", json.encodeToJsonElement(PlanFormRequest.serializer(), request))
                put("context", json.encodeToJsonElement(PlanBuildContext.serializer(), context))
                put("today", today)
                put("imperial", imperial)
            },
            json.encodeToJsonElement(PlanView.serializer(), PlanViews.build(plan, today, imperial))
        )
    }

    private fun invalidCase(name: String, request: PlanFormRequest): JsonObject {
        val context = PlanFixtures.context()
        val outcome = assertIs<PlanBuildOutcome.Invalid>(PlanBuilder.build(request, context))
        return case(
            name,
            "buildFormPlan",
            buildJsonObject {
                put("request", json.encodeToJsonElement(PlanFormRequest.serializer(), request))
                put("context", json.encodeToJsonElement(PlanBuildContext.serializer(), context.copy(activities = emptyList())))
            },
            buildJsonObject {
                put("outcome", "invalid")
                put("message", outcome.message)
            }
        )
    }

    @Test
    fun planBuilderGolden() {
        val requests = PlanFixtures.requests.toMap()
        val cases = PlanFixtures.requests.map { (name, request) -> buildCase(name, request) } +
            invalidCase(
                "a race before the first full week is refused",
                PlanFormRequest(raceDate = "2026-12-13")
            ) +
            listOf(
                viewCase("10K plan before it starts", requests.getValue("10K race with a goal time"), PlanFixtures.TODAY, false),
                viewCase(
                    "half plan in week 6, miles",
                    requests.getValue("half marathon, 4 run days, long run on Saturday"),
                    "2027-01-20",
                    true
                ),
                viewCase("8-week build in week 2", requests.getValue("8-week fitness build"), "2026-12-23", false)
            )
        checkKotlinGolden(
            "plan-builder.json",
            buildJsonObject {
                put(
                    "meta",
                    buildJsonObject {
                        put("generator", "android/core/shared PlanBuilderGoldenTest (Kotlin; no TypeScript twin)")
                        put("update", "./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true")
                        put(
                            "description",
                            "The plan builder form (IOS-046): one plan per kind the form makes from the demo season on a pinned " +
                                "day (PlanBuilder.build), a refused request, and the plan screen's data for three of them " +
                                "(PlanViews.build)."
                        )
                    }
                )
                put("cases", JsonArray(cases))
            }
        )
    }
}
