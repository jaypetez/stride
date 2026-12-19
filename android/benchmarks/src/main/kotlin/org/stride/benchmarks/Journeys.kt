package org.stride.benchmarks

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.util.regex.Pattern

/** The release (and `benchmarkRelease`) application id: no `.debug` suffix. */
const val TARGET_PACKAGE = "org.stride.app"

private const val LAUNCH_TIMEOUT_MS = 20_000L
private const val STEP_TIMEOUT_MS = 10_000L
private const val DEMO_TIMEOUT_MS = 60_000L
private const val MAX_SCROLLS = 12
private const val PARQ_QUESTIONS = 7
private const val FEED_FLINGS = 4

/** The Runs segment of the Progress view switch (its test tag, a resource id through testTagsAsResourceId). */
private const val RUNS_SEGMENT = "progress.segment.runs"

private val EDIT_TEXT: BySelector = By.clazz("android.widget.EditText")
private val TODAY_CONTENT: BySelector = By.text("Next workout")
private val ANY_TEXT: Pattern = Pattern.compile(".+", Pattern.DOTALL)

/**
 * The user journeys the Baseline Profile and the Macrobenchmarks share. They mirror
 * the Maestro demo smoke flow (android/maestro/demo-smoke.yaml): the same labels and
 * `testTagsAsResourceId` ids, all offline, in demo mode.
 */
fun MacrobenchmarkScope.onboardIntoDemoIfNeeded() {
    if (device.wait(Until.hasObject(By.text("Welcome to Stride")), LAUNCH_TIMEOUT_MS) != true) return
    device.clickOn(By.text("Get started"))

    device.requireOnScreen(By.text("About you"))
    device.fillField(0, "Benchmark")
    device.fillField(1, "1990")
    // Setting the text opens no keyboard, so there is none to close: Back would return to Welcome.
    device.clickContinue()

    device.requireOnScreen(By.text("Health check"))
    repeat(PARQ_QUESTIONS) { device.scrollToAndClick(By.res("parq_no_$it")) }
    device.clickContinue()

    device.requireOnScreen(By.text("Before you start"))
    device.scrollToAndClick(By.text("I have read and accept this"))
    device.clickContinue()

    device.requireOnScreen(By.text("Try demo"))
    device.clickOn(By.text("Try demo"))
    waitForToday()
}

/** Today has drawn its first real content (the demo data went through the pipeline). */
fun MacrobenchmarkScope.waitForToday() {
    device.wait(Until.hasObject(TODAY_CONTENT), DEMO_TIMEOUT_MS)
}

/**
 * Opens Progress → Runs (NAV-021): the app's activity feed. Today's list scrolls too and is still there while the
 * screens change, so this waits for Runs to be up and Today to be gone before anything looks for a list to scroll.
 */
fun MacrobenchmarkScope.openRuns() {
    device.clickOn(By.desc("Progress tab"))
    device.clickOn(By.res(RUNS_SEGMENT))
    device.requireOnScreen(By.res(RUNS_SEGMENT).selected(true))
    check(device.wait(Until.gone(TODAY_CONTENT), STEP_TIMEOUT_MS) == true) { "Today is still on screen" }
    device.requireOnScreen(By.scrollable(true))
}

/** Flings the activity feed down and back up, the way a user browses their runs. */
fun MacrobenchmarkScope.scrollRuns() {
    val feed = device.requireOnScreen(By.scrollable(true))
    // Keep the gestures off the system navigation bar.
    feed.setGestureMargin(device.displayWidth / 5)
    repeat(FEED_FLINGS) { feed.fling(Direction.DOWN) }
    device.waitForIdle()
    repeat(FEED_FLINGS) { feed.fling(Direction.UP) }
    device.waitForIdle()
}

private fun UiDevice.waitFor(selector: BySelector): UiObject2? = wait(Until.findObject(selector), STEP_TIMEOUT_MS)

private fun UiDevice.requireOnScreen(selector: BySelector): UiObject2 = waitFor(selector)
    ?: error("not on screen: $selector; showing: ${findObjects(By.text(ANY_TEXT)).mapNotNull { it.text }}")

/**
 * Sets the [index]th text field and waits until the screen shows it. Each field's change is applied to the form as
 * last drawn, so setting the next one sooner can undo this one.
 */
private fun UiDevice.fillField(index: Int, value: String) {
    requireOnScreen(EDIT_TEXT)
    findObjects(EDIT_TEXT)[index].text = value
    requireOnScreen(By.copy(EDIT_TEXT).text(value))
    waitForIdle()
}

private fun UiDevice.clickOn(selector: BySelector) {
    requireOnScreen(selector).click()
    waitForIdle()
}

/** Continue sits below the scrolling step; on some steps it is enabled only once the step is answered. */
private fun UiDevice.clickContinue() = clickOn(By.clickable(true).enabled(true).hasDescendant(By.text("Continue")))

private fun UiDevice.scrollToAndClick(selector: BySelector) {
    repeat(MAX_SCROLLS) {
        findObject(selector)?.let {
            it.click()
            waitForIdle()
            return
        }
        findObject(By.scrollable(true))?.scroll(Direction.DOWN, 0.5f) ?: return@repeat
    }
    clickOn(selector)
}
