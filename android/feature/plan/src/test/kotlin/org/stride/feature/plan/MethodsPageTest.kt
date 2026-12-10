package org.stride.feature.plan

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.plan.DanielsPlanParams
import org.stride.core.science.plan.buildDanielsPlan
import org.stride.core.testing.ScreenshotDefaults

/** PLAN-066: "why this pace?" opens the bundled methods page, offline, at the web's anchors. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class MethodsPageTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val doc by lazy { loadMethodsPage(context) }

    /** The heading each anchor must open at. */
    private val headings = mapOf(
        MethodsAnchor.PACES to "Training paces",
        MethodsAnchor.VDOT to "VDOT: your current fitness number",
        MethodsAnchor.CAPS to "Session caps and load guardrails",
        MethodsAnchor.SEASON to "Season: phases, weekly distance and workouts"
    )

    @Test
    fun theBundledPageIsTheRepositoryPage() {
        val repo = File("../../../docs/science/daniels.md").readText()
        val bundled = context.assets.open(METHODS_ASSET).bufferedReader().use { it.readText() }
        assertEquals(repo, bundled, "docs/science/daniels.md is bundled verbatim")
    }

    @Test
    fun everyAnchorOpensAtItsSection() {
        for (anchor in MethodsAnchor.entries) {
            val block = doc.blocks[doc.indexOf(anchor.id)]
            assertEquals(MdBlock.Heading(2, headings.getValue(anchor)), block, anchor.ref)
        }
        assertEquals(0, doc.indexOf("no-such-anchor"))
        assertEquals(0, doc.indexOf(null))
    }

    @Test
    fun thePageParsesIntoParagraphsListsAndTables() {
        assertTrue(doc.blocks.any { it is MdBlock.Table && it.header.first() == "Pace" }, "the VDOT 50 worked example")
        assertTrue(doc.blocks.any { it is MdBlock.ListItem && it.depth == 1 }, "nested list items")
        assertTrue(doc.blocks.filterIsInstance<MdBlock.Paragraph>().none { "<a id" in it.text })
    }

    @Test
    fun inlineMarkupAndLinksResolve() {
        val spans = inlineSpans("**Bold** then [`danielsPaces`](../../packages/core/src/science/daniels.ts) and [this](#caps), *italic*.")
        assertEquals(InlineSpan("Bold", bold = true), spans[0])
        assertEquals(
            InlineSpan("danielsPaces", code = true, href = "${METHODS_REPO_BLOB}packages/core/src/science/daniels.ts"),
            spans[2]
        )
        assertEquals(InlineSpan("this", href = "#caps"), spans[4])
        assertEquals(InlineSpan("italic", italic = true), spans[6])
        assertEquals("https://doi.org/x", resolveHref("https://doi.org/x"))
        assertEquals("${METHODS_REPO_BLOB}docs/README.md#science", resolveHref("../README.md#science"))
    }

    @Test
    fun theMethodsScreenOpensAtTheAnchor() {
        compose.enableAccessibilityChecks()
        compose.setContent { StrideTheme { MethodsScreen(doc = doc, anchor = "caps", onBack = {}) } }
        compose.onNodeWithText("Session caps and load guardrails").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("How Stride sets your paces, caps and taper").fetchSemanticsNodes().size)
    }

    @Test
    fun whyLinksOnThePlanOpenTheirAnchors() {
        val plan = buildDanielsPlan(
            DanielsPlanParams(
                goal = RaceGoal(distance = RaceDistance.HALF, date = "2027-01-31", goalTimeSec = 6_300.0),
                vdot = 45.0,
                recentWeeklyKm = 40.0,
                weeks = 12,
                startDate = "2026-11-09",
                asOf = "2026-11-05T07:00:00Z",
                planId = "why"
            )
        ).plan
        val state = PlanUiState(
            isLoading = false,
            today = "2026-12-10",
            plan = plan,
            form = PlanForm(raceDate = LocalDate.parse("2027-01-31")),
            earliestRaceDate = LocalDate.parse("2026-11-09")
        )
        val opened = mutableListOf<MethodsAnchor>()
        compose.setContent { StrideTheme { PlanScreen(state = state, actions = PlanActions(onWhy = { opened += it })) } }
        val list = compose.onNode(hasScrollAction())
        list.performScrollToNode(hasText("How the season is built"))
        compose.onNodeWithText("How the season is built").performClick()
        list.performScrollToNode(hasText("How the caps work"))
        compose.onNodeWithText("How the caps work").performClick()
        list.performScrollToNode(hasText("Where does my VDOT come from?"))
        compose.onNodeWithText("Where does my VDOT come from?").performClick()
        compose.onAllNodesWithText("Why this pace?").onFirst().performClick()
        assertEquals(listOf(MethodsAnchor.SEASON, MethodsAnchor.CAPS, MethodsAnchor.VDOT, MethodsAnchor.PACES), opened)
        assertIs<MethodsAnchor>(MethodsAnchor.of("paces"))
    }
}
