package org.stride.feature.coach

import javax.inject.Inject
import kotlinx.coroutines.flow.first
import org.stride.core.data.export.CoachChatExport
import org.stride.core.shared.coach.ChatScreening
import org.stride.core.shared.coach.screenChatText
import org.stride.core.shared.export.ExportedCoachTurn

/** The conversation in "Export all data": the demo's own in a demo, else the runner's. */
class ChatExport @Inject constructor(private val store: ChatStore) : CoachChatExport {
    override suspend fun turns(demo: Boolean): List<ExportedCoachTurn> {
        val stored = store.stored.first()
        return stored.of(stored.space(demo)).turns.mapNotNull { it.exported() }
    }
}

/**
 * What a runner reports about pain or illness stays on the phone (ADR 0011), so these are left out: a question the screen
 * answered itself, one it would answer now (kept by an earlier version), and everything asked under a check-in's hold,
 * whose answers say that there is one.
 */
internal fun ChatTurn.exported(): ExportedCoachTurn? {
    val writtenBy = when (kind) {
        ReplyKind.COACH -> "claude"
        ReplyKind.FACTS -> "stride"
        ReplyKind.DEMO -> "demo"
        ReplyKind.SAFETY, ReplyKind.REFERRAL -> return null
    }
    if (hold != ChatHold.NONE || screenChatText(question).result != ChatScreening.CLEAR) return null
    return ExportedCoachTurn(day, question, answer, writtenBy)
}
