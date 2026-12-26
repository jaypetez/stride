package org.stride.core.shared.coach

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import org.stride.core.model.UnitSystem

/** Every number in the coach's reply must come from the facts (MVP-019 post-check). */
class NumberCheckTest {
    private val facts = buildTrendFacts(Samples.today, vdot = 48.27, units = UnitSystem.METRIC)
    private val factsJson = Json.parseToJsonElement(facts.toJson())
    private val allowed = AllowedFacts(factsJson)

    @Test
    fun exactAndRoundedNumbersPass() {
        assertTrue(matchesFact("52.4", allowed))
        assertTrue(matchesFact("52", allowed), "rounded to the nearest whole number")
        assertTrue(matchesFact("1.2", allowed), "ACWR 1.16 at one decimal")
        assertTrue(matchesFact("32.4", allowed))
        assertTrue(matchesFact("4", allowed), "runs this week")
        assertTrue(matchesFact("116%", allowed), "ACWR 1.16 written as a percentage")
        assertFalse(matchesFact("116", allowed), "only a percentage may be 100 times a fact")
    }

    @Test
    fun signAndFormattingVariantsPass() {
        assertTrue(matchesFact("-8.7", allowed))
        assertTrue(matchesFact("−8.7", allowed))
        assertTrue(matchesFact("8.7", allowed), "\"8.7 below zero\"")
        assertTrue(matchesFact("9", allowed))
    }

    @Test
    fun inventedNumbersFail() {
        assertFalse(matchesFact("55", allowed))
        assertFalse(matchesFact("52.9", allowed), "52.37 rounds to 52.4, not 52.9")
        assertFalse(matchesFact("3:45", allowed))
        assertEquals(listOf("1:45:00"), unverifiedNumbers("You could run a half in 1:45:00.", allowed))
        assertEquals(listOf("2027-04-01"), unverifiedNumbers("Race on 2027-04-01.", allowed))
    }

    @Test
    fun zoneLabelsListMarkersAndNamesAreNotNumbers() {
        assertTrue(unverifiedNumbers("1. Keep most running in zone 2 and Z1.", allowed).isEmpty())
        assertTrue(unverifiedNumbers("- Your VO2max proxy (VDOT 48.3) suits a 10K.", allowed).isEmpty())
        assertTrue(unverifiedNumbers("Facts are as of 2026-11-01.", allowed).isEmpty())
    }

    @Test
    fun sentencesWithInventedNumbersAreStripped() {
        val reply = "Your fitness (CTL) is 52.4 and fatigue is 61. Form sits at -8.7, which is neutral. " +
            "You should hit 60 km next week.\nThis week you ran 32.4 km over 4 runs."
        val checked = checkReplyNumbers(reply, factsJson)
        assertFalse(checked.rejected)
        assertEquals(listOf("You should hit 60 km next week."), checked.removed)
        assertEquals(
            "Your fitness (CTL) is 52.4 and fatigue is 61. Form sits at -8.7, which is neutral.\nThis week you ran 32.4 km over 4 runs.",
            checked.text
        )
    }

    @Test
    fun mostlyInventedRepliesAreRejected() {
        val reply = "Run 70 km. Do 6 x 800 m. Your fitness is 52.4."
        val checked = checkReplyNumbers(reply, factsJson)
        assertTrue(checked.rejected)
        assertEquals("", checked.text)
        assertEquals(2, checked.removed.size)
    }

    // ---- PLAN-066: paces and VDOT from the plan facts ----

    private val planFacts = buildPlanFacts(Samples.danielsPlan, PLAN_TODAY, UnitSystem.METRIC, Samples.vdotResolution)
    private val planJson = Json.parseToJsonElement(planFacts.toJson())
    private val planAllowed = AllowedFacts(planJson)
    private val plan = planFacts.plan!!

    @Test
    fun pacesAndVdotFromThePlanFactsPass() {
        val t = plan.paces!!.paces.first { it.zone == "T" }
        val e = plan.paces!!.paces.first { it.zone == "E" }
        val (eSlow, eFast) = e.pace.split('–')
        val sentence = "Today is threshold work at ${t.pace} per km, from your VDOT of 45 (now ${plan.vdot!!.current}). " +
            "Easy runs stay between $eSlow and $eFast."
        assertEquals(emptyList(), unverifiedNumbers(sentence, planAllowed))
        val i400 = plan.paces!!.paces.first { it.zone == "I" }.per400m
        assertEquals(emptyList(), unverifiedNumbers("I reps are $i400 per 400 m.", planAllowed))
    }

    @Test
    fun aPaceOrVdotNotInTheFactsIsRejected() {
        assertEquals(listOf("3:01"), unverifiedNumbers("Run the reps at 3:01 per km.", planAllowed))
        assertEquals(listOf("61.5"), unverifiedNumbers("Your VDOT is 61.5.", planAllowed))
        val reply = "Today is a threshold day. Hold 3:01 per km."
        val checked = checkReplyNumbers(reply, planJson)
        assertEquals(listOf("Hold 3:01 per km."), checked.removed)
        assertEquals("Today is a threshold day.", checked.text)
    }

    @Test
    fun numbersWrittenInTheStepsMayBeQuoted() {
        val steps = plan.today.mapNotNull { it.steps }.first()
        // The step text is core:science's own words, so its rep counts and distances are facts.
        assertEquals(emptyList(), unverifiedNumbers("The session is $steps.", planAllowed), steps)
    }

    @Test
    fun numbersInsideOtherStringsAreNotFacts() {
        val json = Json.parseToJsonElement("""{"library_id":"t-cruise-37","steps":"2 km E"}""")
        val allowed = AllowedFacts(json)
        assertEquals(listOf("37"), unverifiedNumbers("Do 37 reps.", allowed))
        assertEquals(emptyList(), unverifiedNumbers("Warm up with 2 km.", allowed))
    }

    @Test
    fun numberFreeProseIsKept() {
        val checked = checkReplyNumbers("Nice steady week. Keep the easy days easy.", factsJson)
        assertEquals("Nice steady week. Keep the easy days easy.", checked.text)
        assertTrue(checked.removed.isEmpty())
    }

    // ---- Units, quantities and number words ----

    private fun passes(sentence: String, facts: AllowedFacts = allowed) =
        assertEquals(emptyList(), unverifiedNumbers(sentence, facts), sentence)

    private fun fails(sentence: String, vararg numbers: String, facts: AllowedFacts = allowed) =
        assertEquals(numbers.toList(), unverifiedNumbers(sentence, facts), sentence)

    @Test
    fun aNumberWithAUnitNeedsAFactOfThatUnit() {
        // 4 runs, 52.4 fitness, 180 minutes and 32.4 km are facts; the same numbers of something else are not.
        fails("Aim for 4 more weeks at about 52 km a week.", "4", "52")
        fails("Hold 180 bpm.", "180")
        fails("You ran 32.4 miles.", "32.4")
        passes("You covered 32.4 kilometres in 4 easy runs, 180 minutes in all.")
        passes("That is 3 hours of running, up from 160 min.")
    }

    @Test
    fun onlyAPercentageMayRestateAFraction() {
        passes("Your load ratio is 1.16, so this week is 116% of your usual load.")
        fails("Your load is 116 today.", "116")
        fails("Run for 116 minutes.", "116")
        fails("Fitness is up 5240 percent.", "5240")
    }

    @Test
    fun numberWordsAreChecked() {
        fails("Add ten percent next week and take two rest days.", "ten", "two")
        fails("Run twenty-five kilometres.", "twenty-five")
        fails("Your fitness is sixty.", "sixty")
        passes("You ran four times, and four runs is a good week.")
        passes("Last week had three runs.")
        passes("One easy day, one of two good habits, keeps you fresh.")
        passes("Run in zone two.")
    }

    @Test
    fun methodWindowsAndPeriodsAreNotClaims() {
        passes("Fatigue is a 7-day average and fitness a 42-day one.")
        passes("Over the past two weeks you ran more.")
        fails("Rest for 7 days.", "7")
        fails("Fitness rose over the last 9 weeks.", "9")
    }

    @Test
    fun rangesCompoundTimesAndDatesAreReadWhole() {
        val json = Json.parseToJsonElement(
            """{"distance_unit":"km","date":"2026-11-01","distance":7.0,"week_distance":8.0,"duration_min":80.0,"avg_pace":"5:00"}"""
        )
        val f = AllowedFacts(json)
        passes("Between 7 and 8 km, or 7-8 km, in 1 hour 20 minutes (1h20) on 1 November 2026.", f)
        fails("Run 7 to 9 km.", "9", facts = f)
        fails("It took 2 hours 20 minutes.", "2 hours 20 minutes", facts = f)
        fails("Race on November 2.", "November 2", facts = f)
        passes("You averaged 5:00 per km.", f)
        fails("You averaged 5:00 per mile.", "5:00", facts = f)
    }

    @Test
    fun aPaceIsNotA400mSplit() {
        val i = plan.paces!!.paces.first { it.zone == "I" }
        assertEquals(1, unverifiedNumbers("Run ${i.per400m} per km.", planAllowed).size)
        assertEquals(1, unverifiedNumbers("Run ${i.pace} per 400 m.", planAllowed).size)
    }

    @Test
    fun numberedListsAreCheckedLineByLine() {
        val checked = checkReplyNumbers("1. Fitness is 52.4.\n2. Keep it easy.\n3. Run 70 km.", factsJson)
        assertEquals("1. Fitness is 52.4.\n2. Keep it easy.", checked.text)
        assertEquals(listOf("Run 70 km."), checked.removed)
    }

    @Test
    fun aLoadRatioIsNotATime() {
        val low = AllowedFacts(Json.parseToJsonElement(buildTrendFacts(Samples.today.copy(acwr = 0.9), 48.27, UnitSystem.METRIC).toJson()))
        fails("Hold 90 minutes today.", "90", facts = low)
        passes("This week is 90% of your usual load.", low)
    }

    /**
     * True, harmless sentences the check still removes: general knowledge whose number is no fact of the runner's. Kept
     * here so that a change to the check shows which of them it lets through. Losing one costs a sentence, not the answer.
     */
    @Test
    fun knownFalseRejections() {
        fails("A marathon is 42.2 km.", "42.2")
        fails("The 80/20 rule keeps easy days easy.", "80", "20")
        fails("Leave 48 hours between hard sessions.", "48")
        fails("Most people need eight hours of sleep.", "eight")
        fails("A 15K race is a good test.", "15")
        fails("Threshold is about one hour race effort.", "one")
    }
}
