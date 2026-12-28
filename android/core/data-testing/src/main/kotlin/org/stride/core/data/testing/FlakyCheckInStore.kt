package org.stride.core.data.testing

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import org.stride.core.data.plan.CheckInStore
import org.stride.core.data.plan.KeptCheckIn
import org.stride.core.data.plan.KeptPain
import org.stride.core.shared.fuel.PainDays
import org.stride.core.shared.today.SickDays

/** [store] on a disk that fails for the next [failures] answers that count only once they are saved. */
class FlakyCheckInStore(private val store: CheckInStore) : CheckInStore by store {
    var failures = 0

    /** While set, every write waits for it. */
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun write(kept: KeptCheckIn, demo: Boolean, cleared: Boolean, sick: List<SickDays>, onlyIfSaved: Boolean) {
        gate?.await()
        if (onlyIfSaved && failures > 0) {
            failures--
            throw IOException("disk")
        }
        store.write(kept, demo, cleared, sick, onlyIfSaved)
    }

    override suspend fun writePain(kept: KeptPain, demo: Boolean, days: List<PainDays>, onlyIfSaved: Boolean) {
        if (onlyIfSaved && failures > 0) {
            failures--
            throw IOException("disk")
        }
        store.writePain(kept, demo, days, onlyIfSaved)
    }
}
