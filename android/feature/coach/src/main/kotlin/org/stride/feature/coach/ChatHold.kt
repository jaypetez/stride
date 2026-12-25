package org.stride.feature.coach

import kotlinx.serialization.Serializable
import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.shared.coach.PaceFacts
import org.stride.core.shared.coach.TrainingLimit
import org.stride.core.shared.today.CheckInPhase

/** What the runner's check-in leaves of coaching today. */
@Serializable
enum class ChatHold(internal val limit: TrainingLimit? = null) {
    NONE,

    /** A head cold, or the days after a fever's rest: questions are answered, about easy running at most. */
    EASY(TrainingLimit.EASY),

    /** A fever's rest days: questions are answered, and no running is offered. */
    REST(TrainingLimit.REST),

    /** A warning sign: nothing is answered or explained until it is cleared on Today. */
    STOPPED,

    /** The saved check-in cannot be read, so it may have been a warning sign: only the request to check in again. */
    UNREADABLE;

    /** Nothing is answered at all. */
    val closed: Boolean get() = this == STOPPED || this == UNREADABLE
}

internal fun CheckInHoldState.chatHold(): ChatHold = when {
    unreadable -> ChatHold.UNREADABLE

    else -> when (hold?.phase) {
        null -> ChatHold.NONE
        CheckInPhase.EASY -> ChatHold.EASY
        CheckInPhase.REST -> ChatHold.REST
        CheckInPhase.STOPPED -> ChatHold.STOPPED
    }
}

private const val EASY_ZONE = "E"

/** The paces a runner may be given under [hold]: all of them, the easy one, or none. */
internal fun PaceFacts.allowedBy(hold: ChatHold): PaceFacts? = when (hold) {
    ChatHold.NONE -> this
    ChatHold.EASY -> copy(paces = paces.filter { it.zone == EASY_ZONE })
    ChatHold.REST, ChatHold.STOPPED, ChatHold.UNREADABLE -> null
}
