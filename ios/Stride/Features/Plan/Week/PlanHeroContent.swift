import StrideEngine

/// What the plan's hero says, picked from the engine's card (Android `CountdownHero`). A held race has the plan's own
/// words on it, one that was run gets no more advice for it, and a day that rests gets none to run.
struct PlanHeroContent: Equatable {
    var tone: HeroTone
    var tag: String
    var title: String
    var supporting: String?
    var number: String?
    var unit: String?

    /// The race page has more to say: the race is still to come, or was just run (Android's hero opens it then too), or
    /// the plan is over and the days after its race are there.
    var opensRace = false

    /// `hasRace`: the plan is for a race.
    init(_ hero: PlanHero, hasRace: Bool = false) {
        opensRace = hero.daysToGo != nil || hero.subject == .raceRun || (hero.subject == .over && hasRace)
        let isOver = hero.subject == .over || hero.subject == .raceRun
        tone = hero.calm ? .calm : .go
        let starts = hero.startsOn.map { PlanPageText.starts(PlanDates.day($0)) }
        tag = isOver ? PlanPageText.finished : starts ?? hero.weekTitle
        title = Self.title(hero)
        supporting = Self.supporting(hero)
        // A held race day has no number: "Race day" would call the runner to it.
        if isOver || (hero.subject == .heldRace && hero.daysToGo == 0) { return }
        switch hero.daysToGo {
        case 0:
            number = PlanPageText.raceDay
        case let days?:
            number = "\(days)"
            unit = PlanPageText.daysToGo(days)
        case nil:
            number = "\(hero.weeksLeft)"
            unit = PlanPageText.weeksToGo(hero.weeksLeft)
        }
    }

    /// Every text on the hero, for the tests.
    var words: [String] { [tag, title, supporting, number, unit].compactMap { $0 } }

    private static func title(_ hero: PlanHero) -> String {
        switch hero.subject {
        case .over: PlanPageText.overTitle
        case .raceRun: PlanPageText.raceRunTitle
        case .heldRace: hero.daysToGo == 0 ? PlanPageText.heldToday : PlanPageText.heldTitle
        case .raceDay: PlanPageText.raceDayTitle
        case .phase: hero.phaseName
        }
    }

    private static func supporting(_ hero: PlanHero) -> String? {
        switch hero.subject {
        case .over: hero.rests ? PlanPageText.overRest : PlanPageText.overText
        case .raceRun: PlanPageText.raceRunText
        case .heldRace: hero.heldRace ?? PlanPageText.heldRace
        case .raceDay: PlanPageText.raceDayText
        case .phase: PlanPageText.purpose(hero.phase)
        }
    }
}
