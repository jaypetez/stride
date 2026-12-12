package org.stride.core.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertIs
import org.junit.Test
import org.stride.core.data.metrics.toScience
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.generatePlan
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.fitnessSeed
import org.stride.core.science.plan.planHistoryRuns
import org.stride.core.shared.demo.DemoDataGenerator
import org.stride.core.shared.plan.PlanActivityRow
import org.stride.core.shared.plan.PlanBuildContext
import org.stride.core.shared.plan.PlanBuildOutcome
import org.stride.core.shared.plan.PlanBuilder

/**
 * IOS-046: Android's plan creation (Room activities through core:data's science mapping, then [generatePlan]) and the
 * iOS path (stored rows through the shared [PlanBuilder]) make the same plan for every kind of plan the form makes.
 * core:shared's `PlanBuilderGoldenTest` pins the iOS path in `contracts/science-golden/plan-builder.json`, which the iOS
 * facade replays, so the three agree.
 */
class PlanBuilderParityTest {
    private val today = LocalDate.parse("2026-12-10")
    private val zone = ZoneId.of("Europe/London")
    private val planId = "plan-1796904000"
    private val createdAt = "2026-12-10T12:00:00Z"
    private val demo = DemoDataGenerator.generate(kotlinx.datetime.LocalDate.parse(today.toString())).activities.map { it.activity }

    /** The rows the iOS store holds for the demo season: each activity on its local day. */
    private val rows = demo.map { a ->
        PlanActivityRow(
            id = a.id.toString(),
            localDate = Instant.ofEpochSecond(a.startEpochSec).atZone(a.timeZone?.let(ZoneId::of) ?: zone).toLocalDate().toString(),
            sport = a.sport.name,
            distanceM = a.distanceM,
            durationSec = a.durationSec,
            movingTimeSec = a.movingTimeSec
        )
    }

    private val requests = listOf(
        PlanRequest(RaceDistance.FIVE_K, LocalDate.parse("2027-02-14")),
        PlanRequest(RaceDistance.TEN_K, LocalDate.parse("2027-03-07"), goalTimeSec = 2_700.0),
        PlanRequest(RaceDistance.HALF, LocalDate.parse("2027-04-10"), preferences = PlanPreferences(runDaysPerWeek = 4, longRunDay = 6)),
        PlanRequest(RaceDistance.MARATHON, LocalDate.parse("2027-05-30"), goalTimeSec = 12_600.0),
        PlanRequest(RaceDistance.CUSTOM, LocalDate.parse("2027-03-21"), customDistanceM = 15_000.0),
        PlanRequest.build(8),
        PlanRequest.build(12, PlanPreferences(runDaysPerWeek = 3, longRunDay = 1))
    )

    @Test
    fun androidAndTheSharedBuilderMakeTheSamePlan() {
        val science = demo.map { it.toScience(null, zone) }
        for (request in requests) {
            val android = generatePlan(
                request = request,
                profile = AthleteProfile(),
                today = today,
                ctx = PlanGuardrailContext(),
                planId = planId,
                createdAt = createdAt,
                seed = fitnessSeed(science, today.toString()),
                runs = planHistoryRuns(science)
            )
            val shared = PlanBuilder.build(
                request.toForm(),
                PlanBuildContext(today = today.toString(), createdAt = createdAt, planId = planId, activities = rows)
            )
            val created = assertIs<PlanResult.Created>(android, "$request")
            val built = assertIs<PlanBuildOutcome.Built>(shared, "$request")
            assertEquals(created.plan, built.plan, "$request")
            assertEquals(created.repairs, built.repairs, "$request")
            assertEquals(created.context, built.context, "$request")
            if (request.kind == PlanKind.BUILD) assertEquals(PlanKind.BUILD, built.plan.kind)
        }
    }

    @Test
    fun refusedRequestsAreRefusedTheSameWay() {
        val early = PlanRequest(RaceDistance.TEN_K, today.plusDays(3))
        val android = generatePlan(early, AthleteProfile(), today, PlanGuardrailContext(), planId, createdAt)
        val shared = PlanBuilder.build(early.toForm(), PlanBuildContext(today.toString(), createdAt, planId))
        assertEquals(assertIs<PlanResult.Invalid>(android).message, assertIs<PlanBuildOutcome.Invalid>(shared).message)
    }
}
