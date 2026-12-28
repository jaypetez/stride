package org.stride.feature.coach

import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.SignQuestion
import org.stride.core.data.plan.WordsStop
import org.stride.core.database.DatabaseHolder
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.shared.today.CheckInPhase

/**
 * The app's illness check-in (PLAN-064), as the chat uses it. Faked in tests. There is no way here to clear a warning
 * sign: the runner confirms on Today that a clinician has cleared them.
 */
interface CoachCheckIn {
    /** Whether it is the demo's check-in that is read and answered now; a demo has its own. */
    val demo: Boolean

    /** What the kept check-in holds back today, and whether [takeBack] is still possible. */
    val hold: Flow<CheckInHoldState>

    /** [hold], read now. */
    suspend fun current(): CheckInHoldState

    /** What pain leaves of today, now, by the kept answer or the saved plan, as Today says it; null without either. */
    val pain: Flow<CheckInPhase?> get() = flowOf(null)

    /** How often the runner has confirmed on Today that a clinician cleared them; null when that cannot be read. */
    suspend fun clearances(): Int? = null

    /** Runs the check-in, as the Today screen does, and returns why today changed (empty without a plan). */
    suspend fun report(symptom: CheckInSymptom): List<String>

    /**
     * A warning sign the runner typed: training stops, with no "that was a mistake". The question it comes with is the only way
     * out but a clinician's clearance; unanswered, the stop stays.
     */
    suspend fun stopForWords(): WordsStop

    /**
     * "No, I have not had it"; the illness [left] in the message then counts as if [report]ed. False, still stopped, when
     * [question] is no longer open. When it cannot be saved this throws: still stopped, and [question] stays open.
     */
    suspend fun denySign(question: SignQuestion, left: IllnessKind): Boolean

    /** "That was a mistake": puts back what the last answer replaced. False, changing nothing, unless it was given moments ago. */
    suspend fun takeBack(): Boolean
}

class PlanCoachCheckIn @Inject constructor(
    private val adaptation: PlanAdaptation,
    private val holder: DatabaseHolder
) : CoachCheckIn {
    override val demo: Boolean get() = holder.isDemo

    override val hold: Flow<CheckInHoldState> = adaptation.hold

    override val pain: Flow<CheckInPhase?> = adaptation.hold.map { it.painPhase }.distinctUntilChanged()

    override suspend fun current(): CheckInHoldState = adaptation.holdToday()

    override suspend fun clearances(): Int? = adaptation.clearances()

    override suspend fun report(symptom: CheckInSymptom): List<String> = adaptation.checkIn(symptom)?.reasons.orEmpty()

    override suspend fun stopForWords(): WordsStop = adaptation.stopForWords()

    override suspend fun denySign(question: SignQuestion, left: IllnessKind): Boolean = adaptation.denySign(question, left)

    override suspend fun takeBack(): Boolean = adaptation.takeBackCheckIn()
}
