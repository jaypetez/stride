package org.stride.feature.activities

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.data.sync.DetailsRetry
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.DataSource
import org.stride.core.model.RaceVerdict
import org.stride.core.model.SportType
import org.stride.core.model.UnitSystem
import org.stride.core.science.fuel.StomachComfort
import org.stride.core.science.route.Polyline
import org.stride.core.science.run.DurabilityWord
import org.stride.core.shared.fuel.RunFuel
import org.stride.core.shared.runs.RunFadeView
import org.stride.core.shared.runs.RunFeelView
import org.stride.core.shared.runs.runsFilters
import org.stride.core.shared.today.RunNoteNotice
import org.stride.core.shared.today.SignSource
import org.stride.core.shared.today.signQuestion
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
            state = fx.detailState(id)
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
                today = fx.clock.today().toString(),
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
                accessibilityChecks = !dark,
                // Past the route drawing itself.
                advanceTimeMs = 2_000
            ) {
                StrideTheme(darkTheme = dark) { content() }
            }
        }
    }

    @Test
    fun list() {
        val state = demoList()
        snap("list") { ActivitiesScreen(state = state, actions = ActivitiesActions()) }
    }

    @Test
    fun detail() {
        val state = demoDetail()
        snap("detail") { ActivityDetailScreen(state = state, actions = RunDetailActions()) }
    }

    /** A run without GPS: the numbers and the shape of the run are the hero. */
    @Test
    fun detailPlain() {
        val state = plain(demoDetail())
        snap("detail_plain") { ActivityDetailScreen(state = state, actions = RunDetailActions()) }
    }

    @Test
    fun detailPlainFont200() {
        val state = plain(demoDetail())
        snap("detail_plain", ScreenshotVariant.FONT_200) { ActivityDetailScreen(state = state, actions = RunDetailActions()) }
    }

    private fun plain(state: ActivityDetailUiState) = state.copy(layers = null, positions = emptyList(), isRace = true)

    /** A line stored without times and distance: the brand's own colours, no km marks. */
    @Test
    fun detailRoute() {
        val state = demoDetail().copy(layers = RouteMapLayers(Polyline.route(DEMO_ROUTE_POLYLINE)!!), positions = emptyList())
        snap("detail_route") { ActivityDetailScreen(state = state, actions = RunDetailActions()) }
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

    /** MAP-012: offline route thumbnails beside the GPS runs; the run without GPS shows its sport. */
    @Test
    fun listThumbnails() {
        val demo = demoList()
        val runs = demo.months.flatMap { it.activities }.take(6)
        val thumb = thumbnailRoute(DEMO_ROUTE_POLYLINE, 0)!!
        // Every run but the second has a route, so the list shows both kinds of row.
        val thumbnails = runs.filterIndexed { i, _ -> i != 1 }.associate { it.activity.id to thumb }
        val state = demo.copy(months = groupByMonth(runs), thumbnails = thumbnails)
        snap("list_thumbnails") { ActivitiesScreen(state = state, actions = ActivitiesActions()) }
    }

    /** Full scroll height of a Garmin-sourced run, with a planned session, an answer to how it felt and every section. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h3400dp-xxhdpi")
    fun detailFullGarmin() {
        val demo = demoDetail()
        val detail = demo.detail!!
        val state = demo.copy(
            detail = detail.copy(activity = detail.activity.copy(source = DataSource.GARMIN)),
            model = demo.model!!.copy(
                session = DEMO_SESSION,
                execution = DEMO_EXECUTION,
                fade = RunFadeView(
                    comparable = true,
                    word = DurabilityWord.HELD,
                    title = "Held steady",
                    text = "Pace and heart rate stayed about the same to the end.",
                    caveat = "A hint, not a measurement."
                ),
                feel = RunFeelView(effort = 7, effortText = "Hard", note = "Windy on the way back.")
            ),
            shoe = demoShoes()
        )
        snap("detail_full") { ActivityDetailScreen(state = state, actions = RunDetailActions()) }
    }

    /** RVP-040: the linked charts with a moment picked, and the point on the small route. */
    @Test
    fun traces() {
        val state = demoDetail()
        val charts = state.charts!!
        val at = charts.timeSec.size * 2 / 3
        snap("traces") { RunTraces(charts, at, {}, route = state.route, here = { state.positions.getOrNull(at) }) }
    }

    @Test
    fun tracesRtl() {
        val state = demoDetail()
        snap("traces", ScreenshotVariant.RTL) { RunTraces(state.charts!!, 40, {}) }
    }

    /** RVP-041: every step of the session, and the sheet that asks how it felt. */
    @Test
    fun executionFont200() = snap("execution", ScreenshotVariant.FONT_200) { ExecutionCard(DEMO_EXECUTION) }

    /** #1095: lost GPS, and a run with nothing but its totals. */
    @Test
    fun executionNotCompared() = snap("execution_not_compared") {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            ExecutionCard(GAP_EXECUTION)
            ExecutionCard(TOTALS_EXECUTION)
        }
    }

    /** #1104: the log before the first tap, and what it became. */
    @Test
    fun fuel() = snap("fuel") { FuelCards() }

    @Test
    fun fuelFont200() = snap("fuel", ScreenshotVariant.FONT_200) { FuelCards() }

    @Composable
    private fun FuelCards() = Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        RunFuelCard(RunFuel(null, FUEL_DRAFT), { _, _ -> }, {})
        RunFuelCard(RunFuel(null, FUEL_DRAFT), { _, _ -> }, {}, asked = true)
        RunFuelCard(RunFuel(FUEL_DRAFT.toEntry(StomachComfort.MILD), null), { _, _ -> }, {})
    }

    @Test
    fun missingDetails() = snap("missing") { MissingDetailsCard(MissingDetails(failed = DetailsRetry.OFFLINE), onRetry = {}) }

    @Test
    fun missingDetailsFont200() = snap("missing", ScreenshotVariant.FONT_200) { MissingDetailsCard(MissingDetails(), onRetry = {}) }

    @Test
    fun feel() = snap("feel") {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            FeelForm(RunFeelView(7, "Hard", "Windy on the way back."), { _, _ -> })
        }
    }

    @Test
    fun feelFont200() = snap("feel", ScreenshotVariant.FONT_200) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) { FeelForm(null, { _, _ -> }) }
    }

    /** #1313: the question about a warning sign in the note, and what it says without one. */
    @Test
    fun noteQuestion() = snap("note_question") { NoteSheet(FeelState(asking = signQuestion("I fainted", SignSource.NOTE))) }

    @Test
    fun noteStopped() = snap("note_stopped") { NoteSheet(FeelState(notice = RunNoteNotice.STOPPED)) }

    /** #1322: the stop is not on file. */
    @Test
    fun noteStoppedUnsavedFont200() = snap("note_stopped_unsaved", ScreenshotVariant.FONT_200) {
        NoteSheet(FeelState(notice = RunNoteNotice.STOPPED, stopUnsaved = true))
    }

    @Test
    fun noteOlderFont200() = snap("note_older", ScreenshotVariant.FONT_200) { NoteSheet(FeelState(notice = RunNoteNotice.OLDER)) }

    @Composable
    private fun NoteSheet(state: FeelState) = Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        RunNoteContent(state, RunDetailActions())
    }

    /** RVP-082: the row on the page over what its sheet holds. */
    @Composable
    private fun Shoes() = Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column {
            RunShoeCard(demoShoes(), isRun = true, onChoose = {})
            RunShoeChoices(demoShoes(), isRun = true, onChoose = {}, modifier = Modifier.padding(top = 24.dp))
        }
    }

    @Test
    fun shoes() = snap("shoes") { Shoes() }

    @Test
    fun shoesFont200() = snap("shoes", ScreenshotVariant.FONT_200) { Shoes() }

    @Test
    fun shoesRtl() = snap("shoes", ScreenshotVariant.RTL) { Shoes() }

    /** RVP-042: other sports, the filters, a race and how planned sessions went. */
    @Test
    fun listMixed() {
        val state = mixedList()
        snap("list_mixed") { ActivitiesScreen(state = state, actions = ActivitiesActions()) }
    }

    @Test
    fun listMixedRtl() {
        val state = mixedList()
        snap("list_mixed", ScreenshotVariant.RTL) { ActivitiesScreen(state = state, actions = ActivitiesActions()) }
    }

    private fun mixedList(): ActivitiesUiState {
        val demo = demoList()
        val sports = listOf(SportType.RUN, SportType.STRENGTH, SportType.TREADMILL_RUN, SportType.CYCLE, SportType.RUN, SportType.SWIM)
        val items = demo.months.flatMap { it.activities }.take(8).mapIndexed { i, item ->
            val sport = sports.getOrElse(i) { SportType.RUN }
            val name = if (sport == SportType.RUN) item.activity.name else sport.label
            val metres = if (sport == SportType.STRENGTH) 0.0 else item.activity.distanceM
            item.copy(activity = item.activity.copy(sport = sport, name = name, distanceM = metres))
        }
        val thumb = thumbnailRoute(DEMO_ROUTE_POLYLINE, 0)!!
        val ids = items.map { it.activity.id }
        val races = setOf(ids[4])
        return demo.copy(
            months = groupByMonth(items),
            raceIds = races,
            thumbnails = listOf(0, 3, 4, 6).associate { ids[it] to thumb },
            sessions = mapOf(ids[0] to DEMO_SESSION.copy(statusText = "Done"), ids[2] to DEMO_SESSION),
            filters = runsFilters(items.map { it.activity }, races)
        )
    }

    /** RACE-016: the medal badge on a race in the runs list (the demo month that holds one). */
    @Test
    fun listRaceBadge() {
        val demo = demoList()
        // The month that holds the newest race, from two runs before it, so the badge is on screen.
        val month = demo.months.first { m -> m.activities.any { it.activity.id in demo.raceIds } }
        val at = month.activities.indexOfFirst { it.activity.id in demo.raceIds }
        val state = demo.copy(months = listOf(month.copy(activities = month.activities.drop(maxOf(0, at - 2)))))
        snap("list_race_badge") { ActivitiesScreen(state = state, actions = ActivitiesActions()) }
    }

    /** RACE-016: the question on top, then the records and the races. */
    @Test
    fun races() {
        val state = demoRaces()
        snap("races") { RacesScreen(state = state, actions = RacesActions()) }
    }

    /** Full scroll height, so every race card, the user's verdicts and the attribution are covered. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h2000dp-xxhdpi")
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
        snap("races_full") { RacesScreen(state = demo.copy(races = races, showRejected = true), actions = RacesActions()) }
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
        snap("list", ScreenshotVariant.FONT_200) { ActivitiesScreen(state = state, actions = ActivitiesActions()) }
    }

    @Test
    fun detailFont150() {
        val state = demoDetail()
        snap("detail", ScreenshotVariant.FONT_150) { ActivityDetailScreen(state = state, actions = RunDetailActions()) }
    }

    /** RVP-040: the hero with a run of two paces, so the line is in its pace colours. */
    @Test
    fun detailPace() {
        val layers = routeMapLayers(RouteMapTest.timedRoute(1L), 0, UnitSystem.METRIC, DEMO_VDOT)!!
        val state = demoDetail().copy(layers = layers)
        snap("detail_pace") { ActivityDetailScreen(state = state, actions = RunDetailActions()) }
    }

    /** On its side the map is lower, so the run's name and distance show without scrolling. */
    @Test
    @Config(qualifiers = "en-rGB-w891dp-h411dp-xxhdpi")
    fun detailLandscape() {
        val layers = routeMapLayers(RouteMapTest.timedRoute(1L), 0, UnitSystem.METRIC, DEMO_VDOT)!!
        val state = demoDetail().copy(layers = layers)
        snap("detail_landscape") { ActivityDetailScreen(state = state, actions = RunDetailActions()) }
    }

    @Test
    fun detailRtl() {
        val state = demoDetail()
        snap("detail", ScreenshotVariant.RTL) { ActivityDetailScreen(state = state, actions = RunDetailActions()) }
    }

    /** AUD-032: the runs could not be read. */
    @Test
    fun listError() = snap("list_error") {
        ActivitiesScreen(state = ActivitiesUiState(isLoading = false, loadFailed = true), actions = ActivitiesActions())
    }

    @Test
    fun detailError() = snap("detail_error") {
        ActivityDetailScreen(state = ActivityDetailUiState(isLoading = false, loadFailed = true), actions = RunDetailActions())
    }

    @Test
    fun empty() = snap("empty") { ActivitiesScreen(state = ActivitiesUiState(isLoading = false), actions = ActivitiesActions()) }
}
