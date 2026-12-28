package org.stride.core.shared.race

import kotlinx.datetime.TimeZone
import kotlinx.serialization.Serializable
import org.stride.core.science.plan.RaceWeekPhase
import org.stride.core.shared.fuel.RaceWeekModel
import org.stride.core.shared.plan.SessionModel
import org.stride.core.shared.today.WarningSign

/** Race week and race day, for the app's own screens only. */
@Serializable
data class RaceWeekPage(
    val state: RaceState,
    /** Only for [RacePage.Kind.AHEAD]. */
    val ahead: RaceWeekAhead? = null
) {
    /** What the plan says at [nowEpochSec], read from the phone's clock alone; without a number unless it is race day. */
    fun clockAt(nowEpochSec: Long): RaceClock =
        if (ahead?.isRaceDay == true) {
            RaceClocks.at(ahead.startEpochSec, nowEpochSec, ahead.pacing, ahead.week.fuel)
        } else {
            RaceClock(RaceClockPhase.UNSET)
        }
}

/** The seven days before the race and the race itself. */
@Serializable
data class RaceWeekAhead(
    val raceDate: String,
    /** The runner's own name for the race, else its distance. */
    val raceName: String,
    /** "3 days to go". */
    val countdownText: String,
    /** The days with what to tick off, and when to take fuel. */
    val week: RaceWeekModel,
    /** The runs of those days in plain words, by date. A day that is not known yet, or may still be eased, has none. */
    val sessions: Map<String, List<SessionModel>>,
    /** The sessions to say what they are for: the first of each kind. */
    val explained: List<String>,
    /** What the saved plan had for today, when Today eased it or ruled it out. */
    val todayWas: String?,
    val isRaceDay: Boolean,
    /** The gun, HH:mm. */
    val startTime: String?,
    /** The start was tapped, not only planned. */
    val started: Boolean,
    /** When the race clock counts from; null without a start. */
    val startEpochSec: Long?,
    val target: RaceTarget?,
    val pacing: RaceDayModel?,
    /** The split to look at first. */
    val firstMark: RaceDaySplit?,
    /** What to stop the race for, one tap away on race day ([RaceStopSigns]). */
    val stopSigns: List<String>
) {
    companion object {
        fun of(hub: RaceHub.Ahead, zone: TimeZone) = RaceWeekAhead(
            raceDate = hub.cockpit.raceDate,
            raceName = hub.cockpit.eventName ?: hub.cockpit.raceName,
            countdownText = hub.cockpit.countdownText,
            week = hub.week,
            sessions = hub.sessions,
            explained = hub.explained,
            todayWas = hub.todayWas,
            isRaceDay = hub.week.week.phase == RaceWeekPhase.RACE_DAY,
            startTime = hub.inputs.startTime,
            started = hub.inputs.startedAt != null,
            startEpochSec = RaceClocks.startOf(hub.inputs, zone),
            target = hub.target,
            pacing = hub.pacing,
            firstMark = hub.pacing?.let { RaceSplits.firstMark(it.splits) },
            stopSigns = RaceStopSigns.list
        )
    }
}

/** The race week's sessions to say what they are for: the first of each kind. */
val RaceHub.Ahead.explained: List<String>
    get() = week.week.days.flatMap { sessions[it.date].orEmpty() }.distinctBy { it.type }.map { it.key }

/**
 * What to stop a race for: the check-in's own signs, then what a race adds, the heat above all. The added lines are words only.
 * They are no [WarningSign], whose names also decide what a note or a message is asked about.
 */
object RaceStopSigns {
    private val raceOnly = listOf(
        "Confusion, unsteadiness, or feeling very hot and unwell",
        "Collapse",
        // As the pain check-in stops for: a lot of pain, and pain that changes how the runner runs.
        "Severe pain, or pain that changes how you run"
    )

    val list: List<String> get() = WarningSign.list + raceOnly
}
