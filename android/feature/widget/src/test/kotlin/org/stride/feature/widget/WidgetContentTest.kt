package org.stride.feature.widget

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.glance.appwidget.testing.unit.runGlanceAppWidgetUnitTest
import androidx.glance.testing.unit.hasContentDescription
import androidx.glance.testing.unit.hasText
import androidx.glance.testing.unit.hasTextEqualTo
import androidx.test.core.app.ApplicationProvider
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.shared.widget.TodayWidgetKind
import org.stride.core.testing.ScreenshotDefaults

/** What each widget says in each state. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class WidgetContentTest {
    private companion object {
        /** The first composition loads the class path, which takes longer than Glance's own limit on a busy runner. */
        val TIMEOUT = 30.seconds
    }

    private fun check(size: DpSize, content: @Composable () -> Unit, present: List<String>, absent: List<String> = emptyList()) =
        runGlanceAppWidgetUnitTest(TIMEOUT) {
            setContext(ApplicationProvider.getApplicationContext())
            setAppWidgetSize(size)
            provideComposable(content)
            for (text in present) onAllNodes(hasText(text)).assertCountEquals(1)
            for (text in absent) onAllNodes(hasText(text)).assertCountEquals(0)
        }

    private fun today(snapshot: WidgetSnapshot?, size: DpSize, present: List<String>, absent: List<String> = emptyList()) =
        check(size, { TodayWidgetContent(snapshot) }, present, absent)

    private fun race(snapshot: WidgetSnapshot?, size: DpSize, present: List<String>, absent: List<String> = emptyList()) =
        check(size, { RaceWidgetContent(snapshot) }, present, absent)

    @Test
    fun smallShowsTheSessionItsTotalsAndTheReadinessWord() = today(
        sessionDay,
        TodayGlanceWidget.SMALL,
        present = listOf("2 × 10 min T w/2 min jg", "52m · 10.0 km", "High readiness"),
        absent = listOf("4:52", "Week 7")
    )

    @Test
    fun largeAddsPacesStepsAndTheWeek() = today(
        sessionDay,
        TodayGlanceWidget.LARGE,
        present = listOf("T 4:52–4:46 /km", "2 km E, then", "Week 7 · 20.4 km of 42.0 km", "Today, Thu")
    )

    @Test
    fun aSecondSessionIsNamed() = today(
        sessionDay.copy(today = today(TodayWidgetKind.SESSION, listOf(tempo, strides))),
        TodayGlanceWidget.WIDE,
        present = listOf("and Strides")
    )

    @Test
    fun aSafetyStopShowsNoWorkoutNoReadinessAndNotWhy() {
        for (size in listOf(TodayGlanceWidget.SMALL, TodayGlanceWidget.SQUARE, TodayGlanceWidget.WIDE, TodayGlanceWidget.HUGE)) {
            today(
                haltedDay,
                size,
                present = listOf("Coaching is paused today"),
                absent = listOf("10 min T", "readiness", "Week 7", "Chest pain")
            )
        }
    }

    @Test
    fun aSafetyStopIsNotSpokenOutLoudEither() = runGlanceAppWidgetUnitTest(TIMEOUT) {
        setContext(ApplicationProvider.getApplicationContext())
        setAppWidgetSize(TodayGlanceWidget.WIDE)
        provideComposable { TodayWidgetContent(haltedDay) }
        onAllNodes(hasContentDescription("Coaching is paused today. Open Stride to see why")).assertCountEquals(1)
        for (text in listOf("Chest pain", "10 min T", "readiness")) onAllNodes(hasContentDescription(text)).assertCountEquals(0)
    }

    @Test
    fun restEmptySetUpAndLoadingSaySo() {
        today(restDay, TodayGlanceWidget.WIDE, listOf("Rest day", "No run planned today.", "High readiness"))
        today(emptyDay, TodayGlanceWidget.WIDE, listOf("Nothing planned yet"))
        today(WidgetSnapshot(DAY, setUp = false), TodayGlanceWidget.WIDE, listOf("Set up Stride"))
        today(null, TodayGlanceWidget.WIDE, listOf("Open Stride to see today."))
    }

    @Test
    fun demoModeSaysSo() {
        today(sessionDay.copy(demo = true), TodayGlanceWidget.SQUARE, listOf("· Demo"))
        race(sessionDay.copy(demo = true), RaceGlanceWidget.SMALL, listOf("Half marathon · Demo"))
    }

    @Test
    fun theRaceCountsDown() {
        race(sessionDay, RaceGlanceWidget.WIDE, listOf("Half marathon · Sat", "44", "days to go", "Week 7 of 12 · Goal 1:45:00"))
        race(sessionDay, RaceGlanceWidget.FLAT, listOf("44", "days to go"), absent = listOf("Half marathon"))
        race(sessionDay.copy(race = race.copy(daysToGo = 1)), RaceGlanceWidget.SMALL, listOf("day to go"))
    }

    @Test
    fun raceDayAndNoRace() = runGlanceAppWidgetUnitTest(TIMEOUT) {
        setContext(ApplicationProvider.getApplicationContext())
        setAppWidgetSize(RaceGlanceWidget.SMALL)
        provideComposable { RaceWidgetContent(sessionDay.copy(race = race.copy(daysToGo = 0))) }
        onNode(hasTextEqualTo("Race day")).assertExists()
    }

    @Test
    fun aHeldRaceDaySendsNobodyToTheRace() {
        val held = sessionDay.copy(race = race.copy(daysToGo = 0, goalTimeText = null, held = true))
        race(held, RaceGlanceWidget.WIDE, listOf("Half marathon", "No racing today"), absent = listOf("Race day", "Goal"))
    }

    @Test
    fun withoutARaceItAsksForOne() = race(emptyDay, RaceGlanceWidget.SMALL, listOf("No race set"))

    @Test
    fun aSafetyStopKeepsTheCountButNotTheCheer() {
        race(haltedDay, RaceGlanceWidget.WIDE, listOf("44", "Coaching is paused today"), absent = listOf("Goal", "Week"))
        val raceDay = haltedDay.copy(race = haltedDay.race?.copy(daysToGo = 0))
        race(raceDay, RaceGlanceWidget.WIDE, listOf("Coaching is paused today"), absent = listOf("Race day"))
    }

    @Test
    fun tapsOpenTheSessionOnlyWhenThereIsOne() {
        assertEquals("stride://plan/day/$DAY", WidgetLinks.today(sessionDay))
        for (other in listOf(haltedDay, restDay, emptyDay, WidgetSnapshot(DAY, setUp = false), null)) {
            assertEquals("stride://today", WidgetLinks.today(other))
        }
    }
}
