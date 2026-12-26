package org.stride.app

import java.io.File
import java.time.LocalDate
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.app.navigation.DeepLink
import org.stride.app.navigation.NavigationTarget
import org.stride.app.navigation.TopLevelDestination
import org.stride.core.navigation.CoachRoute
import org.stride.core.navigation.RaceRoute
import org.stride.core.navigation.SessionRoute
import org.stride.core.testing.ScreenshotDefaults
import org.w3c.dom.Element

/** The launcher shortcuts open what they say, in the release and the debug app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, ScreenshotDefaults.SDK])
class ShortcutsTest {
    private val main = File("src/main/res/xml/shortcuts.xml")
    private val debug = File("src/debug/res/xml/shortcuts.xml")

    private fun intents(file: File): Map<String, Element> {
        val list = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(file)
            .getElementsByTagName("shortcut")
        return (0 until list.length).map { list.item(it) as Element }
            .associate { it.attr("shortcutId") to it.getElementsByTagName("intent").item(0) as Element }
    }

    private fun Element.attr(name: String) = getAttributeNS("http://schemas.android.com/apk/res/android", name)

    @Test
    fun eachShortcutOpensItsPage() {
        val today = LocalDate.parse("2026-12-24")
        val home = NavigationTarget(TopLevelDestination.Today)
        val plan = NavigationTarget(TopLevelDestination.Plan)
        assertEquals(
            mapOf(
                "session" to plan.copy(path = listOf(SessionRoute("2026-12-24"))),
                "checkin" to home.copy(checkIn = true),
                "coach" to home.copy(path = listOf(CoachRoute())),
                "race" to plan.copy(path = listOf(RaceRoute))
            ),
            intents(main).mapValues { (_, intent) -> DeepLink.target(intent.attr("data"), today) }
        )
        for (intent in intents(main).values) assertEquals("org.stride.app.MainActivity", intent.attr("targetClass"))
    }

    @Test
    fun theDebugCopyDiffersOnlyInItsPackage() {
        fun body(file: File) = file.readText().substringAfter("<shortcuts")
        assertEquals(body(main).replace("\"org.stride.app\"", "\"org.stride.app.debug\""), body(debug))
        assertEquals(setOf("org.stride.app"), intents(main).values.map { it.attr("targetPackage") }.toSet())
    }
}
