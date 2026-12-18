package org.stride.core.shared.profile

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import org.stride.core.model.AthleteProfile
import org.stride.core.model.RaceGoal
import org.stride.core.model.Sex
import org.stride.core.model.UnitSystem

/** The profile form's shared rules (MVP-013 / MVP-021, IOS-040): what Android's form and iOS onboarding check. */
class ProfileRulesTest {
    private val today = LocalDate(2026, 11, 1)
    private val valid = ProfileEntry(name = " Ada ", birthYear = "1990", sex = Sex.FEMALE, unitSystem = UnitSystem.IMPERIAL)

    private fun ProfileEntry.check() = ProfileRules.check(this, today)

    @Test
    fun minimalFormIsValid() {
        val result = valid.check()
        assertTrue(result.isValid)
        val profile = assertNotNull(result.profile)
        assertEquals("Ada", profile.name)
        assertEquals(1990, profile.birthYear)
        assertEquals(Sex.FEMALE, profile.sex)
        assertEquals(UnitSystem.IMPERIAL, profile.unitSystem)
        assertNull(profile.maxHr)
        assertNull(profile.raceGoal)
    }

    @Test
    fun nameAndBirthYearAreRequired() {
        val result = ProfileEntry().check()
        assertEquals(
            listOf(
                ProfileError(ProfileField.NAME, ProfileProblem.NAME_EMPTY),
                ProfileError(ProfileField.BIRTH_YEAR, ProfileProblem.BIRTH_YEAR_EMPTY)
            ),
            result.errors
        )
        assertNull(result.profile)
    }

    @Test
    fun nameHasAMaximumLength() {
        val error = valid.copy(name = "a".repeat(ProfileRules.MAX_NAME_LENGTH + 1)).check().error(ProfileField.NAME)
        assertEquals(ProfileError(ProfileField.NAME, ProfileProblem.NAME_TOO_LONG, max = 40), error)
        assertTrue(valid.copy(name = "a".repeat(ProfileRules.MAX_NAME_LENGTH)).check().isValid)
    }

    @Test
    fun birthYearMustGiveAPlausibleAge() {
        val range = ProfileError(ProfileField.BIRTH_YEAR, ProfileProblem.BIRTH_YEAR_RANGE, 1926, 2013)
        assertEquals(range, valid.copy(birthYear = "2020").check().error(ProfileField.BIRTH_YEAR))
        assertEquals(range, valid.copy(birthYear = "1900").check().error(ProfileField.BIRTH_YEAR))
        assertEquals(range, valid.copy(birthYear = "19x0").check().error(ProfileField.BIRTH_YEAR))
        assertTrue(valid.copy(birthYear = "2013").check().isValid)
        assertTrue(valid.copy(birthYear = "1926").check().isValid)
        assertEquals(1926..2013, ProfileRules.birthYears(today))
    }

    @Test
    fun heartRatesAreRangeCheckedAndOrdered() {
        assertEquals(
            ProfileError(ProfileField.MAX_HR, ProfileProblem.BPM_RANGE, 120, 230),
            valid.copy(maxHr = "300").check().error(ProfileField.MAX_HR)
        )
        assertEquals(
            ProfileError(ProfileField.RESTING_HR, ProfileProblem.BPM_RANGE, 30, 110),
            valid.copy(restingHr = "5").check().error(ProfileField.RESTING_HR)
        )
        assertEquals(
            ProfileError(ProfileField.THRESHOLD_HR, ProfileProblem.THRESHOLD_NOT_BELOW_MAX),
            valid.copy(maxHr = "180", thresholdHr = "185").check().error(ProfileField.THRESHOLD_HR)
        )
        // The ranges keep resting below max today; the order check stays for when they change.
        assertEquals(
            ProfileError(ProfileField.RESTING_HR, ProfileProblem.BPM_RANGE, 30, 110),
            valid.copy(maxHr = "180", restingHr = "180").check().error(ProfileField.RESTING_HR)
        )
        val ok = valid.copy(maxHr = "190", restingHr = "48", thresholdHr = "172").check().profile
        assertEquals(190, ok?.maxHr)
        assertEquals(48, ok?.restingHr)
        assertEquals(172, ok?.thresholdHr)
    }

    @Test
    fun raceGoalNeedsATodayOrLaterDate() {
        assertEquals(
            ProfileProblem.RACE_DATE_MISSING,
            valid.copy(raceDistance = ProfileRaceDistance.TEN_K).check().error(ProfileField.RACE_DATE)?.problem
        )
        val yesterday = today.minus(DatePeriod(days = 1))
        assertEquals(
            ProfileProblem.RACE_DATE_PAST,
            valid.copy(raceDistance = ProfileRaceDistance.TEN_K, raceDate = yesterday).check().error(ProfileField.RACE_DATE)?.problem
        )
        assertTrue(valid.copy(raceDistance = ProfileRaceDistance.TEN_K, raceDate = today).check().isValid)
        val inTenWeeks = today.plus(DatePeriod(days = 70))
        val goal = valid.copy(raceDistance = ProfileRaceDistance.HALF, raceDate = inTenWeeks).check().profile?.raceGoal
        assertEquals(RaceGoal(21_097.5, "2027-01-10"), goal)
    }

    @Test
    fun aSavedRaceGoalStillSavesAfterRaceDay() {
        // #913: the day after the race, editing another field must not be refused for the unchanged goal.
        val yesterday = today.minus(DatePeriod(days = 1))
        val base = AthleteProfile(name = "Ada", birthYear = 1990, raceGoal = RaceGoal(10_000.0, yesterday.toString(), 2700.0))
        val result = ProfileRules.check(ProfileRules.entry(base).copy(name = "Ada L", maxHr = "188"), today, base)
        assertTrue(result.isValid)
        assertEquals(base.raceGoal, result.profile?.raceGoal)
        assertEquals(188, result.profile?.maxHr)
        // Picking a past date, or moving the saved goal to another past day or distance, is still refused.
        val dayBefore = yesterday.minus(DatePeriod(days = 1))
        val moved = ProfileRules.entry(base).copy(raceDate = dayBefore)
        assertEquals(ProfileProblem.RACE_DATE_PAST, ProfileRules.check(moved, today, base).error(ProfileField.RACE_DATE)?.problem)
        val other = ProfileRules.entry(base).copy(raceDistance = ProfileRaceDistance.HALF)
        assertEquals(ProfileProblem.RACE_DATE_PAST, ProfileRules.check(other, today, base).error(ProfileField.RACE_DATE)?.problem)
    }

    @Test
    fun entryRoundTripsAndKeepsFieldsTheFormDoesNotEdit() {
        val base = AthleteProfile(
            name = "Ada",
            birthYear = 1990,
            maxHr = 190,
            thresholdPaceSecPerKm = 255.0,
            raceGoal = RaceGoal(10_000.0, "2026-12-01", targetTimeSec = 2700.0)
        )
        assertEquals(base, ProfileRules.check(ProfileRules.entry(base), today, base).profile)
        // A new distance drops the old target time.
        val changed = ProfileRules.entry(base).copy(raceDistance = ProfileRaceDistance.MARATHON)
        assertEquals(RaceGoal(42_195.0, "2026-12-01"), ProfileRules.check(changed, today, base).profile?.raceGoal)
    }

    @Test
    fun numberFieldsKeepOnlyTheirDigits() {
        assertEquals("1990", ProfileRules.digits(" 19a90 7", ProfileField.BIRTH_YEAR))
        assertEquals("185", ProfileRules.digits("1857", ProfileField.MAX_HR))
        assertEquals("", ProfileRules.digits("٣٤", ProfileField.RESTING_HR), "only ASCII digits")
    }

    @Test
    fun raceDistancesMatchWithinAMetre() {
        assertEquals(listOf("5k", "10k", "half", "marathon"), ProfileRaceDistance.entries.map { it.key })
        assertEquals(ProfileRaceDistance.HALF, ProfileRaceDistance.of(21_097.0))
        assertNull(ProfileRaceDistance.of(15_000.0))
    }
}
