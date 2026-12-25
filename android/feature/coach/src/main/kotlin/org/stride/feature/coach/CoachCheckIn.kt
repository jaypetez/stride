package org.stride.feature.coach

import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind

/** The app's illness check-in (PLAN-064), as the chat uses it. Faked in tests. */
interface CoachCheckIn {
    /** The hold in force: while it is anything but [IllnessKind.NONE] the coach offers no training and no plan change. */
    val hold: Flow<IllnessKind>

    /** [hold], read now. */
    suspend fun current(): IllnessKind

    /** Runs the check-in, as the Today screen does, and returns why today changed (empty without a plan). */
    suspend fun report(symptom: CheckInSymptom): List<String>
}

class PlanCoachCheckIn @Inject constructor(private val adaptation: PlanAdaptation) : CoachCheckIn {
    override val hold: Flow<IllnessKind> = adaptation.hold()

    override suspend fun current(): IllnessKind = adaptation.illnessToday()

    override suspend fun report(symptom: CheckInSymptom): List<String> = adaptation.checkIn(symptom)?.reasons.orEmpty()
}

/**
 * [PlanAdaptation.illnessToday], read again at every check-in, plan change and new day. How long a check-in holds is
 * the check-in store's to decide, not the coach's.
 */
internal fun PlanAdaptation.hold(): Flow<IllnessKind> = merge(state.map { }, answered.map { }).map { illnessToday() }.distinctUntilChanged()
