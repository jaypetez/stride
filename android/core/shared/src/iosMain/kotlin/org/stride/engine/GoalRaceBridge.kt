package org.stride.engine

import org.stride.core.model.AthleteProfile
import org.stride.core.science.model.TrainingPlan
import org.stride.core.shared.today.raceHold
import org.stride.core.shared.widget.RaceCountdowns

/**
 * The race You counts down to. [daysToGo] is null while a check-in holds it or has stopped training. [distance] is the wire
 * name; [customDistanceText] is set for a distance of its own.
 */
class EngineGoalRace(
    val raceDate: String,
    val daysToGo: Int?,
    val name: String?,
    val distance: String,
    val customDistanceText: String?,
    val goalTimeText: String?,
    val weekNumber: Int?,
    val weekCount: Int?,
    val fromPlan: Boolean
)

/**
 * The goal race for the iOS app (IOS-134), next to [EngineBridge] and under the same rules: it only forwards to
 * core:shared's [RaceCountdowns], which Android's You reads too.
 */
object GoalRaceBridge {
    /**
     * The saved [plan]'s race until it is over, then the one in the stored profile [profileJson]; null without one. While
     * what is [kept] of the check-ins stops training, or a hold for illness or pain covers race day, there are no days to go,
     * no goal time and no plan week, as on Android's You (#1278). Why is not said.
     */
    @Suppress("LongParameterList") // the countdown's own arguments and the check-ins
    @Throws(Throwable::class)
    fun goalRace(
        plan: TrainingPlan?,
        profileJson: String?,
        kept: EngineKeptCheckIns,
        today: String,
        imperial: Boolean
    ): EngineGoalRace? {
        val own = profileJson?.let { storedProfileJson.decodeFromString(AthleteProfile.serializer(), it).raceGoal }
        val hold = CheckInAnswersBridge.read(kept).state(today)
        val race = RaceCountdowns.build(today, plan, own, imperial, hold.stopped) { raceDate ->
            hold.raceHold(plan, raceDate, today)?.coversRace == true
        } ?: return null
        val quiet = race.halted || race.held
        return EngineGoalRace(
            raceDate = race.raceDate,
            daysToGo = race.daysToGo.takeIf { !quiet },
            name = race.name,
            distance = race.distance,
            customDistanceText = race.customDistanceText,
            goalTimeText = race.goalTimeText,
            weekNumber = race.weekNumber.takeIf { !quiet },
            weekCount = race.weekCount.takeIf { !quiet },
            fromPlan = race.fromPlan
        )
    }
}
