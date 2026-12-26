package org.stride.core.data.clock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.shareIn
import org.stride.core.common.ApplicationScope
import org.stride.core.common.StrideClock
import org.stride.core.common.SystemStrideClock

/** The phone's clock. It lives here and not in core:common, which knows no Android: what changes it is a broadcast. */
@Module
@InstallIn(SingletonComponent::class)
object ClockModule {
    @Provides
    @Singleton
    fun clock(@ApplicationContext context: Context, @ApplicationScope scope: CoroutineScope): StrideClock =
        SystemStrideClock(sharedClockChanges(context, scope))
}

private const val KEEP_LISTENING_MS = 5_000L

/**
 * [clockChanges] for everyone who reads the clock, over one receiver: registered while anyone listens, and gone shortly
 * after the last one stops. A new reader gets the last signal again, so a change while it was subscribing is not missed.
 */
internal fun sharedClockChanges(context: Context, scope: CoroutineScope): SharedFlow<Unit> =
    clockChanges(context).conflate().shareIn(scope, SharingStarted.WhileSubscribed(KEEP_LISTENING_MS), replay = 1)

/** A signal each time the user or the network sets the phone's date, time or time zone, and one once it listens. */
private fun clockChanges(context: Context): Flow<Unit> = callbackFlow {
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            trySend(Unit)
        }
    }
    val filter = IntentFilter().apply {
        addAction(Intent.ACTION_TIMEZONE_CHANGED)
        addAction(Intent.ACTION_TIME_CHANGED)
        addAction(Intent.ACTION_DATE_CHANGED)
    }
    ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    // Whatever changed before the receiver was there.
    trySend(Unit)
    awaitClose { context.unregisterReceiver(receiver) }
}
