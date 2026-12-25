package org.stride.feature.activities

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.maplibre.compose.map.DefaultMapRuntime
import org.maplibre.compose.offline.offlineStorage
import org.maplibre.compose.util.ExperimentalMaplibreComposeApi
import org.stride.core.common.StrideLog
import org.stride.core.data.local.LocalDataCleaner

/** Where MapLibre keeps the tiles it fetched, in the cache dir. */
internal const val TILE_CACHE_FILE = "maplibre-cache.db"

private val CLEAR_TIMEOUT = 10.seconds

/**
 * "Delete all data" also clears the map tiles kept from the runner's routes: they show where the runs were. MapLibre does
 * it itself ([clearTiles]); when it cannot, its [file] is deleted, so the wipe never stops here.
 */
internal class TileCacheCleaner(private val file: File, private val clearTiles: suspend () -> Unit) : LocalDataCleaner {
    @Suppress("TooGenericExceptionCaught") // whatever MapLibre throws, the rest of the wipe goes on; cancellation is rethrown
    override suspend fun clean() {
        // No map was ever shown: nothing to clear, and no reason to load MapLibre.
        if (!file.exists()) return
        val cleared = try {
            withTimeoutOrNull(CLEAR_TIMEOUT) { clearTiles() } != null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            StrideLog.w("TileCache", "MapLibre did not clear its tiles: ${e::class.simpleName}")
            false
        }
        if (!cleared) file.parentFile?.listFiles { f -> f.name.startsWith(TILE_CACHE_FILE) }?.forEach { it.delete() }
    }
}

/** MapLibre's own way; it also shrinks the file. */
@OptIn(ExperimentalMaplibreComposeApi::class)
private suspend fun clearMapLibreTiles() {
    check(RouteMapTiles.available) { "MapLibre does not load here" }
    withContext(Dispatchers.Main) { DefaultMapRuntime.instance.offlineStorage.clearAmbientCache() }
}

@Module
@InstallIn(SingletonComponent::class)
object TileCacheModule {
    @Provides
    @IntoSet
    fun tileCacheCleaner(@ApplicationContext context: Context): LocalDataCleaner =
        TileCacheCleaner(File(context.cacheDir, TILE_CACHE_FILE), ::clearMapLibreTiles)
}
