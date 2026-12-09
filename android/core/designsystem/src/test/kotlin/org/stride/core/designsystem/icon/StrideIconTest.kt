package org.stride.core.designsystem.icon

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Every generated Phosphor drawable is reachable through [StrideIcon], and vice versa (PLAN-041). */
@RunWith(AndroidJUnit4::class)
class StrideIconTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun enumCoversEveryGeneratedPhosphorDrawable() {
        val generated = File("src/main/res/drawable")
            .listFiles { f -> f.name.startsWith("ph_") && f.name.endsWith(".xml") }
            .orEmpty()
            .map { it.nameWithoutExtension }
            .sorted()
        val exposed = StrideIcon.entries.map { context.resources.getResourceEntryName(it.res) }.sorted()
        assertEquals(generated, exposed)
    }

    @Test
    fun exposesTheRacePlanningIcons() {
        val names = StrideIcon.entries.map { context.resources.getResourceEntryName(it.res) }
        RACE_PLANNING.forEach { icon -> assertTrue(icon, icon in names) }
    }

    private companion object {
        val RACE_PLANNING = listOf(
            "ph_flag_checkered",
            "ph_flag_pennant",
            "ph_road_horizon",
            "ph_chart_line_up",
            "ph_steps",
            "ph_gauge",
            "ph_target",
            "ph_repeat",
            "ph_pulse",
            "ph_ruler",
            "ph_bed",
            "ph_hourglass_medium",
            "ph_watch",
            "ph_wave_sine"
        )
    }
}
