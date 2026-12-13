package org.stride.core.ui.profile

import androidx.annotation.StringRes
import java.time.LocalDate
import kotlinx.datetime.toKotlinLocalDate
import org.stride.core.model.AthleteProfile
import org.stride.core.model.Sex
import org.stride.core.model.UnitSystem
import org.stride.core.shared.profile.ProfileEntry
import org.stride.core.shared.profile.ProfileError
import org.stride.core.shared.profile.ProfileProblem
import org.stride.core.shared.profile.ProfileRaceDistance
import org.stride.core.shared.profile.ProfileRules
import org.stride.core.ui.R
import org.stride.core.ui.UiText

/** Race distances offered for the optional race goal: the shared [ProfileRaceDistance]s with their labels. */
enum class RaceDistance(@StringRes val labelRes: Int, val shared: ProfileRaceDistance) {
    FIVE_K(R.string.race_5k, ProfileRaceDistance.FIVE_K),
    TEN_K(R.string.race_10k, ProfileRaceDistance.TEN_K),
    HALF(R.string.race_half, ProfileRaceDistance.HALF),
    MARATHON(R.string.race_marathon, ProfileRaceDistance.MARATHON);

    val metres: Double get() = shared.metres

    companion object {
        fun of(metres: Double): RaceDistance? = ProfileRaceDistance.of(metres)?.let { d -> entries.first { it.shared == d } }
    }
}

/** The form's fields, as the shared rules name them. */
typealias ProfileField = org.stride.core.shared.profile.ProfileField

/**
 * The editable profile (onboarding and Settings, MVP-013/021). Numbers stay as
 * the text the user typed until [validate] turns them into an [AthleteProfile].
 */
data class ProfileFormState(
    val name: String = "",
    val birthYear: String = "",
    val sex: Sex = Sex.UNSPECIFIED,
    val units: UnitSystem = UnitSystem.METRIC,
    val maxHr: String = "",
    val restingHr: String = "",
    val thresholdHr: String = "",
    val raceDistance: RaceDistance? = null,
    val raceDate: LocalDate? = null
) {
    companion object {
        fun from(profile: AthleteProfile): ProfileFormState = ProfileFormState(
            name = profile.name,
            birthYear = profile.birthYear?.toString().orEmpty(),
            sex = profile.sex,
            units = profile.unitSystem,
            maxHr = profile.maxHr?.toString().orEmpty(),
            restingHr = profile.restingHr?.toString().orEmpty(),
            thresholdHr = profile.thresholdHr?.toString().orEmpty(),
            raceDistance = profile.raceGoal?.let { RaceDistance.of(it.distanceM) },
            raceDate = profile.raceGoal?.date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        )
    }
}

/** Errors by field; [profile] is non-null only when there are none. */
data class ProfileValidation(val errors: Map<ProfileField, UiText>, val profile: AthleteProfile?) {
    val isValid: Boolean get() = errors.isEmpty()
}

/**
 * Validates the form against [today] with the shared rules ([ProfileRules], the same check iOS runs). Fields the
 * form does not edit (threshold pace, race target time) are carried over from [base].
 */
fun ProfileFormState.validate(today: LocalDate, base: AthleteProfile = AthleteProfile()): ProfileValidation {
    val entry = ProfileEntry(
        name = name,
        birthYear = birthYear,
        sex = sex,
        unitSystem = units,
        maxHr = maxHr,
        restingHr = restingHr,
        thresholdHr = thresholdHr,
        raceDistance = raceDistance?.shared,
        raceDate = raceDate?.toKotlinLocalDate()
    )
    val check = ProfileRules.check(entry, today.toKotlinLocalDate(), base)
    return ProfileValidation(check.errors.associate { it.field to it.message() }, check.profile)
}

/** What a number field keeps of [text] as it is typed (the shared rule). */
fun ProfileField.digits(text: String): String = ProfileRules.digits(text, this)

private fun ProfileError.message(): UiText = when (problem) {
    ProfileProblem.NAME_EMPTY -> UiText(R.string.profile_error_name_empty)
    ProfileProblem.NAME_TOO_LONG -> UiText.plural(R.plurals.profile_error_name_long, bound(max), bound(max))
    ProfileProblem.BIRTH_YEAR_EMPTY -> UiText(R.string.profile_error_birth_year_empty)
    ProfileProblem.BIRTH_YEAR_RANGE -> UiText(R.string.profile_error_birth_year_range, bound(min), bound(max))
    ProfileProblem.BPM_RANGE -> UiText(R.string.profile_error_bpm_range, bound(min), bound(max))
    ProfileProblem.THRESHOLD_NOT_BELOW_MAX -> UiText(R.string.profile_error_threshold_above_max)
    ProfileProblem.RESTING_NOT_BELOW_MAX -> UiText(R.string.profile_error_resting_above_max)
    ProfileProblem.RACE_DATE_MISSING -> UiText(R.string.profile_error_race_date_missing)
    ProfileProblem.RACE_DATE_PAST -> UiText(R.string.profile_error_race_date_past)
}

private fun bound(value: Int?): Int = checkNotNull(value) { "the shared profile rules name this bound" }
