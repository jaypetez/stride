package org.stride.app

import android.content.Context
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideDispatchers
import org.stride.core.common.StrideLog
import org.stride.core.data.local.LocalDataCleaner
import org.stride.core.ui.watch.WORKOUT_CACHE_DIR
import org.stride.feature.fitness.WEEK_IMAGE_DIR
import org.stride.feature.plan.ICS_CACHE_DIR
import org.stride.feature.race.PACE_BAND_DIR

/** "Delete all data" also deletes the files Stride wrote to share: the calendar, watch workouts, week pictures and pace bands. */
class SharedFilesCleaner @Inject constructor(
    @ApplicationContext private val context: Context,
    @Dispatcher(StrideDispatchers.IO) private val io: CoroutineDispatcher
) : LocalDataCleaner {
    override suspend fun clean() = withContext(io) {
        for (name in FOLDERS) {
            if (!File(context.cacheDir, name).deleteRecursively()) StrideLog.w("SharedFiles", "$name was not fully deleted")
        }
    }

    companion object {
        /** Every folder a FileProvider of the app shares, and nothing else in the cache dir. */
        val FOLDERS: Set<String> = setOf(ICS_CACHE_DIR, WORKOUT_CACHE_DIR, WEEK_IMAGE_DIR, PACE_BAND_DIR)
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class SharedFilesModule {
    @Binds
    @IntoSet
    abstract fun sharedFilesCleaner(impl: SharedFilesCleaner): LocalDataCleaner
}
