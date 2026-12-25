package org.stride.feature.coach

import kotlinx.serialization.Serializable
import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.data.today.TodaySnapshot
import org.stride.core.shared.coach.PaceFacts
import org.stride.core.shared.coach.TrainingLimit
import org.stride.core.shared.coach.easyLimit
import org.stride.core.shared.today.CheckInPhase

/** What the runner's check-ins leave of coaching today, the strictest last. */
@Serializable
enum class ChatHold {
    NONE,

    /** A head cold, the days after a fever's rest, or days pain keeps easy: questions are answered, about easy running at most. */
    EASY,

    /** Rest days, for a fever or for pain: questions are answered, and no running is offered. */
    REST,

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

/** This hold, or what the pain check-in leaves of today when that is stricter. */
internal fun ChatHold.or(pain: CheckInPhase?): ChatHold = maxOf(
    this,
    when (pain) {
        null -> ChatHold.NONE
        CheckInPhase.REST -> ChatHold.REST
        CheckInPhase.EASY -> ChatHold.EASY
        CheckInPhase.STOPPED -> ChatHold.STOPPED
    }
)

/** What today's check-ins, illness and pain, leave of coaching. */
internal fun TodaySnapshot.chatHold(): ChatHold = hold.chatHold().or(painHold)

/**
 * What Claude is told of this hold and its words are checked against; null without one. On an easy day it is the length of
 * the run [now] shows, or [TrainingLimit.EASY] without it; on a pain day without a run still to do it is none.
 */
internal fun ChatHold.limit(now: TodaySnapshot? = null): TrainingLimit? = when (this) {
    ChatHold.NONE -> null
    ChatHold.EASY -> now?.let { easyLimit(it.answer, it.hold.hold, painHeld = it.painHold != null) } ?: TrainingLimit.EASY
    ChatHold.REST, ChatHold.STOPPED, ChatHold.UNREADABLE -> TrainingLimit.REST
}

private const val EASY_ZONE = "E"

/** The paces a runner may be given under [hold]: all of them, the easy one, or none. */
internal fun PaceFacts.allowedBy(hold: ChatHold): PaceFacts? = when (hold) {
    ChatHold.NONE -> this
    ChatHold.EASY -> copy(paces = paces.filter { it.zone == EASY_ZONE })
    ChatHold.REST, ChatHold.STOPPED, ChatHold.UNREADABLE -> null
}
