import StrideEngine

/// What the session page's hero says and offers, picked from the engine's page (Android `SessionHero`). It chooses words;
/// it works nothing out (ADR 0012).
struct SessionHeroContent: Equatable {
    var tone: HeroTone
    var tag: String
    var title: String
    var supporting: String?
    var number: String?
    var unit: String?
    var steps: [TodayStep]
    /// What the session is, step by step, for VoiceOver on the bars.
    var details: String
    /// The planned session, struck through.
    var struck: String?
    /// The rule that changed it.
    var change: String?
    /// The run it was done as.
    var run: Int64?
    /// It can be marked done or skipped here.
    var marks: Bool

    init(_ model: SessionPage.Model) {
        let session = model.session
        tone = Self.tone(model)
        tag = Self.tag(model)
        // As on Today: a day without the race.
        title = model.isHeldRace ? model.change?.word ?? session.title : session.title
        supporting = Self.supporting(session)
        number = model.isHeldRace ? TodayText.rest : session.number
        unit = session.unit
        steps = session.steps
        details = session.description
        change = model.change?.sentence
        struck = model.change.flatMap { [title] change in
            change.planned.flatMap { change.sentence.contains($0) || $0 == title ? nil : $0 }
        }
        run = session.done ? session.runId : nil
        marks =
            run == nil && model.key != nil && !session.done && model.status != .skipped
            && (model.isToday || model.isPast)
    }

    /// Every text on the hero, for the tests.
    var words: [String] {
        [tag, title, supporting, number, unit, details, struck, change].compactMap { $0 }
    }

    private static func tone(_ model: SessionPage.Model) -> HeroTone {
        if model.isHeldRace { return .calm }
        if model.change != nil { return .caution }
        return model.status == .skipped || model.status == .missed ? .calm : .go
    }

    private static func tag(_ model: SessionPage.Model) -> String {
        switch model.status {
        case .completed: return SessionText.tagDone
        case .partial: return SessionText.tagPartial
        case .skipped: return SessionText.tagSkipped
        case .missed: return SessionText.tagMissed
        case nil: break
        }
        // Run in a week too long ago to know more: "Planned" would be wrong, and "Done" or "Partly done" a guess.
        if model.session.done { return SessionText.tagRun }
        if model.change != nil { return SessionText.tagChanged }
        if model.isRace { return SessionText.tagRace }
        if model.source == .suggestion { return SessionText.tagSuggested }
        return model.isToday ? SessionText.tagToday : SessionText.tagPlanned
    }

    /// "About 58m, with 20 min at 4:20 /km": the time, and the pace of the part it is for.
    private static func supporting(_ session: TodaySessionView) -> String? {
        let time = session.durationText
        let pace = session.paceText
        if session.done {
            let parts = [time, pace].compactMap { $0 }
            return parts.isEmpty ? nil : parts.joined(separator: ", ")
        }
        guard let time else { return pace.map { SessionText.at($0) } }
        guard let pace else { return SessionText.about(time) }
        return session.workText.map { SessionText.about(time, with: $0, at: pace) }
            ?? SessionText.about(time, at: pace)
    }
}

extension SessionPage.Model {
    var isRace: Bool { detail.type == "race" }

    /// A race a check-in holds: the page shows a day without it, and nothing about how to race.
    var isHeldRace: Bool { !canSend && !session.done && isRace }

    /// Still to come, and not marked.
    var isAhead: Bool { status == nil && !isPast }

    /// A session ahead can only be skipped; today's and past ones are marked on the hero.
    var skipsAhead: Bool { key != nil && isAhead && !isToday }

    /// A mark, or a matched run, can be taken off.
    var canClear: Bool {
        guard key != nil else { return false }
        return session.runId != nil || (status != nil && status != .missed)
    }
}
