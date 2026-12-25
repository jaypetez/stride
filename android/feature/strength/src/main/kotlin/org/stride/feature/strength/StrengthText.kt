package org.stride.feature.strength

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import org.stride.core.designsystem.theme.StrideTone
import org.stride.core.science.strength.StrengthDropReason
import org.stride.core.science.strength.StrengthItem
import org.stride.core.science.strength.StrengthNote
import org.stride.core.science.strength.StrengthOption
import org.stride.core.science.strength.StrengthSide
import org.stride.core.science.strength.StrengthStatus
import org.stride.core.science.strength.StrengthStep
import org.stride.core.science.strength.StrengthTiming
import org.stride.core.science.strength.strengthExercise

internal val StrengthTiming.textRes: Int
    get() = when (this) {
        StrengthTiming.AFTER_RUN -> R.string.strength_timing_after_run
        StrengthTiming.EASY_DAY -> R.string.strength_timing_easy_day
        StrengthTiming.FREE -> R.string.strength_timing_free
    }

internal val StrengthDropReason.textRes: Int
    get() = when (this) {
        StrengthDropReason.HALTED -> R.string.strength_drop_halted
        StrengthDropReason.PAIN -> R.string.strength_drop_pain
        StrengthDropReason.ILLNESS -> R.string.strength_drop_illness
        StrengthDropReason.READINESS -> R.string.strength_drop_readiness
    }

internal val StrengthNote.textRes: Int
    get() = when (this) {
        StrengthNote.INTRO -> R.string.strength_note_intro
        StrengthNote.PEAK -> R.string.strength_note_peak
        StrengthNote.LIGHT -> R.string.strength_note_light
        StrengthNote.RACE -> R.string.strength_note_race
        StrengthNote.NO_ROOM -> R.string.strength_note_no_room
    }

internal val StrengthStatus.textRes: Int
    get() = when (this) {
        StrengthStatus.PLANNED -> R.string.strength_status_planned
        StrengthStatus.DONE -> R.string.strength_status_done
        StrengthStatus.DROPPED -> R.string.strength_status_dropped
        StrengthStatus.MISSED -> R.string.strength_status_missed
    }

internal val StrengthStatus.tone: StrideTone
    get() = when (this) {
        StrengthStatus.PLANNED -> StrideTone.Accent
        StrengthStatus.DONE -> StrideTone.Positive
        StrengthStatus.DROPPED -> StrideTone.Caution
        StrengthStatus.MISSED -> StrideTone.Neutral
    }

/** "3 × 10 reps each side" */
@Composable
internal fun doseText(item: StrengthItem): String {
    val seconds = item.seconds
    val reps = item.reps ?: 0
    val dose = when {
        seconds == null -> pluralStringResource(R.plurals.strength_dose_reps, reps, item.sets, reps)
        item.sets == 1 -> pluralStringResource(R.plurals.strength_dose_one_set, seconds, seconds)
        else -> pluralStringResource(R.plurals.strength_dose_seconds, seconds, item.sets, seconds)
    }
    return if (strengthExercise(item.exerciseId).perSide) stringResource(R.string.strength_dose_each_side, dose) else dose
}

/** "Set 1 of 3 · Left side"; only the side when there is one set, and null when there is neither. */
@Composable
internal fun setText(step: StrengthStep): String? {
    val set = if (step.sets > 1) stringResource(R.string.strength_set, step.set, step.sets) else null
    val side = when (step.side) {
        StrengthSide.LEFT -> stringResource(R.string.strength_side_left)
        StrengthSide.RIGHT -> stringResource(R.string.strength_side_right)
        null -> return set
    }
    return if (set == null) side else stringResource(R.string.strength_set_side, set, side)
}

/** The name and cue of the exercise done the chosen way. */
internal fun exerciseAt(exerciseId: String, level: StrengthLevel?): StrengthOption {
    val exercise = strengthExercise(exerciseId)
    return when (level) {
        StrengthLevel.EASIER -> exercise.easier
        StrengthLevel.HARDER -> exercise.harder
        StrengthLevel.STANDARD, null -> StrengthOption(exercise.name, exercise.cue)
    }
}
