package org.stride.feature.today

import java.io.File
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.data.today.TodaySnapshot
import org.stride.core.science.coach.QUALITY_TYPES
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.wellness.LoadDay
import org.stride.core.science.wellness.ReadinessV2Input
import org.stride.core.science.wellness.RecoveryDay
import org.stride.core.shared.readiness.ReadinessScreenModel
import org.stride.core.shared.readiness.readinessScreen
import org.stride.core.shared.today.TodayAnswerKind
import org.stride.core.shared.today.TodayData
import org.stride.core.shared.today.todayAnswer

/** Today once its session is worked out. */
internal suspend fun DemoDataFixture.settled(): TodaySnapshot = today.observe().first { it.answer.kind != TodayAnswerKind.WAITING }

/** This state with its answer worked out again from [change]d data, as the repository does. */
internal fun TodayUiState.answerWith(change: (TodayData) -> TodayData): TodayUiState {
    val content = checkNotNull(content)
    val data = change(checkNotNull(lastData))
    return copy(content = content.copy(answer = todayAnswer(data, null, null, imperial = false), hasPlan = data.hasPlan))
}

/** The data the last [todayState] was built from. */
private var lastData: TodayData? = null

internal fun isQuality(sessions: List<WorkoutSuggestion>) = sessions.any { it.type in QUALITY_TYPES }

/**
 * The real Today over the demo season, after [prepare] put it in the state wanted. The minutes in which an answer can be
 * taken back pass at once on the test clock, so that offer is off here; [justAnswered] turns it on.
 */
internal fun todayState(dir: File, prepare: suspend DemoDataFixture.() -> Unit = { loadDemo() }): TodayUiState {
    lateinit var state: TodayUiState
    runTest {
        val fx = DemoDataFixture(this, dir)
        fx.prepare()
        val now = fx.settled()
        lastData = now.data
        val strength = fx.strength.observeToday().first()
        val hold = now.hold.copy(canTakeBack = false)
        state = TodayUiState(isLoading = false, content = todayContent(now, strength), demoMode = true, hold = hold)
    }
    return state
}

/** The minutes after a check-in. */
internal fun TodayUiState.justAnswered() = copy(hold = hold.copy(canTakeBack = true))

/** Strength is on, and today is the first day of the plan's next two weeks with a session. */
internal suspend fun DemoDataFixture.openStrengthDay() {
    openPlanDay { it.isNotEmpty() }
    strength.updatePreferences { it.copy(sessionsPerWeek = 2, minutes = 20) }
    repeat(DAYS) {
        settled()
        if (strength.observeToday().first() != null) return
        clock.instant = clock.instant.plus(1, ChronoUnit.DAYS)
    }
    error("no strength session in $DAYS days")
}

/** Forty normal mornings on the readiness screen, the last one [daysAgo]: the watch has not synced since. */
internal fun readinessWithNewest(daysAgo: Long): ReadinessScreenModel {
    val day = LocalDate.parse("2026-12-10")
    val input = ReadinessV2Input(
        asOf = day.toString(),
        days = (daysAgo..40L).map { RecoveryDay(day.minusDays(it).toString(), restingHr = 48.0, hrvMs = 60.0, sleepHours = 7.5) },
        loads = (1L..60L).map { LoadDay(day.minusDays(it).toString(), 50.0) }
    )
    return readinessScreen(input)
}

private const val DAYS = 14

/** The smallest phone Today is drawn for. */
internal const val SMALL_PHONE = "en-rGB-w360dp-h640dp-xhdpi"
