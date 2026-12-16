package org.stride.benchmarks

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until

/** The release (and `benchmarkRelease`) application id: no `.debug` suffix. */
const val TARGET_PACKAGE = "org.stride.app"

private const val LAUNCH_TIMEOUT_MS = 20_000L
private const val STEP_TIMEOUT_MS = 10_000L
private const val DEMO_TIMEOUT_MS = 60_000L
private const val MAX_SCROLLS = 12
private const val PARQ_QUESTIONS = 7
private const val FEED_FLINGS = 4

/**
 * The user journeys the Baseline Profile and the Macrobenchmarks share. They mirror
 * the Maestro demo smoke flow (android/maestro/demo-smoke.yaml): the same labels and
 * `testTagsAsResourceId` ids, all offline, in demo mode.
 */
fun MacrobenchmarkScope.onboardIntoDemoIfNeeded() {
    if (device.wait(Until.hasObject(By.text("Welcome to Stride")), LAUNCH_TIMEOUT_MS) != true) return
    device.clickOn(By.text("Get started"))

    device.waitFor(By.text("About you"))
    val fields = device.findObjects(By.clazz("android.widget.EditText"))
    fields.getOrNull(0)?.text = "Benchmark"
    fields.getOrNull(1)?.text = "1990"
    // Setting the text opens no keyboard, so there is none to close: Back would return to Welcome.
    device.scrollToAndClick(By.text("Continue"))

    device.waitFor(By.text("Health check"))
    repeat(PARQ_QUESTIONS) { device.scrollToAndClick(By.res("parq_no_$it")) }
    device.scrollToAndClick(By.text("Continue"))

    device.waitFor(By.text("Before you start"))
    device.scrollToAndClick(By.text("I have read and accept this"))
    device.scrollToAndClick(By.text("Continue"))

    device.waitFor(By.text("Try demo"))
    device.clickOn(By.text("Try demo"))
    waitForToday()
}

/** Today has drawn its first real content (the demo data went through the pipeline). */
fun MacrobenchmarkScope.waitForToday() {
    device.wait(Until.hasObject(By.text("Next workout")), DEMO_TIMEOUT_MS)
}

/** Opens the Runs tab: the app's activity feed. */
fun MacrobenchmarkScope.openRuns() {
    device.clickOn(By.desc("Runs tab"))
    device.wait(Until.hasObject(By.scrollable(true)), STEP_TIMEOUT_MS)
}

/** Flings the activity feed down and back up, the way a user browses their runs. */
fun MacrobenchmarkScope.scrollRuns() {
    val feed = device.findObject(By.scrollable(true)) ?: return
    // Keep the gestures off the system navigation bar.
    feed.setGestureMargin(device.displayWidth / 5)
    repeat(FEED_FLINGS) { feed.fling(Direction.DOWN) }
    device.waitForIdle()
    repeat(FEED_FLINGS) { feed.fling(Direction.UP) }
    device.waitForIdle()
}

private fun UiDevice.waitFor(selector: BySelector): UiObject2? = wait(Until.findObject(selector), STEP_TIMEOUT_MS)

private fun UiDevice.clickOn(selector: BySelector) {
    val target = waitFor(selector) ?: error("not on screen: $selector")
    target.click()
    waitForIdle()
}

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
