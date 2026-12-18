package org.stride.feature.fitness

import androidx.compose.runtime.Composable
import java.time.LocalDate
import kotlin.math.sin
import org.stride.core.designsystem.component.ThemePreviews
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.model.LoadMethod
import org.stride.core.shared.metrics.MetricInput
import org.stride.core.shared.metrics.metricTiles

/** Hand-written sample loads for IDE previews, run through the real engine (screenshot tests use the demo pipeline). */
internal object FitnessSamples {
    private const val TODAY = "2026-11-01"
    private val start = LocalDate.parse(TODAY).minusDays(90)
    private val input = MetricInput(
        dailyLoads = (0 until 91).filter { it % 7 != 3 }.map { d ->
            DailyLoad(
                date = start.plusDays(d.toLong()).toString(),
                tss = 50 + 25 * sin(d / 3.5),
                durationSec = 3_000.0,
                distanceM = 9_000.0,
                method = LoadMethod.RTSS
            )
        }
    )
    val state = ProgressHubUiState(isLoading = false, groups = groupTiles(metricTiles(input, TODAY).tiles))
}

@ThemePreviews
@Composable
private fun ProgressHubPreview() {
    StrideTheme { ProgressHubScreen(state = FitnessSamples.state, onOpenMetric = {}) }
}
