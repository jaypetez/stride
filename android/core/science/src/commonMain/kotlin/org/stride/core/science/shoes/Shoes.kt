package org.stride.core.science.shoes

import kotlin.math.floor
import kotlin.math.max
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.model.SportType
import org.stride.core.science.util.jsRound

/*
 * Shoe mileage for shoes the runner keeps by hand (RVP-082). Mirrors packages/core/src/shoes/index.ts without its Strava
 * half; the golden shoes.json pins it. A run is in the shoe picked for it, else in the shoe that was the default when the
 * run started. Bookkeeping only: it says how far a pair has gone, never what that means for the runner's body.
 */

/** The limit a new shoe starts with, km. */
const val DEFAULT_SHOE_RETIRE_KM = 700.0

/** From this share of its limit on, a shoe is to be retired soon. */
const val SHOE_WARN_FRACTION = 0.9

/** The highest limit, and the most a shoe can start with, km. */
const val MAX_SHOE_RETIRE_KM = 5000.0

/** One pair, as the runner entered it. */
@Serializable
data class Shoe(
    val id: String,
    val name: String,
    /** The default shoe now. */
    val primary: Boolean = false,
    val retired: Boolean = false,
    val retireLimitKm: Double = DEFAULT_SHOE_RETIRE_KM,
    /** What it had run before it was added. */
    val startKm: Double = 0.0
)

/** What the ledger needs of an activity. */
@Serializable
data class ShoeRun(
    val id: String,
    val startSec: Long,
    @SerialName("sportType") val sport: SportType,
    @SerialName("distance") val distanceM: Double
)

/** The runner's own choice for one run; a null [shoeId] is none of their shoes. */
@Serializable
data class ShoePick(val activityId: String, val shoeId: String? = null)

/** From [fromSec] (epoch seconds) on, runs without a pick are in [shoeId]; null is in no shoe. */
@Serializable
data class ShoeDefault(val fromSec: Long, val shoeId: String? = null)

@Serializable
enum class ShoeStatus {
    @SerialName("ok")
    OK,

    /** At least [SHOE_WARN_FRACTION] of the limit: to be retired soon. */
    @SerialName("warn")
    WARN,

    /** At the limit or past it. */
    @SerialName("retire")
    RETIRE
}

/** A shoe's distance against its limit. */
@Serializable
data class ShoeMileage(
    val id: String,
    val name: String,
    val primary: Boolean,
    val retired: Boolean,
    val retireLimitKm: Double,
    /** With what it had when it was added, km, one decimal. */
    val distanceKm: Double,
    /** Its runs alone, km, one decimal. */
    val ledgerKm: Double,
    val activityCount: Int,
    /** Distance over limit, 3 decimals; can be over 1. */
    val fraction: Double,
    /** Whole percent of the limit; can be over 100. */
    val percent: Int,
    /** Left before the limit, km; 0 once it is reached. */
    val remainingKm: Double,
    val status: ShoeStatus
)

object Shoes {
    /** Sports whose distance counts for a shoe. */
    val SPORTS: Set<SportType> =
        setOf(SportType.RUN, SportType.TRAIL_RUN, SportType.TREADMILL_RUN, SportType.WALK, SportType.HIKE)

    /** Those that go to the default shoe by themselves; a walk or hike has to be picked. */
    private val DEFAULT_SPORTS = setOf(SportType.RUN, SportType.TRAIL_RUN, SportType.TREADMILL_RUN)

    /** The default at [atSec]; null when there was none. */
    fun defaultAt(
        defaults: List<ShoeDefault>,
        atSec: Long
    ): String? = defaults.filter { it.fromSec <= atSec }.maxByOrNull { it.fromSec }?.shoeId

    /** The shoe [run] was done in, given its own [pick] if it has one; null for none. */
    fun shoeOf(run: ShoeRun, pick: ShoePick?, defaults: List<ShoeDefault>): String? = when {
        pick != null -> pick.shoeId
        run.sport in DEFAULT_SPORTS -> defaultAt(defaults, run.startSec)
        else -> null
    }

    /**
     * Every shoe's mileage over [runs]: the ones in use before the retired ones, the default first, then the most run, then
     * by name.
     */
    fun report(shoes: List<Shoe>, runs: List<ShoeRun>, picks: List<ShoePick>, defaults: List<ShoeDefault>): List<ShoeMileage> {
        val byRun = picks.associateBy { it.activityId }
        val km = runs.filter { it.sport in SPORTS && it.distanceM > 0 }
            .groupBy({ shoeOf(it, byRun[it.id], defaults) }, { round(it.distanceM / METRES_PER_KM, 3) })
        return shoes.map { mileage(it, km[it.id].orEmpty()) }.sortedWith(
            compareBy<ShoeMileage> { it.retired }
                .thenByDescending { it.primary }
                .thenByDescending { it.distanceKm }
                .thenBy { it.name.lowercase() }
        )
    }

    /** Below 90% of the limit `ok`, from there `warn`, at the limit `retire`. */
    fun status(fraction: Double): ShoeStatus = when {
        fraction >= 1 -> ShoeStatus.RETIRE
        fraction >= SHOE_WARN_FRACTION -> ShoeStatus.WARN
        else -> ShoeStatus.OK
    }

    /**
     * The default becomes [shoeId] (null: none) at [nowSec]. Runs that started before keep the shoe they had. When there
     * was no default, the new one counts from the start of today ([daySec]), so a run done this morning is in it.
     */
    fun changeDefault(defaults: List<ShoeDefault>, shoeId: String?, nowSec: Long, daySec: Long): List<ShoeDefault> {
        // A change after now can only come from a clock that was set back.
        val past = defaults.filter { it.fromSec <= nowSec }.sortedBy { it.fromSec }
        val last = past.lastOrNull()
        if (last?.shoeId == shoeId) return past
        val from = if (last?.shoeId != null) nowSec else max(daySec, last?.fromSec ?: daySec)
        return past.filter { it.fromSec < from } + ShoeDefault(from, shoeId)
    }

    /**
     * The changes without a deleted shoe. When it is the default, its time as that ends at [nowSec], so the next default
     * does not take the runs done in it today; the time it had is then in no shoe.
     */
    fun deleteDefault(defaults: List<ShoeDefault>, shoeId: String, nowSec: Long): List<ShoeDefault> {
        val ended = if (defaultAt(defaults, nowSec) == shoeId) changeDefault(defaults, null, nowSec, nowSec) else defaults
        return ended.map { if (it.shoeId == shoeId) it.copy(shoeId = null) else it }
    }

    private fun mileage(shoe: Shoe, runsKm: List<Double>): ShoeMileage {
        val ledger = runsKm.sum()
        val distance = shoe.startKm + ledger
        val fraction = distance / shoe.retireLimitKm
        return ShoeMileage(
            id = shoe.id,
            name = shoe.name,
            primary = shoe.primary,
            retired = shoe.retired,
            retireLimitKm = shoe.retireLimitKm,
            distanceKm = round(distance, 1),
            ledgerKm = round(ledger, 1),
            activityCount = runsKm.size,
            fraction = round(fraction, 3),
            percent = floor(fraction * 100).toInt(),
            remainingKm = round(max(0.0, shoe.retireLimitKm - distance), 1),
            status = status(fraction)
        )
    }

    private fun round(n: Double, places: Int): Double {
        var f = 1.0
        repeat(places) { f *= 10 }
        return jsRound(n * f) / f
    }

    private const val METRES_PER_KM = 1000.0
}
