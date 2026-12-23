package org.stride.core.strava

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import okhttp3.OkHttpClient
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideDispatchers

/** Provides the Strava client on the app's one OkHttpClient (core:garmin), which has no logging interceptor. */
@Module
@InstallIn(SingletonComponent::class)
object StravaModule {
    @Provides
    @Singleton
    fun stravaClient(
        http: OkHttpClient,
        @Dispatcher(StrideDispatchers.IO) io: CoroutineDispatcher
    ): StravaClient = OkHttpStravaClient(http, io)
}
