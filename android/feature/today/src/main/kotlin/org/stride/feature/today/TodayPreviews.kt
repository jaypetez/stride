package org.stride.feature.today

import androidx.compose.runtime.Composable
import org.stride.core.designsystem.component.ThemePreviews
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.shared.today.TodayAnswer
import org.stride.core.shared.today.TodayAnswerKind

// The screenshot tests show Today over the real demo pipeline; these are quick looks at the heroes without data.

@ThemePreviews
@Composable
private fun RestPreview() {
    StrideTheme { TodayHero(TodayAnswer(TodayAnswerKind.REST, "2026-11-01"), hasPlan = true, actions = TodayHeroActions()) }
}

@ThemePreviews
@Composable
private fun HaltedPreview() {
    val stop = TodayAnswer(TodayAnswerKind.HALTED, "2026-11-01", messages = listOf("Stop exercising and seek medical advice."))
    StrideTheme { TodayHero(stop, hasPlan = true, actions = TodayHeroActions()) }
}

@ThemePreviews
@Composable
private fun TodayEmptyPreview() {
    StrideTheme { TodayScreen(state = TodayUiState(isLoading = false)) }
}
