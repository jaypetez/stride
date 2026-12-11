package org.stride.core.shared.demo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import org.stride.core.model.DataSource
import org.stride.core.model.SportType

/** The demo season (MVP-020) is deterministic and anchored to today, on every platform (IOS-013). */
class DemoDataGeneratorTest {
    private val today = LocalDate.parse("2026-11-01")

    @Test
    fun demoDatasetIsDeterministic() {
        val a = DemoDataGenerator.generate(today)
        val b = DemoDataGenerator.generate(today)
        assertEquals(a.activities.map { it.activity }, b.activities.map { it.activity })
        assertEquals(a.activities.map { it.streams }, b.activities.map { it.streams })
        assertEquals(a.wellness, b.wellness)
        assertTrue(a.activities.size in 90..130, "~26 weeks of runs, got ${a.activities.size}")
        val endOfToday = today.plus(1, DateTimeUnit.DAY).atStartOfDayIn(TimeZone.UTC).epochSeconds
        assertTrue(a.activities.all { it.activity.startEpochSec <= endOfToday })
    }

    @Test
    fun theSeasonStartsOnAMondayAndEndsToday() {
        val data = DemoDataGenerator.generate(today)
        val first = LocalDate.parse(data.wellness.first().date)
        assertEquals(DayOfWeek.MONDAY, first.dayOfWeek)
        assertEquals(LocalDate.parse("2026-04-27"), first, "26 weeks back, then to that week's Monday")
        assertEquals(today.toString(), data.wellness.last().date)
        assertTrue(data.wellness.all { it.source == DataSource.DEMO })
    }

    @Test
    fun runsHaveLapsAndStreamsAndTwoAreRaces() {
        val data = DemoDataGenerator.generate(today)
        val runs = data.activities.filter { it.activity.sport == SportType.RUN }
        assertTrue(runs.all { it.streams != null && it.laps.isNotEmpty() && it.activity.hasStreams })
        assertTrue(data.activities.filter { it.activity.sport == SportType.CYCLE }.all { it.streams == null && it.laps.isEmpty() })
        assertEquals(
            setOf("Riverside Half Marathon", "Harbour 10K race"),
            data.activities.filter { it.activity.isRaceFlagged }.map { it.activity.name }.toSet()
        )
        assertEquals(data.activities.sortedBy { it.activity.startEpochSec }, data.activities, "sorted by start")
    }

    @Test
    fun anotherSeedGivesAnotherSeason() {
        val a = DemoDataGenerator.generate(today)
        val b = DemoDataGenerator.generate(today, seed = 7L)
        assertTrue(a.activities.map { it.activity } != b.activities.map { it.activity })
    }
}
