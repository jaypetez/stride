package org.stride.core.shared.race

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.fuel.FuelProduct
import org.stride.core.science.plan.RaceChecklistEdit
import org.stride.core.shared.fuel.FuelLogEntry
import org.stride.core.shared.fuel.FuelPracticeCount
import org.stride.core.shared.fuel.RecoveryModel

/** What the runner entered for the race pages, beside the race itself ([RacePlanInputs]) and the training data. */
@Serializable
data class RaceEntries(
    /** The runner answered yes to a health-screening question: no fuel amount is shown. Has no default, so it is never forgotten. */
    val hasHealthFlags: Boolean,
    /** The runner's changes to the race-week list. */
    val checklist: List<RaceChecklistEdit> = emptyList(),
    val products: List<FuelProduct> = emptyList(),
    val fuelLog: List<FuelLogEntry> = emptyList(),
    /** The race rate the runner chose, g/h. */
    val gPerHour: Double? = null
)

/** The race page as one flat model, for the app's own screen only. */
@Serializable
data class RacePage(
    val kind: Kind,
    /** There is a plan; with [Kind.NONE] it builds fitness without a race. */
    val hasPlan: Boolean = false,
    /** Why training is stopped; empty while it is not. */
    val messages: List<String> = emptyList(),
    /** Only for [Kind.HELD], and for [Kind.AHEAD] when a hold ends before the race. */
    val hold: RaceHoldNote? = null,
    /** Only for [Kind.AHEAD]. */
    val ahead: RaceAheadPage? = null,
    /** Only for [Kind.PASSED]. */
    val passed: RacePassedPage? = null
) {
    @Serializable
    enum class Kind {
        /** No plan, or one without a race. */
        @SerialName("none")
        NONE,

        /** Training is stopped, or could not be worked out: the page shows the stop and nothing of the race. */
        @SerialName("halted")
        HALTED,

        /** A check-in holds race day: the page shows until when, and nothing of the race. */
        @SerialName("held")
        HELD,

        @SerialName("ahead")
        AHEAD,

        @SerialName("passed")
        PASSED
    }

    companion object {
        /** A stop, for the reasons in [messages]. */
        fun halted(messages: List<String>, hasPlan: Boolean) = RacePage(Kind.HALTED, hasPlan, messages)

        /** [hub] with what a check-in takes away left out; [messages] say why training is stopped. */
        fun of(hub: RaceHub, messages: List<String>): RacePage = when (hub) {
            is RaceHub.NoRace -> if (hub.halted) halted(messages, hub.hasPlan) else RacePage(Kind.NONE, hub.hasPlan)

            is RaceHub.Ahead -> {
                val note = hub.hold?.let { RaceHoldNote(it.until, it.painToo) }
                when {
                    hub.halted -> halted(messages, hasPlan = true)
                    hub.hold?.coversRace == true -> RacePage(Kind.HELD, hasPlan = true, hold = note)
                    else -> RacePage(Kind.AHEAD, hasPlan = true, hold = note, ahead = RaceAheadPage.of(hub))
                }
            }

            is RaceHub.Passed ->
                RacePage(Kind.PASSED, hasPlan = true, messages = messages.takeIf { hub.halted }.orEmpty(), passed = RacePassedPage.of(hub))
        }
    }
}

/** Until when a check-in holds the runner. It names no answer: the days outlive one that is deleted. */
@Serializable
data class RaceHoldNote(
    /** YYYY-MM-DD, the last held day. */
    val until: String,
    /** Pain shortens today further: name no minutes. */
    val painToo: Boolean
)

/** The page before the race. */
@Serializable
data class RaceAheadPage(
    /** With the advisories to show, and [RaceCockpit.checklist] with fuel practice and race week in it, in the order to show it. */
    val cockpit: RaceCockpit,
    /** The race is within seven days, or today. */
    val isRaceWeek: Boolean,
    /** Fuel practice so far; null without practice in the plan. */
    val practice: FuelPracticeCount?,
    /** Where the prediction and the goal sit on the lane; null without a prediction. */
    val range: RaceRange?,
    val bars: RaceBuildBars
) {
    companion object {
        fun of(hub: RaceHub.Ahead) = RaceAheadPage(
            cockpit = hub.cockpit.copy(advisories = hub.advisories, checklist = RaceTodos.of(hub)),
            isRaceWeek = hub.week.isRaceWeek,
            practice = hub.fuel.practice,
            range = hub.cockpit.prediction?.let { RaceRange.of(it, hub.cockpit.goal.timeSec) },
            bars = RaceBuildBars.of(hub.cockpit, hub.fuel.practice)
        )
    }
}

/** The page after the race. */
@Serializable
data class RacePassedPage(
    val raceDate: String,
    /** The name the runner gave the race, if any. */
    val raceName: String?,
    /** Null until it is known: ask how it went. */
    val outcome: RaceOutcome?,
    /** The runner said so, so they can take it back; else it was read from their run. */
    val outcomeEntered: Boolean,
    /** The runner's own run of the race; null when none was found. */
    val finish: RaceFinish?,
    val recoveryCard: RecoveryCard,
    /** Only for [RecoveryCard.BLOCK]. */
    val recovery: RecoveryModel?,
    /** Offer to pick the next goal. */
    val nextGoal: Boolean
) {
    companion object {
        fun of(hub: RaceHub.Passed) = RacePassedPage(
            raceDate = hub.raceDate,
            raceName = hub.raceName,
            outcome = hub.outcome,
            outcomeEntered = hub.inputs.outcome != null,
            finish = hub.finish,
            recoveryCard = hub.recoveryCard,
            recovery = hub.recovery.takeIf { hub.recoveryCard == RecoveryCard.BLOCK },
            nextGoal = hub.nextGoal
        )
    }
}
