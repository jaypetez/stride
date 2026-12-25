package org.stride.core.shared.readiness

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.model.DailyWellness
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.makeSession
import org.stride.core.science.model.LoadMethod
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.science.model.SportType
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.GapBand
import org.stride.core.science.plan.ReadinessDeferral
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.TrainingGap
import org.stride.core.science.plan.easeWorkout
import org.stride.core.science.pmc.SportLoad
import org.stride.core.science.util.DateKeys
import org.stride.core.science.wellness.ReadinessSignalId
import org.stride.core.science.wellness.ReadinessSignalStatus
import org.stride.core.science.wellness.ReadinessVerdict
import org.stride.core.science.wellness.SelfReport
import org.stride.core.science.wellness.readinessV2
import org.stride.core.shared.load.runningLoadRows
import org.stride.core.shared.plan.AdaptLoadRow

/** The readiness screen model, the plan rules' readiness by day and the running load rows (revamp). */
class ReadinessScreenTest {
    private val asOf = "2026-12-10"

    private fun day(back: Int) = DateKeys.addDays(asOf, -back)

    /** [strained] marks the days (counted back from [asOf]) with a raised resting HR and a short night. */
    private fun sources(strained: IntRange = IntRange.EMPTY, reports: List<SelfReport> = emptyList(), days: Int = 60) =
        RecoveryReadiness.sources(
            wellness = (0 until days).map { n ->
                val bad = n in strained
                DailyWellness(
                    date = day(n),
                    restingHr = if (bad) 62 else 48 + n % 2,
                    hrvLastNightMs = 60.0 + n % 3,
                    sleepSec = if (bad) 15_000 else 27_000 + (n % 3) * 600
                )
            },
            loads = (1..days).map { AdaptLoadRow(day(it), 40.0, 40.0, 40.0, 0.0) },
            selfReports = reports
        )

    private fun adaptation(
        planned: WorkoutType?,
        today: WorkoutType? = planned,
        movedTo: String? = null,
        illness: IllnessKind = IllnessKind.NONE,
        halted: Boolean = false
    ) = TodayAdaptation(
        date = asOf,
        planned = planned?.let { listOf(makeSession(it, 50.0, 3.3)) },
        today = today?.let { listOf(makeSession(it, if (it == planned) 50.0 else 40.0, 3.3)) },
        plan = null,
        gap = TrainingGap(days = 0, band = GapBand.NONE, firstDay = null, lastDay = null, ongoing = false, missedKeys = emptyList()),
        illness = illness,
        deferred = movedTo?.let { ReadinessDeferral(asOf, it, "Intervals", 1) },
        deload = false,
        halted = halted,
        reasons = if (halted) listOf("See a clinician.") else emptyList(),
        changes = emptyList(),
        vdot = null,
        predictionWidenPct = 0
    )

    @Test
    fun everySignalHasWordsAndAPlaceInItsBand() {
        val model = readinessScreen(sources().input(asOf), adaptation(WorkoutType.INTERVAL))
        assertEquals(ReadinessVerdict.READY, model.verdict)
        assertEquals("Ready", model.word)
        assertEquals(ReadinessSignalId.entries, model.signals.map { it.id })
        val rhr = model.signals.first()
        assertEquals("48 bpm", rhr.value)
        assertEquals("46 to 52 bpm", rhr.normal)
        assertEquals("7 h 30 min", model.signals[2].value)
        for (s in model.signals.filter { it.enoughData }) {
            val position = assertNotNull(s.position)
            assertTrue(position in 0.0..1.0)
            val track = assertNotNull(s.trackPosition)
            assertTrue(track in ReadinessScreenModel.BAND_START - 0.001..ReadinessScreenModel.BAND_END + 0.001, "$s")
            assertTrue(s.statusWord.isNotBlank() && s.sentence.isNotBlank())
        }
        val feel = model.signals.last()
        assertFalse(feel.enoughData)
        assertEquals("Not answered", feel.statusWord)
        assertNull(feel.progress)
        assertEquals(SessionChangeKind.KEPT, model.change.kind)
    }

    @Test
    fun aValueOutsideItsBandLeavesTheMiddleOfTheTrack() {
        val rhr = readinessScreen(sources(0..2).input(asOf)).signals.first()
        assertEquals(1.0, rhr.position)
        assertTrue(assertNotNull(rhr.trackPosition) > ReadinessScreenModel.BAND_END)
    }

    /** The signal that is out comes first, with its value and range, and the headline says the same. */
    @Test
    fun theOneSignalThatIsOutIsNamedFirst() {
        fun model(
            rhr: Int = 48,
            hrv: Double = 60.0,
            sleep: Int = 27_000,
            load: Double = 40.0,
            reports: List<SelfReport> = emptyList()
        ): ReadinessScreenModel {
            val sources = RecoveryReadiness.sources(
                wellness = (0 until 60).map { n ->
                    val now = n < 3
                    DailyWellness(
                        date = day(n),
                        restingHr = if (now) rhr else 48 + n % 2,
                        hrvLastNightMs = if (n < 7) hrv else 60.0 + n % 3,
                        sleepSec = if (now) sleep else 27_000 + (n % 3) * 600
                    )
                },
                loads = (1..60).map { AdaptLoadRow(day(it), if (it <= 7) load else 40.0, 40.0, 40.0, 0.0) },
                selfReports = reports
            )
            return readinessScreen(sources.input(asOf))
        }
        val cases = mapOf(
            ReadinessSignalId.RESTING_HR to model(rhr = 62),
            ReadinessSignalId.HRV to model(hrv = 35.0),
            ReadinessSignalId.SLEEP to model(sleep = 15_000),
            ReadinessSignalId.LOAD to model(load = 90.0),
            ReadinessSignalId.SELF_REPORT to model(reports = listOf(SelfReport(asOf, 2, 3, 4)))
        )
        assertEquals(ReadinessSignalId.entries.toSet(), cases.keys)
        for ((id, model) in cases) {
            val first = model.signals.first()
            assertEquals(id, first.id)
            assertEquals(ReadinessSignalStatus.STRAINED, first.status, "$id")
            assertTrue(model.signals.drop(1).none { it.status == ReadinessSignalStatus.STRAINED }, "$id is the only one")
            assertEquals(ReadinessSignalId.entries.filter { it != id }, model.signals.drop(1).map { it.id })
            val value = assertNotNull(first.value, "$id")
            val normal = assertNotNull(first.normal, "$id")
            if (model.verdict == ReadinessVerdict.WATCH) {
                val named = if (id == ReadinessSignalId.SELF_REPORT) listOf("energy 2 of 5") else listOf(value, normal)
                assertTrue(named.all { it in model.headline }, model.headline)
                assertTrue(model.headline.endsWith("Keep your plan, and ease off if it feels hard."), model.headline)
            }
        }
        val two = model(sleep = 15_000, load = 90.0)
        assertEquals(listOf(ReadinessSignalId.SLEEP, ReadinessSignalId.LOAD), two.signals.take(2).map { it.id })
        assertEquals("Outside your normal range: sleep and recent training load. Take it easy today.", two.headline)
    }

    @Test
    fun aNewRunnerSeesHowFarTheBandsAre() {
        val model = readinessScreen(sources(days = 10).input(asOf))
        assertEquals("Not enough data yet", model.word)
        val hrv = model.signals[1]
        assertEquals("3 of 14", hrv.progress)
        assertNull(hrv.normal)
        assertNull(hrv.position)
        assertNull(hrv.trackPosition)
    }

    @Test
    fun beforeTheWatchHasSyncedThereIsNoAllClear() {
        val rows = (1..45).map { DailyWellness(date = day(it), restingHr = 48 + it % 2) }
        val loads = (1..60).map { AdaptLoadRow(day(it), 40.0, 40.0, 40.0, 0.0) }
        fun model(wellness: List<DailyWellness>) =
            readinessScreen(RecoveryReadiness.sources(wellness, loads, emptyList()).input(asOf))
        val before = model(rows)
        assertEquals(ReadinessVerdict.UNKNOWN, before.verdict)
        assertEquals("Waiting for today's reading", before.word)
        assertEquals("No reading from today yet. Your plan stays as it is.", before.headline)
        assertTrue(before.waitingForToday)
        val after = model(rows + DailyWellness(date = asOf, sleepSec = 27_000))
        assertEquals(ReadinessVerdict.READY, after.verdict)
        assertFalse(after.waitingForToday)
    }

    @Test
    fun theChangeSaysWhatHappenedToTheSession() {
        val input = sources(0..2).input(asOf)
        val moved = readinessScreen(input, adaptation(WorkoutType.INTERVAL, WorkoutType.EASY, movedTo = "2026-12-12"))
        assertEquals("Ease off", moved.word)
        assertEquals(SessionChangeKind.MOVED, moved.change.kind)
        assertEquals("Intervals moved to Saturday. Today: Easy run (40 min) instead.", moved.change.sentence)
        assertEquals("2026-12-12", moved.change.movedTo)
        assertTrue(moved.change.byReadiness)

        assertEquals(SessionChangeKind.KEPT, readinessScreen(input, adaptation(WorkoutType.EASY)).change.kind)
        assertEquals(SessionChangeKind.NONE, readinessScreen(input, adaptation(WorkoutType.REST)).change.kind)
        assertEquals(SessionChangeKind.NONE, readinessScreen(input).change.kind)

        val ill = readinessScreen(sources().input(asOf), adaptation(WorkoutType.TEMPO, WorkoutType.REST, illness = IllnessKind.SYSTEMIC))
        assertEquals(ReadinessVerdict.EASE, ill.verdict)
        assertEquals(SessionChangeKind.REST, ill.change.kind)
        val stopped =
            readinessScreen(sources().input(asOf), adaptation(WorkoutType.TEMPO, null, illness = IllnessKind.CARDIAC, halted = true))
        assertEquals(SessionChangeKind.STOPPED, stopped.change.kind)

        val gap = readinessScreen(sources().input(asOf), adaptation(WorkoutType.TEMPO, WorkoutType.EASY)).change
        assertEquals(SessionChangeKind.EASED, gap.kind)
        assertFalse(gap.byReadiness)
    }

    @Test
    fun yesterdaysAdaptationIsNotTodays() {
        val old = adaptation(WorkoutType.TEMPO, WorkoutType.REST, illness = IllnessKind.SYSTEMIC).copy(date = day(1))
        val model = readinessScreen(sources().input(asOf), old)
        assertEquals(ReadinessVerdict.READY, model.verdict)
        assertEquals(SessionChangeKind.NONE, model.change.kind)
    }

    @Test
    fun withoutAPlanTheSuggestionIsCompared() {
        val input = sources(0..2, listOf(SelfReport(asOf, 2, 3, 3))).input(asOf)
        val suggested = makeSession(WorkoutType.INTERVAL, 50.0, 3.3)
        val model = readinessScreen(input, null, suggested, easeWorkout(suggested, readinessV2(input)))
        assertEquals(SessionChangeKind.EASED, model.change.kind)
        assertEquals(suggested.title, model.change.planned)
        assertEquals(SelfReport(asOf, 2, 3, 3), model.selfReport)
    }

    @Test
    fun thePlanRulesSeeEachDayAsItWasKnown() {
        // One bad day, 5 days ago: low that day only, whatever came before or after it.
        val byDate = RecoveryReadiness.byDate(sources(5..5), asOf)
        assertEquals((6 downTo 0).map(::day), byDate.keys.toList())
        assertEquals(ReadinessLevel.LOW, byDate[day(5)]?.level)
        assertEquals(ReadinessLevel.HIGH, byDate[day(6)]?.level)
        assertEquals(ReadinessLevel.HIGH, byDate[asOf]?.level)
        assertTrue(RecoveryReadiness.byDate(sources(days = 3), asOf).isEmpty(), "unknown days never change the plan")
    }

    @Test
    fun runningLoadLeavesOtherSportsOutAndDecaysThroughToday() {
        fun load(id: String, date: String, sport: SportType) = SportLoad(id, date, sport, 100.0, 3600.0, 10_000.0, LoadMethod.TRIMP)
        val runs = listOf(load("1", "2026-12-01", SportType.RUN), load("2", "2026-12-05", SportType.TRAIL_RUN))
        val rows = runningLoadRows(runs, asOf)
        assertEquals(rows, runningLoadRows(runs + load("3", "2026-12-03", SportType.OTHER), asOf))
        assertEquals("2026-12-01" to asOf, rows.first().date to rows.last().date)
        assertEquals(listOf(100.0, 0.0), rows.take(2).map { it.load })
        assertTrue(rows.last().ctl < rows[4].ctl)
        assertTrue(runningLoadRows(emptyList(), asOf).isEmpty())
    }
}
