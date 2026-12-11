package org.stride.spike

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Runs on JVM (`jvmTest`) and on the iOS simulator (`iosSimulatorArm64Test`): the same Kotlin, the
 * same expected values. They are the `danielsPaces` "vdot 50" case of
 * contracts/science-golden/daniels-paces.json (the spike hard-codes them; IOS-012 reads the file).
 */
class DanielsSpikeTest {
    private fun near(expected: Double, actual: Double) =
        assertTrue(abs(expected - actual) <= maxOf(1e-9, 1e-6 * abs(expected)), "expected $expected, got $actual")

    @Test
    fun vdot50MatchesTheGolden() {
        val p = danielsPaces(50.0)
        near(296.43915110184673, p.easy.fast.secPerKm)
        near(333.97562078651316, p.easy.slow.secPerKm)
        near(271.11605060200196, p.marathon.secPerKm)
        near(255.19714141950425, p.threshold.secPerKm)
        near(234.85734260699257, p.interval.secPerKm)
        near(93.55420323775135, p.interval.secPer400)
        near(218.8855080943784, p.repetition.secPerKm)
        // Daniels' Running Formula Table 5.2, VDOT 50.
        assertEquals(ThresholdSplits(m400 = 102, m1000 = 255, mile = 411), p.splits.threshold)
        assertEquals(IntervalSplits(m400 = 94, m1000 = 235, m1200 = 281, mile = null), p.splits.interval)
        assertEquals(RepetitionSplits(m200 = 44, m300 = 66, m400 = 88, m600 = null, m800 = null), p.splits.repetition)
    }

    @Test
    fun jsRoundTiesUp() {
        assertEquals(3.0, jsRound(2.5))
        assertEquals(-2.0, jsRound(-2.5))
        assertEquals(0.0, jsRound(0.49999999999999994))
    }
}
