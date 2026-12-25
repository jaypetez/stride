package org.stride.core.shared.race

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.plan.PainLevel
import org.stride.core.science.plan.painHolds
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.today.CheckInAnswer
import org.stride.core.shared.today.checkInHold

/** The check-ins' holds against the race date, with the dates of the check-in's own rule. */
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

    /** Its hold is over by the evening, so it only counts on race morning. */
    @Test
    fun aHeadColdOnRaceMorningCoversTheRace() {
        val hold = on("2027-01-31", race = "2027-01-31", symptom = IllnessKind.ABOVE_NECK, answered = "2027-01-31")
        assertEquals("2027-01-31" to true, hold?.let { it.until to it.coversRace })
        assertNull(on("2027-01-31", race = "2027-01-31", symptom = IllnessKind.CARDIAC, answered = "2027-01-31"))
    }

    @Test
    fun everyDayOfThePainStagesCoversTheRace() {
        for (level in listOf(PainLevel.EASE, PainLevel.DEFER, PainLevel.STOP)) {
            val stages = painHolds(level, "2027-01-20")
            val last = stages.last().to
            for (race in generateSequence("2027-01-20") { DateKeys.addDays(it, 1) }.takeWhile { it <= last }) {
                val hold = assertNotNull(RaceHolds.of(null, race, "2027-01-20", stages), "$level, $race")
                assertEquals(last to true, hold.until to hold.coversRace, "$level, $race")
                assertNull(hold.hold)
            }
            assertNull(RaceHolds.of(null, DateKeys.addDays(last, 1), "2027-01-20", stages), "$level: over before the race")
        }
        val fever = checkInHold(CheckInAnswer(IllnessKind.SYSTEMIC, "2027-01-20", "2027-01-20"), "2027-01-20")
        val both = RaceHolds.of(fever, "2027-01-29", "2027-01-20", painHolds(PainLevel.STOP, "2027-01-20"))
        assertEquals("2027-02-03" to true, both?.let { it.until to it.coversRace }, "the fever ends first, the pain does not")
    }
}
