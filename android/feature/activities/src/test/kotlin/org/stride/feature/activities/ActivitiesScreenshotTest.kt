package org.stride.feature.activities

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.data.insights.zoneShares
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.DataSource
import org.stride.core.model.RaceVerdict
import org.stride.core.model.UnitSystem
import org.stride.core.science.route.Polyline
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.testing.ScreenshotVariant
import org.stride.core.testing.captureScreenshot
import org.stride.core.testing.variantPath

/** Runs list and detail in demo mode (MVP-015), built from the real demo pipeline. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class ActivitiesScreenshotTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun demoList(): ActivitiesUiState {
        lateinit var state: ActivitiesUiState
        runTest {
            val fx = DemoDataFixture(this, tmp.root)
            fx.loadDemo()
            state = ActivitiesUiState(
                isLoading = false,
                months = groupByMonth(fx.activities.observeActivities().first()),
                raceIds = fx.races.observeRaceIds().first()
            )
        }
        return state
    }

    private fun demoDetail(): ActivityDetailUiState {
        lateinit var state: ActivityDetailUiState
        runTest {
            val fx = DemoDataFixture(this, tmp.root)
            fx.loadDemo()
            val id = fx.activities.observeActivities().first().first { it.activity.hasStreams && it.activity.sport.isRun }.activity.id
            val detail = fx.activities.observeDetail(id).first()!!
            state = ActivityDetailUiState(
                isLoading = false,
                detail = detail,
                charts = detail.streams?.let(::streamCharts),
                zoneShares = detail.metrics?.hrZoneSeconds?.let(::zoneShares).orEmpty()
            )
        }
        return state
    }

    private fun demoRaces(): RacesUiState {
        lateinit var state: RacesUiState
        runTest {
            val fx = DemoDataFixture(this, tmp.root)
            fx.loadDemo()
            state = RacesUiState(
                isLoading = false,
                races = fx.races.observeRaces().first(),
                records = fx.races.observePersonalRecords().first(),
                demo = true
            )
        }
        return state
    }

    private fun snap(
        name: String,
        variant: ScreenshotVariant = ScreenshotVariant.DEFAULT,
        content: @androidx.compose.runtime.Composable () -> Unit
    ) {
        for (dark in listOf(false, true)) {
            val theme = if (dark) "dark" else "light"
            captureScreenshot(
                variantPath("src/test/screenshots/activities_$name", variant, theme),
                variant = variant,
                accessibilityChecks = !dark
            ) {
                StrideTheme(darkTheme = dark) { content() }
            }
        }
    }

    @Test
    fun list() {
        val state = demoList()
        snap("list") { ActivitiesScreen(state = state, onOpenActivity = {}) }
    }

    @Test
    fun detail() {
        val state = demoDetail()
        snap("detail") { ActivityDetailScreen(state = state, onBack = {}, onAskCoach = {}) }
    }

    /** RACE-006: a run with a GPS route shows the offline route drawing under the header stats. */
    @Test
    fun detailRoute() {
        val state = demoDetail().copy(route = Polyline.route(DEMO_ROUTE_POLYLINE))
        snap("detail_route") { ActivityDetailScreen(state = state, onBack = {}, onAskCoach = {}) }
    }

    /**
     * MAP-011: the route card in its offline state, the drawing on a plain background that stands in for the
     * tiled map with no network, no MapLibre (as here, on the JVM) or a failed style. Light runs the a11y checks.
     */
    @Test
    fun routeCardFallback() {
        val route = Polyline.route(DEMO_ROUTE_POLYLINE)!!
        snap("route_card_fallback") { RouteCard(route = route, tiles = false) }
    }

    /**
     * MAP-012: the full-screen map in its offline state (no MapLibre on the JVM, no network): the pace-coloured
     * demo loop with km markers, the toggle and the legend. Light runs the a11y checks.
     */
    @Test
    fun routeMapFallback() {
        val layers = routeMapLayers(RouteMapTest.timedRoute(1L), 0, UnitSystem.METRIC, 50.0)!!
        val state = RouteMapUiState(isLoading = false, name = "Tempo loop", layers = layers)
        snap("route_map_fallback") { RouteMapScreen(state = state, onBack = {}, onPaceColours = {}, tiles = false) }
    }

    /** MAP-012: offline route thumbnails beside the GPS runs; the run without GPS keeps the full width. */
    @Test
    fun listThumbnails() {
        val demo = demoList()
        val runs = demo.months.flatMap { it.activities }.take(6)
        val thumb = thumbnailRoute(DEMO_ROUTE_POLYLINE, 0)!!
        // Every run but the second has a route, so the list shows both kinds of row.
        val thumbnails = runs.filterIndexed { i, _ -> i != 1 }.associate { it.activity.id to thumb }
        val state = demo.copy(months = groupByMonth(runs), thumbnails = thumbnails)
        snap("list_thumbnails") { ActivitiesScreen(state = state, onOpenActivity = {}) }
    }

    /** Full scroll height of a Garmin-sourced run, so splits, efficiency and the attribution are covered. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h2600dp-xxhdpi")
    fun detailFullGarmin() {
        val demo = demoDetail()
        val detail = demo.detail!!
        val state = demo.copy(detail = detail.copy(activity = detail.activity.copy(source = DataSource.GARMIN)))
        snap("detail_full") { ActivityDetailScreen(state = state, onBack = {}, onAskCoach = {}) }
    }

    /** RACE-016: the medal badge on a race in the runs list (the demo month that holds one). */
    @Test
    fun listRaceBadge() {
        val demo = demoList()
        // The month that holds the newest race, from two runs before it, so the badge is on screen.
        val month = demo.months.first { m -> m.activities.any { it.activity.id in demo.raceIds } }
        val at = month.activities.indexOfFirst { it.activity.id in demo.raceIds }
        val state = demo.copy(months = listOf(month.copy(activities = month.activities.drop(maxOf(0, at - 2)))))
        snap("list_race_badge") { ActivitiesScreen(state = state, onOpenActivity = {}) }
    }

    /** RACE-016: personal records with medal art, then races with confirm/reject. */
    @Test
    fun races() {
        val state = demoRaces()
        snap("races") { RacesScreen(state = state, actions = RacesActions()) }
    }

    /** Full scroll height, so every race card, the user's verdicts and the attribution are covered. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h3000dp-xxhdpi")
    fun racesFull() {
        val demo = demoRaces()
        // One race the user rejected and one near-miss they confirmed, to show both verdict states.
        val races = demo.races.mapIndexed { i, r ->
            when {
                i == demo.races.indexOfFirst { it.isRace } -> r.copy(isRace = false, override = RaceVerdict.REJECTED)
                i == demo.races.indexOfFirst { !it.isRace } -> r.copy(isRace = true, override = RaceVerdict.CONFIRMED)
                else -> r
            }
        }
        snap("races_full") { RacesScreen(state = demo.copy(races = races, showPossible = true), actions = RacesActions()) }
    }

    @Test
    fun racesFont200() {
        val state = demoRaces()
        snap("races", ScreenshotVariant.FONT_200) { RacesScreen(state = state, actions = RacesActions()) }
    }

    @Test
    fun racesEmpty() = snap("races_empty") { RacesScreen(state = RacesUiState(isLoading = false), actions = RacesActions()) }

    @Test
    fun racesError() = snap("races_error") {
        RacesScreen(state = RacesUiState(isLoading = false, loadFailed = true), actions = RacesActions())
    }

    /** AUD-035: large text and right-to-left. */
    @Test
    fun listFont200() {
        val state = demoList()
        snap("list", ScreenshotVariant.FONT_200) { ActivitiesScreen(state = state, onOpenActivity = {}) }
    }

    @Test
    fun detailFont150() {
        val state = demoDetail()
        snap("detail", ScreenshotVariant.FONT_150) { ActivityDetailScreen(state = state, onBack = {}, onAskCoach = {}) }
    }

    @Test
    fun detailRtl() {
        val state = demoDetail()
        snap("detail", ScreenshotVariant.RTL) { ActivityDetailScreen(state = state, onBack = {}, onAskCoach = {}) }
    }

    /** AUD-032: the runs could not be read. */
    @Test
    fun listError() = snap("list_error") {
        ActivitiesScreen(state = ActivitiesUiState(isLoading = false, loadFailed = true), onOpenActivity = {})
    }

    @Test
    fun detailError() = snap("detail_error") {
        ActivityDetailScreen(state = ActivityDetailUiState(isLoading = false, loadFailed = true), onBack = {}, onAskCoach = {})
    }

    @Test
    fun empty() = snap("empty") { ActivitiesScreen(state = ActivitiesUiState(isLoading = false), onOpenActivity = {}) }
}
