package org.stride.feature.widget

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import com.github.takahirom.roborazzi.captureRoboImage
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.testing.ScreenshotDefaults

/** The widgets as a launcher draws them (RemoteViews), light and dark, from small to large. */
@OptIn(ExperimentalGlanceRemoteViewsApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class WidgetScreenshotTest(private val theme: String) {
    companion object {
        @JvmStatic
        @Parameters(name = "{0}")
        fun themes() = listOf("light", "dark")

        private const val CELL_GAP = 16
    }

    private class Shot(val size: DpSize, val content: @Composable () -> Unit)

    private fun today(snapshot: WidgetSnapshot, size: DpSize) = Shot(size) { TodayWidgetContent(snapshot) }

    private fun race(snapshot: WidgetSnapshot, size: DpSize) = Shot(size) { RaceWidgetContent(snapshot) }

    private fun Context.px(dp: Float) = (dp * resources.displayMetrics.density).toInt()

    private fun capture(name: String, shots: List<Shot>) = runTest {
        RuntimeEnvironment.setQualifiers(if (theme == "dark") "+night" else "+notnight")
        val activity = Robolectric.buildActivity(Activity::class.java)
            .apply { get().setTheme(android.R.style.Theme_DeviceDefault_NoActionBar) }
            .setup()
            .get()
        val wall = FrameLayout(activity).apply {
            setBackgroundColor(
                if (theme ==
                    "dark"
                ) {
                    Color.rgb(40, 44, 52)
                } else {
                    Color.rgb(196, 204, 214)
                }
            )
        }
        var top = activity.px(CELL_GAP.toFloat())
        val views = shots.map { shot ->
            val remote = GlanceRemoteViews().compose(activity, shot.size, content = shot.content).remoteViews
            val view = remote.apply(activity, wall)
            val width = activity.px(shot.size.width.value)
            val height = activity.px(shot.size.height.value)
            wall.addView(
                view,
                FrameLayout.LayoutParams(width, height).apply {
                    topMargin = top
                    leftMargin = activity.px(CELL_GAP.toFloat())
                }
            )
            top += height + activity.px(CELL_GAP.toFloat())
            view
        }
        activity.setContentView(wall, FrameLayout.LayoutParams(activity.px(272f), top))
        wall.measure(
            View.MeasureSpec.makeMeasureSpec(activity.px(272f), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(top, View.MeasureSpec.EXACTLY)
        )
        wall.layout(0, 0, wall.measuredWidth, wall.measuredHeight)
        for (view in views) assertTrue(view.hasText(), "$name: a widget drew no text")
        wall.captureRoboImage("src/test/screenshots/${name}_$theme.png")
    }

    private fun View.hasText(): Boolean = when (this) {
        is TextView -> text.isNotBlank()
        is android.view.ViewGroup -> (0 until childCount).any { getChildAt(it).hasText() }
        else -> false
    }

    @Test
    fun todaySession() = capture(
        "widget_today_session",
        listOf(
            today(sessionDay, TodayGlanceWidget.SMALL),
            today(sessionDay, TodayGlanceWidget.SQUARE),
            today(sessionDay, TodayGlanceWidget.WIDE),
            today(sessionDay, TodayGlanceWidget.LARGE),
            today(sessionDay, TodayGlanceWidget.HUGE)
        )
    )

    @Test
    fun todayOtherDays() = capture(
        "widget_today_states",
        listOf(haltedDay, restDay, emptyDay, WidgetSnapshot(DAY, setUp = false)).map { today(it, TodayGlanceWidget.WIDE) } +
            listOf(haltedDay, emptyDay).map { today(it, TodayGlanceWidget.SMALL) }
    )

    /** RVP-018: with "Dynamic colour" on, the card and its text take the wallpaper's colours. */
    @Test
    fun wallpaperColours() = capture(
        "widget_dynamic",
        listOf(
            today(sessionDay.copy(dynamicColor = true), TodayGlanceWidget.LARGE),
            today(restDay.copy(dynamicColor = true), TodayGlanceWidget.WIDE),
            race(sessionDay.copy(dynamicColor = true), RaceGlanceWidget.WIDE)
        )
    )

    @Test
    fun raceCountdown() = capture(
        "widget_race",
        listOf(
            race(sessionDay, RaceGlanceWidget.FLAT),
            race(sessionDay, RaceGlanceWidget.SMALL),
            race(sessionDay, RaceGlanceWidget.SQUARE),
            race(sessionDay, RaceGlanceWidget.WIDE),
            race(haltedDay, RaceGlanceWidget.WIDE),
            race(sessionDay.copy(race = race.copy(daysToGo = 0)), RaceGlanceWidget.SMALL),
            race(emptyDay, RaceGlanceWidget.SMALL)
        )
    )
}
