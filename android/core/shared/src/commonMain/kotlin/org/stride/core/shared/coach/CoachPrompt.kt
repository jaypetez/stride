package org.stride.core.shared.coach

/*
 * The coach's prompts (MVP-019), shared since IOS-051 so Android (feature:coach) and iOS (Features/Coach) send the
 * same words around the same FACTS. The model only rephrases the facts; every number in them was computed by the
 * engine, and the reply is checked with [checkReplyNumbers] before it is shown.
 */

/** The coach's instructions: explain the facts, never invent numbers. */
val COACH_SYSTEM_PROMPT = """
    You are Stride's running coach. You explain a runner's training using ONLY the FACTS JSON you are given.
    Every number in FACTS was computed by Stride's sports-science engine; you never compute or estimate new numbers.
    Rules:
    - Quote numbers exactly as they appear in FACTS (you may round them).
    - Never state any other number: no new totals, percentages, paces, dates, durations or predictions.
    - Explain what the numbers mean for the runner in plain, encouraging language, and suggest what to focus on next in general terms.
    - Fitness (CTL) is long-term load, fatigue (ATL) is short-term load and form (TSB) is fitness minus fatigue.
    - Do not give medical advice. If something looks concerning, suggest easing off and talking to a professional.
    - Keep it under 180 words. Plain text, short paragraphs, no tables.
""".trimIndent()

/**
 * The per-request user turn. [COACH_SYSTEM_PROMPT] never changes: a plan's Daniels instructions go here, worded as in
 * the TS plan prompt (PLAN-027), and the plan facts follow them. On a day with a [limit] the prompt ends with it; the
 * reply is still checked with [keepsToLimit].
 */
fun coachUserPrompt(facts: CoachFacts, limit: TrainingLimit? = null): String =
    listOfNotNull(factsPrompt(facts), limit?.explanationInstruction).joinToString("\n\n")

private fun factsPrompt(facts: CoachFacts): String {
    val question = when (facts.subject) {
        CoachFacts.SUBJECT_ACTIVITY ->
            "Explain this activity: what kind of session it was, how hard it was and what it did for my training."

        CoachFacts.SUBJECT_PLAN -> return planPrompt(facts)

        CoachFacts.SUBJECT_METRIC ->
            "Explain this metric from my Progress page (FACTS.metric): what its value and status mean for me, " +
                "how it changed and what its trend over the range shows."

        else -> "Explain my current fitness trend: fitness, fatigue, form and how this week compares with last week."
    }
    return "FACTS:\n${facts.toJson()}\n\n$question"
}

private fun planPrompt(facts: CoachFacts): String {
    // The apps show the safety message themselves; this keeps any other caller from asking about a stopped day's workout.
    if (facts.safetyMessage() != null) return "$SAFETY_STOP_RULE\n\nFACTS:\n${facts.toJson()}"
    return "Explain today in my training plan: this week's phase and what it is for, " +
        "today's session and its steps, and why its paces are what they are (they come from my VDOT). " +
        "If the plan was adapted, say why. ${changedTodayRule(facts)}$DANIELS_NARRATION_RULE\n\nFACTS:\n${facts.toJson()}"
}

/** On a day the safety layer stopped: the message, and nothing about training. */
internal const val SAFETY_STOP_RULE =
    "Coaching is stopped today for safety. Repeat the message in FACTS.plan.safety_stop in plain words and nothing else. " +
        "Do not explain, describe or suggest any session, pace or plan."

/** Asks for the change only when today is not what was planned, so every other plan prompt stays as it was. */
private fun changedTodayRule(facts: CoachFacts): String = when {
    facts.plan?.plannedToday != null ->
        "Today's session (FACTS.plan.today, empty for a rest day) replaces what was planned (planned_today): say what was " +
            "planned, what it is now and why (today_reasons). Do not suggest doing the planned session today. "

    facts.plan?.todayReasons != null -> "FACTS.plan.today_reasons says how the days ahead differ from the plan. "

    else -> ""
}

/** [coachUserPrompt] for FACTS JSON (the iOS facade's input); the JSON is re-encoded exactly as it is sent. */
fun coachUserPrompt(factsJson: String): String = coachUserPrompt(decodeCoachFacts(factsJson))

/** FACTS JSON back to [CoachFacts]. */
fun decodeCoachFacts(factsJson: String): CoachFacts = FACTS_JSON.decodeFromString(CoachFacts.serializer(), factsJson)
