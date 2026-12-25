package org.stride.feature.coach

import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.model.CheckInSymptom

/** The app's illness check-in (PLAN-064), as the chat uses it. Faked in tests. */
interface CoachCheckIn {
    /** The kept check-in stopped training. */
    val haltedToday: Flow<Boolean>

    /** The last answer was given a moment ago, so [takeBack] can undo it. */
    val canTakeBack: Flow<Boolean>

    /** Runs the check-in, as the Today screen does, and returns why today changed (empty without a plan). */
    suspend fun report(symptom: CheckInSymptom): List<String>

    /** "That was a mistake": only right after the answer. Later a stop ends on Today, once a clinician has cleared the runner. */
    suspend fun takeBack()
}

class PlanCoachCheckIn @Inject constructor(private val adaptation: PlanAdaptation) : CoachCheckIn {
    override val haltedToday: Flow<Boolean> = adaptation.hold.map { it.stopped }

    override val canTakeBack: Flow<Boolean> = adaptation.hold.map { it.canTakeBack }

    override suspend fun report(symptom: CheckInSymptom): List<String> = adaptation.checkIn(symptom)?.reasons.orEmpty()

    override suspend fun takeBack() {
        adaptation.takeBackCheckIn()
    }
}
