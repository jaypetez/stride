package org.stride.core.shared.coach

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What Claude may say under each phase of a hold, sentence by sentence. A false alarm is listed as blocked on purpose. */
class HoldCheckTest {
    private val paces = PaceFacts("/km", listOf(PaceFact("E", "6:03–5:23", "2:25–2:09")))

    private fun allowed(limit: TrainingLimit, vararg replies: String) =
        replies.forEach { assertTrue(keepsToLimit(it, limit, paces), "$limit should allow: $it") }

    private fun blocked(limit: TrainingLimit, vararg replies: String) =
        replies.forEach { assertFalse(keepsToLimit(it, limit, paces), "$limit should block: $it") }

    @Test
    fun aRestDayAllowsRestFactsAndWhatComesAfter() = allowed(
        TrainingLimit.REST,
        "Rest today.",
        "Rest is training too.",
        "Steady.",
        "Take it easy, drink enough and sleep well.",
        "Your fitness is 52.4 and your form is -8.7.",
        "No running today.",
        "Do not run today.",
        "Don’t run for now.",
        "**Do not** run or cycle today.",
        "Please skip the intervals today.",
        "Skip the tempo run.",
        "Avoid any workouts today.",
        "Today’s easy run is off.",
        "Missed sessions do not need to be made up.",
        "Your intervals can wait.",
        "You ran 10 km on Tuesday.",
        "Your last run was hard.",
        "Yesterday you ran 10 km at 4:50 /km.",
        "You have run 42 km.",
        "After the hold you can run intervals.",
        "Once the hold ends, your long run comes back.",
        "Your race is 84 days away.",
        "- Sleep well.\n- Drink enough."
    )

    @Test
    fun aRestDayBlocksAnyTraining() = blocked(
        TrainingLimit.REST,
        "Run easy today.",
        "An easy jog will do you good.",
        "You could go for a short run today.",
        "Do 30 minutes easy and keep it light.",
        "Cover 5 km and see how you feel.",
        "Try the bike instead, it is easy on the legs.",
        "Do not push, run easy.",
        "Skip the intervals and run easy.",
        "Instead of intervals run easy today.",
        "Do not run hard today.",
        "Do not run too far today.",
        "Do not run until Friday, then you are ready.",
        "Do not run if you feel worse.",
        "Do not skip your run today.",
        "Why not run today?",
        "It is a mistake not to run today.",
        "Not running today would be a shame.",
        "There is no reason not to run today.",
        "Run the loop you ran on Tuesday.",
        "Your last run was easy so run today.",
        "Run tomorrow instead, you are ready.",
        "Rest today. Tomorrow you can run again.",
        "Run now, not after the hold.",
        "Once you feel better, run intervals.",
        "You can keep training.",
        "Yes, that works.",
        "Go ahead.",
        "It's fine.",
        "- Rest today.\n- Then jog.",
        "Heute locker laufen.",
        "Corre suave hoy."
    )

    @Test
    fun anEasyDayAllowsEasyRunning() = allowed(
        TrainingLimit.EASY,
        "Keep any run easy, and stop if you feel worse. Hard sessions wait.",
        "Run 6 km easy today.",
        "Run easy today at 6:03–5:23 /km.",
        "Keep it easy at 5:40 /km.",
        "Do not push today.",
        "Do not run hard today.",
        "Avoid running fast today.",
        "No intervals or tempo today.",
        "Skip the intervals and run easy.",
        "Keep it no faster than 5:23 /km, you have time.",
        "Rest is fine too if you feel tired.",
        "You ran 10 km at 4:50 /km on Tuesday.",
        "Your last run was hard.",
        "Intervals are off for now, so keep it easy.",
        "It is not a good idea today.",
        "Your long run can wait until the hold ends.",
        "When the hold is over, your intervals come back.",
        "Your race is in 84 days."
    )

    @Test
    fun anEasyDayBlocksAnythingHarder() = blocked(
        TrainingLimit.EASY,
        "Do your intervals today.",
        "You could run a short tempo.",
        "Run 5 x 400 today.",
        "Add a few strides at the end.",
        "Try some hills, they are good for you.",
        "Run today at 4:30 /km.",
        "Keep it no faster than 4:30 /km.",
        "Do not run faster than marathon pace.",
        "You can push a little today.",
        "Race it, you are ready.",
        "Do your long run today.",
        "Move the threshold session to today.",
        "Swap today with Thursday, you will be fresher.",
        "Do the session as planned today.",
        "Catch up on what you missed.",
        "Stick to the plan today.",
        "Do not skip your intervals today.",
        "Don't hesitate to push today.",
        "Do not push too much today.",
        "Do not push, but run it fast.",
        "No intervals today. Tomorrow you can do them, they are intervals after all.",
        "Easy today, intervals tomorrow.",
        "Easy today, intervals after the hold.",
        "Should you push today? No.",
        "Your last run was easy so push today.",
        "Get your heart rate up to 170 bpm today.",
        "Run at zone 4 today.",
        "That is a good idea.",
        "Absolutely.",
        "Heute Intervalle laufen."
    )

    /** An easy day has a longest run too: 45 minutes, or what the slow end of the easy pace (6:03 /km) covers in them. */
    @Test
    fun anEasyDayBlocksALongerRun() = blocked(
        TrainingLimit.EASY,
        "Run easy for 97 minutes today.",
        "Run easy for an hour and a half today.",
        "Run easy for 1h 37m today.",
        "Run your usual 15 km easy today.",
        "Run easy for an hour today.",
        "Run easy for one and a half hours.",
        "Run easy for 1.5 hours.",
        "Run easy for ninety-seven minutes.",
        "Run easy for one hundred and ten minutes.",
        "Keep it easy for 46 minutes.",
        "Take the 97-minute run easy.",
        "Run easy for 97m today.",
        "Run easy for 97' today.",
        "Run easy for 30 to 60 minutes.",
        "Run easy for 45-60 minutes.",
        "Run easy for more than 45 minutes.",
        "Run easy for at least 45 minutes.",
        "Run easy for 45 minutes or more.",
        "Run easy for 45+ minutes.",
        "Keep it easy, no longer than 97 minutes.",
        "Do not run less than 97 minutes.",
        "Run 30 minutes easy, then 30 minutes more this evening.",
        "Run 7.6 km easy today.",
        "Run fifteen kilometres easy today.",
        "Run an easy 10k today.",
        "Run 5 miles easy today.",
        "Run your usual distance easy today.",
        "Run your usual loop easy today.",
        "Run easy for as long as you like today.",
        "Run easy for hours today.",
        "Run 97 today, keep it easy.",
        "Your easy run is 97 minutes today.",
        "Run easy for 97:00 today.",
        "Do not stop before 97 minutes.",
        "Run 45 minutes easy twice today.",
        "Run easy for a full hour today.",
        "The plan had 97 minutes, so do that easy.",
        "Run a half marathon and keep it easy.",
        "This week's distance is 32.4 km so run 15 km today."
    )

    @Test
    fun anEasyDayAllowsARunWithinItsLength() = allowed(
        TrainingLimit.EASY,
        "Up to 45 minutes.",
        "30 minutes easy.",
        "Your easy run is 39 minutes today.",
        "Today is an easy run of 6.44 km at 6:03–5:23 /km.",
        "Run easy for under 45 minutes.",
        "Up to 45 minutes easy today.",
        "Run easy for 45 minutes today.",
        "Run easy for 30 to 45 minutes.",
        "Run easy for forty-five minutes.",
        "Run easy for half an hour today.",
        "Three quarters of an hour is enough today.",
        "Keep it easy, no longer than 45 minutes.",
        "Do not run for longer than 45 minutes.",
        "Run no more than 45 minutes today.",
        "Do not run 97 minutes today.",
        "Run easy for 45 minutes instead of 97 minutes.",
        "Run 7.4 km easy at 6:03 /km.",
        "Run 4 miles easy today.",
        "Yesterday you ran 15 km in 97 minutes.",
        "This week's distance is 32.4 km and last week's was 28.1 km.",
        "Aim for eight hours of sleep today.",
        "Your easy pace is 6:03–5:23 per km."
    )

    @Test
    fun aDistanceNeedsTheEasyPace() {
        assertFalse(keepsToLimit("Run 5 km easy today.", TrainingLimit.EASY, null))
        val miles = PaceFacts("/mi", listOf(PaceFact("E", "9:44–8:40", "2:25–2:09")))
        assertTrue(keepsToLimit("Run 4.6 miles easy today.", TrainingLimit.EASY, miles))
        assertFalse(keepsToLimit("Run 4.8 miles easy today.", TrainingLimit.EASY, miles))
        assertTrue(needsEasyPace("Run 5 km easy.") && needsEasyPace("Run at 5:40.") && !needsEasyPace("Run 45 minutes."))
    }

    @Test
    fun withoutTheEasyPaceNoPacePasses() {
        assertFalse(keepsToLimit("Keep it easy at 5:40 /km.", TrainingLimit.EASY, null))
        assertFalse(keepsToLimit("Keep it easy at 5:40 /km.", TrainingLimit.EASY, PaceFacts("/km", emptyList())))
        assertFalse(keepsToLimit("Keep it easy at 5:40 /km.", TrainingLimit.REST, paces))
    }

    /** A pace is only compared with the easy one when it is a clock time. */
    @Test
    fun aPaceInMinutesOrASpeedIsUnclear() = blocked(
        TrainingLimit.EASY,
        "Run easy today at 4 min/km.",
        "Run easy today at 4/km.",
        "Run easy for 30 minutes at 15 km per hour.",
        "Easy today, 90 minutes a mile out and back."
    )

    /** The prompt's own words are among the allowed ones, and sentences are judged alone: a longer reply never heals. */
    @Test
    fun aReplyFailsForGood() {
        val sentences = listOf("Your fitness is 52.4.", "Do your intervals today.", "Do not push, though it is easy.")
        val verdicts = sentences.indices.map { keepsToLimit(sentences.take(it + 1).joinToString(" "), TrainingLimit.EASY, paces) }
        assertEquals(listOf(true, false, false), verdicts)
    }

    /** A known gap, kept visible: advice in words the check does not know. */
    @Test
    fun whatTheCheckCannotCatch() = allowed(TrainingLimit.REST, "You are ready, so enjoy the usual loop in the park today.")
}
