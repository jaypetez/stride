package org.stride.core.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import java.io.File
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.local.RoomDataEraser
import org.stride.core.data.sync.MorningReportNotifier
import org.stride.core.data.sync.MorningReportScheduling
import org.stride.core.data.sync.SyncProgress
import org.stride.core.data.sync.SyncScheduler
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.StoredTables
import org.stride.core.database.StrideDatabase
import org.stride.core.datastore.DemoLockedException
import org.stride.core.datastore.SecretCipher
import org.stride.core.datastore.SecretStore
import org.stride.core.shared.morning.MorningReport

/** Both deletes over every table of the database, one row in each, so a new table cannot be forgotten in either. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DataEraserTablesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun everyTableIsEitherSyncedOrTyped() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val listed = StoredTables.SYNCED + StoredTables.TYPED + StoredTables.PLAN_PROGRESS
        assertEquals(listed.sorted(), listed.distinct().sorted(), "no table is listed twice")
        assertEquals(env.db.tables().sorted(), listed.sorted(), "add a new table to StoredTables")
    }

    @Test
    fun clearingSyncedDataKeepsWhatTheUserTyped() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.db.fillEveryTable()

        eraser(env, env.holder).clearSyncedData()

        StoredTables.SYNCED.forEach { assertEquals(0, env.db.rows(it), "$it is synced") }
        StoredTables.TYPED.forEach { assertEquals(1, env.db.rows(it), "$it was typed by the user") }
        assertEquals(1, env.db.rows(StoredTables.PLAN_PROGRESS), "a session the user marked keeps its mark")
        assertEquals(1, env.db.rows(StoredTables.PLAN_PROGRESS, "activity_id IS NULL AND actual_distance_m IS NULL"))
        // The same run synced again finds how it felt: the row is still keyed by its id.
        assertEquals(1, env.db.rows("run_feel", "activity_id = 1"))
    }

    @Test
    fun clearingSyncedDataDropsMatchedSessions() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.db.fillEveryTable()
        env.db.openHelper.writableDatabase.execSQL("UPDATE plan_progress SET overridden = 0")

        eraser(env, env.holder).clearSyncedData()

        assertEquals(0, env.db.rows(StoredTables.PLAN_PROGRESS))
    }

    /** A demo locks both deletes: neither the demo's rows nor the real ones underneath are touched. */
    @Test
    fun nothingIsDeletedFromEitherDatabaseInDemoMode() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val open = { demo: Boolean ->
            Room.databaseBuilder(env.context, StrideDatabase::class.java, File(tmp.root, "demo-$demo.db").path)
                .allowMainThreadQueries()
                .build()
        }
        val holder = DatabaseHolder(open)
        holder.db.fillEveryTable()
        holder.switchTo(true)
        holder.db.fillEveryTable()

        val eraser = eraser(env, holder)
        assertFailsWith<DemoLockedException> { eraser.clearSyncedData() }
        assertFailsWith<DemoLockedException> { eraser.wipeEverything() }

        assertTrue(holder.isDemo)
        holder.db.tables().forEach { assertEquals(1, holder.db.rows(it), "demo $it is untouched") }
        holder.switchTo(false)
        holder.db.tables().forEach { assertEquals(1, holder.db.rows(it), "real $it is untouched") }

        // Out of the demo it deletes again.
        eraser.clearSyncedData()
        StoredTables.SYNCED.forEach { assertEquals(0, holder.db.rows(it), it) }
        StoredTables.TYPED.forEach { assertEquals(1, holder.db.rows(it), it) }
        holder.db.close()
    }

    @Test
    fun wipingEmptiesEveryTable() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.db.fillEveryTable()

        eraser(env, env.holder).wipeEverything()

        env.db.tables().forEach { assertEquals(0, env.db.rows(it), it) }
    }

    private fun TestScope.eraser(env: TestEnv, holder: DatabaseHolder): RoomDataEraser {
        val cipher = object : SecretCipher {
            override fun encrypt(plaintext: String, associatedData: String) = plaintext

            override fun decrypt(ciphertext: String, associatedData: String) = ciphertext
        }
        return RoomDataEraser(
            env.context,
            holder,
            env.prefs,
            SecretStore(PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "tables.preferences_pb") }, cipher),
            NoSync,
            FakeHealthScheduling(),
            NoMorningJob,
            NoMorningNotification,
            env.plans,
            env.lock,
            UnconfinedTestDispatcher(testScheduler)
        )
    }

    private object NoSync : SyncScheduler {
        override val progress: StateFlow<SyncProgress> = MutableStateFlow(SyncProgress.Idle)

        override fun schedulePeriodic() = Unit

        override fun syncNow() = Unit

        override fun cancelAll() = Unit
    }

    private object NoMorningJob : MorningReportScheduling {
        override fun schedule(minuteOfDay: Int) = Unit

        override fun ensureScheduled(minuteOfDay: Int) = Unit

        override fun scheduleNext(at: Instant, windowStart: Instant) = Unit

        override fun cancel() = Unit
    }

    private object NoMorningNotification : MorningReportNotifier {
        override fun canNotify() = true

        override fun notify(report: MorningReport) = Unit

        override fun cancel() = Unit
    }
}

/** The app's tables, without SQLite's, Android's and Room's own. */
private fun StrideDatabase.tables(): List<String> = buildList {
    openHelper.writableDatabase.query("SELECT name FROM sqlite_master WHERE type = 'table'").use { c ->
        while (c.moveToNext()) add(c.getString(0))
    }
}.filterNot { it.startsWith("sqlite_") || it == "android_metadata" || it == "room_master_table" }

private fun StrideDatabase.rows(table: String, where: String = "1"): Int =
    openHelper.writableDatabase.query("SELECT COUNT(*) FROM `$table` WHERE $where").use { c ->
        c.moveToFirst()
        c.getInt(0)
    }

/** One row in every table with 1 in every column, so rows that belong to an activity belong to activity 1. */
private fun StrideDatabase.fillEveryTable() {
    val db = openHelper.writableDatabase
    for (table in tables().sortedByDescending { it == "activity" }) {
        val columns = buildList {
            db.query("PRAGMA table_info(`$table`)").use { c -> while (c.moveToNext()) add(c.getString(1) to c.getString(2)) }
        }
        val names = columns.joinToString { "`${it.first}`" }
        db.execSQL("INSERT INTO `$table` ($names) VALUES (${columns.joinToString { if (it.second == "BLOB") "x'00'" else "1" }})")
    }
}
