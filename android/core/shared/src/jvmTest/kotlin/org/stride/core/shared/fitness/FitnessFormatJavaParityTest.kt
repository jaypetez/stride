package org.stride.core.shared.fitness

import java.util.Locale
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** [FitnessFormat.number] prints what Android's `Format.number` (`"%.Nf".format(Locale.ROOT, v)`) prints. */
class FitnessFormatJavaParityTest {
    @Test
    fun numberMatchesJavaFormatter() {
        val random = Random(44)
        val values = buildList {
            repeat(20_000) { add((random.nextDouble() - 0.3) * 200) }
            repeat(5_000) { add(random.nextInt(-20_000, 20_000) / 1000.0) }
            repeat(2_000) { add(random.nextInt(0, 2_000) / 8.0) }
            addAll(listOf(0.0, -0.0, 2.675, 1.005, 0.15, 0.125, 1e-7, 123456.785, 99.95, 9.995, 0.05, 1.45))
        }
        for (v in values) {
            for (d in 0..3) {
                assertEquals(String.format(Locale.ROOT, "%.${d}f", v), FitnessFormat.number(v, d), "$v at $d decimals")
            }
        }
    }
}
