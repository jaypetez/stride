import StrideEngine

/// What today's one hero says and offers, picked from the engine's day (Android `TodayHero`). It is the only place that
/// says what to do today. It chooses words; it works nothing out (ADR 0012).
struct TodayHeroContent: Equatable {
    /// A button of the hero. Only one whose page exists is offered (``Route/hasScreen``).
    enum Action: Hashable {
        case openRun(Int64)
        case openSession(date: String, index: Int)
        case adjust
        case openPlan
        /// The run did, or did not, replace today's session.
        case replaced(Bool)
        /// To answer again, about illness or about pain.
        case checkInAgain(CheckInTopic)
    }

    var tone: HeroTone = .calm
    var tag = TodayText.title
    var title: String
    var supporting: String?
    var number: String?
    var unit: String?
    /// The most important line, above every other: when to call for help.
    var emergency: String?
    var steps: [TodayStep] = []
    /// What the session is, step by step.
    var details: String?
    /// The session a rule changed, shown struck through.
    var struck: String?
    /// What the rule made of it.
    var change: String?
    var lines: [String] = []
    var actions: [Action] = []

    /// Every text on the hero, for the tests.
    var words: [String] {
        [tag, title, supporting, number, unit, emergency, details, struck, change].compactMap { $0 } + lines
    }

    init(title: String) {
        self.title = title
    }

    init(_ page: TodayPage) {
        let report = page.report
        let answer = report.answer
        if answer.kind == .halted {
            self = Self.stopped(page)
        } else if report.askIfDone, let session = answer.session {
            self = Self.ranToday(session, distance: report.beside.lastRun?.distance)
        } else if answer.kind == .waiting {
            self.init(title: TodayText.waitingTitle)
            supporting = TodayText.waitingMessage
            actions = [.openPlan]
        } else if let session = answer.session {
            self = answer.kind == .skipped ? Self.skipped(session, report) : Self.training(session, report)
        } else {
            self = Self.rest(report)
        }
    }

    /// The safety stop: why, and nothing to run. A clinician's clearance and a wrong tap are on the check-in's own
    /// card; a stop for pain, which may come from the saved plan alone, is answered again from here.
    private static func stopped(_ page: TodayPage) -> TodayHeroContent {
        let checkIn = page.report.checkIn
        var hero = TodayHeroContent(title: PlanAdaptText.checkInStopTitle)
        hero.tone = .stop
        hero.tag = TodayText.tagStop
        if checkIn.unreadable {
            hero.title = PlanAdaptText.checkInAgainTitle
            // The answer that is lost may have been a warning sign.
            hero.emergency = PlanAdaptText.unreadableEmergency
            hero.lines = (page.planUnreadable ? [TodayText.planUnreadableMessage] : []) + [PlanAdaptText.holdUnreadable]
            hero.actions = [.checkInAgain(.illness)]
        } else if checkIn.needsClearance {
            hero.emergency = PlanAdaptText.emergency
            hero.lines = page.report.answer.messages
        } else if checkIn.planUnreadable {
            // Only the saved data cannot be read, and no answer mends that: said first.
            hero.title = page.planUnreadable ? TodayText.planUnreadableTitle : TodayText.notWorkedOutTitle
            hero.lines = page.planUnreadable ? [TodayText.planUnreadableMessage] : page.report.answer.messages
            if checkIn.painUnreadable {
                hero.emergency = PlanAdaptText.unreadableEmergency
                hero.lines.append(CheckInText.painUnreadable)
            } else if checkIn.painPhase == .stopped {
                hero.emergency = PlanAdaptText.emergency
                hero.lines += page.report.answer.messages.filter { !hero.lines.contains($0) }
            }
            hero.actions = checkIn.painUnreadable || checkIn.painPhase == .stopped ? [.checkInAgain(.pain)] : []
        } else if checkIn.painUnreadable {
            hero.title = PlanAdaptText.checkInAgainTitle
            hero.emergency = PlanAdaptText.unreadableEmergency
            hero.lines = [CheckInText.painUnreadable]
            hero.actions = [.checkInAgain(.pain)]
        } else {
            hero.emergency = PlanAdaptText.emergency
            hero.lines = page.report.answer.messages
            hero.actions = [.checkInAgain(.pain)]
        }
        return hero
    }

    /// The runner ran today, but not the planned session as far as the plan can tell: ask before offering a second run.
    private static func ranToday(_ session: TodaySessionView, distance: String?) -> TodayHeroContent {
        let planned = named(session)
        var hero = TodayHeroContent(title: TodayText.replacedTitle)
        hero.supporting =
            distance.map { TodayText.replaced($0, planned: planned) } ?? TodayText.replaced(planned: planned)
        hero.actions = [.replaced(true), .replaced(false)]
        return hero
    }

    private static func skipped(_ session: TodaySessionView, _ report: DayReport) -> TodayHeroContent {
        var hero = TodayHeroContent(title: session.title)
        hero.tag = TodayText.tagSkipped
        hero.supporting = TodayText.skippedMessage
        let open = Route.session(date: report.answer.date, index: session.index)
        hero.actions =
            open.hasScreen ? [.openSession(date: report.answer.date, index: session.index)] : plan(report)
        return hero
    }

    private static func training(_ session: TodaySessionView, _ report: DayReport) -> TodayHeroContent {
        let answer = report.answer
        var hero = TodayHeroContent(title: session.done ? TodayText.done(session.title) : session.title)
        hero.tone = answer.change == nil ? .go : .caution
        hero.tag = tag(report)
        hero.supporting = supporting(session)
        hero.number = session.number
        hero.unit = session.unit
        hero.steps = session.steps
        hero.details = session.description.isEmpty ? nil : session.description
        hero.tell(answer.change)
        if answer.change == nil, !session.done, let why = answer.why {
            hero.lines.append(TodayText.why(why))
        }
        hero.lines += answer.others.map { TodayText.also(named($0)) }
        if session.done, let run = session.runId {
            hero.actions = [.openRun(run)]
        } else {
            if Route.session(date: answer.date, index: session.index).hasScreen {
                hero.actions = [.openSession(date: answer.date, index: session.index)]
            }
            if report.beside.hasPlan {
                hero.actions.append(.adjust)
            }
        }
        return hero
    }

    /// A rest day, or nothing to suggest: calm, with no number to chase.
    private static func rest(_ report: DayReport) -> TodayHeroContent {
        let answer = report.answer
        let isRest = answer.kind == .rest
        var hero = TodayHeroContent(title: isRest ? TodayText.restTitle : TodayText.noneTitle)
        if isRest {
            hero.number = TodayText.rest
            hero.title = answer.change?.word ?? TodayText.restTitle
        }
        // A changed day gives its own reason below.
        hero.supporting =
            answer.why ?? (answer.change == nil ? isRest ? TodayText.restMessage : TodayText.noneMessage : nil)
        if answer.change != nil {
            hero.tag = TodayText.tagChanged
        }
        hero.tell(answer.change)
        hero.actions = plan(report)
        return hero
    }

    private static func plan(_ report: DayReport) -> [Action] {
        report.beside.hasPlan ? [.openPlan] : []
    }

    /// What happened to the planned session. It is struck through unless the sentence names it already.
    private mutating func tell(_ change: SessionChange?) {
        guard let change else { return }
        self.change = change.sentence
        if let planned = change.planned, !change.sentence.contains(planned) {
            struck = planned
        }
    }

    private static func tag(_ report: DayReport) -> String {
        switch report.answer.kind {
        case .done: TodayText.tagDone
        case _ where report.answer.change != nil: TodayText.tagChanged
        case .race: TodayText.raceDay
        case .suggested: report.beside.ranToday ? TodayText.tagNext : TodayText.tagSuggested
        default: TodayText.title
        }
    }

    /// "About 58m, with 20 min at 4:20 /km": the time, and the pace of the part it is for.
    private static func supporting(_ session: TodaySessionView) -> String? {
        let time = session.durationText
        let pace = session.paceText
        if session.done {
            let parts = [time, pace].compactMap { $0 }
            return parts.isEmpty ? nil : parts.joined(separator: ", ")
        }
        guard let time else { return pace.map { TodayText.at($0) } }
        guard let pace else { return TodayText.about(time) }
        return session.workText.map { TodayText.about(time, with: $0, at: pace) } ?? TodayText.about(time, at: pace)
    }

    /// "Easy run, 8.1 km".
    private static func named(_ session: TodaySessionView) -> String {
        let number = session.number.map { number in [number, session.unit].compactMap { $0 }.joined(separator: " ") }
        return [session.title, number].compactMap { $0 }.joined(separator: ", ")
    }
}
