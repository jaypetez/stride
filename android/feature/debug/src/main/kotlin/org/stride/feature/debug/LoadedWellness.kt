package org.stride.feature.debug

import kotlin.math.roundToInt
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import org.stride.core.model.DailyWellness
import org.stride.core.model.DataSource

/**
 * The loaded athlete's mornings: resting HR falls and HRV rises slowly over the months, both answer to the day before,
 * and there are believable dips: a short, badly slept work trip, being ill, the days after a race, and whatever the
 * scenario adds to the last days.
 */
internal class LoadedWellness(
    private val start: LocalDate,
    private val today: LocalDate,
    private val sickDays: Set<LocalDate>,
    private val hardDays: Set<LocalDate>,
    private val scenario: DemoScenario
) {
    /** How far a morning is from normal: extra beats of resting HR; HRV, sleep and stress follow from it. */
    private class Strain(val beats: Double, val sleepHours: Double)

    private val length = start.daysUntil(today)
    private val trip = (length * 0.55).toInt().let { it..it + 3 }

    fun days(): List<DailyWellness> {
        val hrv = ArrayList<Double>()
        return (0..length).map { offset -> day(offset, hrv) }
    }

    private fun strain(offset: Int, date: LocalDate): Strain {
        val beforeToday = length - offset
        val sinceRace = hardDays.map { it.daysUntil(date) }.filter { it in 1..3 }.minOrNull()
        return when {
            scenario == DemoScenario.LOW_READINESS && beforeToday <= 2 -> Strain(11.0 + (2 - beforeToday), 4.7)

            scenario == DemoScenario.ILL && beforeToday <= 1 -> Strain(9.0 + 2 * (1 - beforeToday), 6.1)

            date in sickDays -> Strain(8.5, 6.2)

            date.plusDays(-1) in sickDays -> Strain(4.0, 7.6)

            sinceRace != null -> Strain(6.5 - 1.8 * sinceRace, 7.4)

            length > 60 && offset in trip -> Strain(4.0, 5.4)

            // Monday and Thursday mornings follow the long run and the midweek session.
            date.dayOfWeek == DayOfWeek.MONDAY || date.dayOfWeek == DayOfWeek.THURSDAY -> Strain(1.4, 7.4)

            date.dayOfWeek == DayOfWeek.SATURDAY || date.dayOfWeek == DayOfWeek.SUNDAY -> Strain(-0.6, 7.9)

            else -> Strain(0.0, 7.3)
        }
    }

    private fun day(offset: Int, nights: MutableList<Double>): DailyWellness {
        val date = start.plusDays(offset)
        val rnd = LoadedAthlete.random(date, 5)
        val strain = strain(offset, date)
        // A new runner has no long history to improve over.
        val progress = if (scenario == DemoScenario.NEW_USER) 0.0 else offset.toDouble() / length
        val baseHr = if (scenario == DemoScenario.NEW_USER) 62.0 else 55.5 - 7.5 * progress
        val normalHrv = if (scenario == DemoScenario.NEW_USER) 41.0 else 50.0 + 13.0 * progress
        val hrv = (normalHrv * (1 - 0.028 * strain.beats) + rnd.nextDouble(-3.5, 3.5)).coerceAtLeast(18.0).round(0)
        nights += hrv
        val week = nights.takeLast(7).average().round(0)
        val sleepHours = (strain.sleepHours + rnd.nextDouble(-0.55, 0.55)).coerceIn(3.5, 9.8)
        val sleepScore = (84 - (7.6 - sleepHours) * 12 - strain.beats + rnd.nextDouble(-5.0, 5.0)).roundToInt().coerceIn(20, 98)
        val stress = (25 + strain.beats * 2.2 + rnd.nextDouble(-4.0, 6.0)).roundToInt().coerceIn(8, 85)
        val high = (sleepScore + 6 - stress / 5 + rnd.nextInt(-3, 4)).coerceIn(15, 100)
        // Twice a year or so the watch was on the charger overnight.
        val worn = offset % 97 != 40 || length - offset < 21
        return DailyWellness(
            date = date.toString(),
            restingHr = (baseHr + strain.beats + rnd.nextDouble(-0.9, 0.9)).roundToInt(),
            hrvLastNightMs = hrv.takeIf { worn },
            hrvWeeklyAvgMs = week,
            hrvStatus = if (hrv < normalHrv * 0.86 || week < normalHrv * 0.9) "UNBALANCED" else "BALANCED",
            sleepSec = (sleepHours * 3600).roundToInt().takeIf { worn },
            sleepScore = sleepScore.takeIf { worn },
            stressAvg = stress,
            bodyBatteryHigh = high,
            bodyBatteryLow = (high - rnd.nextInt(48, 66)).coerceAtLeast(5),
            steps = if (date in sickDays) rnd.nextInt(1_800, 4_200) else rnd.nextInt(8_200, 17_500),
            weightKg = if (scenario == DemoScenario.NEW_USER) null else (73.8 - 3.2 * progress + rnd.nextDouble(-0.4, 0.4)).round(1),
            source = DataSource.DEMO
        )
    }
}
