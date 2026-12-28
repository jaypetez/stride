package org.stride.core.shared.today

import kotlin.test.Test
import kotlin.test.assertEquals
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.PlanDayRecord
import org.stride.core.science.plan.PlanWeekState
import org.stride.core.shared.plan.PlanDayLog

class DeleteCheckTest {
    private val today = "2026-12-10"

    private fun settled(log: PlanDayLog) =
        log.forgetting(null, null, today, emptySet(), all = true).weeks.map { it.state }

    @Test
    fun deletingAWeekNobodyNoted() {
        val days = (0..6).map { PlanDayRecord(if (it == 0) "2026-11-30" else "2026-12-0$it", if (it in 1..2) 1 else 0, 0) }
        val log = PlanDayLog(days = days, since = "2026-09-01", syncedOn = today)
        val sick = CheckInAnswers().ill(IllnessKind.SYSTEMIC, "2026-12-01", at = 0)
        val sore = CheckInAnswers()
            .sore(PainReport(PainArea.KNEE, PainSeverity.SEVERE, changesStride = false), "2026-11-30", emptyList()).answers
        for (answers in listOf(sick, sore)) {
            assertEquals(listOf(PlanWeekState.KEPT), settled(answers.heldInto(log, today)), "noted")
            assertEquals(listOf(PlanWeekState.NOT_KEPT), settled(log), "not noted")
        }
    }
}
