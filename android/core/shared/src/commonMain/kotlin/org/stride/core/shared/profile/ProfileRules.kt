package org.stride.core.shared.profile

import kotlin.math.abs
import kotlinx.datetime.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.model.AthleteProfile
import org.stride.core.model.RaceGoal
import org.stride.core.model.Sex
import org.stride.core.model.UnitSystem

/*
 * The profile form's rules (MVP-013 / MVP-021), once for Android and iOS (IOS-040): the plausible ages, heart-rate
 * ranges and race-goal distances, and the check that turns what the user typed into an AthleteProfile. Each app
 * only shows the result in its own words: errors are codes with their bounds, never text.
 */

/** A field of the profile form that can be wrong. */
@Serializable
enum class ProfileField {
    NAME,
    BIRTH_YEAR,
    MAX_HR,
    RESTING_HR,
    THRESHOLD_HR,
    RACE_DATE
}

/** What is wrong with a field; [ProfileError.min] and [ProfileError.max] carry the bounds the message names. */
@Serializable
enum class ProfileProblem {
    NAME_EMPTY,

    /** Longer than [ProfileError.max] characters. */
    NAME_TOO_LONG,
    BIRTH_YEAR_EMPTY,

    /** Not a year between [ProfileError.min] and [ProfileError.max]. */
    BIRTH_YEAR_RANGE,

    /** Not a whole number of bpm between [ProfileError.min] and [ProfileError.max]. */
    BPM_RANGE,
    THRESHOLD_NOT_BELOW_MAX,
    RESTING_NOT_BELOW_MAX,
    RACE_DATE_MISSING,
    RACE_DATE_PAST
}

/** One field's error. */
@Serializable
data class ProfileError(val field: ProfileField, val problem: ProfileProblem, val min: Int? = null, val max: Int? = null)

/** The race distances offered for the optional race goal, in order; [key] names it on every platform. */
@Serializable
enum class ProfileRaceDistance(val key: String, val metres: Double) {
    @SerialName("5k")
    FIVE_K("5k", 5000.0),

    @SerialName("10k")
    TEN_K("10k", 10_000.0),

    @SerialName("half")
    HALF("half", 21_097.5),

    @SerialName("marathon")
    MARATHON("marathon", 42_195.0);

    companion object {
        /** The offered distance within a metre of [metres], or null. */
        fun of(metres: Double): ProfileRaceDistance? = entries.firstOrNull { abs(it.metres - metres) < 1.0 }
    }
}

/** The form as the user filled it in: numbers stay the text they typed until [ProfileRules.check]. */
@Serializable
data class ProfileEntry(
    val name: String = "",
    val birthYear: String = "",
    val sex: Sex = Sex.UNSPECIFIED,
    val unitSystem: UnitSystem = UnitSystem.METRIC,
    val maxHr: String = "",
    val restingHr: String = "",
    val thresholdHr: String = "",
    val raceDistance: ProfileRaceDistance? = null,
    val raceDate: LocalDate? = null
)

/** The check's result: the errors in form order, and the profile only when there are none. */
data class ProfileCheck(val errors: List<ProfileError>, val profile: AthleteProfile?) {
    val isValid: Boolean get() = errors.isEmpty()

    /** The error shown under [field], if any. */
    fun error(field: ProfileField): ProfileError? = errors.firstOrNull { it.field == field }
}

object ProfileRules {
    const val MIN_AGE = 13
    const val MAX_AGE = 100
    const val MAX_NAME_LENGTH = 40
    val MAX_HR_RANGE = 120..230
    val RESTING_HR_RANGE = 30..110
    val THRESHOLD_HR_RANGE = 100..220

    /** Digits a birth year field keeps. */
    const val BIRTH_YEAR_DIGITS = 4

    /** Digits a heart-rate field keeps. */
    const val BPM_DIGITS = 3

    /** The birth years that give an age of [MIN_AGE] to [MAX_AGE] in [today]'s year. */
    fun birthYears(today: LocalDate): IntRange = (today.year - MAX_AGE)..(today.year - MIN_AGE)

    /** What a number field keeps of [text] as it is typed: its ASCII digits, at most as many as [field] takes. */
    fun digits(text: String, field: ProfileField): String {
        val max = if (field == ProfileField.BIRTH_YEAR) BIRTH_YEAR_DIGITS else BPM_DIGITS
        return text.filter { it in '0'..'9' }.take(max)
    }

    /**
     * Checks [entry] against [today]. Fields the form does not edit (threshold pace, VDOT, a race goal's target
     * time while the distance stays the same) are carried over from [base].
     */
    fun check(entry: ProfileEntry, today: LocalDate, base: AthleteProfile = AthleteProfile()): ProfileCheck {
        val errors = linkedMapOf<ProfileField, ProfileError>()
        val name = entry.name.trim()
        nameError(name)?.let { errors[it.field] = it }
        val year = entry.birthYear.trim().toIntOrNull()
        birthYearError(entry.birthYear, today)?.let { errors[it.field] = it }

        // A blank or out-of-range field reads as null, so the order checks only see valid values.
        val max = optionalBpm(entry.maxHr, MAX_HR_RANGE, ProfileField.MAX_HR, errors)
        val resting = optionalBpm(entry.restingHr, RESTING_HR_RANGE, ProfileField.RESTING_HR, errors)
        val threshold = optionalBpm(entry.thresholdHr, THRESHOLD_HR_RANGE, ProfileField.THRESHOLD_HR, errors)
        if (max != null) {
            if (threshold != null && threshold >= max) {
                errors[ProfileField.THRESHOLD_HR] = ProfileError(ProfileField.THRESHOLD_HR, ProfileProblem.THRESHOLD_NOT_BELOW_MAX)
            }
            if (resting != null && resting >= max) {
                errors[ProfileField.RESTING_HR] = ProfileError(ProfileField.RESTING_HR, ProfileProblem.RESTING_NOT_BELOW_MAX)
            }
        }
        raceDateError(entry, today, base)?.let { errors[it.field] = it }

        if (errors.isNotEmpty()) return ProfileCheck(errors.values.toList(), null)
        val goal = if (entry.raceDistance != null && entry.raceDate != null) {
            val keepTarget = base.raceGoal?.takeIf { ProfileRaceDistance.of(it.distanceM) == entry.raceDistance }?.targetTimeSec
            RaceGoal(distanceM = entry.raceDistance.metres, date = entry.raceDate.toString(), targetTimeSec = keepTarget)
        } else {
            null
        }
        val profile = base.copy(
            name = name,
            birthYear = year,
            sex = entry.sex,
            unitSystem = entry.unitSystem,
            maxHr = max,
            restingHr = resting,
            thresholdHr = threshold,
            raceGoal = goal
        )
        return ProfileCheck(emptyList(), profile)
    }

    /** The form filled in from a saved [profile] (Settings → Edit profile). */
    fun entry(profile: AthleteProfile): ProfileEntry = ProfileEntry(
        name = profile.name,
        birthYear = profile.birthYear?.toString().orEmpty(),
        sex = profile.sex,
        unitSystem = profile.unitSystem,
        maxHr = profile.maxHr?.toString().orEmpty(),
        restingHr = profile.restingHr?.toString().orEmpty(),
        thresholdHr = profile.thresholdHr?.toString().orEmpty(),
        raceDistance = profile.raceGoal?.let { ProfileRaceDistance.of(it.distanceM) },
        raceDate = profile.raceGoal?.date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    )

    private fun nameError(trimmed: String): ProfileError? = when {
        trimmed.isEmpty() -> ProfileError(ProfileField.NAME, ProfileProblem.NAME_EMPTY)
        trimmed.length > MAX_NAME_LENGTH -> ProfileError(ProfileField.NAME, ProfileProblem.NAME_TOO_LONG, max = MAX_NAME_LENGTH)
        else -> null
    }

    private fun birthYearError(text: String, today: LocalDate): ProfileError? {
        val years = birthYears(today)
        val year = text.trim().toIntOrNull()
        return when {
            text.isBlank() -> ProfileError(ProfileField.BIRTH_YEAR, ProfileProblem.BIRTH_YEAR_EMPTY)

            year == null || year !in years ->
                ProfileError(ProfileField.BIRTH_YEAR, ProfileProblem.BIRTH_YEAR_RANGE, years.first, years.last)

            else -> null
        }
    }

    /**
     * A past date is refused only when the user picks it: the saved race goal, unchanged, stays valid after race day,
     * so editing any other field still saves.
     */
    private fun raceDateError(entry: ProfileEntry, today: LocalDate, base: AthleteProfile): ProfileError? = when {
        entry.raceDistance == null -> null
        entry.raceDate == null -> ProfileError(ProfileField.RACE_DATE, ProfileProblem.RACE_DATE_MISSING)
        entry.raceDate < today && !isSavedGoal(entry, base) -> ProfileError(ProfileField.RACE_DATE, ProfileProblem.RACE_DATE_PAST)
        else -> null
    }

    /** Whether [entry]'s race goal is [base]'s, the same distance on the same day. */
    private fun isSavedGoal(entry: ProfileEntry, base: AthleteProfile): Boolean {
        val goal = base.raceGoal ?: return false
        return ProfileRaceDistance.of(goal.distanceM) == entry.raceDistance &&
            runCatching { LocalDate.parse(goal.date) }.getOrNull() == entry.raceDate
    }

    private fun optionalBpm(
        text: String,
        range: IntRange,
        field: ProfileField,
        errors: MutableMap<ProfileField, ProfileError>
    ): Int? {
        if (text.isBlank()) return null
        val value = text.trim().toIntOrNull()
        if (value == null || value !in range) {
            errors[field] = ProfileError(field, ProfileProblem.BPM_RANGE, range.first, range.last)
            return null
        }
        return value
    }
}
