package org.stride.core.shared.onboarding

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.stride.core.model.SportType
import org.stride.core.shared.demo.DemoDataGenerator

/** What the last step of the first start says an import found; the iOS facade replays the demo season (`ImportedRunsBridgeTests`). */
class ImportedRunsTest {
    private val season = DemoDataGenerator.generate(LocalDate.parse("2026-12-10")).activities.map { it.activity }

    @Test
    fun countsTheDemoSeason() {
        assertEquals(
            ImportedRuns(runs = 103, since = LocalDate.parse("2026-06-09"), longestM = 20_531.2, races = 2),
            ImportedRuns.of(season, races = 2, zone = TimeZone.UTC)
        )
    }

    @Test
    fun countsRunsOnly() {
        val run = season.first { it.sport == SportType.RUN }.copy(startEpochSec = 20 * DAY, distanceM = 10_000.0)
        val longer = run.copy(id = 2, startEpochSec = 10 * DAY, distanceM = 21_100.0)
        val ride = run.copy(id = 3, sport = SportType.CYCLE, startEpochSec = DAY, distanceM = 80_000.0)
        assertEquals(
            ImportedRuns(runs = 2, since = LocalDate.parse("1970-01-11"), longestM = 21_100.0),
            ImportedRuns.of(listOf(run, longer, ride), races = 0, zone = TimeZone.UTC)
        )
        assertEquals(ImportedRuns(), ImportedRuns.of(listOf(ride), races = 0, zone = TimeZone.UTC))
    }

    @Test
    fun aRunWithoutADistanceIsNotTheLongest() {
        val run = season.first { it.sport == SportType.RUN }.copy(startEpochSec = 0, distanceM = 0.0)
        assertEquals(
            ImportedRuns(runs = 1, since = LocalDate.parse("1969-12-31")),
            ImportedRuns.of(listOf(run), races = 0, zone = TimeZone.of("America/New_York"))
        )
    }

    private companion object {
        const val DAY = 86_400L
    }
}
