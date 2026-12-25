package org.stride.feature.coach

import javax.inject.Inject
import org.stride.core.data.demo.DemoRows
import org.stride.core.data.demo.DemoTarget
import org.stride.core.data.plan.CheckInStore
import org.stride.core.data.plan.KeptCheckIn
import org.stride.core.data.plan.KeptPain

/**
 * Each demo and scenario starts with its own empty chat and no check-in: a stop raised in one says nothing about the
 * next. Both live outside the demo database, in the demo's own places; the runner's own are never touched. A scenario
 * that starts ill checks in after this.
 */
class ChatDemoReset @Inject constructor(private val chat: ChatStore, private val checkIns: CheckInStore) : DemoRows {
    override suspend fun load(target: DemoTarget) {
        checkIns.write(KeptCheckIn.None, demo = true)
        checkIns.writePain(KeptPain.None, demo = true)
        chat.startDemo()
    }
}
