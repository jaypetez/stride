package org.stride.core.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.time.Instant
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.common.StrideClock
import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.data.plan.CheckInHolds
import org.stride.core.data.plan.InMemoryCheckInStore
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.StrideDatabase
import org.stride.core.science.coach.IllnessKind

/**
 * When "I tapped this by mistake" ends, to the millisecond. Everything here is in memory and no query is made, so nothing
 * runs beside virtual time: after a Room query a test can go on from Room's own thread, while the scheduler moves ahead.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CheckInHoldsTest {
    /** The phone's clock, moving with virtual time from [start]. */
    private class VirtualClock(private val scope: TestScope, private val start: Instant) : StrideClock {
        override fun now(): Instant = start.plusMillis(scope.currentTime)

        override fun zone(): ZoneId = ZoneId.of("UTC")
    }

    private fun TestScope.holds(start: String): CheckInHolds {
        val holder = DatabaseHolder(
            factory = { Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), StrideDatabase::class.java).build() }
        )
        return CheckInHolds(InMemoryCheckInStore(), VirtualClock(this, Instant.parse(start)), holder)
    }

    /** What a screen opened now hears, with the time since the test began. */
    private fun TestScope.follow(holds: CheckInHolds): List<Pair<Long, CheckInHoldState>> {
        val heard = mutableListOf<Pair<Long, CheckInHoldState>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { holds.state.collect { heard += currentTime to it } }
        return heard
    }

    @Test
    fun theWayBackEndsOnceTenMinutesAfterTheAnswer() = runTest {
        val holds = holds("2026-11-01T07:00:00Z")
        holds.answer(IllnessKind.CARDIAC)
        val heard = follow(holds)
        delay(HOUR)
        assertEquals(listOf(0L to true, TEN_MINUTES to false), heard.map { (at, state) -> at to state.canTakeBack })
        assertTrue(heard.all { it.second.stopped })
    }

    @Test
    fun aScreenOpenedLaterHearsOfTheSameEnd() = runTest {
        val holds = holds("2026-11-01T07:00:00Z")
        holds.answer(IllnessKind.CARDIAC)
        delay(240_000)
        val heard = follow(holds)
        delay(HOUR)
        assertEquals(listOf(240_000L to true, TEN_MINUTES to false), heard.map { (at, state) -> at to state.canTakeBack })
    }

    @Test
    fun midnightDoesNotStartTheTenMinutesAgain() = runTest {
        val holds = holds("2026-11-01T23:55:00Z")
        holds.answer(IllnessKind.CARDIAC)
        val heard = follow(holds)
        delay(HOUR)
        assertEquals(TEN_MINUTES, heard.first { !it.second.canTakeBack }.first)
        assertTrue(heard.all { (at, state) -> state.canTakeBack == at < TEN_MINUTES })
    }

    private companion object {
        const val TEN_MINUTES = 600_000L
        const val HOUR = 3_600_000L
    }
}
