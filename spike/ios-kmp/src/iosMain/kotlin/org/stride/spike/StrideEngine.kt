package org.stride.spike

/*
 * THROWAWAY spike of the Swift-facing facade (ADR 0012; the real one is IOS-014). Only plain types
 * cross the bridge: Double, Int (Int32 in Swift), Boolean, String and List (a Swift array). No
 * nullable boxed numbers (KotlinInt?), no sealed hierarchies, no kotlinx-serialization types.
 * Property names avoid NSObject selectors: a `zone` property clashed with `NSObject.zone()` in the
 * first run (Swift saw a function), so rows use `lane`.
 * Swift calls `StrideEngine.shared.paces(vdot:)`; it never sees `danielsPaces` or `DanielsPaces`.
 */

/** One Daniels pace in the three units the tables print. */
class PaceRow(val lane: String, val secPerKm: Double, val secPerMile: Double, val secPer400: Double)

/** One rep split in whole seconds. Splits the book leaves blank are omitted, not null. */
class SplitRow(val lane: String, val distance: String, val seconds: Int)

/** Daniels E/M/T/I/R paces and splits for one VDOT. */
class TrainingPaces(val vdot: Double, val outOfTable: Boolean, val rows: List<PaceRow>, val splits: List<SplitRow>)

object StrideEngine {
    /** Daniels Table 5.2 paces. Throws (a Swift `throws`) on NaN instead of crashing the app. */
    @Throws(IllegalArgumentException::class)
    fun paces(vdot: Double): TrainingPaces {
        val p = danielsPaces(vdot)
        fun row(lane: String, s: PaceSet) = PaceRow(lane, s.secPerKm, s.secPerMile, s.secPer400)
        val splits = buildList {
            fun add(lane: String, distance: String, seconds: Int?) {
                if (seconds != null) add(SplitRow(lane, distance, seconds))
            }
            p.splits.threshold.let {
                add("T", "400m", it.m400)
                add("T", "1000m", it.m1000)
                add("T", "mile", it.mile)
            }
            p.splits.interval.let {
                add("I", "400m", it.m400)
                add("I", "1000m", it.m1000)
                add("I", "1200m", it.m1200)
                add("I", "mile", it.mile)
            }
            p.splits.repetition.let {
                add("R", "200m", it.m200)
                add("R", "300m", it.m300)
                add("R", "400m", it.m400)
                add("R", "600m", it.m600)
                add("R", "800m", it.m800)
            }
        }
        return TrainingPaces(
            vdot = p.vdot,
            outOfTable = p.outOfTable,
            rows = listOf(
                row("E-fast", p.easy.fast),
                row("E-slow", p.easy.slow),
                row("M", p.marathon),
                row("T", p.threshold),
                row("I", p.interval),
                row("R", p.repetition)
            ),
            splits = splits
        )
    }
}
