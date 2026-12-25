package org.stride.core.science.strength

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.util.jsMathRound

/*
 * The fixed strength, mobility and warm-up library (RVP). Mirrors packages/core/src/coach/strength-library.ts; the
 * golden strength.json pins it.
 *
 * What the evidence supports: strength work two or three times a week moderately improves running economy
 * (Llanos-Lagos 2024, Eihara 2022). It does not support a promise of fewer injuries (Wu 2024), so no text here makes
 * one. The doses are common coaching practice, not trial results: engineering defaults. General information, not
 * medical advice.
 */

@Serializable
enum class StrengthEquipment(val wire: String) {
    @SerialName("none")
    NONE("none"),

    /** Bands or dumbbells. */
    @SerialName("light")
    LIGHT("light"),

    @SerialName("gym")
    GYM("gym")
}

/** The plan's phase as strength work sees it; [LIGHT] is a taper or recovery week. */
@Serializable
enum class StrengthPhase(val wire: String) {
    @SerialName("foundation")
    FOUNDATION("foundation"),

    @SerialName("build")
    BUILD("build"),

    @SerialName("peak")
    PEAK("peak"),

    @SerialName("light")
    LIGHT("light")
}

@Serializable
enum class StrengthVariant(val wire: String) {
    @SerialName("a")
    A("a"),

    @SerialName("b")
    B("b")
}

@Serializable
enum class StrengthKind {
    @SerialName("strength")
    STRENGTH,

    @SerialName("mobility")
    MOBILITY,

    @SerialName("warmup")
    WARMUP
}

/** The session lengths on offer, minutes. */
val STRENGTH_MINUTES: List<Int> = listOf(10, 20, 35)

/** An easier or harder way to do an exercise. */
@Serializable
data class StrengthOption(val name: String, val cue: String)

@Serializable
data class StrengthExercise(
    val id: String,
    val name: String,
    /** One line on how to do it. */
    val cue: String,
    /** Done once per side. */
    val perSide: Boolean,
    val easier: StrengthOption,
    val harder: StrengthOption
)

/** One exercise in a session with its dose: exactly one of [reps] and [seconds] is set. */
@Serializable
data class StrengthItem(
    val exerciseId: String,
    val sets: Int,
    val reps: Int? = null,
    val seconds: Int? = null,
    val restSec: Int,
    /** How hard, in words. */
    val effort: String,
    /** Part of the warm-up. */
    val warmup: Boolean
)

@Serializable
data class StrengthSession(
    val id: String,
    val kind: StrengthKind,
    val name: String,
    /** About how long it takes, whole minutes. */
    val minutes: Int,
    val estimatedSec: Int,
    val items: List<StrengthItem>
)

@Serializable
enum class StrengthStepKind {
    @SerialName("work")
    WORK,

    @SerialName("rest")
    REST
}

@Serializable
enum class StrengthSide {
    @SerialName("left")
    LEFT,

    @SerialName("right")
    RIGHT
}

/** One thing to do in a followed session: a set (one side of it) or a rest. */
@Serializable
data class StrengthStep(
    val kind: StrengthStepKind,
    /** The item this belongs to; a rest belongs to the item just done. */
    val item: Int,
    /** 1-based. */
    val set: Int,
    val sets: Int,
    val side: StrengthSide? = null,
    val reps: Int? = null,
    /** Length of a timed set or a rest; null for a set counted in reps. */
    val seconds: Int? = null
)

/** Seconds one controlled rep takes, for the time estimate. Engineering default. */
const val STRENGTH_SEC_PER_REP = 3

/** Most sets of anything in a 10-minute session. Engineering default. */
const val STRENGTH_SHORT_MAX_SETS = 2

/** Longest session in the first weeks and in a taper, minutes. Engineering default. */
const val STRENGTH_EASED_MAX_MINUTES = 20

private const val SHORT_MINUTES = 10

private val BY_ID: Map<String, StrengthExercise> by lazy { STRENGTH_EXERCISES.associateBy { it.id } }

/** The exercise with this id; throws for an id the library does not have. */
fun strengthExercise(id: String): StrengthExercise = requireNotNull(BY_ID[id]) { "unknown strength exercise: $id" }

private enum class Role { MAIN, EXTRA, CALF, HOLD, HOP }

/** [amount] is reps or seconds. */
private class Dose(val sets: Int, val amount: Int, val restSec: Int)

private fun mainDose(phase: StrengthPhase, equipment: StrengthEquipment): Dose {
    val (none, light, gym) = when (phase) {
        StrengthPhase.FOUNDATION -> Triple(Dose(3, 12, 45), Dose(3, 10, 60), Dose(3, 8, 90))

        // Heavy, low reps with equipment: the dose the running-economy trials used.
        StrengthPhase.BUILD -> Triple(Dose(3, 10, 60), Dose(3, 8, 75), Dose(4, 5, 120))

        // Fewer sets, same effort.
        StrengthPhase.PEAK -> Triple(Dose(2, 10, 60), Dose(2, 8, 75), Dose(3, 4, 120))

        StrengthPhase.LIGHT -> Triple(Dose(2, 8, 45), Dose(2, 8, 60), Dose(2, 5, 90))
    }
    return when (equipment) {
        StrengthEquipment.NONE -> none
        StrengthEquipment.LIGHT -> light
        StrengthEquipment.GYM -> gym
    }
}

/** The dose of a role in each phase; a phase without one leaves the role out. */
private val DOSES: Map<Role, Map<StrengthPhase, Dose>> = mapOf(
    Role.EXTRA to mapOf(
        StrengthPhase.FOUNDATION to Dose(2, 12, 30),
        StrengthPhase.BUILD to Dose(3, 10, 45),
        StrengthPhase.PEAK to Dose(2, 8, 45),
        StrengthPhase.LIGHT to Dose(1, 10, 30)
    ),
    Role.CALF to mapOf(
        StrengthPhase.FOUNDATION to Dose(2, 12, 30),
        StrengthPhase.BUILD to Dose(3, 12, 30),
        StrengthPhase.PEAK to Dose(2, 12, 30),
        StrengthPhase.LIGHT to Dose(1, 12, 30)
    ),
    Role.HOLD to mapOf(
        StrengthPhase.FOUNDATION to Dose(2, 20, 30),
        StrengthPhase.BUILD to Dose(3, 30, 30),
        StrengthPhase.PEAK to Dose(2, 30, 30),
        StrengthPhase.LIGHT to Dose(1, 20, 30)
    ),
    Role.HOP to mapOf(StrengthPhase.BUILD to Dose(3, 15, 45), StrengthPhase.PEAK to Dose(2, 15, 45))
)

private fun dose(role: Role, phase: StrengthPhase, equipment: StrengthEquipment): Dose? =
    if (role == Role.MAIN) mainDose(phase, equipment) else DOSES[role]?.get(phase)

private const val EFFORT_WARMUP = "Easy and loose"
private const val EFFORT_MOBILITY = "Gentle: a mild stretch, never pain"

private fun effort(role: Role, phase: StrengthPhase, intro: Boolean): String = when {
    role == Role.HOLD -> "Steady: keep breathing, stop before you lose the shape"
    role == Role.HOP -> "Light and springy, never tiring"
    intro -> "Easy: stop when you could still do 5 more"
    phase == StrengthPhase.FOUNDATION -> "Comfortable: stop when you could still do 4 more"
    phase == StrengthPhase.BUILD -> "Hard: stop when you could still do 2 more"
    phase == StrengthPhase.PEAK -> "Hard but crisp: stop when you could still do 3 more"
    else -> "Light: stop when you could still do 5 more"
}

/** The exercises of a session in order of importance; a short session takes the first that fit. */
private fun slots(equipment: StrengthEquipment, variant: StrengthVariant): List<Pair<Role, String>> {
    val a = variant == StrengthVariant.A
    val main = when (equipment) {
        StrengthEquipment.NONE -> if (a) {
            listOf(
                Role.MAIN to "squat",
                Role.EXTRA to "single-leg-bridge",
                Role.CALF to "calf-raise",
                Role.HOLD to "side-plank",
                Role.MAIN to "reverse-lunge",
                Role.EXTRA to "push-up",
                Role.EXTRA to "side-leg-raise",
                Role.EXTRA to "dead-bug"
            )
        } else {
            listOf(
                Role.MAIN to "split-squat",
                Role.CALF to "bent-knee-calf-raise",
                Role.HOLD to "plank",
                Role.EXTRA to "single-leg-hinge",
                Role.EXTRA to "bird-dog",
                Role.MAIN to "squat",
                Role.EXTRA to "push-up",
                Role.EXTRA to "side-leg-raise"
            )
        }

        StrengthEquipment.LIGHT -> if (a) {
            listOf(
                Role.MAIN to "goblet-squat",
                Role.MAIN to "dumbbell-deadlift",
                Role.CALF to "weighted-calf-raise",
                Role.HOLD to "side-plank",
                Role.EXTRA to "row",
                Role.EXTRA to "band-side-step",
                Role.EXTRA to "push-up",
                Role.EXTRA to "dead-bug"
            )
        } else {
            listOf(
                Role.MAIN to "dumbbell-split-squat",
                Role.CALF to "bent-knee-calf-raise",
                Role.HOLD to "plank",
                Role.EXTRA to "dumbbell-single-leg-deadlift",
                Role.MAIN to "dumbbell-step-up",
                Role.EXTRA to "overhead-press",
                Role.EXTRA to "bird-dog",
                Role.EXTRA to "band-side-step"
            )
        }

        StrengthEquipment.GYM -> if (a) {
            listOf(
                Role.MAIN to "barbell-squat",
                Role.MAIN to "romanian-deadlift",
                Role.CALF to "machine-calf-raise",
                Role.HOLD to "side-plank",
                Role.EXTRA to "seated-row",
                Role.EXTRA to "dumbbell-step-up",
                Role.EXTRA to "dead-bug",
                Role.EXTRA to "push-up"
            )
        } else {
            listOf(
                Role.MAIN to "deadlift",
                Role.CALF to "seated-calf-raise",
                Role.HOLD to "plank",
                Role.EXTRA to "dumbbell-split-squat",
                Role.EXTRA to "hip-thrust",
                Role.EXTRA to "pulldown",
                Role.EXTRA to "pallof-press",
                Role.EXTRA to "bird-dog"
            )
        }
    }
    return listOf(Role.HOP to "ankle-hops") + main
}

private fun warmup(minutes: Int): List<Pair<String, Int>> = when (minutes) {
    SHORT_MINUTES -> listOf("march" to 60)
    STRENGTH_EASED_MAX_MINUTES -> listOf("march" to 60, "easy-squats" to 30, "leg-swings" to 20)
    else -> listOf("march" to 90, "easy-squats" to 45, "leg-swings" to 30, "walking-lunge" to 45)
}

/** One timed round without a rest: warm-up and mobility items. */
private fun timed(exerciseId: String, seconds: Int, effort: String, warmup: Boolean) =
    StrengthItem(exerciseId, sets = 1, seconds = seconds, restSec = 0, effort = effort, warmup = warmup)

private fun StrengthItem.workSec(): Int = seconds ?: ((reps ?: 0) * STRENGTH_SEC_PER_REP)

private fun StrengthItem.totalSec(): Int = sets * (workSec() * (if (strengthExercise(exerciseId).perSide) 2 else 1) + restSec)

/** The steps of [items] in order. There is no rest between the two sides of a set, or after the last set. */
fun strengthSteps(items: List<StrengthItem>): List<StrengthStep> {
    val steps = items.flatMapIndexed { index, item ->
        val sides = if (strengthExercise(item.exerciseId).perSide) listOf(StrengthSide.LEFT, StrengthSide.RIGHT) else listOf(null)
        (1..item.sets).flatMap { set ->
            val work = sides.map { side -> StrengthStep(StrengthStepKind.WORK, index, set, item.sets, side, item.reps, item.seconds) }
            if (item.restSec > 0) work + StrengthStep(StrengthStepKind.REST, index, set, item.sets, seconds = item.restSec) else work
        }
    }
    return if (steps.lastOrNull()?.kind == StrengthStepKind.REST) steps.dropLast(1) else steps
}

private fun finish(id: String, kind: StrengthKind, name: String, items: List<StrengthItem>): StrengthSession {
    val sec = strengthSteps(items).sumOf { it.seconds ?: ((it.reps ?: 0) * STRENGTH_SEC_PER_REP) }
    return StrengthSession(id, kind, name, minutes = jsMathRound(sec / 60.0).toInt(), estimatedSec = sec, items = items)
}

@Serializable
data class StrengthSessionSpec(
    val phase: StrengthPhase,
    val equipment: StrengthEquipment,
    /** One of [STRENGTH_MINUTES]. */
    val minutes: Int,
    val variant: StrengthVariant,
    /** The first weeks of strength work: fewer sets, less effort, no hops, at most 20 minutes. */
    val intro: Boolean
)

/** The session's id, `strength.<phase>.<equipment>.<minutes>.<variant>[.intro]`; [strengthSession] reads it back. */
fun strengthSessionId(spec: StrengthSessionSpec): String {
    val id = "strength.${spec.phase.wire}.${spec.equipment.wire}.${spec.minutes}.${spec.variant.wire}"
    return if (spec.intro) "$id.intro" else id
}

/**
 * The strength session for a phase, equipment and length: a warm-up, then the exercises in order of importance as long
 * as they fit the time. The estimate never exceeds the chosen length.
 */
fun buildStrengthSession(spec: StrengthSessionSpec): StrengthSession {
    val (phase, equipment) = spec
    val eased = spec.intro || phase == StrengthPhase.LIGHT
    val minutes = if (eased) minOf(spec.minutes, STRENGTH_EASED_MAX_MINUTES) else spec.minutes
    val items = warmup(minutes).map { (id, sec) -> timed(id, sec, EFFORT_WARMUP, warmup = true) }.toMutableList()
    var left = minutes * 60 - items.sumOf { it.totalSec() }
    // Hops need fresh legs and some weeks of strength work first.
    val hops = !spec.intro && minutes >= STRENGTH_EASED_MAX_MINUTES
    slots(equipment, spec.variant).filter { (role, _) -> role != Role.HOP || hops }.forEach { (role, exerciseId) ->
        val dose = dose(role, phase, equipment) ?: return@forEach
        val sets = if (spec.intro) maxOf(1, dose.sets - 1) else dose.sets
        val isTimed = role == Role.HOLD || role == Role.HOP
        val item = StrengthItem(
            exerciseId = exerciseId,
            sets = if (minutes == SHORT_MINUTES) minOf(sets, STRENGTH_SHORT_MAX_SETS) else sets,
            reps = dose.amount.takeUnless { isTimed },
            seconds = dose.amount.takeIf { isTimed },
            restSec = dose.restSec,
            effort = effort(role, phase, spec.intro),
            warmup = false
        )
        val sec = item.totalSec()
        if (sec <= left) {
            items += item
            left -= sec
        }
    }
    return finish(
        id = strengthSessionId(spec.copy(minutes = minutes)),
        kind = StrengthKind.STRENGTH,
        name = "Strength ${spec.variant.name}",
        items = items
    )
}

private fun routine(id: String, kind: StrengthKind, name: String, vararg items: Pair<String, Int>): StrengthSession {
    val warmup = kind == StrengthKind.WARMUP
    val effort = if (warmup) EFFORT_WARMUP else EFFORT_MOBILITY
    return finish(id, kind, name, items.map { (exerciseId, sec) -> timed(exerciseId, sec, effort, warmup) })
}

/** The warm-up and mobility routines: always available, never scheduled. */
val STRENGTH_ROUTINES: List<StrengthSession> by lazy {
    listOf(
        routine(
            "warmup.easy",
            StrengthKind.WARMUP,
            "Before an easy run",
            "march" to 45,
            "ankle-rocks" to 20,
            "leg-swings" to 20,
            "easy-squats" to 30
        ),
        routine(
            "warmup.quality",
            StrengthKind.WARMUP,
            "Before a hard run",
            "ankle-rocks" to 20,
            "leg-swings" to 25,
            "side-leg-swings" to 25,
            "walking-lunge" to 40,
            "skips" to 30,
            "butt-kicks" to 30,
            "ankle-hops" to 15
        ),
        routine(
            "mobility.hips",
            StrengthKind.MOBILITY,
            "Hips and ankles",
            "ankle-rocks" to 40,
            "calf-stretch" to 40,
            "hip-flexor-stretch" to 45,
            "hip-switches" to 60,
            "hamstring-floss" to 40
        ),
        routine(
            "mobility.full",
            StrengthKind.MOBILITY,
            "Whole body",
            "cat-cow" to 60,
            "open-book" to 40,
            "lunge-twist" to 40,
            "hip-switches" to 60,
            "hamstring-floss" to 40,
            "calf-stretch" to 40,
            "child-pose" to 60
        )
    )
}

/** The session or routine with this [id], or null when there is none. */
fun strengthSession(id: String): StrengthSession? = STRENGTH_ROUTINES.firstOrNull { it.id == id } ?: scheduledSession(id)

private fun scheduledSession(id: String): StrengthSession? {
    val spec = sessionSpec(id.split('.')) ?: return null
    return buildStrengthSession(spec).takeIf { it.id == id }
}

@Suppress("ReturnCount") // one per part of the id
private fun sessionSpec(parts: List<String>): StrengthSessionSpec? = StrengthSessionSpec(
    phase = StrengthPhase.entries.firstOrNull { it.wire == parts.getOrNull(1) } ?: return null,
    equipment = StrengthEquipment.entries.firstOrNull { it.wire == parts.getOrNull(2) } ?: return null,
    minutes = STRENGTH_MINUTES.firstOrNull { it.toString() == parts.getOrNull(3) } ?: return null,
    variant = StrengthVariant.entries.firstOrNull { it.wire == parts.getOrNull(4) } ?: return null,
    intro = parts.getOrNull(5) == "intro"
)
