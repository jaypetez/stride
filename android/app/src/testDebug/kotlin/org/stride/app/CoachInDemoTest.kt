package org.stride.app

import android.content.Intent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.core.net.toUri
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.data.demo.DemoMode
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.AthleteProfile
import org.stride.core.testing.ScreenshotDefaults
import org.stride.feature.debug.DemoScenario
import org.stride.feature.debug.DemoSwitch

/**
 * The coach is open in every demo, on the real app graph: no opt-in and no key, suggested questions, and answers marked as
 * the demo's own. That a stored key is never used in a demo is tested in feature:coach.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE, application = HiltTestApplication::class)
class CoachInDemoTest {
    private val hilt = HiltAndroidRule(this)
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(hilt).around(compose)

    @Inject lateinit var demoMode: DemoMode

    @Inject lateinit var scenarios: DemoSwitch

    @Inject lateinit var prefs: UserPreferences

    private val suggestion = SemanticsMatcher("is a suggested question") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("coach.suggestion.") == true
    }

    private fun waitFor(matcher: SemanticsMatcher) =
        compose.waitUntil(60_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }

    private fun theCoachAnswersFromTheDemo() {
        val link = Intent(Intent.ACTION_VIEW, "stride://coach".toUri())
            .setClass(ApplicationProvider.getApplicationContext(), MainActivity::class.java)
        ActivityScenario.launch<MainActivity>(link).use {
            waitFor(suggestion)
            compose.onNodeWithTag("coach.turnOn").assertDoesNotExist()
            compose.onAllNodes(suggestion).onFirst().performClick()
            waitFor(hasTestTag("coach.answer.demo"))
            waitFor(hasText("Demo answer"))
        }
    }

    @Test
    fun afterTryDemo() {
        hilt.inject()
        runBlocking {
            prefs.completeOnboarding(AthleteProfile(name = "Demo", birthYear = 1990), parqFlagged = false)
            // The explanations were on before the demo: they must not open in place of the chat.
            prefs.setCoachEnabled(true)
            demoMode.enter()
        }
        theCoachAnswersFromTheDemo()
    }

    @Test
    fun inAScenario() {
        hilt.inject()
        runBlocking { scenarios.enter(DemoScenario.LOADED).join() }
        theCoachAnswersFromTheDemo()
    }
}
