import StrideEngine
import SwiftUI

/// What the page says of how the race went, in its one hero.
struct AfterRaceHeroContent: Equatable {
    let tone: HeroTone
    let tag: String
    let title: String
    let supporting: String
    var time: String?
    /// Where the time is from; nil without one.
    var note: String?

    init(_ page: AfterRacePage) {
        tone = page.outcome == .finished ? .go : .calm
        tag = page.outcome == .finished ? AfterRaceText.tagFinished : RaceText.tag
        switch page.outcome {
        case .finished:
            title = page.raceName.map(AfterRaceText.finished) ?? AfterRaceText.finishedUnnamed
            time = page.finish?.timeText
            note = page.finish == nil ? nil : AfterRaceText.ownTime
            supporting = page.finish.map(Self.facts) ?? AfterRaceText.finishWaiting
        case .notFinished:
            title = AfterRaceText.notFinishedTitle
            supporting = AfterRaceText.notFinishedMessage
        case .notStarted:
            title = AfterRaceText.notStartedTitle
            supporting = AfterRaceText.notStartedMessage
        case nil:
            title = page.raceName.map(AfterRaceText.ask) ?? AfterRaceText.askUnnamed
            supporting = AfterRaceText.askMessage
        }
    }

    /// "1:19 faster than your goal · 21.1 km · 4:59 /km".
    static func facts(_ finish: RaceFinish) -> String {
        [finish.goalText, finish.distanceText, finish.paceText].compactMap { $0 }.joined(separator: " · ")
    }
}

/// After the race (Android `PassedRace`): how it went, the gentle days and the next goal. Never shown while training is
/// stopped: then only ``AfterRaceRecord`` stands under the stop.
struct AfterRaceView: View {
    let page: AfterRacePage
    var actions = RaceActions()

    var body: some View {
        if page.outcome == nil {
            ask
        } else {
            result
        }
        recovery
        if let next = page.nextGoal {
            FloodlitCard(title: AfterRaceText.next) {
                // A plan made in the gentle days would drop them (#1329): until they are over, only the date.
                if let from = next.hardFrom {
                    CheckInLine(AfterRaceText.nextWait(PlanDates.day(from)))
                } else {
                    CheckInLine(AfterRaceText.nextReady)
                    StrideButton(AfterRaceText.nextAction, kind: .tonal, action: actions.onOpenPlan)
                        .accessibilityIdentifier(RaceID.nextGoal)
                }
            }
        }
        // A wrong tap, or a run that was not the race, can always be put right.
        switch page.correction {
        case .change:
            StrideButton(AfterRaceText.change, kind: .text) { actions.onSave(.outcome(nil)) }
                .accessibilityIdentifier(RaceID.changeOutcome)
        case .notFinished:
            StrideButton(AfterRaceText.wasNotFinished, kind: .text) { actions.onSave(.outcome(.notFinished)) }
                .accessibilityIdentifier(RaceID.changeOutcome)
        case nil: EmptyView()
        }
    }

    private var ask: some View {
        let words = AfterRaceHeroContent(page)
        return StrideHero(tone: words.tone, tag: words.tag, title: words.title, supporting: words.supporting) {
            EmptyView()
        } actions: {
            answer(AfterRaceText.didFinish, .finished)
            answer(AfterRaceText.didNotFinish, .notFinished)
            answer(AfterRaceText.didNotStart, .notStarted)
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(RaceID.over)
    }

    private func answer(_ label: String, _ outcome: RaceOutcome) -> some View {
        HeroButton(label, isQuiet: outcome != .finished) { actions.onSave(.outcome(outcome)) }
            .accessibilityIdentifier(RaceID.outcome(outcome))
    }

    private var result: some View {
        let words = AfterRaceHeroContent(page)
        return StrideHero(
            tone: words.tone, tag: words.tag, title: words.title, supporting: words.supporting,
            number: words.time.map { HeroNumber(value: $0, size: .display) }
        ) {
            if let note = words.note {
                Text(note)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(FloodlitColors.onHeroMuted.color)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(RaceID.over)
    }

    @ViewBuilder private var recovery: some View {
        switch page.recoveryCard {
        // The stop above the page says it for a paused one.
        case .none, .paused: EmptyView()
        case .block:
            if let block = page.block {
                RecoveryBlockCard(block: block) { actions.onSave(.recovery(wanted: false)) }
            }
        case .rest: FloodlitCard(title: AfterRaceText.recovery) { CheckInLine(AfterRaceText.rest) }
        case .tomorrow: FloodlitCard(title: AfterRaceText.recovery) { CheckInLine(AfterRaceText.tomorrow) }
        case .offer:
            FloodlitCard(title: AfterRaceText.offer) {
                CheckInLine(
                    page.outcome == .notFinished ? AfterRaceText.offerNotFinished : AfterRaceText.offerMessage)
                StrideButton(AfterRaceText.turnOn, kind: .tonal) { actions.onSave(.recovery(wanted: true)) }
                    .accessibilityIdentifier(RaceID.recoveryOn)
            }
        }
    }
}

/// The result under a stop: what happened, and nothing to run, choose or answer.
struct AfterRaceRecord: View {
    let page: AfterRacePage

    /// Nil until it is known how the race went.
    static func lines(_ page: AfterRacePage) -> [String]? {
        guard let outcome = page.outcome else { return nil }
        let day = PlanDates.dayWithYear(page.raceDate)
        let facts = page.finish.map { [$0.timeText, AfterRaceHeroContent.facts($0)].joined(separator: " · ") }
        return [AfterRaceText.record(outcome), facts, day].compactMap { $0 }
    }

    var body: some View {
        if let lines = Self.lines(page) {
            FloodlitCard(title: page.raceName ?? RaceText.title) {
                ForEach(lines, id: \.self) { CheckInLine($0) }
            }
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier(RaceID.record)
        }
    }
}

/// The gentle days: today's advice, and every day of them.
struct RecoveryBlockCard: View {
    let block: AfterRacePage.Block
    let onStop: () -> Void

    static func advice(_ advice: AfterRacePage.Advice) -> String {
        switch advice.kind {
        case .held: AfterRaceText.held
        case .rest: AfterRaceText.rest
        case .easy: AfterRaceText.easy(minutes: advice.maxMinutes)
        }
    }

    var body: some View {
        FloodlitCard(
            title: block.done ? AfterRaceText.recoveryDone : AfterRaceText.recovery,
            subtitle: block.done ? nil : AfterRaceText.day(block.dayNumber, of: block.days.count)
        ) {
            if block.seeProfessional { CheckInLine(AfterRaceText.professional, weight: .semiBold) }
            if let today = block.today {
                Text(Self.advice(today))
                    .font(StrideFont.body(TypeScale.xLarge, weight: .semiBold))
                    .ownHeight()
            }
            if !block.done {
                RecoveryDots(block: block)
                CheckInLine(AfterRaceText.legend, isQuiet: true)
            }
            if block.extendedByDays > 0 { CheckInLine(AfterRaceText.extended(days: block.extendedByDays)) }
            CheckInLine(AfterRaceText.basis, isQuiet: true)
            if !block.done {
                StrideButton(AfterRaceText.turnOff, kind: .text, action: onStop)
                    .accessibilityIdentifier(RaceID.recoveryOff)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(RaceID.recovery)
    }
}

/// One circle for each day: filled when it is past, lime today; "R" is rest, a number the longest easy run in minutes.
/// VoiceOver reads one sentence for the row.
struct RecoveryDots: View {
    let block: AfterRacePage.Block

    var body: some View {
        FlowRows(spacing: FloodlitSpacing.small) {
            ForEach(block.days) { RecoveryDot(day: $0) }
        }
        // Larger circles would leave two or three in a row: the advice above says today's in full size.
        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(
            AfterRaceText.spoken(day: block.dayNumber, of: block.days.count, restDays: block.restDays))
    }
}

private struct RecoveryDot: View {
    let day: AfterRacePage.Day

    @ScaledMetric(relativeTo: .body) private var size: CGFloat = 36

    private var colors: (fill: ColorToken, ink: ColorToken) {
        switch day.place {
        case .today: (FloodlitColors.achievement, FloodlitColors.onAchievement)
        case .past: (FloodlitColors.accentContainer, FloodlitColors.onAccentContainer)
        case .ahead: (FloodlitColors.control, FloodlitColors.text)
        }
    }

    var body: some View {
        Text(day.maxMinutes.map { "\($0)" } ?? AfterRaceText.restLetter)
            .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
            .foregroundStyle(colors.ink.color)
            .lineLimit(1)
            .minimumScaleFactor(0.5)
            .frame(width: size, height: size)
            .background(colors.fill.color, in: Circle())
    }
}
