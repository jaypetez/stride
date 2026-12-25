package org.stride.core.datastore

import kotlinx.coroutines.flow.Flow

/**
 * Keeps the runner's own data and keys safe while any demo is on ("Try demo" or a debug scenario). [SecretStore] and
 * core:data's `DataEraser` ask it before they delete anything; screens ask first, so they do not open a confirmation
 * for something that is refused. The shell listens to [refusals] and shows one message with a way out of the demo.
 */
interface DemoLock {
    /** One for every refused deletion. */
    val refusals: Flow<Unit>

    /** Whether own data and keys may be deleted now. False means a demo is on, and the runner is told so. */
    suspend fun allowsDeleting(): Boolean
}

/** Deleting the runner's own data or keys was refused: a demo is on. */
class DemoLockedException : IllegalStateException("not deleted: demo mode is on")

suspend fun DemoLock.requireDeletingAllowed() {
    if (!allowsDeleting()) throw DemoLockedException()
}
