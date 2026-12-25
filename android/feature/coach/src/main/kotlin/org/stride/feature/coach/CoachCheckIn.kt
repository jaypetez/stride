package org.stride.feature.coach

import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.model.CheckInSymptom

/** The app's illness check-in (PLAN-064), as the chat uses it. Faked in tests. */
interface CoachCheckIn {
    /** Today's check-in stopped training. */
    val haltedToday: Flow<Boolean>

    /** Runs the check-in, as the Today screen does, and returns why today changed (empty without a plan). */
    suspend fun report(symptom: CheckInSymptom): List<String>
}

class PlanCoachCheckIn @Inject constructor(private val adaptation: PlanAdaptation) : CoachCheckIn {
    override val haltedToday: Flow<Boolean> = adaptation.state.map { it?.today?.halted == true }

    override suspend fun report(symptom: CheckInSymptom): List<String> = adaptation.checkIn(symptom)?.reasons.orEmpty()
}
