package org.stride.core.science.plan

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys

/**
 * The post-race guardrail (AGENTS.md rule 2) over distance x usual week x random check-ins: only rest and easy
 * running, never shorter than planned, and a check-in only ever eases the block.
 */
class RecoveryGuardrailTest {
    @Test
    fun everyBlockPassesWhateverTheCheckIns() {
        val random = Random(20260719)
        for (distance in listOf(5_000.0, 10_000.0, 21_097.0, 42_195.0, 80_000.0)) {
            for (usual in listOf(0.0, 60.0, 150.0, 300.0, 700.0)) {
                repeat(12) {
                    val day = random.nextInt(45)
                    val signals = (1..day).mapNotNull { i ->
                        val date = DateKeys.addDays(RACE, i)
                        when (random.nextInt(16)) {
                            0 -> RecoverySignal(date, pain = true)
                            1 -> RecoverySignal(date, lowReadiness = true)
                            2 -> RecoverySignal(date, illness = IllnessKind.entries.random(random))
                            else -> null
                        }
                    }
                    val clean = recoveryBlock(RecoveryParams(RACE, distance, DateKeys.addDays(RACE, day), usual))
                    val block = recoveryBlock(RecoveryParams(RACE, distance, DateKeys.addDays(RACE, day), usual, signals))
                    assertEquals(emptyList(), validateRecoveryBlock(block, usual))
                    assertTrue(block.days.all { it.type == WorkoutType.REST || it.type == WorkoutType.EASY })
                    assertTrue(block.endDate >= clean.endDate)
                    assertTrue(block.days.sumOf { it.maxMinutes } <= clean.days.sumOf { it.maxMinutes })
                }
            }
        }
    }

    @Test
    fun aQualitySessionInsideTheBlockIsCaught() {
        val block = recoveryBlock(RecoveryParams(RACE, 42_195.0, RACE))
        val hard = block.copy(days = block.days.mapIndexed { i, d -> if (i == 20) d.copy(type = WorkoutType.INTERVAL) else d })
        assertEquals(listOf(RecoveryViolation(RecoveryRule.QUALITY, "2026-08-09")), validateRecoveryBlock(hard))
    }

    private companion object {
        const val RACE = "2026-07-19"
    }
}
