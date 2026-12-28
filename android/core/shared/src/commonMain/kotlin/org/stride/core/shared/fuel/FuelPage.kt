package org.stride.core.shared.fuel

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.fuel.FuelProduct
import org.stride.core.science.fuel.FuelSchedule
import org.stride.core.science.fuel.FuelVisibility
import org.stride.core.science.fuel.GutTrainingPlan
import org.stride.core.science.fuel.RaceFuel
import org.stride.core.shared.race.RaceHoldNote

/** The Fuel page, for the app's own screen only. */
@Serializable
data class FuelPage(
    val kind: Kind,
    /** Why training is stopped; empty while it is not. */
    val messages: List<String> = emptyList(),
    /** Set for [Kind.HELD], and otherwise while practice waits for a hold to end. */
    val hold: RaceHoldNote? = null,
    /** The amounts and what they are made of; null unless [Kind.shows] them. */
    val amounts: FuelAmounts? = null,
    /** Newest first. The runner's own record: it stays while the amounts are hidden, not while training is stopped. */
    val log: List<FuelLogEntry> = emptyList(),
    /** The least the runner lost per hour when they weighed themselves: never drink more. Null without a measurement. */
    val ceilingMlPerHour: Double? = null
) {
    @Serializable
    enum class Kind {
        /** Training is stopped, or could not be worked out: the page shows only the stop. */
        @SerialName("halted")
        HALTED,

        /** A check-in holds race day: no amounts, only until when, and the log. */
        @SerialName("held")
        HELD,

        /** The runner answered yes to a health question: no amounts, only the log and where to ask. */
        @SerialName("hidden")
        HIDDEN,

        @SerialName("no_race")
        NO_RACE,

        /** A race without a time to work out amounts for. */
        @SerialName("no_time")
        NO_TIME,

        @SerialName("ready")
        READY
    }

    companion object {
        fun halted(messages: List<String>) = FuelPage(Kind.HALTED, messages)

        fun of(hub: FuelHub, messages: List<String>): FuelPage {
            val model = hub.model
            val kind = when {
                model.visibility == FuelVisibility.STOP -> return halted(messages)
                hub.hold?.coversRace == true -> Kind.HELD
                model.seeProfessional -> Kind.HIDDEN
                model.race != null -> Kind.READY
                hub.hasRace -> Kind.NO_TIME
                else -> Kind.NO_RACE
            }
            return FuelPage(
                kind = kind,
                hold = hub.hold?.let { RaceHoldNote(it.until, it.painToo) },
                amounts = if (kind == Kind.HELD || kind == Kind.HIDDEN) null else FuelAmounts.of(hub),
                log = model.log,
                ceilingMlPerHour = model.hydration.ceilingMlPerHour
            )
        }
    }
}

@Serializable
data class FuelAmounts(
    /** The long run waiting for a log. */
    val draft: FuelLogDraft?,
    /** "4 of 6 runs"; null without practice in the plan. */
    val practice: FuelPracticeCount?,
    /** The next run that carries practice. */
    val nextRun: FuelSessionModel?,
    val training: GutTrainingPlan?,
    val race: RaceFuel?,
    val raceSchedule: FuelSchedule?,
    /** The race rate one step down and up; null at the end of the range. */
    val lessGPerHour: Double?,
    val moreGPerHour: Double?,
    /** No practice run was comfortable yet and one upset the stomach: [race] starts below the usual first rate. */
    val startsLowerAfterUpset: Boolean,
    val products: List<FuelProduct>
) {
    companion object {
        fun of(hub: FuelHub): FuelAmounts = with(hub.model) {
            FuelAmounts(
                draft = hub.draft,
                practice = hub.practice,
                nextRun = nextRun,
                training = training,
                race = race,
                raceSchedule = raceSchedule,
                lessGPerHour = race?.let(FuelRates::less),
                moreGPerHour = race?.let(FuelRates::more),
                startsLowerAfterUpset = startsLowerAfterUpset,
                products = products
            )
        }
    }
}

/** Moves the race rate the runner works toward, inside the range for the race. */
object FuelRates {
    /** Engineering default: the race rate moves in steps the gut plan also uses. */
    private const val STEP = 5

    /** One step down; null at the low end. */
    fun less(race: RaceFuel): Double? =
        race.goalGPerHour.takeIf { it > race.range.lowGPerHour }?.let { (it - STEP).coerceAtLeast(race.range.lowGPerHour.toDouble()) }

    /** One step up; null at the high end. */
    fun more(race: RaceFuel): Double? =
        race.goalGPerHour.takeIf { it < race.range.highGPerHour }?.let { (it + STEP).coerceAtMost(race.range.highGPerHour.toDouble()) }
}

/** The fuel log on one run's page, for the app's own screen only. */
@Serializable
data class RunFuelPage(
    val logged: FuelLogEntry? = null,
    /** Null when there is nothing to log, or amounts are hidden. While a check-in holds the race its planned amount is hidden. */
    val draft: FuelLogDraft? = null
) {
    companion object {
        fun of(fuel: RunFuel, held: Boolean) = RunFuelPage(fuel.logged, if (held) fuel.draft?.copy(plannedHidden = true) else fuel.draft)
    }
}
