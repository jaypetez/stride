package org.stride.feature.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.DpSize
import androidx.core.graphics.ColorUtils
import androidx.glance.GlanceTheme
import androidx.glance.appwidget.testing.unit.runGlanceAppWidgetUnitTest
import androidx.glance.color.ColorProviders
import androidx.glance.testing.unit.hasContentDescription
import androidx.glance.testing.unit.hasText
import androidx.glance.testing.unit.hasTextEqualTo
import androidx.test.core.app.ApplicationProvider
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.stride.core.shared.today.NO_RACE_FOR_NOW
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

    /** The snapshot of a race day under a check-in: the race is not offered, and the widget says why in place of its own line. */
    @Test
    fun aHeldRaceIsNotOffered() = today(
        restDay.copy(today = today(TodayWidgetKind.REST, answer = "Today is a rest day. $NO_RACE_FOR_NOW", note = NO_RACE_FOR_NOW)),
        TodayGlanceWidget.WIDE,
        present = listOf("Rest day", NO_RACE_FOR_NOW),
        absent = listOf("No run planned today")
    )

    /** A check-in after today's run: a record of it, and nothing to run. */
    @Test
    fun aHeldDayAlreadyRunSaysSo() = today(
        restDay.copy(today = today(TodayWidgetKind.DONE, answer = "Already run today: Tempo run.", note = "Tempo run.")),
        TodayGlanceWidget.WIDE,
        present = listOf("Already run today", "Tempo run."),
        absent = listOf("Rest day", "Nothing more to run today")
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

    /** RVP-018: off by default, and the brand's colours before Android 12 or without a snapshot. */
    @Test
    fun theWallpapersColoursAreAskedForAndNeedAndroid12() {
        val asked = sessionDay.copy(dynamicColor = true)
        assertTrue(usesWallpaperColors(asked, sdk = 31))
        assertFalse(usesWallpaperColors(asked, sdk = 30))
        assertFalse(usesWallpaperColors(sessionDay, sdk = 36))
        assertFalse(usesWallpaperColors(null, sdk = 36))
        today(asked, TodayGlanceWidget.WIDE, present = listOf("2 × 10 min T w/2 min jg", "High readiness"))
    }

    /** The readiness word, the session and the label stay readable on the wallpaper's card, light and dark. */
    @Test
    fun theWallpapersColoursAreReadable() {
        for (theme in listOf("+notnight", "+night")) {
            RuntimeEnvironment.setQualifiers(theme)
            val context = ApplicationProvider.getApplicationContext<Context>()
            var colors: ColorProviders? = null
            runGlanceAppWidgetUnitTest(TIMEOUT) {
                setContext(context)
                provideComposable { colors = GlanceTheme.colors }
                awaitIdle()
            }
            val shown = assertNotNull(colors)
            val card = shown.widgetBackground.getColor(context).toArgb()
            for ((name, text) in mapOf(
                "onSurface" to shown.onSurface,
                "onSurfaceVariant" to shown.onSurfaceVariant,
                "primary" to shown.primary
            )) {
                val contrast = ColorUtils.calculateContrast(text.getColor(context).toArgb(), card)
                assertTrue(contrast >= 4.5, "$theme $name: $contrast")
            }
        }
    }
}
