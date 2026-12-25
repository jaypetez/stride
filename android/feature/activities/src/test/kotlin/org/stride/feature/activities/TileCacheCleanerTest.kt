package org.stride.feature.activities

import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** "Delete all data" and the map tiles of the runner's routes. MapLibre itself does not load on the JVM. */
class TileCacheCleanerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val file: File get() = File(tmp.root, TILE_CACHE_FILE)
    private val journal: File get() = File(tmp.root, "$TILE_CACHE_FILE-journal")

    @Test
    fun `MapLibre clears its own cache`() = runTest {
        file.writeText("tiles")
        var cleared = 0
        TileCacheCleaner(file) { cleared++ }.clean()
        assertEquals(1, cleared)
        assertTrue(file.exists(), "MapLibre may still have it open")
    }

    @Test
    fun `without a map ever shown MapLibre is not loaded`() = runTest {
        TileCacheCleaner(file) { error("not needed") }.clean()
    }

    @Test
    fun `the file goes when MapLibre fails or never answers`() = runTest {
        for (clear in listOf<suspend () -> Unit>({ error("closed") }, { awaitCancellation() })) {
            file.writeText("tiles")
            journal.writeText("tiles")
            TileCacheCleaner(file, clear).clean()
            assertFalse(file.exists() || journal.exists())
        }
    }
}
