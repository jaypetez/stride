package org.stride.core.shared.runs

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.model.ActivityRoute
import org.stride.core.model.ActivityStreams
import org.stride.core.model.SportType
import org.stride.core.shared.demo.DemoActivity
import org.stride.core.shared.demo.DemoDataGenerator
import org.stride.core.shared.fuel.PainDays
import org.stride.core.shared.golden.checkKotlinGolden
import org.stride.core.shared.golden.kotlinGoldenJson
import org.stride.core.shared.metrics.SyncRecomputeGolden
import org.stride.core.shared.plan.PlanDayLog
import org.stride.core.shared.review.ReviewSamples
import org.stride.core.shared.today.CheckInAnswers
import org.stride.core.shared.today.PainAnswers

/**
 * Writes and checks run-page.json (IOS-130): the whole run page and its route for runs of the demo season after
 * sync-recompute.json's sync. The iOS bridge test (RunPageBridgeTests) must build the same through the facade.
 */
class RunPageGoldenTest {
    private val runs = DemoDataGenerator.generate(LocalDate.parse(SyncRecomputeGolden.TODAY)).activities.associateBy { it.activity.id }
    private val tables = SyncRecomputeGolden.compute()

    private class Case(
        val name: String,
        val id: Long,
        val imperial: Boolean = false,
        val trimMetres: Int = 0,
        val vdot: Double? = VDOT,
        val resting: Boolean = false,
        val race: Boolean = false,
        /** The run as a treadmill gives it: no route and no climb. */
        val treadmill: Boolean = false,
        /** The stored log of the plan's days, as of [today]. */
        val log: String? = null,
        val today: String = SyncRecomputeGolden.TODAY
    ) {
        val past = log?.let {
            RunPagePast(CheckInAnswers(), kotlinGoldenJson.decodeFromString(PlanDayLog.serializer(), it), today)
        }
    }

    private val ride = runs.values.first { it.activity.sport == SportType.CYCLE }.activity.id
    private val race = runs.values.first { it.activity.isRaceFlagged }.activity.id

    private val matchedDate = tables.progress.first { it.activityId == ReviewSamples.matchedIds.first().toString() }.date

    private fun request(c: Case): RunPageRequest {
        val run = runs.getValue(c.id)
        return RunPageRequest(
            activity = if (c.treadmill) run.activity.copy(sport = SportType.TREADMILL_RUN, elevationGainM = null) else run.activity,
            metrics = tables.metrics.firstOrNull { it.activityId == c.id }
                ?.let {
                    RunPageMetrics(it.load, it.loadMethod, it.intensityFactor, it.efficiencyFactor, it.decouplingPct, it.hrZoneSeconds)
                },
            laps = run.laps,
            progress = tables.progress,
            isRace = c.race,
            vdot = c.vdot,
            resting = c.resting,
            zone = SyncRecomputeGolden.ZONE,
            trimMetres = c.trimMetres,
            imperial = c.imperial
        )
    }

    private fun streams(run: DemoActivity): ActivityStreams? = run.streams?.let(SyncRecomputeGolden::float32)

    private fun page(c: Case): RunPage {
        val streams = streams(runs.getValue(c.id))
        val shown = if (c.treadmill) streams?.copy(altitudeM = null) else streams
        return RunPage.build(request(c), SyncRecomputeGolden.plan, shown, c.past)
    }

    private fun route(c: Case): RunPageRoute? {
        val run = runs.getValue(c.id)
        return run.route?.takeIf { !c.treadmill }?.let { RunPageRoute.build(request(c), ActivityRoute(c.id, it, null, null), streams(run)) }
    }

    /** Every [EVERY]th drawn moment, or the file would be mostly samples. */
    private fun <T> List<T>.thinned(): List<T> = filterIndexed { i, _ -> i % EVERY == 0 }

    private fun RunPage.thinned() = copy(
        traces = traces.map { it.copy(values = it.values.thinned(), texts = it.texts.thinned()) },
        moments = moments.thinned(),
        silhouette = silhouette.thinned()
    )

    private fun routeJson(route: RunPageRoute?): JsonElement = if (route == null) {
        JsonNull
    } else {
        buildJsonObject {
            put("points", route.layers.route.points.size)
            put("bands", JsonArray(route.layers.bands.map { JsonPrimitive(it.id) }))
            put("markers", route.layers.markers.size)
            put("heroMarkers", JsonArray(route.hero.markers.map { JsonPrimitive(it.label) }))
            put(
                "positions",
                buildJsonArray {
                    route.positions.thinned().forEach { p ->
                        add(
                            p?.let {
                                buildJsonObject {
                                    put("lat", it.lat)
                                    put("lng", it.lng)
                                }
                            } ?: JsonNull
                        )
                    }
                }
            )
        }
    }

    @Test
    fun runPageGolden() {
        val cases = listOf(
            Case("a demo run of the plan", ReviewSamples.matchedIds.first()),
            Case("the longest demo run in miles, its start and finish hidden", ReviewSamples.longestId, imperial = true, trimMetres = 200),
            Case("a ride without a VDOT to judge by", ride, vdot = null),
            Case("the longest demo run while a check-in rests today", ReviewSamples.longestId, resting = true),
            Case("a race", race, race = true),
            Case("a treadmill run", ReviewSamples.matchedIds.first(), treadmill = true),
            Case("a run of a day that was eased", ReviewSamples.matchedIds.first(), log = """{"excused":["$matchedDate"]}"""),
            Case("a run of a week nothing is known of any more", ReviewSamples.matchedIds.first(), log = "{}", today = LATER)
        )
        checkKotlinGolden(
            "run-page.json",
            buildJsonObject {
                put(
                    "meta",
                    ReviewSamples.meta(
                        "RunPageGoldenTest",
                        "The whole run page (RunPage) and its route (RunPageRoute) for runs of the demo season after the " +
                            "sync-recompute.json sync with its plan saved. Of every list with a value per drawn moment only one in " +
                            "$EVERY is here."
                    )
                )
                put(
                    "cases",
                    JsonArray(
                        cases.flatMap { c ->
                            val input = buildJsonObject {
                                put("activityId", c.id)
                                put("imperial", c.imperial)
                                put("trimMetres", c.trimMetres)
                                put("vdot", c.vdot)
                                put("resting", c.resting)
                                put("race", c.race)
                                put("treadmill", c.treadmill)
                                c.log?.let { put("log", it) }
                                put("today", c.today)
                                put("every", EVERY)
                            }
                            listOf(
                                "runPage" to kotlinGoldenJson.encodeToJsonElement(RunPage.serializer(), page(c).thinned()),
                                "runPageRoute" to routeJson(route(c))
                            ).map { (fn, output) ->
                                buildJsonObject {
                                    put("name", c.name)
                                    put("fn", fn)
                                    put("input", input)
                                    put("output", output)
                                }
                            }
                        }
                    )
                )
            }
        )
    }

    @Test
    fun everyDrawnMomentHasItsTextsAndItsScaleHoldsItsValues() {
        for (run in runs.values) {
            val page = page(Case("", run.activity.id))
            for (trace in page.traces) {
                assertEquals(page.moments.size, trace.values.size)
                assertEquals(page.moments.size, trace.texts.size)
                assertEquals(page.moments.size, page.silhouette.size)
                val low = trace.ticks.first().value
                val high = trace.ticks.last().value
                assertTrue(trace.values.filterNotNull().all { it in low..high }, "${run.activity.id} ${trace.kind}")
                assertTrue(trace.ticks.size in 2..5, "${trace.ticks}")
                assertEquals(trace.ticks.size, trace.ticks.map { it.label }.distinct().size, "${trace.ticks}")
            }
            assertTrue(page.silhouette.filterNotNull().all { it in 0.0..1.0 })
            assertEquals(page.detail.splits.size, page.splitBands.size)
            route(Case("", run.activity.id))?.let { assertTrue(it.hero.markers.size <= 5) }
        }
    }

    @Test
    fun aRestLeavesOutTheAdviceAndNothingElse() {
        val trains = page(Case("", ReviewSamples.longestId)).detail
        val rests = page(Case("", ReviewSamples.longestId, resting = true)).detail
        val advised = assertNotNull(trains.execution)
        val plain = assertNotNull(rests.execution)
        assertTrue("next" in advised.summary)
        assertTrue("next" !in plain.summary)
        assertEquals(trains, rests.copy(execution = plain.copy(summary = advised.summary)))
    }

    /** As Android's page (`RunDetailRows.fair`): it is not compared with the harder session it did not have to be. */
    @Test
    fun aRunOfAnEasedDayIsNotComparedWithItsSession() {
        val id = ReviewSamples.matchedIds.first()
        val plain = page(Case("", id)).detail
        assertNotNull(plain.session)
        assertNotNull(plain.execution)
        val other = page(Case("", id, log = """{"excused":["2020-01-01"]}""")).detail
        assertEquals(plain, other, "a day that was not eased")
        val eased = page(Case("", id, log = """{"excused":["$matchedDate"]}"""))
        assertNull(eased.detail.session)
        assertNull(eased.detail.execution)
        assertEquals(plain.headline, eased.detail.headline)
        assertEquals(plain.splits, eased.detail.splits)
        // Also today, while the day is not over.
        assertNull(page(Case("", id, log = """{"excused":["$matchedDate"]}""", today = matchedDate)).detail.session)

        // The answers alone hold a day too.
        val pain = PainAnswers(days = listOf(PainDays(matchedDate, matchedDate)))
        val sore = RunPagePast(CheckInAnswers(pain = pain), PlanDayLog(), SyncRecomputeGolden.TODAY)
        val run = runs.getValue(id)
        assertNull(RunPage.build(request(Case("", id)), SyncRecomputeGolden.plan, streams(run), sore).detail.session)
    }

    /** Whether or not a day of it was eased is not told, so a run cut short has no session on its page. */
    @Test
    fun aWeekNothingIsKnownOfHoldsNothingAgainstTheRun() {
        val id = ReviewSamples.matchedIds.first()
        val base = request(Case("", id))
        val short = base.copy(progress = base.progress.map { it.copy(status = "partial") })
        fun detail(request: RunPageRequest, today: String) = RunPage.build(
            request,
            SyncRecomputeGolden.plan,
            streams(runs.getValue(id)),
            RunPagePast(CheckInAnswers(), PlanDayLog(), today)
        ).detail
        assertEquals("Partly done", detail(short, SyncRecomputeGolden.TODAY).session?.statusText)
        assertNull(detail(short, LATER).session)
        assertNull(detail(short, LATER).execution)
        assertEquals("Done", detail(base.copy(progress = base.progress.map { it.copy(status = "completed") }), LATER).session?.statusText)
    }

    @Test
    fun aRunWithTotalsOnlyIsStillAPage() {
        val request = request(Case("", ReviewSamples.longestId)).copy(metrics = null, laps = emptyList(), progress = emptyList())
        val page = RunPage.build(request, plan = null, streams = null)
        assertTrue(page.traces.isEmpty() && page.moments.isEmpty() && page.timeLabels.isEmpty() && page.silhouette.isEmpty())
        assertTrue(page.zones.isEmpty() && page.laps.isEmpty())
        assertNull(page.load)
        assertNull(page.detail.session)
        assertEquals(RunFigureKind.DISTANCE, page.lead.kind)
        val timed = RunPage.build(request.copy(activity = request.activity.copy(distanceM = 0.0)), null, null)
        assertEquals(RunFigureKind.TIME, timed.lead.kind)
        assertTrue(timed.figures.none { it.kind == RunFigureKind.TIME })
    }

    /** Hiding the start and finish hides them from the moving mark too. */
    @Test
    fun theSpotNeverLeavesTheShownLine() {
        val id = ReviewSamples.longestId
        val all = assertNotNull(route(Case("", id)))
        val trimmed = assertNotNull(route(Case("", id, trimMetres = 1000)))
        assertTrue(all.positions.all { it != null })
        assertNull(trimmed.positions.first())
        assertNull(trimmed.positions.last())
        val bounds = trimmed.layers.route.bounds
        assertTrue(trimmed.positions.filterNotNull().all { it.lat in bounds.south..bounds.north && it.lng in bounds.west..bounds.east })
        assertEquals(trimmed.positions.count { it != null }, trimmed.spots(72f, 72f, 6f).xs.size)
    }

    private companion object {
        const val VDOT = 50.0
        const val EVERY = 40

        /** So long after the season that its days are not kept any more. */
        const val LATER = "2027-06-01"
    }
}
