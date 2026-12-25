package org.stride.core.data.demo

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import org.stride.core.database.DatabaseHolder
import org.stride.core.datastore.DemoLock
import org.stride.core.datastore.UserPreferences

/** A demo is on when its database is open, or when the setting says so (at startup, before the database is). */
@Singleton
class DemoGuard @Inject constructor(private val holder: DatabaseHolder, private val prefs: UserPreferences) : DemoLock {
    private val refused = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val refusals: Flow<Unit> = refused

    override suspend fun allowsDeleting(): Boolean {
        val demo = holder.isDemo || prefs.current().demoMode
        if (demo) refused.tryEmit(Unit)
        return !demo
    }
}
