package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.model.SimpleStep
import org.stride.core.science.model.StepIntensity
import org.stride.core.science.model.StepKind
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType

/** PLAN-069: the FIT workout's names, file names and which sessions get a file. */
class FitWorkoutTest {
    private fun session(type: WorkoutType = WorkoutType.EASY, title: String = "Easy 45 min", steps: Boolean = true) = WorkoutSuggestion(
        type = type,
        title = title,
        description = "",
        rationale = "",
        date = "2026-07-14",
        steps = if (steps) listOf(SimpleStep(StepKind.STEADY, StepIntensity.E, durationSec = 2700.0)) else null
    )

    @Test
    fun onlySessionsWithStepsOrTheRaceGetAFile() {
        assertTrue(FitWorkout.hasWorkout(session()))
        assertTrue(FitWorkout.hasWorkout(session(WorkoutType.RACE, "10K race", steps = false)))
        assertFalse(FitWorkout.hasWorkout(session(steps = false)))
        assertFalse(FitWorkout.hasWorkout(session(WorkoutType.REST)))
        assertFalse(FitWorkout.hasWorkout(session(WorkoutType.CROSS_TRAINING)))
        assertNull(FitWorkout.encode(session(steps = false)))
    }

    @Test
    fun namesAreShortAscii() {
        assertEquals("4 x 1.6 km T -", FitWorkout.name(session(title = "4 × 1.6 km T — cruise")))
        assertEquals("Fcil run", FitWorkout.name(session(title = "Fácil  run")))
        assertEquals("long", FitWorkout.name(session(WorkoutType.LONG, "✓")))
        assertTrue(FitWorkout.name(session(title = "A".repeat(40))).length <= FitWorkout.MAX_NAME_LENGTH)
    }

    @Test
    fun fileNamesAreDatedSlugs() {
        val s = session(title = "Threshold: 4 × 1.6 km T w/1 min jg")
        assertEquals("2026-07-14-threshold-4-x-1-6-km-t-w-1-min-jg.fit", FitWorkout.fileName(s, "2026-07-14"))
        assertEquals("2026-07-14-easy-45-min-2.fit", FitWorkout.fileName(session(), "2026-07-14T06:00:00Z", 1))
        assertEquals("2026-07-14-easy.fit", FitWorkout.fileName(session(title = "✓"), "2026-07-14"))
    }

    @Test
    fun theSameSessionGivesTheSameBytesAndAValidCrc() {
        val a = FitWorkout.encode(session())!!
        assertContentEquals(a, FitWorkout.encode(session())!!)
        assertEquals(0, FitWorkout.crc(a))
    }
}
