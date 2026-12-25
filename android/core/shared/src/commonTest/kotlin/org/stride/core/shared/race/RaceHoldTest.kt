package org.stride.core.shared.race

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.stride.core.science.coach.IllnessKind
import org.stride.core.shared.today.CheckInAnswer
import org.stride.core.shared.today.checkInHold

/** A fever hold against the race date, with the dates of the check-in's own rule. */
class RaceHoldTest {
    private fun on(today: String, race: String, symptom: IllnessKind = IllnessKind.SYSTEMIC, answered: String = "2027-01-27") =
        RaceHolds.of(checkInHold(CheckInAnswer(symptom, answered, answered), today), race, today)

    @Test
    fun theLastHeldDayStillCoversTheRaceAndTheNextDoesNot() {
        val until = assertNotNull(checkInHold(CheckInAnswer(IllnessKind.SYSTEMIC, "2027-01-27", "2027-01-27"), "2027-01-27")?.until)
        assertEquals("2027-01-30", until)
        assertEquals(true, on("2027-01-27", race = "2027-01-30")?.coversRace)
        assertEquals(true, on("2027-01-30", race = "2027-01-30")?.coversRace, "race morning, the hold's last day")
        assertEquals(false, on("2027-01-27", race = "2027-01-31")?.coversRace)
        assertEquals(until, on("2027-01-30", race = "2027-01-31")?.until)
        assertNull(on("2027-01-31", race = "2027-01-31"), "over: nothing to say")
    }

    @Test
    fun onlyAFeverBeforeTheRaceCounts() {
        assertNull(on("2027-01-27", race = "2027-01-31", symptom = IllnessKind.CARDIAC), "that one stops the pages itself")
        assertNull(on("2027-01-27", race = "2027-01-31", symptom = IllnessKind.ABOVE_NECK))
        assertNull(on("2027-01-28", race = "2027-01-27"), "the race is over")
        assertNull(RaceHolds.of(null, "2027-01-31", "2027-01-27"))
    }
}
