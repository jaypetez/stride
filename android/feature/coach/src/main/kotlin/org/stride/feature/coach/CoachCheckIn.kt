package org.stride.feature.coach

import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.database.DatabaseHolder
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind

/** The app's illness check-in (PLAN-064), as the chat uses it. Faked in tests. */
interface CoachCheckIn {
    /** Whether it is the demo's check-in that is read and answered now; a demo has its own. */
    val demo: Boolean

    /** The hold in force: while it is anything but [IllnessKind.NONE] the coach offers no training and no plan change. */
    val hold: Flow<IllnessKind>

    /** [hold], read now. */
    suspend fun current(): IllnessKind

    /** Runs the check-in, as the Today screen does, and returns why today changed (empty without a plan). */
    suspend fun report(symptom: CheckInSymptom): List<String>
}

class PlanCoachCheckIn @Inject constructor(private val adaptation: PlanAdaptation, private val holder: DatabaseHolder) : CoachCheckIn {
    override val demo: Boolean get() = holder.isDemo

    override val hold: Flow<IllnessKind> = adaptation.illness

    override suspend fun current(): IllnessKind = adaptation.illnessToday()

    override suspend fun report(symptom: CheckInSymptom): List<String> = adaptation.checkIn(symptom)?.reasons.orEmpty()
}
