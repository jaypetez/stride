package org.stride.core.science.plan

import org.stride.core.science.model.WorkoutSuggestion

/**
 * Any hard work, however little: a hard type, or M, T, I or R steps, which a long warm-up and cool-down can hide from
 * [isPlannedQuality]. A held day has none of it. Strides do not count, in an easy run they stay.
 * Mirrors disruptions.ts#hasHardWork.
 */
fun hasHardWork(s: WorkoutSuggestion): Boolean {
    if (!isAdaptableRun(s)) return false
    if (isPlannedQuality(s) || TYPE_LEVEL.getValue(s.type) > 0) return true
    val work = sessionWorkVolume(s.steps.orEmpty())
    return listOf(work.m, work.t, work.i, work.r).any { it.bouts > 0 }
}
