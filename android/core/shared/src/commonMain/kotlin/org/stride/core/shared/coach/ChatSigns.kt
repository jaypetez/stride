package org.stride.core.shared.coach

/*
 * Pain, injury and illness in words the safety layer's note check (Safety.kt) does not list (RVP-061). Only the chat uses
 * them: such a question gets fixed words, is not sent and is not exported. When it is not clear whether somebody reports
 * something, it counts as a report: a harmless question that is stopped costs less than a health answer that is sent.
 *
 * It cannot know every wording, and it knows only English.
 */

/** Running words with a body part in them. They are taken out first: "How do I fix my heel strike?" is about technique. */
private const val TECHNIQUE =
    "(?:heel|foot|midfoot|forefoot|toe)[- ](?:strik(?:e|es|er|ers|ing)|landings?|plant|pods?|turnover|drop|off|box|raises?)|" +
        "hip[- ](?:drops?|extension|hinges?|mobility|flexion|thrusts?|openers?)|knee[- ](?:drive|lift|raises?)|high knees|cal(?:f|" +
        "ves)[- ]raises?|glute[- ]bridges?|leg[- ](?:day|days|speed|turnover|press|swings?)|back[- ](?:half|end|to back|nine|" +
        "of (?:my |the )?(?:[a-z]+ )?(?:plan|race|pack|run|week|block))|back-to-back|back squats?|ankle mobility"

/** More than the places a rehab question names: whatever hurts is a report, wherever it is. */
private const val PART =
    "(?:achill[ei]+s|knees?|kneecaps?|ankles?|shins?|cal(?:f|ves)|hamstrings?|hammy|hips?|groin|glutes?|foot|feet|heels?|soles?|" +
        "calfs|adductors?|abductors?|peroneals?|psoas|tibia|fibula|abs|collar ?bones?|toes?|toenails?|tendons?|ligaments?|legs?|" +
        "quads?|thighs?|muscles?|arch(?:es)?|joints?|shoulders?|elbows?|wrists?|fingers?|thumbs?|ribs?|spine|pelvis|sacrum|neck|" +
        "throat|glands?|lungs?|stomach|tummy|belly|abdomen|guts?|bum|butt|buttocks?|piriformis|soleus|it ?bands?|itb|metatarsals?|" +
        "cartilage|bones?|nipples?|skin|bladder|(?:my|the|your|lower|upper|mid|middle) (?:(?:left|right|lower|upper) )?(?:back|side|" +
        "hands?|arms?|head|ears?|eyes?|face|jaw|chest))"

/** The parts training talk seldom names as the runner's own. Not legs: they are heavy, tired or fresh in every other question. */
private const val SPOT =
    "(?:achill[ei]+s|plantar|knees?|kneecaps?|ankles?|shins?|cal(?:f|ves|fs)|hamstrings?|hammy|hips?|groin|glutes?|foot|feet|heels?|" +
        "soles?|toes?|toenails?|tendons?|quads?|thighs?|arch(?:es)?|back|shoulders?|neck|throat|stomach|tummy|guts?|ribs?|joints?|" +
        "it ?bands?|itb|skin|adductors?|abductors?|peroneals?|psoas|tibia|fibula|abs|collar ?bones?)"

/**
 * What such a part may do without being a complaint: "My feet get cold in winter", "My calves are stronger now", "My feet
 * land too far in front". Not when it goes on: "... but catches at the ankle", "... and turn white".
 */
private const val NO_COMPLAINT =
    "(?! (?:always |often |also |still |now )?(?:(?:gets?|are|is|go|feels?) (?:so |really |very |much |a lot )?" +
        "(?:stronger|strong|cold in|cold when it|cold on|wet|sweaty|muddy)|lands?|strikes?|points?|hits? the ground|" +
        "turns? (?:in|out|inwards?|outwards?))(?![a-z])(?![^.!?;]{0,80} (?:but|and (?:then |they |it )?(?:go|goes|turns?|get|" +
        "gets))(?![a-z])))"

/** "My knee is ...", "my calf keeps ...": nearly always a complaint, however it goes on. */
private const val COMPLAINT =
    "my (?:(?:left|right|lower|upper|poor|big|little|old|other) ){0,2}$SPOT$NO_COMPLAINT" +
        "(?:'s|'ve| (?:just |still |also |now |really |often |always |sometimes )?(?:is|are|was|were|has|have|had|feels?|felt|" +
        "keeps?|kept|gets?|got|starts?|started|makes?|falls?|goes|went|does|doesn'?t|don'?t|won'?t|isn'?t|aren'?t|complains?|needs?|" +
        "blew|(?!(?:lands|hits|points|turns|sleeves|socks|shoes|insoles|straps)(?![a-z]))[a-z]+s))"

/** Up to five words of the same sentence. */
private const val WORDS = "(?:[a-z0-9',/%-]+ ){0,5}"
private const val FEW = "(?:[a-z0-9',/%-]+ ){0,3}"
private const val OF = "(?:(?:my|a|an|the|one|both|of|left|right|big|little|small|front|other) ){0,4}"

/** What may be "hurt" without a body: "Will a week off hurt my fitness?" */
private const val AIMS =
    "(?:(?:(?:my|your|our|overall|running|aerobic|marathon|race|long[- ]term|average|easy|weekly) ){1,3}(?:races?|racing|training|" +
        "times?|chances|pace|pacing|goals?|results?|gains|plan|confidence)|(?:(?:my|your|our|overall|running|aerobic|marathon|race|" +
        "long[- ]term) ){0,3}(?:fitness|form|progress|performances?|speed|endurance|recovery|economy|adaptations?))"

private fun words(vararg bodies: String) =
    Regex("(?<![A-Za-z0-9_])(?:${bodies.joinToString("|")})(?![A-Za-z0-9_])", RegexOption.IGNORE_CASE)

private val TECHNIQUE_WORDS = words(TECHNIQUE)

/** A body part that hurts, whatever follows: "My knee hurts racing downhill". */
private val BODY_HURTS = words(
    "$PART,? $WORDS(?:hurts?|hurting|painful)",
    "(?:hurts?|hurting|painful) $OF$PART"
)

/** Taken out when no body part hurts; any "hurt" that is left is a report. */
private val HARMLESS_HURT = words(
    "nothing (?:really |else )?hurts",
    "(?:hurts?|hurting) $AIMS",
    "(?:supposed|meant) to (?:be |feel )?(?:so |this |really |a bit |a little )?(?:hurt|hurting|painful)",
    // A question that starts with it and goes on: "Does it hurt to skip a run?". Never "It does hurt when I run".
    "(?:should|will|would|won't|wouldn't|does|do|can|could|might|may) (?!(?:it )?(?:still|really|always|also) )[a-z]+ " +
        "(?:[a-z0-9'-]+ ){0,3}hurt (?:to|if|or)",
    "(?:won'?t|wouldn'?t|can'?t|couldn'?t) hurt to",
    "painful (?:intervals?|sessions?|workouts?|races?|reps?|repeats?|lessons?|miles?)"
)
private val HURT = words(
    "hurts?|hurting|painful",
    "pains",
    "ach(?:e|es|ed|ing|y)",
    "(?:head|back|ear|tooth|stomach|belly|tummy)[- ]?aches?"
)

/** Said of any part of the body, before or after it. */
private const val STATE =
    "(?:tight|tightness|tightened|tightening|stiff|stiffness|stiffened|tender|tenderness|sensitive|puffy|cramps?|cramped|cramping|" +
        "spasms?|discomfort|uncomfortable|pinch(?:es|ed|ing)?|stinging|stings|stabbing|burning|weakness|broken|broke|cracked|" +
        "sprained|strained|strain|pulled|torn|tore|twisted|tweaked|jarred|dislocated|popped|popping|snapped|clicking|clicks?|pops?|" +
        "cracks?|crunch(?:es)?|grinds?|grinding|crunching|buckl(?:ed|es|ing)|seiz(?:ed|es|ing)|locked|locks|locking|twitching|" +
        "unstable|nagging|niggl(?:e|es|ing)|fluid|jab|injections?|niggly|dodgy|bad|blisters?|blistered|cuts?|grazed?|infected|itchy|" +
        "rash|lump|swell(?:s|ed)?|sharp|tug|tugging|overstretched|jolts?|zingers?|zaps?|clunk(?:s|ing)?|irritated|aggravated|" +
        "complain(?:s|ed|ing)|grumbl(?:es|ed|ing)|asleep|toast|nursing|catching|moaning|sliding|flar(?:ed|es|ing))"

private val INJURIES = words(
    // Signs that need no body part beside them.
    "swoll?en|swelling|inflamed|inflammation|twinges?|twinging|fractur(?:e|es|ed|ing)|dislocat(?:e|ed|ion)|limp|limps|limped|limping",
    "hobbl(?:e|es|ed|ing)|throb(?:s|bed|bing)?|agony|excruciating|bruis(?:e|es|ed|ing)|tingl(?:e|es|ed|ing|y)|numb(?:ness)?",
    "pins and needles|bleed(?:s|ing)?|bled|flare[- ]?ups?|ruptured?|ligament damage|hair ?line crack|trapped nerve|pinched nerve",
    "$PART,? $WORDS$STATE",
    "$STATE (?:feeling |sensation )?(?:(?:in|on|across|around|behind|under|near|inside|outside|down|at|with) )?$OF$PART",
    // "is bad", "feels wrong", "isn't right": only right after the body part's own verb.
    "$PART,? $FEW(?:is|are|was|were|feels?|felt|feeling|been|gets?|got|getting|went|goes|gone|looks?|seems?|keeps?) " +
        "$FEW(?:bad|worse|weird|wrong|off|funny|odd|strange|dodgy|iffy|sketchy|loose|wobbly|black|purple|blue|red|stuck|knackered)",
    "$PART,? $FEW(?:not|isn'?t|aren'?t|wasn'?t|doesn'?t|don'?t|won'?t|can'?t) $FEW(?:right|good|great|happy|normal|work|bend|" +
        "straighten|heal|move)",
    "$PART,? $FEW(?:gave|gives|giving|given|give) (?:way|out|up|me)",
    "$PART,? $FEW(?:play(?:s|ed|ing)?|act(?:s|ed|ing)?) up|$PART,? $FEW(?:bother(?:s|ed|ing)?|kill(?:s|ed|ing)|troubl(?:es|ed|ing)) me",
    "$PART (?:just |suddenly |has |have )?(?:went|gone)",
    "$PART (?:problems?|issues?|troubles?|complaints?|strains?|tears?|tweaks?)",
    "$PART (?:keeps|kept)|(?:problems?|issues?|trouble|struggl(?:e|es|ed|ing)|bother|grief|gyp|jip|sensation|knot|pressure|" +
        "something|anything|up|pull|pop|snap|tear|crack|click|catch|it) " +
        "(?:(?:is |feels )?(?:wrong|weird|off|funny) )?(?:with|in|on|at|around|behind|under|from|to) $OF$PART",
    // Things that happen to somebody.
    "(?:pulled|strained|sprained|tore|torn|twisted|rolled|tweaked|wrenched|jarred|snapped|popped|broke|broken|busted|stubbed|banged|" +
        "turned|aggravated|irritated|re-?injured|hyper-?extended|over-?extended|over-?stretched|bumped|bashed|smashed|knocked|" +
        "jammed|cut|grazed|scraped|gashed|hit|burnt|burned|injured|landed on|went over on|put out|did something to|" +
        "done something to|threw out|blew out) $OF(?:$PART|muscle|ligament|something)",
    "(?:did|done) (?:my|the|a) (?:left |right )?$PART(?! (?:exercises?|stretch(?:es|ing)?|strength|work|workout|routine|session|" +
        "day))|(?:did|done|put|threw|thrown|blown) my $PART (?:in|out)|something(?:'s| is| feels| felt) $FEW(?:with|in) $OF$PART|" +
        "something (?:just )?(?:popped|snapped|tore|gave)|(?:felt|heard) (?:a|something) (?:pop|snap|tear|twang|crack|crunch|click|" +
        "pull|go)",
    "(?:i|and) (?:just |also |then |badly |almost )?(?:fell|tripped)(?! (?:behind|short|asleep|apart|into|in love|for|off (?:my|" +
        "the) (?:plan|wagon)))",
    "(?:had|took|taken) a (?:[a-z]+ )?(?:fall|tumble|spill)|(?:landed|fell) (?:badly|awkwardly|funny|hard)|hit by a|bitten|stung|" +
        "dog bite|tick bite",
    "(?:can'?t|cannot|can not|can (?:barely|hardly|only just)|couldn'?t|could (?:barely|hardly)|unable to|hard to|struggl(?:e|ing) to) " +
        "(?:walk|stand|weight ?bear|bear (?:any )?weight|put (?:any |my |full ){0,4}weight|bend (?:my|it)|move my|lift my|straighten)",
    "(?:have|has|had|got|getting|get|with|this|my) (?:a |an |some |huge |big |bad |nasty |massive ){0,4}blisters?|(?:black|lost a|" +
        "ingrown) toe ?nails?",
    COMPLAINT,
    "clunk(?:s|ing)?|niggly|toe ?nails?|(?:had|having|after|since|need|needs|an) (?:an |my |the )?(?:op|operation)|operated on|" +
        "a (?:bone |full |body )?scan|(?:got|have|it's|has) a tear|(?:wearing|need|in) a (?:brace|sling|splint|boot|cast)|(?:first|" +
        "every) steps? (?:in the morning|sends|is|are)|came off my bike|came down (?:wrong|badly|hard|awkwardly)|knocked me (?:over|" +
        "down|off)|since (?:the|my) (?:fall|crash|accident)|walk(?:ing)? like|(?:go|going|get|getting|walk|walking|come|" +
        "coming) (?:up|down) ?(?:the )?stairs|(?:run|running|train|race|jog|walk) (?:on|through) it",
    "(?:can'?t|cannot|couldn'?t|could not|can hardly|can barely) (?:sit|lie|get (?:up|out of bed)|climb|feel my|turn my|raise my)|" +
        "had to (?:walk home|pull out|drop out)|(?:been )?told (?:me )?(?:to (?:rest|stop)|not to run)|no running for",
    "(?:had|in|having) an? (?:[a-z]+ )?(?:accident|crash)|crashed (?:my|on|into)|size of an? (?:tennis|golf) ball|funny turn|(?:get|" +
        "gets|got|getting|have|had|with) a (?:side )?stitch|stitches in|bone spurs?|bunions?|plantar|verrucas?|" +
        "feel (?:it in )?my $PART (?:with|on|in|when|every)",
    "twinged|(?:only |still |really |it )bothers me|(?:it|it's|its|this|that|which|and) (?:is |just |keeps |still ){0,2}(?:getting|" +
        "gets|got) worse|loosens up|it (?:clicks|cracks|pops|grinds|catches|stings|burns|pinches)|(?:sharp|sudden|odd|" +
        "weird) (?:stab|pull|catch|feeling|twang)|tender spot|on fire|(?:kicked|punched|stabbed) (?:me )?in the|(?:isn't|not|" +
        "is not) right down there|walking is fine|(?:leg|legs|knee) (?:folded|collapsed|gave)|wisdom t(?:ooth|eeth)|t(?:ooth|" +
        "eeth) (?:out|pulled)|burnt my|ulcers?",
    "dead feeling|carried off|in plaster|nose ?bleeds?|crutches|walking boot|moon boot|knee brace|in a cast|bone bruise|sidelined|" +
        "glands|crocked|dead leg|lame|(?:this|that) (?:(?:left|right|bad) )?$PART|knocked (?:over|down|off)|(?:carrying|got|had|" +
        "took) a (?:bit of a )?knock|(?:strained|sprained|tweaked|tore|twisted) it|(?:it's|it is|be) broken"
)

/** Cold as weather or water. */
private const val NOT_A_COLD =
    "(?! (?:weather|days?|start|water|runs?|mornings?|evenings?|nights?|drinks?|winds?|rain|air|snow|climates?|winters?|months?|" +
        "temperatures?|temps?|showers?|baths?|plunges?|conditions|front|spell|races?|place|marathon|head ?wind|and wet|and windy))"

private val ILLNESSES = words(
    "(?:am|i'm|im|feel|feels|feeling|felt|be|been|was|being|got|get|getting|fell|fallen|falling|really|quite|still|bit|so|seriously) ill",
    "ill (?:today|since|this week|last week|yesterday|for|with|at the moment|right now)|illness|unwell|poorly|under the weather",
    "(?:feel|feeling|felt|feels) (?:(?:a|bit|little|really|so|very|pretty|quite|just|still) ){0,3}" +
        "(?:rough|awful|lousy|crappy|terrible|dreadful|horrible|grotty|queasy|shivery|run[- ]down|faint|woozy|shaky|weak(?! (?:in|" +
        "on|at|during|late|towards|over|by|near))|fragile|like (?:crap|sh[a-z]t|death|rubbish|garbage|hell))(?! (?:about|for|that|" +
        "when i miss|if i miss))",
    "(?:i|i'm|im) (?:just |still )?(?:feel|feeling|felt) (?:a bit |a little |so |really |very )?(?:off|strange|weird|odd|funny|" +
        "spaced out)",
    "(?:i'm|im|i am|been|am|was) not (?:very |too |at all |feeling |been )?well(?! [a-z]+ed)|not (?:been )?(?:quite )?right since|" +
        "(?:have|had|has|got|getting|gets|get|with|having|these|keep getting) (?:a |an |some |bad |really |stomach |" +
        "leg ){0,4}cramp(?:s|ing)?|keep cramping|(?:the|an?|in|to) er|emergency room|a ?& ?e|a and e|urgent care|casualty|ambulance|" +
        "lurgy|food down|on the (?:toilet|loo)|shaking|shivers|can'?t get warm|razor blades|(?:woke|waking|wake) up (?:soaked|" +
        "sweating|drenched|shaking)",
    "(?:my|the) heart(?![ -](?:rates?|zones?|monitor|strap|beats per|is set|is in it))|heart ?beats?|(?:can'?t|cannot|couldn'?t|" +
        "could not|can hardly|can barely|trying to) (?:get|catch) my breath|breathless(?:ness)?|doms|" +
        "heart[- ]?rate (?:[a-z]+ ){0,2}(?:spik(?:es?|ed|ing)|jump(?:s|ed|ing)? (?:around|about|up and down|to [0-9]+)|(?:shot|" +
        "shoots|shooting) up|all over the place|erratic)|(?:my|double|fuzzy) vision|(?:saw|see) stars|peed|(?:brown|dark|" +
        "red) (?:pee|urine)|urine",
    "not (?:feeling |quite |at |really )?100 ?%?|(?:not feeling|don'?t feel|didn'?t feel|not felt|haven'?t felt) (?:(?:too|very|so|" +
        "all that|that|really) )?(?:well|great|good|right|myself|100)",
    "lost my voice|(?:have|had|got) the runs|(?:gave|given|giving) me (?:a|this|his|her|their) cold|off work (?:ill|sick|with)|" +
        "signed off|hospital|my temperature|my periods?(?! of)",
    "run[- ]down|(?:coming|come|came|going|gone|went) down with|picked (?:something|a bug) up|picked up (?:a |some |" +
        "this )?(?:[a-z]+ )?(?:bug|virus|something)",
    "(?:a|the|this|some|nasty|tummy|winter) (?:bug|virus)|virus(?:es)?|viral|infections?|infected|tonsill?itis|strep|pneumonia|mono",
    "glandular fever|norovirus|shingles|lyme|measles|chicken ?pox|mumps|whooping cough|hay ?fever|allerg(?:y|ies|ic)|appendicitis",
    "cough|coughs|coughing|coughed|phlegm|mucus|wheez(?:e|es|ing|y)|snotty|bunged up|chesty|congest(?:ed|ion)|(?:my|a) nose (?:is|" +
        "was|keeps|has|won'?t|feels)|(?:runny|blocked|stuffy|streaming|bloody) nose",
    "fluey|peaky|bed ?ridden|in bed (?:all|for|since|with)|headaches?|migraines?|vertigo|woozy|(?:blurred|blurry) vision|" +
        "seeing stars|head (?:is|was|feels) (?:spinning|pounding|splitting|thumping)|to the (?:face|head)|can'?t move(?! (?:my|the|" +
        "it|a|this|that|to))",
    "(?:my|this|bad|nasty|heavy|horrible|terrible|stinking|streaming|chest|slight|mild|little|of) cold$NOT_A_COLD",
    "(?:with|have|had|got|getting|over|shake|caught|catch|catching) (?:a|this|my|the) cold$NOT_A_COLD|cold symptoms",
    "(?:have|had|got|running|with|ran) (?:a |an )(?:bit of a |slight |high |mild )?temperature|shiver(?:y|s|ing)|(?:night|cold) sweats",
    "threw up|thrown up|throw up|puk(?:e|ed|ing)|vomits?|queasy|retching|(?:upset|dodgy|bad|sick) (?:stomach|tummy)|(?:the|got|" +
        "have) (?:the )?trots",
    "tunnel vision|(?:everything|it all|things) went (?:dark|black|white|grey|fuzzy)|my pulse|had a fit|pink ?eye|off (?:my )?food|" +
        "hot and cold|green stuff|still weak|passed blood|(?:to|been to) the bathroom|medical tent|first aid|a drip|overheated|" +
        "(?:i'm|im|i am|i was|got|feel|felt|feeling|badly|severely) dehydrated|(?:my )?booster(?! (?:run|session|week))|" +
        "blocked ears?|ears? (?:is|are|feels?|feel) (?:blocked|ringing|full)|popping pills",
    "heat ?stroke|heat exhaustion|sun ?stroke|hypothermi(?:a|c)|frostbite|tested positive|positive test|insomnia|(?:blood|" +
        "bloody) (?:in|when|urine|stools?|wee|pee|poo)|(?:peeing|pooing|weeing|pissing) blood",
    "depress(?:ed|ion)|panic attacks?|suicid(?:e|al)|self[- ]harm(?:ing)?|kill myself|end my life|(?:don'?t|" +
        "do not) want to (?:be here|live|wake up)|dark place|(?:can'?t|cannot) stop crying|having panic|panicking|hopeless|" +
        "self[- ]loathing"
)

/** [text] with the running words that name a body part taken out. */
internal fun withoutTechnique(text: String): String = text.replace(TECHNIQUE_WORDS, "technique")

/** True when [text], with plain spaces and apostrophes, says that somebody hurts, is injured or is ill. */
internal fun reportsPain(text: String): Boolean {
    val note = withoutTechnique(text)
    return BODY_HURTS.containsMatchIn(note) || HURT.containsMatchIn(note.replace(HARMLESS_HURT, "fine"))
}

/** A clause that asks or supposes, so naming a body part in it reports nothing yet: "Should I land on my toes". */
private val ASKS = Regex(
    "^ ?(?:(?:and|or|so|but|then|also|hi|hey|ok|coach) ){0,4}(?:how|what|which|why|where|when|who|should|shall|can|could|do|does|" +
        "did|is|are|am|was|were|will|would|may|might|has|have i|have my|if|to|in|for|with|without|during|while|please|tell|explain|" +
        "show)(?![a-z'])",
    RegexOption.IGNORE_CASE
)

/** "I had to stop because of my shin", "Hamstring, same spot as last year": a statement about the runner's own body. */
private val NAMES_A_SPOT = words(
    "(?:my|one|both|left|right|lower|upper) (?:(?:left|right|lower|upper|big|little|other|whole|poor) ){0,2}$SPOT$NO_COMPLAINT"
)
private val STARTS_WITH_A_SPOT = Regex("^ ?$SPOT(?: |$)$NO_COMPLAINT", RegexOption.IGNORE_CASE)

/** Work on a part, or running form: "I want to strengthen my calves". */
private val TRAINS_A_SPOT = words(
    "(?:strength|strengthen|stretch|train|work|work on|activate|engage|use|relax|loosen|warm up|land|roll|foam roll)(?:s|ed|ing)? " +
        "(?:(?:up|on|with|more|better|out|from) ){0,2}my"
)
private val CLAUSE_END = Regex("[.!?;:,]+")

private fun statesABodyPart(note: String): Boolean = note.split(CLAUSE_END).any { clause ->
    !ASKS.containsMatchIn(clause) && !TRAINS_A_SPOT.containsMatchIn(clause) &&
        (NAMES_A_SPOT.containsMatchIn(clause) || STARTS_WITH_A_SPOT.containsMatchIn(clause))
}

/** As [reportsPain], for the signs that name no pain. */
internal fun reportsInjuryOrIllness(text: String): Boolean {
    val note = withoutTechnique(text)
    return INJURIES.containsMatchIn(note) || ILLNESSES.containsMatchIn(note) || statesABodyPart(note)
}
