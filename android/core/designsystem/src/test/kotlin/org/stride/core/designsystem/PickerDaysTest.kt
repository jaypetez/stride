package org.stride.core.designsystem

import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test
import org.stride.core.designsystem.component.SelectableDays
import org.stride.core.designsystem.component.StrideDays
import org.stride.core.designsystem.component.utcDate
import org.stride.core.designsystem.component.utcMillis

/** The days a date picker offers: Material speaks midnight UTC, the app speaks dates. */
class PickerDaysTest {
    private val first = LocalDate.of(2026, 12, 31)
    private val last = LocalDate.of(2027, 1, 2)

    @Test
    fun onlyTheDaysInRangeCanBeChosen() {
        val days = SelectableDays(StrideDays(first, last))
        val open = (-2L..5L).map(first::plusDays).filter { days.isSelectableDate(it.utcMillis()) }
        assertEquals(listOf(first, first.plusDays(1), last), open)
        assertEquals(listOf(2026, 2027), (2024..2029).filter(days::isSelectableYear))
    }

    @Test
    fun anOpenEndHasNoLimit() {
        assertTrue(LocalDate.of(1950, 1, 1) in StrideDays(latest = last) && last.plusDays(1) !in StrideDays(latest = last))
        assertFalse(first.minusDays(1) in StrideDays(earliest = first))
        assertTrue(StrideDays().hasYear(1900))
    }

    @Test
    fun aDaySurvivesTheTripThroughUtc() {
        for (day in listOf(first, last, LocalDate.of(1969, 7, 20))) assertEquals(day, day.utcMillis().utcDate())
    }
}
