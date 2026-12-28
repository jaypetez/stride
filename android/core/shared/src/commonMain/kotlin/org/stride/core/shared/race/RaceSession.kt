package org.stride.core.shared.race

import kotlinx.datetime.TimeZone
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.science.plan.RecoveryDay
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.race.resolveRaceResults
import org.stride.core.science.vdot.RacePredictions
import org.stride.core.shared.fitness.vdotSources
import org.stride.core.shared.fuel.FuelHubs
import org.stride.core.shared.fuel.FuelInputs
import org.stride.core.shared.fuel.RaceRun
import org.stride.core.shared.fuel.RecoveryModel
import org.stride.core.shared.fuel.dayOn
import org.stride.core.shared.fuel.raceFinish
import org.stride.core.shared.fuel.recoveryAfterRace
import org.stride.core.shared.fuel.recoveryDaysToRead
import org.stride.core.shared.fuel.wantsBlock
import org.stride.core.shared.metrics.formOnDay
import org.stride.core.shared.metrics.toScience
import org.stride.core.shared.plan.AdaptInputs
import org.stride.core.shared.plan.AdaptPlan
import org.stride.core.shared.plan.AdaptRows
import org.stride.core.shared.plan.recoverySources
import org.stride.core.shared.readiness.RecoveryReadiness
import org.stride.core.shared.today.CheckInHoldState
import org.stride.core.shared.today.DayPicture
import org.stride.core.shared.today.TodayAnswerKind
import org.stride.core.shared.today.raceHold
import org.stride.core.shared.today.stopsRace

/**
 * The goal race of the [stored] plan on [today], from the rows an app hands over at once (iOS): what Android's race
 * repositories load from Room. The rules are [RaceHubs]'s.
 */
@Suppress("LongParameterList") // everything the race is worked out from
internal class RaceSession(
    private val stored: AdaptPlan,
    private val with: AdaptInputs,
    private val rows: AdaptRows,
    entered: RacePlanInputs?,
    private val kept: CheckInHoldState,
    private val today: String,
    private val nowEpochSec: Long,
    private val zone: TimeZone,
    private val imperial: Boolean
) {
    private val plan = stored.plan
    private val raceDate = checkNotNull(plan.raceDate())

    /** What is stored about another race says nothing of this one. */
    private val inputs = entered?.takeIf { it.raceDate == raceDate } ?: RacePlanInputs(raceDate)

    private val races = resolveRaceResults(rows.races.map { it.toScience() }, rows.raceOverrides.mapNotNull { it.toScience() })

    private val finish: RaceFinish? by lazy {
        val found = races.filter { it.isRace && it.date == raceDate }
            .map { RaceRun(if (it.elapsedTime > 0) it.elapsedTime else it.movingTime, it.distance) }
        raceFinish(plan, found, with.ran, imperial)
    }

    /** The engine's block after the race; null before it, and when the runner has none. */
    private val block: RecoveryModel? by lazy {
        if (today <= raceDate || !inputs.wantsBlock(finish)) {
            null
        } else {
            val low = recoveryDaysToRead(raceDate, today)
                .filter { RecoveryReadiness.day(rows.recoverySources(it), it).level == ReadinessLevel.LOW }
            recoveryAfterRace(plan, raceDate, today, rows.activities, zone, kept, low)
        }
    }

    /** Today in the recovery block; null without one. */
    fun recoveryDay(): RecoveryDay? = block?.dayOn(today)

    /** What the race's times are worked out from, as of one day. */
    private inner class Numbers(val day: String) {
        val predictions: RacePredictions = predictionsOn(day)
        val basis: RaceBasis? = RaceBasis.of(plan, predictions)
        val paced: PacedRace? = basis?.let { basis ->
            val latest = rows.dailyLoads.lastOrNull { it.date <= day }
            basis.pace(inputs, latest?.let { formOnDay(it.date, it.ctl, it.atl, it.tsb, day) }, imperial)
        }
    }

    private val now: Numbers by lazy { Numbers(today) }

    private fun predictionsOn(day: String): RacePredictions = vdotSources(
        activities = rows.activities.map { it.toScience(null, zone) },
        profile = with.profile,
        races = races,
        plan = plan,
        profileGoal = null,
        asOf = day,
        user = rows.vdotInputs
    ).predictions

    /** From Today's [picture] and the [view] it was made with. */
    fun hub(entries: RaceEntries, picture: DayPicture, view: TodayAdaptation?): RaceHub {
        val halted = kept.stopped || picture.answer.kind == TodayAnswerKind.HALTED
        if (RaceHubs.isOver(raceDate, today, inputs, finish)) {
            stillOn(halted)?.let { return ahead(entries, picture, view, halted, it) }
            val recovery = block?.let { RaceHubs.recoveryOn(it, picture, plan) }
            return RaceHubs.passed(plan, raceDate, inputs, finish, recovery, rests = kept.rests, halted = halted)
        }
        return ahead(entries, picture, view, halted, now)
    }

    /** Race day's numbers while the race goes on past midnight; null when it does not. */
    private fun stillOn(halted: Boolean): Numbers? {
        if (!RaceHubs.canGoOn(raceDate, today, inputs, finish)) return null
        val raceDay = Numbers(raceDate)
        val stops = halted || kept.stopsRace(plan, raceDate)
        val pacing = (raceDay.paced?.outcome as? RaceDayOutcome.Ready)?.model
        return raceDay.takeIf { RaceHubs.goesOn(raceDate, today, inputs, finish, pacing, nowEpochSec, stops) }
    }

    /** The pages of the day of [numbers]. */
    private fun ahead(
        entries: RaceEntries,
        picture: DayPicture,
        view: TodayAdaptation?,
        halted: Boolean,
        numbers: Numbers
    ): RaceHub.Ahead {
        val day = numbers.day
        val cockpit = RaceCockpits.build(
            RaceCockpitRequest(
                plan = plan,
                today = day,
                imperial = imperial,
                predictions = numbers.predictions,
                runs = with.runs,
                progress = with.progress,
                marathon = stored.marathon,
                timeTrials = rows.vdotInputs.timeTrials,
                conditions = inputs.conditions,
                hasPacingPlan = inputs.splitsReady
            )
        )
        val ahead = RaceHubs.ahead(
            RaceAheadParts(
                plan = plan,
                raceDate = raceDate,
                today = today,
                day = day,
                cockpit = checkNotNull(cockpit) { "no race ahead" },
                inputs = inputs,
                paced = numbers.paced,
                fuel = FuelHubs.build(
                    fuelInputs(entries, halted, numbers),
                    FuelHubs.recentRuns(rows.activities, with.progress, day, zone)
                ),
                checklist = entries.checklist,
                progress = with.progress,
                kept = kept,
                shown = RaceShown.of(view, picture),
                imperial = imperial,
                halted = halted
            )
        )
        return checkNotNull(ahead) { "no race week" }
    }

    /** What the fuel pages of a plan with a race are built from, before and after it. */
    fun fuelInputs(entries: RaceEntries, halted: Boolean) = fuelInputs(entries, halted, now)

    private fun fuelInputs(entries: RaceEntries, halted: Boolean, numbers: Numbers) = FuelInputs(
        today = numbers.day,
        plan = plan,
        products = entries.products,
        logs = entries.fuelLog,
        hasHealthFlags = entries.hasHealthFlags,
        halted = halted,
        hold = kept.raceHold(plan, raceDate, today),
        // The same time the splits are for, so the last serving never falls after the finish.
        raceDurationMin = numbers.basis?.target(inputs.targetSec)?.let { it.sec / SECONDS_PER_MINUTE },
        chosenGPerHour = entries.gPerHour
    )

    private companion object {
        const val SECONDS_PER_MINUTE = 60.0
    }
}
