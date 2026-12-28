package org.stride.core.shared.race

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.RecoveryDay
import org.stride.core.science.plan.RecoveryStatus
import org.stride.core.shared.fuel.RecoveryModel

/** The days after the race as a screen lays them out, for the app's own screen only. The words are the app's. */
@Serializable
data class AfterRacePage(
    /** YYYY-MM-DD. */
    val raceDate: String,
    /** The name the runner gave the race, if any. */
    val raceName: String?,
    /** Training is stopped: the stop stands above everything, and of the race only the result stays, as a record. */
    val stopped: Boolean,
    /** Null until it is known: ask how it went, unless [stopped]. */
    val outcome: RaceOutcome?,
    /** The runner's own run of the race; null when none was found. */
    val finish: RaceFinish?,
    /** How to put [outcome] right; null when nothing is known, and while [stopped]. */
    val correction: OutcomeCorrection?,
    /** [RecoveryCard.PAUSED] says that no day is one to run on. */
    val recoveryCard: RecoveryCard,
    /** Only for [RecoveryCard.BLOCK]. */
    val block: AfterRaceBlock?,
    /** What is next; null while there is nothing to say of it. */
    val nextGoal: NextGoalOffer?
) {
    companion object {
        /** Null unless [page] is about a race that is over. */
        fun of(page: RacePage): AfterRacePage? {
            val passed = page.passed ?: return null
            val stopped = page.messages.isNotEmpty() || passed.recoveryCard == RecoveryCard.PAUSED
            return AfterRacePage(
                raceDate = passed.raceDate,
                raceName = passed.raceName,
                stopped = stopped,
                outcome = passed.outcome,
                finish = passed.finish,
                correction = OutcomeCorrection.of(passed).takeUnless { stopped },
                recoveryCard = if (stopped) RecoveryCard.PAUSED else passed.recoveryCard,
                block = passed.recovery?.let(AfterRaceBlock::of).takeUnless { stopped },
                nextGoal = if (passed.nextGoal && !stopped) NextGoalOffer.of(passed) else null
            )
        }
    }
}

/** A wrong tap, or a run that was not the race, can always be put right. */
@Serializable
enum class OutcomeCorrection {
    /** The runner said how it went: take that back. */
    @SerialName("change")
    CHANGE,

    /** It was read from a run: the runner can say that they did not finish. */
    @SerialName("not_finished")
    NOT_FINISHED;

    companion object {
        fun of(passed: RacePassedPage): OutcomeCorrection? = when {
            passed.outcomeEntered -> CHANGE
            passed.outcome != null -> NOT_FINISHED
            else -> null
        }
    }
}

/** The next goal: to be picked now, or the day from which it makes sense. */
@Serializable
data class NextGoalOffer(
    /** YYYY-MM-DD, the first day hard training can start again: no goal is to be picked before it. Null when one can be. */
    val hardFrom: String?
) {
    companion object {
        /** A plan made while the gentle days last would drop them, so no goal is offered before they are over. */
        fun of(passed: RacePassedPage): NextGoalOffer? {
            val recovery = passed.recovery
            return when {
                // The gentle days are still to come, and what is logged today may move them.
                passed.recoveryCard == RecoveryCard.TOMORROW || passed.recoveryCard == RecoveryCard.REST -> null

                recovery == null -> NextGoalOffer(null)

                recovery.block.status == RecoveryStatus.ACTIVE -> NextGoalOffer(recovery.nextPlanFrom)

                recovery.offerNextGoal -> NextGoalOffer(null)

                // The days are over, but what was logged today asks for rest first.
                else -> null
            }
        }
    }
}

/** The gentle days, with today as Today has it and the days ahead as the check-ins leave them. */
@Serializable
data class AfterRaceBlock(
    val done: Boolean,
    /** 1 for the day after the race. */
    val dayNumber: Int,
    /** Today's; null once the block is over, and when no day of it is one to run on. */
    val today: AfterRaceAdvice?,
    val days: List<AfterRaceDay>,
    val restDays: Int,
    /** Days added by what the runner logged. */
    val extendedByDays: Int,
    /** Point to a professional. */
    val seeProfessional: Boolean
) {
    companion object {
        fun of(recovery: RecoveryModel): AfterRaceBlock {
            val block = recovery.block
            return AfterRaceBlock(
                done = block.status == RecoveryStatus.DONE,
                dayNumber = recovery.dayNumber,
                today = recovery.today?.takeIf { block.status == RecoveryStatus.ACTIVE }?.let(AfterRaceAdvice::of),
                days = block.days.mapIndexed { i, day -> AfterRaceDay.of(day, i + 1, recovery.dayNumber) },
                restDays = block.days.count { it.type == WorkoutType.REST },
                extendedByDays = block.extendedByDays,
                seeProfessional = block.seeProfessional || block.status == RecoveryStatus.HALTED
            )
        }
    }
}

/** What to do on a day of the block. */
@Serializable
data class AfterRaceAdvice(
    val kind: Kind,
    /** At most this long; 0 on a rest day. */
    val maxMinutes: Int
) {
    @Serializable
    enum class Kind {
        /** Rest, because of what the runner logged. It never says what that was. */
        @SerialName("held")
        HELD,

        @SerialName("rest")
        REST,

        /** Rest, or an easy run. */
        @SerialName("easy")
        EASY
    }

    companion object {
        fun of(day: RecoveryDay): AfterRaceAdvice = when {
            day.held -> AfterRaceAdvice(Kind.HELD, 0)
            day.type == WorkoutType.REST -> AfterRaceAdvice(Kind.REST, 0)
            else -> AfterRaceAdvice(Kind.EASY, day.maxMinutes)
        }
    }
}

/** One day of the block, for the row of days. */
@Serializable
data class AfterRaceDay(
    /** YYYY-MM-DD. */
    val date: String,
    /** The longest easy run in minutes; null on a rest day. */
    val maxMinutes: Int?,
    val place: Place
) {
    @Serializable
    enum class Place {
        @SerialName("past")
        PAST,

        @SerialName("today")
        TODAY,

        @SerialName("ahead")
        AHEAD
    }

    companion object {
        fun of(day: RecoveryDay, number: Int, today: Int) = AfterRaceDay(
            date = day.date,
            maxMinutes = day.maxMinutes.takeIf { day.type != WorkoutType.REST },
            place = when {
                number < today -> Place.PAST
                number == today -> Place.TODAY
                else -> Place.AHEAD
            }
        )
    }
}
