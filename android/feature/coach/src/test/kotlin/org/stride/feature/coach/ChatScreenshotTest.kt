package org.stride.feature.coach

import androidx.compose.runtime.Composable
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.coach.IllnessKind
import org.stride.core.shared.coach.CHAT_DAILY_QUESTIONS
import org.stride.core.shared.coach.ChatScreening
import org.stride.core.shared.coach.CoachQuestion
import org.stride.core.shared.coach.PlanProposal
import org.stride.core.shared.coach.PlanProposalKind
import org.stride.core.shared.today.SignSource
import org.stride.core.shared.today.signQuestion
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.testing.ScreenshotVariant
import org.stride.core.testing.captureScreenshot
import org.stride.core.ui.UiText

/** The chat's screens (RVP): opt-in, conversation, safety, errors and settings. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class ChatScreenshotTest {
    private val suggestions = listOf(CoachQuestion.LONG_RUN, CoachQuestion.TODAY, CoachQuestion.WEEK, CoachQuestion.RACE_GOAL)
    private val on = ChatUiState(loading = false, enabled = true, hasKey = true, suggestions = suggestions)
    private val answer = ChatTurn(
        id = 1,
        day = CHAT_TODAY,
        question = "Can I move my long run?",
        answer = "Yes, moving it works if you keep an easy day on either side.\nYour form is -8.7, so there is no rush to do it early.",
        kind = ReplyKind.COACH,
        removed = 1,
        facts = listOf(FITNESS),
        proposal = PlanProposal(PlanProposalKind.MOVE_SESSION, "2026-11-08", "2026-11-09")
    )
    private val demoAnswer = ChatTurn(
        id = 1,
        day = CHAT_TODAY,
        question = "How is my fitness?",
        answer = "Your fitness is 52.4, your fatigue 61 and your form -8.7.\nYou ran 32.4 km this week and 28.1 km last week.\n" +
            "Form is fitness minus fatigue. A little below zero is normal while you build.",
        kind = ReplyKind.DEMO,
        facts = listOf(FITNESS)
    )
    private val halted = on.copy(
        hold = ChatHold.STOPPED,
        turns = listOf(
            ChatTurn(
                id = 1,
                day = CHAT_TODAY,
                question = "I had chest pain on my run",
                answer = "Stop exercising and seek advice from a medical professional before continuing.\n" +
                    "Your question was not sent to anyone.",
                kind = ReplyKind.SAFETY
            )
        )
    )

    @Test fun optIn() = chat("optin", ChatUiState(loading = false))

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h2000dp-xxhdpi")
    fun optInFull() = chat("optin_full", ChatUiState(loading = false, setup = ChatSetup(accepted = true)))

    /** With the way to decline, and the conversation from when it was on. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h2000dp-xxhdpi")
    fun optInAgain() = chat(
        "optin_again",
        ChatUiState(loading = false, hasKey = true, askAgain = true, offDeletesKey = true, turns = listOf(answer))
    )

    @Test fun empty() = chat("empty", on)

    @Test fun demo() = chat("demo", on.copy(demo = true, enabled = false, turns = listOf(demoAnswer)))

    @Test fun demoDark() = chat("demo", on.copy(demo = true, turns = listOf(demoAnswer)), dark = true)

    @Test fun proposal() = chat("proposal", on.copy(turns = listOf(answer)))

    @Test fun proposalLargeText() = chat("proposal", on.copy(turns = listOf(answer)), variant = ScreenshotVariant.FONT_200)

    @Test fun proposalRtl() = chat("proposal", on.copy(turns = listOf(answer)), variant = ScreenshotVariant.RTL)

    @Test fun haltedToday() = chat("halted", halted)

    @Test fun haltedJustNow() = chat("halted_now", halted.copy(canTakeBack = true))

    private val asking = halted.copy(signQuestion = signQuestion("My father had chest pain", SignSource.MESSAGE))

    @Test fun signAsked() = chat("sign", asking)

    @Test fun signAskedLargeText() = chat("sign", asking, variant = ScreenshotVariant.FONT_200)

    @Test fun signNotSaved() = chat("sign_not_saved", asking.copy(signFailed = true))

    @Test fun unreadable() = chat("unreadable", on.copy(hold = ChatHold.UNREADABLE))

    private val rest = on.copy(
        hold = ChatHold.REST,
        checkIn = checkedIn(IllnessKind.SYSTEMIC).hold,
        canTakeBack = true,
        suggestions = listOf(CoachQuestion.TAKE_IT_EASY, CoachQuestion.TODAY, CoachQuestion.WEEK, CoachQuestion.FITNESS),
        turns = listOf(demoAnswer.copy(kind = ReplyKind.COACH, hold = ChatHold.REST))
    )

    @Test fun rest() = chat("rest", rest)

    @Test fun restDark() = chat("rest", rest, dark = true)

    @Test fun restLargeText() = chat("rest", rest, variant = ScreenshotVariant.FONT_200)

    @Test
    fun easy() = chat(
        "easy",
        rest.copy(
            hold = ChatHold.EASY,
            checkIn = checkedIn(IllnessKind.ABOVE_NECK).hold,
            canTakeBack = false,
            turns = listOf(answer, demoAnswer.copy(id = 2, kind = ReplyKind.COACH, hold = ChatHold.EASY))
        )
    )

    @Test
    fun streaming() = chat("streaming", on.copy(pending = ChatPending("How is my fitness?", text = "Your fitness is 52.4.")))

    @Test
    fun rateLimited() = chat(
        "rate_limited",
        on.copy(pending = ChatPending("How is my fitness?", error = UiText.plural(R.plurals.chat_error_wait, 20, 20)))
    )

    @Test
    fun offline() = chat("offline", on.copy(pending = ChatPending("How is my fitness?", error = CoachLlmError.Network.message)))

    @Test
    fun timeout() = chat("timeout", on.copy(pending = ChatPending("How is my fitness?", error = CoachLlmError.Timeout.message)))

    @Test
    fun limit() = chat(
        "limit",
        on.copy(
            askedToday = CHAT_DAILY_QUESTIONS,
            turns = listOf(demoAnswer.copy(kind = ReplyKind.COACH)),
            input = "Can I move my long run?"
        )
    )

    @Test
    fun outdated() = chat("outdated", on.copy(turns = listOf(answer.copy(proposal = null)), outdated = setOf(1)))

    private val referral = on.copy(
        turns = listOf(
            ChatTurn(
                id = 1,
                day = CHAT_TODAY,
                question = "How do I lose weight for the race?",
                answer = ChatAnswers(ApplicationProvider.getApplicationContext()).referral(ChatScreening.DIET),
                kind = ReplyKind.REFERRAL
            )
        )
    )

    @Test fun referral() = chat("referral", referral)

    @Test fun referralDark() = chat("referral", referral, dark = true)

    @Test fun referralLargeText() = chat("referral", referral, variant = ScreenshotVariant.FONT_200)

    @Test
    fun settings() = snap("settings", dark = false, variant = ScreenshotVariant.DEFAULT) {
        ChatSettingsScreen(
            state = on.copy(offDeletesKey = true, turns = listOf(answer), spentNanoUsd = 18_400_000, questions = 9, askedToday = 3),
            onEvent = {},
            onBack = {},
            onOpenExplain = {}
        )
    }

    private fun chat(name: String, state: ChatUiState, dark: Boolean = false, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT) =
        snap(name, dark, variant) {
            ChatScreen(state = state, onEvent = {}, onBack = {}, onOpenSettings = {}, onOpenExplain = {})
        }

    private fun snap(name: String, dark: Boolean, variant: ScreenshotVariant, content: @Composable () -> Unit) = captureScreenshot(
        "src/test/screenshots/chat_$name${variant.suffix}_${if (dark) "dark" else "light"}.png",
        variant = variant,
        accessibilityChecks = !dark
    ) {
        StrideTheme(darkTheme = dark, content = content)
    }
}
