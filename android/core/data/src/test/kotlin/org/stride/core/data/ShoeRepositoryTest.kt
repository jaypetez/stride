package org.stride.core.data

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.toKotlinLocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.repository.OwnedShoe
import org.stride.core.data.repository.ShoeEntry
import org.stride.core.data.repository.ShoeRepository
import org.stride.core.data.sync.SyncOutcome
import org.stride.core.database.toEntity
import org.stride.core.model.Activity
import org.stride.core.model.DataSource
import org.stride.core.model.SportType
import org.stride.core.shared.demo.DemoDataGenerator

/** The runner's shoes and the distance on each (RVP-082). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ShoeRepositoryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private class Env(val env: TestEnv, val shoes: ShoeRepository) {
        suspend fun run(id: Long, daysAgo: Long, km: Double, sport: SportType = SportType.RUN) {
            val start = env.clock.now().epochSecond - daysAgo * DAY_SEC
            val run = Activity(
                id = id, name = "Run $id", sport = sport, startEpochSec = start, timeZone = "UTC",
                durationSec = 2_400.0, movingTimeSec = 2_400.0, distanceM = km * 1000, elevationGainM = 20.0, avgHr = 140.0, maxHr = 155.0,
                avgSpeedMps = 2.9, maxSpeedMps = 3.4, avgCadenceSpm = 166.0, calories = 480.0, source = DataSource.GARMIN
            )
            env.db.activityDao().upsert(listOf(run.toEntity(env.clock.zone())))
        }

        /** Adds a shoe and gives its id. */
        suspend fun add(name: String, startKm: Double = 0.0, isDefault: Boolean = false): String {
            assertTrue(shoes.save(ShoeEntry(name = name, startKm = startKm, isDefault = isDefault)))
            return shoe(name).mileage.id
        }

        suspend fun shoe(name: String): OwnedShoe = shoes.shoes.first().single { it.mileage.name == name }

        suspend fun km(name: String): Double = shoe(name).mileage.distanceKm

        fun pass(seconds: Long) {
            env.clock.instant = env.clock.instant.plusSeconds(seconds)
        }

        fun daysPass(days: Long) {
            env.clock.instant = env.clock.instant.plusSeconds(days * DAY_SEC)
        }
    }

    private fun test(block: suspend Env.() -> Unit) = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        Env(env, ShoeRepository(env.holder, env.clock, dispatcher)).block()
    }

    @Test
    fun runsCountForTheDefaultShoeFromTheDayItBecameThat() = test {
        run(1, daysAgo = 3, km = 10.0)
        run(2, daysAgo = 0, km = 8.0)
        add("A", startKm = 100.0, isDefault = true)
        assertEquals(108.0, km("A"), "the run before that is not in it")
        assertNull(shoes.observeRun(1).first()!!.shoe)

        shoes.pick(1, shoe("A").mileage.id)
        assertEquals(118.0, km("A"))
        shoes.clearPick(1)
        assertEquals(108.0, km("A"))
    }

    @Test
    fun aNewDefaultLeavesOlderRunsWhereTheyWere() = test {
        val a = add("A", isDefault = true)
        run(1, daysAgo = 0, km = 10.0)
        daysPass(2)
        val b = add("B", isDefault = true)
        assertTrue(shoe("B").mileage.primary && !shoe("A").mileage.primary)
        daysPass(1)
        run(2, daysAgo = 0, km = 6.0)
        assertEquals(10.0 to 6.0, km("A") to km("B"))
        assertEquals(a, shoes.observeRun(1).first()!!.shoe!!.mileage.id)
        assertEquals(b, shoes.observeRun(2).first()!!.shoe!!.mileage.id)

        // Turned off again: from here on runs are in no shoe.
        daysPass(1)
        shoes.save(ShoeEntry(id = b, name = "B", isDefault = false))
        daysPass(1)
        run(3, daysAgo = 0, km = 5.0)
        assertNull(shoes.observeRun(3).first()!!.shoe)
        assertEquals(10.0 to 6.0, km("A") to km("B"))
    }

    @Test
    fun aDeletedRunLeavesTheTotalAndAReSyncedOneKeepsItsShoe() = test {
        add("A", isDefault = true)
        val b = add("B")
        run(1, daysAgo = 0, km = 10.0)
        run(2, daysAgo = 0, km = 7.0)
        shoes.pick(2, b)
        assertEquals(10.0 to 7.0, km("A") to km("B"))

        // The same run comes again with another distance.
        run(2, daysAgo = 0, km = 7.4)
        assertEquals(10.0 to 7.4, km("A") to km("B"))

        env.db.activityDao().delete(1)
        assertEquals(0.0 to 7.4, km("A") to km("B"))
    }

    /** The whole way: a full download over runs that already have a shoe. */
    @Test
    fun aGarminSyncKeepsThePick() = test {
        val season = DemoDataGenerator.generate(env.clock.today().toKotlinLocalDate())
        val history = season.activities.takeLast(3).map { it.activity }
        assertTrue(env.syncer(FakeGarminClient(history, season.wellness)).sync() is SyncOutcome.Success)
        val b = add("B")
        val id = history.last().id
        shoes.pick(id, b)
        val before = km("B")
        assertTrue(before > 0)
        assertTrue(env.syncer(FakeGarminClient(history, season.wellness)).sync() is SyncOutcome.Success)
        assertEquals(b, shoes.observeRun(id).first()!!.shoe?.mileage?.id)
        assertEquals(before, km("B"))
    }

    @Test
    fun aDeletedShoesRunsGoToNoOtherShoeAndUndoBringsThemBack() = test {
        add("A", isDefault = true)
        run(1, daysAgo = 0, km = 10.0)
        daysPass(1)
        val b = add("B", isDefault = true)
        daysPass(1)
        run(2, daysAgo = 0, km = 6.0)
        run(3, daysAgo = 2, km = 4.0)
        shoes.pick(3, b)
        assertEquals(10.0 to 10.0, km("A") to km("B"))

        val undo = assertNotNull(shoes.delete(b))
        assertEquals("B", undo.name)
        assertEquals(listOf("A"), shoes.shoes.first().map { it.mileage.name })
        assertEquals(10.0, km("A"))
        assertNull(shoes.observeRun(2).first()!!.shoe)

        // One of its runs gets another shoe before the undo: that newer answer stays.
        shoes.pick(3, shoe("A").mileage.id)
        shoes.undo(undo)
        assertEquals(14.0 to 6.0, km("A") to km("B"))
        assertTrue(shoe("B").mileage.primary)
    }

    @Test
    fun twoDeletedShoesBothComeBackWithTheirRuns() = test {
        val a = add("A", isDefault = true)
        run(1, daysAgo = 0, km = 10.0)
        daysPass(1)
        val b = add("B", isDefault = true)
        daysPass(1)
        run(2, daysAgo = 0, km = 6.0)
        val undoA = assertNotNull(shoes.delete(a))
        pass(5)
        val undoB = assertNotNull(shoes.delete(b))
        pass(5)
        shoes.undo(undoA)
        assertEquals(10.0, km("A"))
        assertNull(shoes.observeRun(2).first()!!.shoe, "B is still deleted")
        shoes.undo(undoB)
        assertEquals(10.0 to 6.0, km("A") to km("B"))
        assertTrue(shoe("B").mileage.primary && !shoe("A").mileage.primary)
        daysPass(1)
        run(3, daysAgo = 0, km = 3.0)
        assertEquals(9.0, km("B"), "it is the default again")
    }

    @Test
    fun theDefaultShoeComesBackWithItsRunsWhenAnotherIsTheDefaultNow() = test {
        val a = add("A", isDefault = true)
        run(1, daysAgo = 0, km = 10.0)
        daysPass(1)
        val undo = assertNotNull(shoes.delete(a))
        pass(5)
        val c = add("C", isDefault = true)
        pass(60)
        run(2, daysAgo = 0, km = 4.0)
        shoes.undo(undo)
        assertEquals(10.0 to 4.0, km("A") to km("C"))
        assertTrue(shoe("C").mileage.primary && !shoe("A").mileage.primary, "the newer choice stays")

        // The other way round: C goes too, and only its own time comes back.
        val undoC = assertNotNull(shoes.delete(c))
        pass(5)
        shoes.undo(undoC)
        assertEquals(10.0 to 4.0, km("A") to km("C"))
        assertTrue(shoe("C").mileage.primary)
    }

    @Test
    fun theNextDefaultDoesNotTakeTheRunsOfADeletedOne() = test {
        val a = add("A", isDefault = true)
        daysPass(1)
        run(1, daysAgo = 0, km = 10.0)
        pass(3600)
        shoes.delete(a)
        pass(60)
        add("B", isDefault = true)
        assertEquals(0.0, km("B"), "this morning's run was in A")
        pass(60)
        run(2, daysAgo = 0, km = 5.0)
        assertEquals(5.0, km("B"))
    }

    /** Retired, then deleted: the older undo no longer brings it back. */
    @Test
    fun undoingRetireDoesNotBringBackAShoeDeletedSince() = test {
        val a = add("A", isDefault = true)
        run(1, daysAgo = 0, km = 10.0)
        pass(60)
        val retired = assertNotNull(shoes.retire(a))
        pass(5)
        val deleted = assertNotNull(shoes.delete(a))
        shoes.undo(retired)
        assertTrue(shoes.shoes.first().isEmpty())
        shoes.undo(deleted)
        assertTrue(shoe("A").mileage.retired)
        assertEquals(10.0, km("A"))
    }

    @Test
    fun aRetiredShoeKeepsItsRunsAndIsNoLongerTheDefault() = test {
        val a = add("A", isDefault = true)
        run(1, daysAgo = 0, km = 10.0)
        daysPass(1)
        val undo = assertNotNull(shoes.retire(a))
        assertNull(shoes.retire(a), "it already is")
        daysPass(1)
        run(2, daysAgo = 0, km = 5.0)
        assertTrue(shoe("A").mileage.retired && !shoe("A").mileage.primary)
        assertEquals(10.0, km("A"))
        assertTrue(shoes.observeRun(2).first()!!.options.isEmpty(), "a retired shoe is not offered")
        assertEquals(listOf(a), shoes.observeRun(1).first()!!.options.map { it.mileage.id }, "except where it was worn")

        shoes.undo(undo)
        assertTrue(shoe("A").mileage.primary && !shoe("A").mileage.retired)
        assertEquals(15.0, km("A"))

        shoes.retire(a)
        shoes.useAgain(a)
        assertFalse(shoe("A").mileage.retired || shoe("A").mileage.primary)
    }

    @Test
    fun valuesThatMakeNoSenseAreRefusedAndARideHasNoShoe() = test {
        val good = ShoeEntry(name = "A")
        val bad = listOf(
            good.copy(name = "  "),
            good.copy(startKm = -1.0),
            good.copy(startKm = Double.NaN),
            good.copy(limitKm = 0.0),
            good.copy(limitKm = 9_000.0)
        )
        for (entry in bad) assertFalse(shoes.save(entry), "$entry")
        run(1, daysAgo = 0, km = 30.0, sport = SportType.OTHER)
        run(2, daysAgo = 0, km = 5.0, sport = SportType.WALK)
        assertNull(shoes.observeRun(2).first(), "there are no shoes yet")
        add("A", isDefault = true)
        assertNull(shoes.observeRun(1).first())
        assertNull(shoes.observeRun(2).first()!!.shoe, "a walk has to be picked")
    }

    private companion object {
        const val DAY_SEC = 86_400L
    }
}
