package org.stride.core.data.testing

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import org.stride.core.data.plan.CheckInStore
import org.stride.core.data.plan.KeptCheckIn
import org.stride.core.data.plan.KeptPain
import org.stride.core.data.plan.SavedAnswers
import org.stride.core.data.plan.UnsavedAnswers
import org.stride.core.shared.fuel.PainDays
import org.stride.core.shared.today.SickDays

/** [store] on a disk that fails for the next [failures] answers that count only once they are saved. */
class FlakyCheckInStore(private val store: CheckInStore) : CheckInStore by store {
    var failures = 0

    /** While set, nothing reaches the disk: an answer that adds a hold counts in memory only, as with the saved file. */
    var full = false

    /** What was on the disk when it filled up; null while everything is on it. */
    private val onDisk = MutableStateFlow<SavedAnswers?>(null)

    override suspend fun saved(demo: Boolean): SavedAnswers = onDisk.value ?: store.saved(demo)

    override fun unsavedAnswers(demo: Boolean): Flow<UnsavedAnswers> =
        combine(onDisk, store.kept(demo), store.keptPain(demo)) { disk, checkIn, pain ->
            UnsavedAnswers(checkIn = disk != null && disk.checkIn != checkIn, pain = disk != null && disk.pain != pain)
        }.distinctUntilChanged()

    private suspend fun hold(demo: Boolean, onlyIfSaved: Boolean, write: suspend () -> Unit) {
        if (full) {
            val before = saved(demo)
            if (!onlyIfSaved) {
                write()
                onDisk.value = before
            }
            throw IOException("full")
        }
        write()
        onDisk.value = null
    }

    /** While set, every write waits for it. */
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun write(kept: KeptCheckIn, demo: Boolean, cleared: Boolean, sick: List<SickDays>, onlyIfSaved: Boolean) {
        gate?.await()
        if (onlyIfSaved && failures > 0) {
            failures--
            throw IOException("disk")
        }
        hold(demo, onlyIfSaved) { store.write(kept, demo, cleared, sick, onlyIfSaved) }
    }

    override suspend fun writePain(kept: KeptPain, demo: Boolean, days: List<PainDays>, onlyIfSaved: Boolean) {
        if (onlyIfSaved && failures > 0) {
            failures--
            throw IOException("disk")
        }
        hold(demo, onlyIfSaved) { store.writePain(kept, demo, days, onlyIfSaved) }
    }
}
