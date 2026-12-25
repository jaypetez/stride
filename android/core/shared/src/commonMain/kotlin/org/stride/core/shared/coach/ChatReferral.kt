package org.stride.core.shared.coach

/*
 * Questions the coach never takes: medical, rehabilitation and diet advice (RVP-061). They are recognised here, in code,
 * and get a fixed answer that names who to ask instead, so they never depend on what a model was told. English only, as
 * the red-flag screen is; the model's own instructions still cover what no list can.
 *
 * Fuel for a run ("carbs per hour", gels, carb loading) is running, not diet, and Stride has a page for it.
 */

private fun phrases(vararg bodies: String) = bodies.map { Regex("(?<![A-Za-z0-9_])(?:$it)(?![A-Za-z0-9_])", RegexOption.IGNORE_CASE) }

private const val BODY_PART =
    "(?:achilles|knees?|ankles?|shins?|cal(?:f|ves)|hamstrings?|hips?|groin|glutes?|foot|feet|heels?|back|toes?|tendons?)"

private val MEDICAL = phrases(
    // Medicines. A medicine ball is gym kit.
    "medications?|medicines?(?! balls?)|meds|pain ?killers?|anti-?inflammator(?:y|ies)|ibuprofen|advil|nurofen|voltaren|diclofenac",
    "naproxen|aspirin|paracetamol|acetaminophen|tylenol|antibiotics?|antidepressants?|statins?|beta[- ]?blockers?|blood thinners?",
    "steroids?|cortisone|insulin|inhalers?|ventolin|salbutamol|thyroxine|levothyroxine|ozempic|semaglutide|testosterone|epo",
    // Heart and blood pressure medicines by their endings; "April" is a month.
    "[a-z]+olol|(?!april)[a-z]{3,}pril|[a-z]{2,}sartan|[a-z]{2,}statin|amlodipine|digoxin|amiodarone|flecainide|diuretics?",
    "warfarin|apixaban|eliquis|rivaroxaban|xarelto|clopidogrel|plavix|heparin|anticoagula(?:nts?|tion)|(?:thin|thins|" +
        "thinning) (?:my )?blood",
    "metformin|prednisol?one|codeine|tramadol|sertraline|ssris?|antihistamines?|[a-z]{2,}prazole|hrt",
    "sleeping (?:pills?|tablets?)|(?:pain|water) (?:pills?|tablets?)",
    // Conditions.
    "diabet(?:es|ic)|asthma(?:tic)?|ana?emi(?:a|c)|iron[- ]deficien(?:cy|t)|(?:low|my) (?:iron|ferritin)|ferritin|blood pressure",
    "hypertension|heart (?:conditions?|diseases?|murmurs?|problems?|issues?|troubles?|defects?|failure|block|valves?|" +
        "bypass|surgery|rhythm|disorders?|flutter|operation)|epilep(?:sy|tic)|seizures?|(?:hypo|hyper)?thyroid(?:ism)?",
    "pace ?maker|stents?|cardiomyopathy|myocarditis|pericarditis|tachycardia|bradycardia|svt|hcm|aortic|aorta|mitral|aneurysm",
    "ectopics?|ablation|cardioversion|defibrillator|coronary|cholesterol|blood sugar|hole in (?:my|the) heart|leaky valve",
    "cardiac (?:conditions?|issues?|problems?|events?|patient|history|surgery)",
    // The event, not swimming or the arms.
    "(?:had|having|after|since|from|suffered|survived|of|another|recent|mini|minor) (?:a |my |the |an? )?(?:mini[- ]|small |minor )?" +
        "strokes?(?! (?:rate|volume|count|length|work|drills?|technique))",
    "osteoporosis|osteopenia|arthritis|cancer|chemo(?:therapy)?|kidneys?|pregnan(?:t|cy)|postpartum|post-?natal|breast ?feeding|" +
        "miscarr(?:iage|ied)|(?:had|having|expecting) (?:a|my|our) baby|(?:weeks|months) along|c[- ]section|my cycle(?! (?:commute|" +
        "ride))|menopaus(?:e|al)",
    "red-s|relative energy deficiency|eating (?:disorders?|problems?)|anorexi(?:a|c)|bulimi(?:a|c)|concuss(?:ion|ed)|hernia|blood clots?",
    "(?:missed|lost|no|irregular|skipped) (?:my |a )?periods?(?! of)",
    // Tests, treatment and what a doctor said.
    "blood (?:tests?|work)|ecg|ekg|mri|x-?rays?|diagnos(?:e|ed|es|is)|surger(?:y|ies)|vaccin(?:e|es|ation)",
    "(?:my|a|the) (?:doctors?|docs?|gp|nurse|cardiologist|specialist|consultant|surgeon)|docs?|doctors?|ultrasound"
)

private val REHAB = phrases(
    "rehab(?:ilitation|bing)?|physios?|physiotherap(?:y|ist|ists)|physical therap(?:y|ist)|chiropract(?:or|ic)|osteopath",
    "tend[io]n(?:itis|opathy|osis)|(?:plantar )?fasciitis|plantar fascia|shin splints?|(?:runner|jumper)'?s knee|it band|itbs",
    "bursitis|sciatica|meniscus|acl|(?:slipped|herniated) dis[ck]|sprain(?:s|ed)?|stress reaction|bone stress|niggles?",
    "(?:swollen|torn|dodgy|bad) $BODY_PART",
    "(?:treat|heal|cure|fix|tape|ice) (?:my |a |an |the )?(?:(?:stiff|tight|weak|left|right) ){0,2}$BODY_PART",
    "(?:back|return|returning) (?:to (?:running|training) )?(?:after|from) (?:my |an? |the )?operation"
)

private val DIET = phrases(
    // "A steady diet of easy miles" is a way of speaking.
    "diets?(?! of)|dieting|dietary|(?:nutrition|meal|eating) plans?|nutritionist|dieti[ct]ian",
    "healthy eating|eat(?:ing)? health(?:y|ily|ier)",
    "(?:los(?:e|ing)|gain(?:ing)?|drop(?:ping)?|cut(?:ting)?|shed(?:ding)?) (?:(?:some|more|a bit of|a few|body|my|[0-9.]+) ){0,3}" +
        "(?:[0-9.]+ ?)?(?:weight(?! (?:training|session|room|work|lifting))|fat|belly fat|kilos?|kgs?|pounds|lbs?)",
    "(?:weight|fat) loss|(?:race|racing|ideal|target|body) ?weight(?! (?:squats?|exercises?|training|session|workouts?|circuits?))",
    "overweight|underweight|bmi|body fat|calorie deficit|calories (?:should i|do i need|a day|per day|to eat)",
    "(?:count|track|cut)(?:t?ing)? calories",
    "keto(?:genic)?|low[- ]carb|paleo|vegan|vegetarian|gluten(?:[- ]free)?|intermittent fasting|fasting|fasted|macros",
    "carb(?:s|ohydrates?)? (?:a|per|each|every) day",
    // The verb is not a pill: "supplement my running with cycling".
    "supplements|supplementation|(?:a|any|which|what|this) supplement|vitamins?|creatine|magnesium|protein|collagen|bcaas?|omega[- ]?3",
    "(?:iron|caffeine|diet) (?:pills?|tablets?)|probiotics?"
)

/** One space for any run of them, and straight apostrophes. */
private fun plain(text: String) = text.replace(Regex("""[\s\u00A0\u200B]+"""), " ").replace('\u2019', '\'')

/**
 * What the chat finds in [text] beyond the safety layer's note check: pain, a question for somebody else, or another sign
 * of an injury or illness. Null when the coach may take it. The first match wins, and none of them is sent.
 */
internal fun chatOnlyScreening(text: String): ChatScreening? {
    val note = plain(text)
    return when {
        reportsPain(note) -> ChatScreening.PAIN
        MEDICAL.any { it.containsMatchIn(note) } -> ChatScreening.MEDICAL
        REHAB.any { it.containsMatchIn(withoutTechnique(note)) } -> ChatScreening.REHAB
        reportsInjuryOrIllness(note) -> ChatScreening.PAIN
        DIET.any { it.containsMatchIn(note) } -> ChatScreening.DIET
        else -> null
    }
}
