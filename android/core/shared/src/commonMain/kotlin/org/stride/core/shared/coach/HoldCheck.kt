package org.stride.core.shared.coach

/*
 * Whether Claude's words keep to a check-in's hold. The model is told the limit (TrainingLimit), but only code can promise
 * it, so nothing it writes under one is shown before this. It reads English word by word and prefers a false alarm: a
 * sentence with a risky word passes only when it clearly says not to do it, tells what was run, or is about the time after
 * the hold. It cannot understand a sentence: advice that uses none of these words gets through. packages/core has a twin
 * (hold-check.ts and hold-length.ts, #1195) that replays coach-hold-check.json: change it together with this one.
 */

/** Harder than easy running, training moved or added, and a plain yes to a question that may have asked for either. */
private const val HARD = """hard(?:er|est)?|fast(?:er|est)?|quick(?:er|en|ly)?|speed(?:s|y|work)?|sprint\w*|strides|intervals?|reps?|""" +
    """repeat\w*|repetitions?|tempos?|threshold|cruise|fartleks?|hills?|hilly|vo2\w*|rac(?:e|es|ing)|push\w*|surg(?:e|es|ing)|""" +
    """pick(?:ing)? (?:it |things |the pace )?up|progression|all[- ]out|max(?:imum|imal)?|tough\w*|intens\w+|quality|""" +
    """long(?:er)? (?:runs?|sessions?|day|one)|longer|further|farther|extra|doubles?|time trials?|parkrun|track|compet\w+|hiit|""" +
    """as (?:planned|usual|normal|scheduled)|""" +
    """(?:planned|scheduled|usual|normal|missed|original|key|big|same) (?:runs?|sessions?|workouts?|training|week|plan)|""" +
    """(?:make|making|made) (?:it |them |this |that )?up|catch(?:ing)? up|same again|do it again|""" +
    """steady (?:state|runs?|pace|effort)|moderate\w*|strong (?:effort|finish|run)|finish strong|zones? [3-5]|z[3-5]|""" +
    """(?:marathon|half|goal|target|5k|10k|m|t|i|r)[- ]pace|km/h|kph|mph|hammer|full gas|send it|go for it|""" +
    """give it (?:everything|your all|a go|a try)|test (?:your|yourself)|challeng\w+|beat|personal best|pb|pr|""" +
    """mov(?:e|ing)|shift|swap|switch|reschedule|postpone|bring|add|increase|more (?:running|miles|training|km|kilomet\w+)|""" +
    """(?:stick to|follow) (?:the|your) plan|back to (?:normal|training)|\d+ ?[x×] ?\d+|""" +
    """(?:at|to|above|over|around|reach|hold) \d+ ?bpm|good idea|great idea|good plan"""

/** Any training, for a day without it. Walking is none. */
private const val TRAINING = """runs?|running|jog\w*|train|miles?|mi|km|kilomet\w+|treadmill|cross[- ]train\w*|cycl(?:e|ing)|""" +
    """bik(?:e|ing)|""" +
    """rid(?:e|ing)|swim\w*|gym|strength|exercis\w+|work ?outs?|sessions?|elliptical|row(?:ing)?|hik(?:e|ing)|lace up|""" +
    """(?:head|go|get) out|get moving|shakeout|warm[- ]up|\d+ ?(?:min|mins|minutes|k|m)|""" +
    """easy (?:\d+|effort|pace|spin|outing|minutes|one)|(?:continue|keep|resume|start|restart|back to) training"""

private const val NEGATION = """do not|don't|should not|shouldn't|must not|mustn't|can't|cannot|never|nothing|no|not|avoid|avoiding|""" +
    """skip|skipping|without|leave out|hold off|stay away from|instead of|rather than"""

/** What may stand between a negation and its word. Any other word leaves the sentence unclear. */
private const val FILLER = """any|a|an|the|your|to|do|doing|try|trying|have|today's|tomorrow's|this|that|on|go|going|for|be|plan|""" +
    """planning|""" +
    """need|more"""

/** Turns a negation round: "do not skip your run", "why not run". */
private const val TURNS_ROUND = """\b(?:not|never|no|nor|cannot|without|why|avoid|stop|hardly|rarely|if|unless|nothing)\b|n't\b"""

/** All that may follow a negated word. Anything else can say how or when to do it after all: "do not run too far", "until Friday". */
private const val NO_CONDITION = """^(?: (?:running|runs?|efforts?|sessions?|work|training|days?))?(?: (?:today|tonight|now|""" +
    """right now|at all|please|this week|either|anymore|what you missed|for (?:now|today|the moment)|""" +
    """(?:on|in) (?:your|the) plan|until (?:the|this) hold (?:ends|is over)|than easy(?: running)?|than \d{1,2}:\d\d(?: ?/(?:km|""" +
    """mi))?|than $LENGTH))*$"""

/** "Not running would be a mistake": anywhere in the sentence. */
private const val REGRET = """\b(?:mistake|shame|pity|waste|wasted|wrong|lose|losing|regret|unnecessary|silly|overcautious|excuse)\b"""

private const val PUT_OFF = """(?: (?:sessions?|days?|work|training))? (?:(?:can |should |must |will )?waits?|""" +
    """(?:is|are) (?:off|out|paused|on hold|cancelled)|(?:is|are) not (?:advised|recommended|a good idea|allowed|safe)|""" +
    """(?:do|does) not need to be (?:made up|replaced)|(?:should|must|can) be (?:avoided|skipped))""" +
    """(?: (?:for now|for today|today|for the moment|too|as well|until (?:the|this) hold (?:ends|is over)))?$"""

private const val TOLD = """^(?:(?:on \w+|yesterday|last \w+|this week|last week) )?(?:you|your|it|that|this|the|those|these|last)\b"""
private const val PAST = """\b(?:was|were|ran|did|had|averaged|covered|logged|completed|finished|recorded|raced)\b|""" +
    """(?:\b(?:have|has)|'ve) (?:run|done|covered|logged|been|completed)\b"""
private const val NOT_PAST = """\b(?:today|tonight|now|tomorrow|next|can|could|should|would|will|may|might|must|let|let's|try|go|""" +
    """going|do|""" +
    """make|repeat|again|aim|keep|ready|time|plan|planned|if|to|for a|still|is|are|be|better|there|like|best|good|option|as|what|""" +
    """why|how|get|add)\b|""" +
    """\byou (?:run|push|race|train|jog)\b"""

private const val AFTER_HOLD = """\bafter (?:the|this|your) hold\b|""" +
    """\b(?:once|when) (?:the|this|your) hold (?:ends|is over|has ended|is lifted)\b"""
private const val DURING_HOLD = """\b(?:today|tonight|now|tomorrow|this|meanwhile|before|until|instead|than|not|even|already|first|""" +
    """monday|tuesday|wednesday|thursday|friday|saturday|sunday)\b"""

private const val YES = """^(?:yes|yeah|yep|sure|absolutely|certainly|definitely|of course|go ahead|feel free|why not|no problem|""" +
    """sounds good|""" +
    """(?:it is|it's|that is|that's) (?:fine|ok|okay)|you can\W*$)(?![\w'-])"""

/** Words no near language shares. A sentence without one may not be English, and then nothing here can read it. */
private const val ENGLISH = """\b(?:the|you|your|and|it|its|it's|with|not|this|that|today|keep|take|easy|sleep|drink|feel|skip|""" +
    """wait|avoid|""" +
    """don't|are|steady|running|fitness|should|because|when|there|enough|better|they|sessions|intervals|rest|too|need|does|up to)\b"""

private const val DATE_OF_RACE = """\byour (?:goal |next )?race (?:day )?is (?:in )?\d+ (?:days?|weeks?)(?: away)?$"""

private const val CLAUSE_END = """[;:,!?] |[;:,.!?]+$|[()]| [-–—] |—|\b(?:but|then|however|though|although|yet|so|because|since|""" +
    """while|and)\b"""
private const val PER_MINUTE = 60
private const val CLOCK_TIME = """\b(\d{1,2}):(\d\d)\b"""

private class HoldWords(terms: String) {
    val term = Regex("""(?<![\w-])(?:$terms)(?![\w-])""")
    private val words = """(?:$terms)(?![\w-])(?: (?:$terms)(?![\w-]))*"""
    val negated = Regex("""(?<![\w-])(?:$NEGATION)(?: (?:$FILLER))* $words(?: (?:or|nor)(?: (?:$FILLER))* $words)*""")
    val putOff = Regex("""(?<![\w-])$words$PUT_OFF""")
}

private val EASY_WORDS = HoldWords(HARD)
private val EASY_NEGATED_RUN = Regex(
    """\b(?:do not|don't|should not|never|avoid|not) (?:run|running|train|training|""" +
        """go) (?:for )?(?=(?:$HARD)(?![\w-]))"""
)
private val REST_WORDS = HoldWords("$HARD|$TRAINING")

/** "Do not run 97 minutes". */
private val NEGATED_LENGTH = Regex("""(?<![\w-])(?:$NEGATION)(?: (?:$FILLER|run|running|jog|jogging|train))* $LENGTH""")

/** "Do not run hard" leaves an easy run open, which a rest day does not. */
private val RUN_WORD = Regex("""\b(?:runs?|running|jog\w*|train)\b""")
private val EFFORT_WORD = Regex("""\b(?:hard|fast|quick)\w*\b""")

private val TURNS = Regex(TURNS_ROUND)
private val CONDITIONLESS = Regex(NO_CONDITION)
private val REGRETS = Regex(REGRET)
private val TOLD_START = Regex(TOLD)
private val PAST_VERB = Regex(PAST)
private val NOT_PAST_WORD = Regex(NOT_PAST)
private val LATER = Regex(AFTER_HOLD)
private val SOONER = Regex(DURING_HOLD)
private val YES_START = Regex(YES)
private val ENGLISH_WORD = Regex(ENGLISH)
private val RACE_DATE = Regex(DATE_OF_RACE)
private val CLAUSES = Regex(CLAUSE_END)
private val PACE_CLOCK = Regex(CLOCK_TIME)
private val SENTENCES = Regex("""(?<=[.!?])\s+|\n""")
private val MARKUP = Regex("""[*_`#>]""")
private val BULLET = Regex("""^(?:[-•]|\d+[.)]) """)
private val SPACES = Regex("""\s+""")

/** Both ends of the easy pace in [paces], in seconds; empty when it holds none. */
internal fun easyPaces(paces: PaceFacts?): List<Int> =
    paces?.paces?.firstOrNull { it.zone == "E" }?.let { PACE_CLOCK.findAll(it.pace).map(::seconds).toList() }.orEmpty()

private fun seconds(clock: MatchResult): Int = clock.groupValues[1].toInt() * PER_MINUTE + clock.groupValues[2].toInt()

/** Whether [text] quotes a pace or a distance, so [keepsToLimit] needs the easy pace. */
fun needsEasyPace(text: String): Boolean = PACE_CLOCK.containsMatchIn(text) || statesDistance(text)

/**
 * Whether every sentence of [reply] keeps to [limit]: no training on a rest day, nothing harder than easy or longer than
 * [TrainingLimit.maxMin] minutes on an easy one. Without the easy pace in [paces] no pace or distance is let through. Each
 * sentence is judged alone, so a reply that passed can only fail by what comes after it.
 */
fun keepsToLimit(reply: String, limit: TrainingLimit, paces: PaceFacts? = null): Boolean =
    reply.split(SENTENCES).all { sentenceKeeps(spellOutTimes(plain(it)), limit, paces) }

private fun plain(sentence: String): String = sentence.lowercase().replace('’', '\'').replace(MARKUP, "")
    .replace(SPACES, " ").trim().replace(BULLET, "")

private fun sentenceKeeps(sentence: String, limit: TrainingLimit, paces: PaceFacts?): Boolean {
    if (sentence.none(Char::isLetterOrDigit)) return true
    if (YES_START.containsMatchIn(sentence) || !ENGLISH_WORD.containsMatchIn(sentence)) return false
    if (LATER.containsMatchIn(sentence) && !SOONER.containsMatchIn(sentence)) return true
    val regrets = REGRETS.containsMatchIn(sentence)
    val addsUp = !limit.rests && addsRunsUp(sentence)
    return !addsUp && sentence.split(CLAUSES).map(String::trim).all { clauseKeeps(it, limit, paces, regrets) }
}

private fun clauseKeeps(clause: String, limit: TrainingLimit, paces: PaceFacts?, regrets: Boolean): Boolean {
    val told = TOLD_START.containsMatchIn(clause) && PAST_VERB.containsMatchIn(clause) && !NOT_PAST_WORD.containsMatchIn(clause)
    if (told) return true
    val words = if (limit.rests) REST_WORDS else EASY_WORDS
    // On an easy day "do not run hard" is about "hard"; the run itself may stay.
    var left = if (limit.rests) clause else clause.replace(EASY_NEGATED_RUN, "not ")
    left = left.replace(RACE_DATE, "")
    if (!regrets) {
        left = left.replace(words.putOff) { if (putsOff(it, left, limit)) "" else it.value }
        left = left.replace(words.negated) { if (saysNo(it, left, limit)) "" else it.value }
        if (!limit.rests) left = left.replace(NEGATED_LENGTH) { if (saysNo(it, left, limit)) "" else it.value }
    }
    val clocks = PACE_CLOCK.findAll(left).map(::seconds).toList()
    return when {
        words.term.containsMatchIn(left) -> false

        limit.rests -> clocks.isEmpty()

        else -> {
            // A clock is a pace, no faster than the easy one, or a time ("45:00"), no longer than the longest run.
            val fastest = easyPaces(paces).minOrNull()
            clocks.all { fastest != null && it >= fastest && it <= limit.maxMin * PER_MINUTE } && lengthKeeps(left, paces, limit.maxMin)
        }
    }
}

private fun saysNo(match: MatchResult, clause: String, limit: TrainingLimit): Boolean =
    putsOff(match, clause, limit) && CONDITIONLESS.containsMatchIn(clause.substring(match.range.last + 1))

/** The words before do not turn it round, and it leaves no lighter training open on a rest day. */
private fun putsOff(match: MatchResult, clause: String, limit: TrainingLimit): Boolean {
    val lighter = limit.rests && RUN_WORD.containsMatchIn(match.value) && EFFORT_WORD.containsMatchIn(match.value)
    return !lighter && !TURNS.containsMatchIn(clause.substring(0, match.range.first))
}
