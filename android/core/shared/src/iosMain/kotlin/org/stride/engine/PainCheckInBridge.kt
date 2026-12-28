package org.stride.engine

import org.stride.core.science.plan.PainReport
import org.stride.core.shared.plan.PainCheckIn
import org.stride.core.shared.plan.PlanEditor
import org.stride.core.shared.today.PlanCopy
import org.stride.core.shared.today.SignQuestionWords
import org.stride.core.shared.today.SignSource
import org.stride.core.shared.today.signQuestion
import org.stride.core.shared.today.withoutSign

/**
 * What the pain check-in of the iOS app needs beside [CheckInAnswersBridge] (IOS-121), under the same rules: the question about
 * a warning sign the runner wrote in the note, and the advice without a plan. The stop is kept before the question is asked, so
 * no answer leaves it; only a clear "no" that was saved ends it. Nothing here logs, sends or quotes the note (ADR 0011).
 */
object PainCheckInBridge {
    /**
     * The question about the [note] just given; null when there is none to ask: the stop, if any, then stays as it is. One that
     * was asked before and is still open is not asked again.
     */
    fun question(kept: EngineKeptCheckIns, note: String): SignQuestionWords? =
        kept.asked?.takeIf { it.isNew }?.let { runCatching { signQuestion(note, SignSource.NOTE) }.getOrNull() }

    /**
     * What to keep after the "no" to the question about the [PainReport] in [reportJson], the answer just given. The same, stop
     * and all, when no question is open any more. [plans]: every copy of a plan the phone keeps.
     */
    @Throws(Throwable::class)
    fun denied(kept: EngineKeptCheckIns, reportJson: String, today: String, plans: List<PlanCopy>): EngineCheckInChange =
        with(CheckInAnswersBridge) { quietly { write(read(kept).denied(report(reportJson), today, plans)) } }

    /** The [PainReport] in [reportJson] as it counts after that "no", to work out its advice again. */
    @Throws(Throwable::class)
    fun withoutSignJson(reportJson: String): String = quietly {
        wireJson.encodeToString(PainReport.serializer(), CheckInAnswersBridge.report(reportJson).withoutSign())
    }

    /** The advice for the [PainReport] in [reportJson] given on [today] when no plan is saved, as a [PainCheckIn]. */
    @Throws(Throwable::class)
    fun adviceJson(reportJson: String, today: String): String = quietly {
        wireJson.encodeToString(PainCheckIn.serializer(), PlanEditor.painWithoutPlan(CheckInAnswersBridge.report(reportJson), today))
    }
}
