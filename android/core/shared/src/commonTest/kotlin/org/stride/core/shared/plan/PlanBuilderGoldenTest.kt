package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertIs
import kotlinx.datetime.TimeZone
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.GuardrailViolation
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.vdot.VdotTimeTrial
import org.stride.core.shared.golden.checkKotlinGolden
import org.stride.core.shared.race.VdotUserInputs
import org.stride.core.shared.today.CheckInAnswers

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

    /** What the form shows before the plan is made (IOS-128). [kept] is the stored text of the check-ins. */
    private fun previewCase(name: String, request: PlanFormRequest, context: PlanBuildContext, kept: CheckInAnswers): JsonObject {
        val rows = AdaptRows(
            vdotInputs = VdotUserInputs(timeTrials = listOf(VdotTimeTrial("trial-1", "2026-12-06", 5_000.0, 1_350.0)))
        )
        val imperial = request.distance == RaceDistance.HALF
        val preview = PlanForm(request, context, kept).preview(imperial, rows.formPredictions(context.today, TimeZone.UTC))
        return case(
            name,
            "formPreview",
            buildJsonObject {
                put("request", json.encodeToJsonElement(PlanFormRequest.serializer(), request))
                put("context", json.encodeToJsonElement(PlanBuildContext.serializer(), context))
                put("rows", json.encodeToJsonElement(AdaptRows.serializer(), rows))
                put("kept", kept.stored)
                put("imperial", imperial)
            },
            preview?.let { json.encodeToJsonElement(PlanFormPreview.serializer(), it) } ?: JsonNull
        )
    }

    private fun previewCases(requests: Map<String, PlanFormRequest>): List<JsonObject> {
        val none = CheckInAnswers()
        fun ill(kind: IllnessKind) = none.ill(kind, PlanFixtures.TODAY, at = 0)
        val knee = PainReport(PainArea.KNEE, PainSeverity.MODERATE, changesStride = true)
        val race = requests.getValue("10K race with a goal time")
        val demo = PlanFixtures.context()
        val asked = PlanPreferences(extraLongRuns = true)
        val marathon = requests.getValue("marathon over 24 weeks with a goal time").copy(preferences = asked)
        return listOf(
            previewCase("the form: a 10K with a goal time", race, demo, none),
            previewCase(
                "the form: a half in miles, a goal too fast for now",
                requests.getValue("half marathon, 4 run days, long run on Saturday").copy(goalTimeSec = 4_500.0),
                demo,
                none
            ),
            previewCase("the form: a fitness build", requests.getValue("8-week fitness build"), demo, none),
            previewCase("the form: longer long runs refused", marathon, demo, none),
            previewCase(
                "the form: longer long runs",
                LongerLongRuns.marathon.copy(preferences = asked),
                LongerLongRuns.context(70.0),
                none
            ),
            previewCase("the form: days kept light", race, demo, none.sore(knee, PlanFixtures.TODAY, emptyList()).answers),
            previewCase(
                "the form: a race on a day that is kept light",
                race.copy(raceDate = "2026-12-20"),
                demo,
                none.sore(knee, PlanFixtures.TODAY, emptyList()).answers
            ),
            previewCase("the form: nothing while training is stopped", race, demo, ill(IllnessKind.CARDIAC)),
            previewCase("the form: a race too soon", race.copy(raceDate = "2026-12-13"), demo, none)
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
            ) + previewCases(requests)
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
                                "day (PlanBuilder.build), a refused request, the plan screen's data for three of them " +
                                "(PlanViews.build), and what the form shows before a plan is made (PlanForm.preview, IOS-128)."
                        )
                    }
                )
                put("cases", JsonArray(cases))
            }
        )
    }
}
