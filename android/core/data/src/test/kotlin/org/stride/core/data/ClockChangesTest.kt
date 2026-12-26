package org.stride.core.data

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import kotlin.test.assertEquals
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.stride.core.data.clock.sharedClockChanges

/** #1187: the phone's own signal that its clock was changed. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ClockChangesTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val zoneChanged = Intent(Intent.ACTION_TIMEZONE_CHANGED)

    private fun receivers() = shadowOf(app).registeredReceivers.count { it.intentFilter.hasAction(zoneChanged.action) }

    private fun TestScope.say(action: String) {
        app.sendBroadcast(Intent(action))
        shadowOf(app.mainLooper).idle()
        testScheduler.runCurrent()
    }

    @Test
    fun everyReaderSharesOneReceiverThatGoesWithTheLastOfThem() = runTest(UnconfinedTestDispatcher()) {
        val before = receivers()
        val changes = sharedClockChanges(app, backgroundScope)
        assertEquals(before, receivers(), "nobody listens yet")

        val heard = IntArray(2)
        val readers = heard.indices.map { i -> launch { changes.collect { heard[i]++ } } }
        testScheduler.runCurrent()
        assertEquals(before + 1, receivers())
        for (action in listOf(Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_DATE_CHANGED)) {
            heard.fill(0)
            say(action)
            assertEquals(listOf(1, 1), heard.toList(), action)
        }

        readers[0].cancelAndJoin()
        advanceTimeBy(60_000)
        assertEquals(before + 1, receivers(), "one still listens")
        readers[1].cancelAndJoin()
        advanceTimeBy(60_000)
        assertEquals(before, receivers())

        // And again for the next one.
        val next = launch { changes.collect {} }
        testScheduler.runCurrent()
        assertEquals(before + 1, receivers())
        next.cancelAndJoin()
        backgroundScope.cancel()
        testScheduler.runCurrent()
        assertEquals(before, receivers())
    }
}
