package org.stride.core.science.coach

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.model.AcwrFlag
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.HeatAdjustment
import org.stride.core.science.model.RedFlag
import org.stride.core.science.model.RedFlagSeverity
import org.stride.core.science.util.jsString

/* Deterministic safety layer. Mirrors packages/core/src/coach/safety.ts; every string is contract text. */

/** Standard disclaimer attached to all coaching output. Mirrors safety.ts#DISCLAIMER. */
const val DISCLAIMER: String =
    "Stride is for informational and educational purposes only and is not a substitute " +
        "for professional medical advice. Consult a qualified healthcare provider before " +
        "beginning any fitness program, especially if you have any pre-existing conditions."

/** PAR-Q-style screening questions shown at onboarding. Mirrors safety.ts#PARQ_QUESTIONS. */
val PARQ_QUESTIONS: List<String> = listOf(
    "Has a doctor ever said you have a heart condition and should only do physical activity recommended by a doctor?",
    "Do you feel pain in your chest when you do physical activity?",
    "In the past month, have you had chest pain when you were not doing physical activity?",
    "Do you lose your balance because of dizziness, or do you ever lose consciousness?",
    "Do you have a bone or joint problem that could be made worse by a change in your physical activity?",
    "Is your doctor currently prescribing drugs for your blood pressure or a heart condition?",
    "Do you know of any other reason you should not do physical activity?"
)

/** Label recorded when the answer list is incomplete (never cleared). Mirrors safety.ts#INCOMPLETE_SCREENING_FLAG. */
const val INCOMPLETE_SCREENING_FLAG = "incomplete screening"

/** Short labels aligned 1:1 with [PARQ_QUESTIONS], stored as AthleteProfile.healthFlags. */
private val PARQ_FLAG_LABELS = listOf(
    "heart condition",
    "chest pain on exertion",
    "chest pain at rest",
    "dizziness or fainting",
    "bone or joint problem",
    "blood-pressure/heart medication",
    "other medical reason"
)

/** JS `\b` (ASCII word characters) so behaviour does not depend on JVM Unicode flags. */
private const val WB_START = "(?<![A-Za-z0-9_])"
private const val WB_END = "(?![A-Za-z0-9_])"

private fun keyword(body: String, endBoundary: Boolean = true) =
    Regex(WB_START + body + if (endBoundary) WB_END else "", RegexOption.IGNORE_CASE)

private val STOP_KEYWORDS = listOf(
    keyword("chest pain"),
    keyword("chest tightness"),
    keyword("chest (?:feels|felt|is|was|got|getting|going) (?:tight|heavy)"),
    keyword("tight(?:ness)? (?:in|across) (?:my|the) chest"),
    keyword("short(ness)? of breath"),
    keyword("(?:can['’]?t|cannot|can not|couldn['’]?t|could not) (?:breathe|catch my breath)"),
    keyword("(?:trouble|difficulty|struggling|struggled) (?:to )?breath(?:e|ing)"),
    keyword("dizz(y|iness)"),
    keyword("light[- ]?headed(?:ness)?"),
    keyword("faint(ed|ing)?"),
    keyword("pass(ed)? out"),
    keyword("black(ed)? out"),
    keyword("palpitations?"),
    keyword("heart (?:was |is |kept )?(?:racing|pounding|fluttering|skipping)"),
    keyword("irregular heart ?beat"),
    keyword("severe pain"),
    // PLAN-033: breathlessness out of proportion to the effort is a cardiac red flag.
    keyword("(?:disproportionate(?:ly)?|unusual(?:ly)?|unexplained) breathless(?:ness)?"),
    keyword("breathless(?:ness)? (?:at rest|walking|when walking|on (?:the )?stairs|climbing stairs)")
)

/** Adverbs between the body part and the symptom ("chest feels a bit tight"). */
private const val ADV =
    "(?:(?:a bit|a little|kind of|sort of|really|very|so|quite|pretty|still|always|also|just|slightly|suddenly|sometimes) ){0,3}"
private const val VERB =
    "(?:feels|feeling|felt|is|was|been|has been|had been|got|gets|getting|going|went|became|starts|started|keeps|kept) "

/** "pain in the left side of my chest". */
private const val PLACE = "(?:(?:my|the|left|right|upper|lower|middle|center|centre|front|side|part|of) ){0,6}"

/** Not the gym: chest strap, chest press, chest day. */
private const val NOT_GYM = "(?![- ](?:straps?|press|presses|day|days|workout|fly|flys|flies)(?![A-Za-z0-9_]))"

/** Arm pain that spreads or sits on the left; a bare "sore arm" is not one. */
private const val ARM = "(?:pains?|painful|hurts?|hurting|numb(?:ness)?|tingling)"

/** Not the gym or a jab: "left arm hurts from the bench press". */
private const val NOT_LIFTING =
    "(?![^.,;!?]{0,60} (?:gym|weights|lifting|bench|push-?ups|press-?ups|pull-?ups|vaccine|vaccination|jab)(?![A-Za-z0-9_]))"
private const val AT_REST =
    "(?:(?:just|even|when|while|from|simply) ){0,2}" +
        "(?:at rest|resting|walking|sitting|lying|(?:on|climbing|going up|walking up) (?:the )?stairs)"

/**
 * Other wordings of the symptoms in [STOP_KEYWORDS] (#1062): plurals, tenses and word order. They only ever
 * add stops. The last three groups add the symptoms the maintainer chose on 2026-12-24. Mirrors safety.ts#STOP_VARIANTS.
 */
private val STOP_VARIANTS = listOf(
    // Chest pain, tightness and heaviness.
    keyword("chest[- ]pains?"),
    keyword("chest (?:pressure|heaviness|aches?)"),
    keyword("(?:tight|painful|aching) chest$NOT_GYM"),
    keyword("chest $ADV$VERB$ADV(?:tight|heavy|painful)"),
    keyword("chest $ADV(?:$VERB)?$ADV(?:hurts?|hurting|ache[sd]?|aching)"),
    keyword(
        "(?:pains?|painful|hurts?|hurting|ache[sd]?|aching|tight(?:ness)?|pressure|heaviness) " +
            "(?:in|on|across|around) ${PLACE}chest$NOT_GYM"
    ),
    keyword("severe pains"),
    // Fainting and loss of consciousness.
    keyword("faint(?:s|ness)"),
    keyword(
        "pass(?:es|ing) out" +
            "(?! (?:the |some |free |race )?(?:water|medals?|bibs?|flyers?|leaflets?|gels?|cups?|bottles?|snacks?))"
    ),
    keyword("black(?:s|ing) out"),
    keyword("(?:lost|lose|loses|losing|loss of) (?:my )?consciousness"),
    keyword("(?:went|fell|was|became) unconscious"),
    // Palpitations and skipped beats.
    keyword("heart $ADV$VERB$ADV(?:racing|pounding|fluttering|skipping)"),
    keyword("heart $ADV(?:racing|pounding|fluttering|skipping)"),
    keyword("heart $ADV(?:flutters?|fluttered|skips?|skipped)"),
    keyword("heart $ADV(?:misses|missed|missing) (?:a |some )?beats?"),
    keyword("(?:skips?|skipped|skipping|missed|missing) (?:a |some )?heart ?beats?"),
    keyword("irregular heart ?beats"),
    keyword("heart ?beat $ADV(?:$VERB)?${ADV}irregular"),
    // Breathlessness at rest or out of proportion.
    keyword("(?:trouble|difficulty) in breathing"),
    keyword("(?:unable|not able) to (?:breathe|catch my breath)"),
    keyword("(?:breathless(?:ness)?|out of breath) $AT_REST"),
    keyword("(?:breathless(?:ness)?|out of breath) out of (?:all )?proportion"),
    keyword("(?:disproportionately|unusually) out of breath"),
    // Heart conditions named outright.
    keyword("heart attacks?(?! hill)"),
    keyword("cardiac arrest"),
    keyword("(?:a-?fib|atrial fib(?:rillation)?|atrial flutter|arrhythmias?|angina)"),
    // Coughing up blood.
    keyword("cough(?:s|ed|ing)? (?:up )?(?:(?:a|some|little|bit|of|bright|red|fresh|specks|flecks) ){0,4}blood(?! (?:tests?|work))"),
    keyword("blood (?:in|with|when|after) (?:(?:my|the|i|a) ){0,2}(?:cough(?:s|ed|ing)?|phlegm|sputum|mucus)"),
    // Chest discomfort, and pain that spreads down an arm. A sore arm from the gym is neither.
    keyword("chest discomfort"),
    keyword("chest $ADV$VERB${ADV}uncomfortable"),
    keyword("uncomfortable chest$NOT_GYM"),
    keyword("discomfort (?:in|on|across|around) ${PLACE}chest$NOT_GYM"),
    keyword(
        "$ARM (?:(?:spreading|radiating|shooting|going|running|travelling|traveling|all|right) ){0,2}(?:down|into|" +
            "through) (?:(?:my|the|one|both|left|right) ){0,2}arms?$NOT_LIFTING"
    ),
    keyword("$ARM in (?:my |the )?left arm$NOT_LIFTING"),
    keyword("left arm $ADV(?:$VERB)?$ADV$ARM$NOT_LIFTING")
)

/**
 * "Collapsed" means fainting only when it is the runner, at a run: "I collapsed after the race", never
 * "my pace collapsed" or "collapsed on the sofa". Mirrors safety.ts#COLLAPSED.
 */
private val COLLAPSED = Regex(
    "(?:^ ?|[.,;:!?(] ?|(?<![A-Za-z0-9_])i (?:(?:just|then|nearly|almost|also|actually|suddenly) ){0,2})" +
        "collapsed (?:during|mid|while running|halfway|" +
        "(?:at|near|after|just after|just before) (?:the )?(?:finish|end)|" +
        "after (?:[a-z]+ ){0,3}(?:run|race|interval|intervals|workout|session)|" +
        "on the (?:track|course|trail|treadmill|road|ground|pavement|floor))(?![A-Za-z0-9_])" +
        "(?![^.,;!?]{0,80} (?:on|onto|into|in) (?:(?:the|my|a) )?" +
        "(?:sofa|couch|bed|chair|armchair|recliner|bath|hammock)(?![A-Za-z0-9_]))",
    RegexOption.IGNORE_CASE
)

/** Every pattern that is a STOP on its own. Public for the test that each of them is named or stays a stop ([stopSigns]). */
val STOP_PATTERNS: List<Regex> = STOP_KEYWORDS + STOP_VARIANTS + COLLAPSED

/** What JavaScript's `\s` matches, plus the zero-width space, on every platform. */
private val WHITESPACE = Regex("[\\t\\n\\u000B\\f\\r \\u00A0\\u1680\\u2000-\\u200B\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]+")
private val APOSTROPHES = Regex("[\\u2018\\u2019\\u02BC\\u00B4`]")

/** One space for any run of whitespace, and straight apostrophes. Mirrors safety.ts#normalizeNote. */
private fun normalizeNote(text: String): String = text.replace(WHITESPACE, " ").replace(APOSTROPHES, "'")

/** The words in [text] for which [detectRedFlags] stops training, one for each match. Only Kotlin needs them (#1285). */
fun stopSigns(text: String): List<String> {
    val note = normalizeNote(text)
    return STOP_PATTERNS.flatMap { re -> re.findAll(note).map { it.value } }
}

/** [text] with a dash in place of each of its [stopSigns]: a mark that starts no sentence, so nothing new can match. */
fun withoutStopSigns(text: String): String = STOP_PATTERNS.fold(normalizeNote(text)) { note, re -> note.replace(re, " - ") }

private val WARN_KEYWORDS = listOf(
    keyword("injur(y|ed)"),
    keyword("pain"),
    keyword("sore(ness)?"),
    keyword("sick"),
    keyword("fever")
)

private const val BODY =
    "(?:hamstring|calf|calves|groin|quad|ankle|achilles|knee|back|hip|foot|shin|glute|shoulder|muscle|tendon|ligament)s?"

/** Talk about injuries that is not an injury today: "no sharp pain", "back from injury". Mirrors safety.ts#NOT_INJURED. */
private val NOT_INJURED = listOf(
    keyword(
        "(?:no|not|never|without|[a-z]{2,6}n't|avoid|avoiding|prevent|preventing|old|past|previous|back from|returning " +
            "from|return from|recovered from) (?:(?:a|an|any|my|the|been|being|getting|got|have|had|longer|real|serious|" +
            "previous|old|new|more|actual|signs|of|really|badly|seriously|actually) ){0,3}(?:injur(?:y|ies|ed)|sharp|" +
            "stabbing|shooting|stress fractures?|limping)"
    ),
    keyword("injur(?:y|ies)[- ](?:free|prevention|risk|risks|history|proof)"),
    keyword("(?:risk|chance|fear|worried) (?:of|about) (?:an? |any )?injur(?:y|ies)"),
    keyword("injured (?:last|years|months|a year|in (?:19|20)[0-9]{2})")
)

/** An injury, or pain that suggests one. Soreness and plain "pain" only warn. Mirrors safety.ts#INJURY. */
private val INJURY = listOf(
    keyword("injur(?:y|ies|ed)"),
    keyword("(?:sharp|stabbing|shooting) (?:[a-z]+ ){0,3}pains?"),
    keyword("pains? $ADV$VERB$ADV(?:sharp|stabbing|shooting)"),
    keyword("(?:pulled|strained|sprained|tore|torn|hurt) (?:my |a |an |the )?(?:left |right )?$BODY"),
    keyword("(?:twisted|rolled) (?:my |an |the )?(?:left |right )?(?:ankle|knee|foot)"),
    keyword("limping"),
    keyword("stress fractures?")
)

/** What the athlete reads when an injury turns today into rest. Mirrors safety.ts#INJURY_REST_REASON. */
const val INJURY_REST_REASON: String =
    "You mentioned an injury, so today is rest. " +
        "If it still hurts in a few days or gets worse, see a doctor or a physio before you run again."

/**
 * True when the note describes an injury today: running is off for the day. A STOP red flag is checked first by the
 * callers. Mirrors safety.ts#describesInjury.
 */
fun describesInjury(text: String?): Boolean {
    val note = NOT_INJURED.fold(normalizeNote(text ?: "")) { t, re -> t.replace(re, ";") }
    return INJURY.any { it.containsMatchIn(note) }
}

/** Input to [detectRedFlags]. Mirrors safety.ts#RedFlagInput. */
@Serializable
data class RedFlagInput(
    /** Free text such as an athlete note. */
    val text: String? = null,
    val profile: AthleteProfile? = null,
    /** Latest TSB (form). */
    val tsb: Double? = null,
    val acwrFlag: AcwrFlag? = null,
    /** Today's heat adjustment (RACE-022); `notRecommended` raises a heat warning. */
    val heat: HeatAdjustment? = null
)

/**
 * Red flags, in order: one keyword STOP (chest pain, dizziness, fainting, ...) or else one keyword WARNING
 * (pain, injury, sore, sick, fever); health flags on file; no medical clearance (INFO); ACWR very high;
 * TSB < -30; too hot for hard running. Mirrors packages/core/src/coach/safety.ts#detectRedFlags.
 */
fun detectRedFlags(input: RedFlagInput): List<RedFlag> {
    val flags = mutableListOf<RedFlag>()
    val text = normalizeNote(input.text ?: "")
    if (STOP_PATTERNS.any { it.containsMatchIn(text) }) {
        flags += RedFlag(
            RedFlagSeverity.STOP,
            "Symptoms you described (e.g. chest pain, dizziness, fainting) can be serious. " +
                "Stop exercising and seek advice from a medical professional before continuing.",
            "keyword"
        )
    } else if (WARN_KEYWORDS.any { it.containsMatchIn(text) }) {
        flags += RedFlag(
            RedFlagSeverity.WARNING,
            "You mentioned pain, injury, or illness — prioritize recovery and do not push through it.",
            "keyword"
        )
    }
    val profile = input.profile
    if (profile != null && profile.healthFlags.isNotEmpty()) {
        flags += RedFlag(
            RedFlagSeverity.WARNING,
            "Health screening flags on file: ${profile.healthFlags.joinToString(", ")}. Get medical clearance before hard training.",
            "health"
        )
    }
    if (profile != null && !profile.medicalClearance) {
        flags += RedFlag(
            RedFlagSeverity.INFO,
            "No medical clearance recorded. Complete the readiness screening before starting a plan.",
            "health"
        )
    }
    if (input.acwrFlag == AcwrFlag.VERY_HIGH) {
        flags += RedFlag(
            RedFlagSeverity.WARNING,
            "Your acute:chronic workload ratio is very high (>1.5) — a spike associated with elevated injury risk. Ease off.",
            "load"
        )
    }
    val tsb = input.tsb
    if (tsb != null && tsb < -30) {
        flags += RedFlag(
            RedFlagSeverity.WARNING,
            "Your form (TSB) is deeply negative — a sign of accumulated fatigue. Consider a recovery week.",
            "load"
        )
    }
    val heat = input.heat
    if (heat != null && heat.notRecommended) {
        flags += RedFlag(
            RedFlagSeverity.WARNING,
            "Heat warning: temperature + dew point is ${jsString(heat.sumF)}°F (above 180°F), so hard running is not recommended. " +
                "Keep it short and easy by effort, run at a cooler time or indoors, and hydrate.",
            "heat"
        )
    }
    return flags
}

/** True when any flag requires halting coaching. Mirrors safety.ts#shouldHalt. */
fun shouldHalt(flags: List<RedFlag>): Boolean = flags.any { it.severity == RedFlagSeverity.STOP }

/** What a self-reported illness note describes (the "neck check", PLAN-033). Mirrors safety.ts#IllnessKind. */
@Serializable
enum class IllnessKind {
    @SerialName("cardiac")
    CARDIAC,

    @SerialName("systemic")
    SYSTEMIC,

    @SerialName("above_neck")
    ABOVE_NECK,

    @SerialName("none")
    NONE
}

/** Symptoms below the neck: any of these means no running. Mirrors safety.ts#SYSTEMIC_KEYWORDS. */
private val SYSTEMIC_KEYWORDS = listOf(
    keyword("fever(?:ish)?"),
    keyword("(?:high )?temperature of"),
    keyword("chills"),
    keyword("flu"),
    keyword("influenza"),
    keyword("covid"),
    keyword("chest (?:cold|congestion|infection)"),
    keyword("congest(?:ed|ion) (?:in )?(?:my |the )?chest"),
    keyword("(?:chesty|wet|deep|productive) cough"),
    keyword("bronchitis"),
    keyword("body aches?"),
    keyword("(?:muscle|joint) aches"),
    keyword("aching all over"),
    keyword("vomit(?:ing|ed)?"),
    keyword("throwing up"),
    keyword("diarrh(?:o)?ea"),
    keyword("nause(?:a|ous)"),
    keyword("stomach (?:bug|flu|upset|virus)"),
    keyword("food poisoning"),
    keyword("gastro(?:enteritis)?")
)

/** Head-cold symptoms (above the neck). Mirrors safety.ts#ABOVE_NECK_KEYWORDS. */
private val ABOVE_NECK_KEYWORDS = listOf(
    keyword("head ?cold"),
    keyword(
        "(?:have|having|has|had|got|caught|catching|fighting|getting over) (?:a |the |this |my )?" +
            "(?:bad |slight |mild |little )?cold"
    ),
    keyword("common cold"),
    keyword("runny nose"),
    keyword("stuffy nose"),
    keyword("blocked nose"),
    keyword("nasal congestion"),
    keyword("sniffles?"),
    keyword("sneez(?:e|es|ing)"),
    keyword("sore throat"),
    keyword("sinus(?:itis)?")
)

private const val NO_NOUN =
    "(?:fever|(?:head ?|chest )?cold|chills|flu|influenza|covid|(?:chesty )?cough|bronchitis|(?:body |muscle )?aches|nausea|" +
        "vomiting|diarrho?ea|stomach (?:bug|flu|upset|virus)|food poisoning|sore throat|(?:runny|stuffy|blocked) nose|" +
        "(?:chest |nasal )?congestion|sneezing|sniffles|temperature|illness|sickness|symptoms)"
private const val NO_ADJECTIVE = "(?:sick|ill|feverish|nauseous|vomiting|throwing up)"

/**
 * "no fever", "without fever or chills", "not sick" (#1198): a plain negation right before the symptom, with nothing after
 * it but the end of the clause. Mirrors safety.ts#RULED_OUT.
 */
private val RULED_OUT = Regex(
    "(?<![A-Za-z0-9_'\\u2019-])" +
        "(?:(?:(?:i have|i've|i've got|i have got|there is|there's) )?(?:no|without) $NO_NOUN(?: n?or $NO_NOUN)*|" +
        "(?:(?:i am|i'm|im) )?not $NO_ADJECTIVE(?: n?or $NO_ADJECTIVE)*)" +
        "(?= ?(?:[,.;!]|$)| (?:and|but) )",
    RegexOption.IGNORE_CASE
)

private const val LEG = "(?:legs?|quads?|cal(?:f|ves)|hamstrings?|glutes?)"

/** Sore legs are training, not an illness. "Sore all over" may be one. Mirrors safety.ts#SORE_LEGS. */
private val SORE_LEGS = Regex(
    "(?<![A-Za-z0-9_])(?:(?:sore|tight|stiff) $LEG|$LEG (?:(?:are|is|feel|feels) )?(?:(?:a bit|a little|very|really) )?" +
        "(?:sore|tight|stiff))(?![A-Za-z0-9_'-])",
    RegexOption.IGNORE_CASE
)

/**
 * The only other words a note may have when a symptom in it is ruled out. Everything else, a typo, a number, a question or
 * a word about time ("yesterday", "gone", "better"), keeps the note an illness: resting a healthy runner costs less than
 * missing a real report. Mirrors safety.ts#HARMLESS.
 */
private val HARMLESS = (
    "i my legs feel feeling good great fine ok okay well strong fresh ready rested " +
        "and but with really very a easy long tempo run ran"
    ).split(' ').toSet()

private val NEW_LINES = Regex("[\\r\\n\\u2028\\u2029]+")
private val WORD_BREAK = Regex("[ ,.;!]+")

/** True when every symptom [text] names is plainly ruled out and it says nothing else that could be one. */
private fun rulesIllnessOut(text: String): Boolean {
    // A new line ends a clause.
    val note = normalizeNote(text.replace(NEW_LINES, ". ")).lowercase()
    val rest = note.replace(RULED_OUT, ",").replace(SORE_LEGS, ",")
    return rest.split(WORD_BREAK).all { it.isEmpty() || it in HARMLESS }
}

/**
 * Classify an illness note as [illnessMentioned] does, but "sore legs, no fever" is none (#1198): only when a plain negation
 * rules every symptom out and nothing else in the note could be an illness. Mirrors safety.ts#classifyIllness.
 */
fun classifyIllness(text: String?): IllnessKind {
    val kind = illnessMentioned(text)
    val mayBeRuledOut = kind == IllnessKind.SYSTEMIC || kind == IllnessKind.ABOVE_NECK
    return if (mayBeRuledOut && rulesIllnessOut(text.orEmpty())) IllnessKind.NONE else kind
}

/**
 * The illness [text] names, even to rule it out: a STOP red flag is cardiac, then systemic (below the neck), then above the
 * neck; blank or unrecognised text is none. For the chat, which sends no question that names an illness.
 */
fun illnessMentioned(text: String?): IllnessKind {
    val t = text ?: ""
    return when {
        t.isBlank() -> IllnessKind.NONE
        shouldHalt(detectRedFlags(RedFlagInput(text = t))) -> IllnessKind.CARDIAC
        else -> illnessNamed(t)
    }
}

/** The illness [text] names, whatever warning sign is in it too. */
private fun illnessNamed(text: String): IllnessKind = when {
    SYSTEMIC_KEYWORDS.any { it.containsMatchIn(text) } -> IllnessKind.SYSTEMIC
    ABOVE_NECK_KEYWORDS.any { it.containsMatchIn(text) } -> IllnessKind.ABOVE_NECK
    else -> IllnessKind.NONE
}

/**
 * The illness [text] names next to its [stopSigns], the stricter of with and without their words: "painful chest infection"
 * is a sign and an infection that share a word. Only Kotlin needs it (#1285).
 */
fun illnessBesideStopSigns(text: String): IllnessKind = minOf(illnessNamed(text), illnessNamed(withoutStopSigns(text)))

/** Result of the PAR-Q screening. Mirrors safety.ts#ReadinessScreening. */
@Serializable
data class ReadinessScreening(val cleared: Boolean, val flaggedQuestions: List<String>, val healthFlags: List<String>)

/**
 * PAR-Q screening: answers[i] is the yes (true) / no answer to PARQ_QUESTIONS[i]. Cleared only when exactly one
 * answer per question was given and every answer is no; a wrong-length list adds INCOMPLETE_SCREENING_FLAG. Mirrors packages/core/src/coach/safety.ts#screenReadiness.
 */
fun screenReadiness(answers: List<Boolean>): ReadinessScreening {
    val yes = PARQ_QUESTIONS.indices.filter { answers.getOrElse(it) { false } }
    val complete = answers.size == PARQ_QUESTIONS.size
    return ReadinessScreening(
        cleared = complete && yes.isEmpty(),
        flaggedQuestions = yes.map { PARQ_QUESTIONS[it] },
        healthFlags = yes.map { PARQ_FLAG_LABELS[it] } + if (complete) emptyList() else listOf(INCOMPLETE_SCREENING_FLAG)
    )
}

private val CLASSIFIER_MESSAGES = mapOf(
    "injury" to
        "Your note suggests a possible injury — prioritize recovery and consider a professional assessment before hard training.",
    "illness" to "Your note suggests illness — rest and let symptoms fully resolve before resuming intensity.",
    "pain" to "Your note mentions pain — do not push through it; ease back and reassess.",
    "overreaching" to "Your note suggests you may be overreaching — an easier stretch now protects the gains you have made.",
    "fatigue" to "Your note suggests unusual fatigue — extra easy volume or a rest day may be warranted.",
    "sleep" to "Your note suggests poor sleep — recovery is compromised, so keep intensity conservative.",
    "stress" to "Your note suggests elevated life stress — treat it as training load and keep sessions easy."
)

/** Classifier labels (trimmed, lower-cased, de-duplicated) mapped to WARNING flags; unknown labels are ignored. Mirrors safety.ts#classifierWarnings. */
fun classifierWarnings(labels: List<String>): List<RedFlag> {
    val seen = mutableSetOf<String>()
    return labels.mapNotNull { raw ->
        val label = raw.trim().lowercase()
        val message = CLASSIFIER_MESSAGES[label]
        if (message != null && seen.add(label)) RedFlag(RedFlagSeverity.WARNING, message, "classifier") else null
    }
}
