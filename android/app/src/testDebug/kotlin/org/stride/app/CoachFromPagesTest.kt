package org.stride.app

import android.content.Intent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.core.net.toUri
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.data.plan.PlanRepository
import org.stride.core.database.DatabaseHolder
import org.stride.core.science.model.WorkoutType
import org.stride.core.testing.ScreenshotDefaults
import org.stride.feature.debug.DemoScenario
import org.stride.feature.debug.DemoSwitch

/**
 * The coach action of each main page, tapped on the real app graph (RVP-060): the chat opens, and the question about what
 * the page shows is suggested, so it knows where it was opened from.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE, application = HiltTestApplication::class)
class CoachFromPagesTest {
    private val hilt = HiltAndroidRule(this)
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(hilt).around(compose)

    @Inject lateinit var scenarios: DemoSwitch

    @Inject lateinit var holder: DatabaseHolder

    @Inject lateinit var plans: PlanRepository

    private val suggestion = SemanticsMatcher("is a suggested question") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("coach.suggestion.") == true
    }

    private fun waitFor(tag: String) = waitFor(hasTestTag(tag))

    private fun waitFor(matcher: SemanticsMatcher) =
        compose.waitUntil(60_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }

    /** A day with a session to run, so the test does not depend on the weekday. */
    private suspend fun sessionDay(): String = plans.current()!!.plan.weeks.flatMap { it.days }
        .filter { day -> day.sessions.any { it.type != WorkoutType.REST } }
        .mapNotNull { it.date }
        .first { LocalDate.parse(it) >= LocalDate.now() }

    /** Opens [link], brings [action] on screen with [show], taps it, and expects the chat to suggest [question] (null: any). */
    private fun theCoachOpensFrom(link: suspend () -> String, action: String, question: String?, show: () -> Unit = {}) {
        hilt.inject()
        val uri = runBlocking {
            scenarios.enter(DemoScenario.LOADED).join()
            link().toUri()
        }
        val intent = Intent(Intent.ACTION_VIEW, uri).setClass(ApplicationProvider.getApplicationContext(), MainActivity::class.java)
        ActivityScenario.launch<MainActivity>(intent).use {
            show()
            waitFor(action)
            compose.onNodeWithTag(action).performClick()
            if (question != null) waitFor("coach.suggestion.$question") else waitFor(suggestion)
        }
    }

    @Test
    fun today() = theCoachOpensFrom({ "stride://today" }, action = "today.coach", question = null)

    @Test
    fun plan() = theCoachOpensFrom({ "stride://plan" }, action = "plan.coach", question = "week")

    @Test
    fun session() = theCoachOpensFrom({ "stride://plan/day/${sessionDay()}" }, action = "session.coach", question = "this_session") {
        // The page is there before its session is: until then it has one item, and nothing to scroll to.
        waitFor("session.hero")
        compose.onNodeWithTag("session.page").performScrollToNode(hasTestTag("session.coach"))
    }

    @Test
    fun run() = theCoachOpensFrom(
        { "stride://progress/runs/${holder.db.activityDao().allChronological().last().id}" },
        action = "run.coach",
        question = "this_run"
    )

    @Test
    fun metric() = theCoachOpensFrom({ "stride://progress/metric/form" }, action = "metric.coach", question = "this_metric") {
        waitFor("metric.coach")
        compose.onNodeWithTag("metric.coach").performScrollTo()
    }
}
