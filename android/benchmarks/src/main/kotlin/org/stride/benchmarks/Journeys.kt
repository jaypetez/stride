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
private const val FLINGS = 4

private val ANY_TEXT: Pattern = Pattern.compile(".+", Pattern.DOTALL)

/**
 * The control or page with the test tag [id] (docs/design/revamp/TESTTAGS.md). `scripts/android-test-ids.mjs` checks
 * the ids given here and to [tagMatching] against the app's tags, so name them no other way.
 */
private fun tag(id: String): BySelector = By.res(id)

/** As [tag], for an [id] with `.*` or `|` in it, read as a regular expression the way Maestro reads one. */
private fun tagMatching(id: String): BySelector = By.res(Pattern.compile(id))

/**
 * The user journeys the Baseline Profile and the Macrobenchmarks share. They mirror the Maestro flows
 * (android/maestro): the same test tags and no visible text, all offline, in demo mode.
 */
fun MacrobenchmarkScope.onboardIntoDemoIfNeeded() {
    device.requireOnScreen(tagMatching("onboarding.step.welcome|today.ready"), DEMO_TIMEOUT_MS)
    if (!device.hasObject(tag("onboarding.step.welcome"))) return
    device.clickOn(tag("onboarding.next"))

    device.requireOnScreen(tag("onboarding.step.source"))
    device.scrollToAndClick(tag("onboarding.source.demo"))
    device.clickContinue()

    device.requireOnScreen(tag("onboarding.step.profile"))
    device.fillField(tag("profile.name"), "Benchmark")
    device.fillField(tag("profile.birthYear"), "1990")
    // Setting the text opens no keyboard, so there is none to close: Back would return to Welcome.
    device.clickContinue()

    device.requireOnScreen(tag("onboarding.step.parq"))
    repeat(PARQ_QUESTIONS) { device.scrollToAndClick(tag("parq_no_$it")) }
    device.clickContinue()

    device.requireOnScreen(tag("onboarding.step.disclaimer"))
    device.scrollToAndClick(tag("onboarding.accept"))
    device.clickContinue()

    device.requireOnScreen(tag("onboarding.step.goal"))
    device.clickContinue()

    device.clickOn(tag("onboarding.demo"))
    waitForToday()
}

/** Today has drawn its first real content (the demo data went through the pipeline). */
fun MacrobenchmarkScope.waitForToday() {
    device.requireOnScreen(tag("today.ready"), DEMO_TIMEOUT_MS)
}

/** Opens the app on Today, in a demo without a plan: the app's data is deleted first. */
fun MacrobenchmarkScope.openFreshDemo() {
    pressHome()
    device.executeShellCommand("pm clear $TARGET_PACKAGE")
    openToday()
}

/** Opens the app on Today, in the demo. */
fun MacrobenchmarkScope.openToday() {
    pressHome()
    startActivityAndWait()
    onboardIntoDemoIfNeeded()
    waitForToday()
}

/** From Today to Progress → Runs (NAV-021), the activity feed. */
fun MacrobenchmarkScope.openRuns() {
    device.clickOn(tag("nav.progress"))
    device.clickOn(tag("progress.segment.runs"))
    device.requireOnScreen(tag("progress.segment.runs").selected(true))
    device.requireOnScreen(tag("progress.runs.row"))
    device.requireTodayGone()
}

/** From Today to the newest run's page. */
fun MacrobenchmarkScope.openRun() {
    openRuns()
    device.clickOn(tag("progress.runs.row"))
    device.requireOnScreen(tag("run.detail"))
    device.requireGone(tag("progress.runs.row"))
}

/** From Today to the plan's open week. The first time, it creates the form's default plan: a 10K race. */
fun MacrobenchmarkScope.openPlanWeek() {
    device.clickOn(tag("nav.plan"))
    device.requireOnScreen(tagMatching("plan.create|plan.hero"), LAUNCH_TIMEOUT_MS)
    if (device.hasObject(tag("plan.create"))) device.clickOn(tag("plan.create"))
    device.requireOnScreen(tag("plan.hero"), DEMO_TIMEOUT_MS)
    device.requireTodayGone()
}

/** From Today to the page of a planned session. */
fun MacrobenchmarkScope.openSession() {
    openPlanWeek()
    device.scrollToAndClick(tagMatching("plan.session.*pending"))
    device.requireOnScreen(tag("session.page"))
    device.requireGone(tag("plan.hero"))
}

/** From Today to the page of the plan's race. */
fun MacrobenchmarkScope.openRace() {
    openPlanWeek()
    device.clickOn(tag("plan.hero"))
    device.requireOnScreen(tag("race.hero"))
    device.requireGone(tag("plan.hero"))
}

/** Flings the open page down and back up, the way a user looks through it. */
fun MacrobenchmarkScope.scrollPage() {
    val page = device.requirePage()
    // Keep the gestures off the system navigation bar.
    page.setGestureMargin(device.displayWidth / 5)
    repeat(FLINGS) { page.fling(Direction.DOWN) }
    device.waitForIdle()
    repeat(FLINGS) { page.fling(Direction.UP) }
    device.waitForIdle()
}

private fun UiDevice.requireOnScreen(selector: BySelector, timeoutMs: Long = STEP_TIMEOUT_MS): UiObject2 =
    wait(Until.findObject(selector), timeoutMs)
        ?: error("not on screen: $selector; showing: ${findObjects(By.text(ANY_TEXT)).mapNotNull { it.text }}")

private fun UiDevice.requireGone(selector: BySelector) =
    check(wait(Until.gone(selector), STEP_TIMEOUT_MS) == true) { "still on screen: $selector" }

/**
 * Today scrolls too, and it is still there while the screens change: only once it is gone is the scrolling page the one
 * that was opened.
 */
private fun UiDevice.requireTodayGone() = requireGone(tag("today.ready"))

/** The page that scrolls: the largest of the scrolling things, as a row of chips can scroll too. */
private fun UiDevice.requirePage(): UiObject2 {
    requireOnScreen(By.scrollable(true))
    return findObjects(By.scrollable(true)).maxBy { it.visibleBounds.width() * it.visibleBounds.height() }
}

/**
 * Sets the text field [field] and waits until the screen shows it. Each field's change is applied to the form as last
 * drawn, so setting the next one sooner can undo this one.
 */
private fun UiDevice.fillField(field: BySelector, value: String) {
    requireOnScreen(field).text = value
    requireOnScreen(By.copy(field).text(value))
    waitForIdle()
}

private fun UiDevice.clickOn(selector: BySelector) {
    requireOnScreen(selector).click()
    waitForIdle()
}

/** Continue sits below the scrolling step; on some steps it is enabled only once the step is answered. */
private fun UiDevice.clickContinue() = clickOn(tag("onboarding.next").enabled(true))

private fun UiDevice.scrollToAndClick(selector: BySelector) {
    repeat(MAX_SCROLLS) {
        findObject(selector)?.let {
            it.click()
            waitForIdle()
            return
        }
        if (!hasObject(By.scrollable(true))) return@repeat
        requirePage().scroll(Direction.DOWN, 0.5f)
    }
    clickOn(selector)
}
