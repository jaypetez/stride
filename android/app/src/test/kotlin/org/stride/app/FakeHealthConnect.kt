package org.stride.app

import org.stride.core.data.healthconnect.HealthConnectAccess
import org.stride.core.data.healthconnect.HealthConnectController

/** Counts the times the app was opened (INTEG-015). */
class FakeHealthConnect : HealthConnectController {
    var opened = 0

    override suspend fun access() = HealthConnectAccess()

    override suspend fun turnOn() = Unit

    override suspend fun turnOff() = Unit

    override suspend fun onAppOpened() {
        opened++
    }
}
