import StrideEngine
import SwiftUI

/// A card that opens `route` when that has a screen, and only shows its content when it has not.
struct TodayRouteCard<Content: View>: View {
    let route: Route?
    let hint: String
    @ViewBuilder let content: () -> Content

    var body: some View {
        if let route {
            NavigationLink(value: route, label: content)
                .buttonStyle(.floodlitPress)
                .accessibilityHint(hint)
        } else {
            content()
        }
    }
}

/// The sync while it runs, and why the last one stopped, with the way to put that right.
struct TodaySyncLine: View {
    let progress: SyncProgress

    var body: some View {
        switch progress {
        case .running(let phase, let done, let total):
            VStack(alignment: .leading, spacing: FloodlitSpacing.xSmall) {
                Text(
                    total > 0
                        ? TodayText.syncing(phase.label, step: done, of: total) : TodayText.syncing(phase.label)
                )
                .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
                .foregroundStyle(FloodlitColors.textMuted.color)
                TodayBar(fraction: total > 0 ? Double(done) / Double(total) : 0, height: 4)
            }
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier(TodayID.syncing)
        case .failed(let failure):
            NavigationLink(value: Route.connectGarmin) {
                NoticeCard(
                    title: failure.message, text: TodayText.checkConnection, icon: .system("icloud.slash"))
            }
            .buttonStyle(.floodlitPress)
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier(TodayID.syncFailed)
        case .idle, .succeeded:
            EmptyView()
        }
    }
}

/// A part of a whole, 0 to 1, as a bar. The words beside it say it in numbers.
struct TodayBar: View {
    let fraction: Double
    var height: CGFloat = 10

    var body: some View {
        GeometryReader { geometry in
            Capsule(style: .circular)
                .fill(FloodlitColors.track.color)
                .overlay(alignment: .leading) {
                    Capsule(style: .circular)
                        .fill(ChartColors.form.color)
                        .frame(width: geometry.size.width * min(max(fraction, 0), 1))
                }
        }
        .frame(height: height)
        .accessibilityHidden(true)
    }
}

/// What the readiness card says above its signals, so that it never disagrees with the hero.
struct ReadinessHeading: Equatable {
    var title: String
    var headline: String
    /// The pill's word; nil while the card waits, when the title is the verdict and the pill would only repeat it.
    var word: String?

    init(_ model: ReadinessScreenModel, on report: DayReport) {
        title = model.waitingForToday ? TodayText.readinessWaiting : TodayText.readiness(model.verdict)
        headline = model.headline
        word = model.waitingForToday ? nil : model.word
        if report.checkIn.holdsToRest {
            title = TodayText.readinessRest
            word = TodayText.rest
        } else if model.verdict == .ready, report.isRunBehind {
            // The engine's sentence ends in "Train as planned", and there is nothing left to train.
            headline = TodayText.readinessNormal
        }
    }
}

extension CheckInSummary {
    /// An answer, about illness or pain, leaves no running today.
    var holdsToRest: Bool { phase == .rest || painPhase == .rest }
}

extension DayReport {
    /// Today's session is done or skipped, or the runner ran and what is left is a question or the next run.
    var isRunBehind: Bool {
        switch answer.kind {
        case .done, .skipped: true
        case .suggested: beside.ranToday
        default: askIfDone
        }
    }
}

/// "Ready to go": last night's signals, each against the runner's own normal, and why.
struct TodayReadinessCard: View {
    let model: ReadinessScreenModel
    let heading: ReadinessHeading

    var body: some View {
        TodayRouteCard(route: BuiltPage.readiness, hint: TodayText.openReadiness) {
            FloodlitCard(title: heading.title, subtitle: heading.headline) {
                ForEach(Self.signals(model), id: \.id) { signal in
                    lane(signal)
                        .accessibilityIdentifier(TodayID.readiness(signal.id))
                }
                if BuiltPage.readiness != nil {
                    Text(TodayText.openReadiness)
                        .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                        .foregroundStyle(FloodlitColors.action.color)
                } else if !model.reasons.isEmpty {
                    // The readiness page's reasons, until there is one.
                    DisclosureGroup {
                        VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
                            ForEach(model.reasons, id: \.self) { reason in
                                Text(reason)
                                    .font(StrideFont.body(TypeScale.small))
                                    .foregroundStyle(FloodlitColors.textMuted.color)
                            }
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                    } label: {
                        Text(TodayText.openReadiness)
                            .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                            .foregroundStyle(FloodlitColors.action.color)
                            .multilineTextAlignment(.leading)
                            .frame(minHeight: 44)
                    }
                    .tint(FloodlitColors.action.color)
                }
            } trailing: {
                if let word = heading.word {
                    StatusPill(text: word, tone: Self.tone(model.verdict))
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(TodayID.readiness)
    }

    /// All that are outside the runner's range, whatever they are, then last night's others.
    static func signals(_ model: ReadinessScreenModel) -> [ReadinessSignalModel] {
        model.signals.filter { signal in
            signal.status == .strained
                || [.restingHr, .hrv, .sleep].contains(signal.id) && (signal.value != nil || signal.progress != nil)
        }
    }

    static func tone(_ verdict: ReadinessScreenModel.Verdict) -> StrideTone {
        switch verdict {
        case .ready: .positive
        case .watch, .ease: .caution
        case .unknown: .neutral
        }
    }

    /// The word for a signal, with the runner's range when it is outside it.
    static func status(_ signal: ReadinessSignalModel) -> String {
        if let progress = signal.progress { return TodayText.learning(progress) }
        guard signal.status == .strained, let normal = signal.normal else { return signal.statusWord }
        return TodayText.status(signal.statusWord, normal: normal)
    }

    private func lane(_ signal: ReadinessSignalModel) -> some View {
        let band = ReadinessScreenModel.normalBand
        return RangeLane(
            label: TodayText.signal(signal.id),
            // "4 h 0 min (…)": the lane has room for the reading alone.
            valueText: signal.value?.split(separator: "(").first.map { $0.trimmingCharacters(in: .whitespaces) }
                ?? TodayText.noReading,
            status: Self.status(signal),
            // The engine places the value on its own track; the lane draws the same band and dot.
            scale: signal.trackPosition.map {
                RangeLaneScale(value: $0, low: band.lowerBound, high: band.upperBound)
            },
            tone: signal.status == .normal ? .positive : signal.status == .strained ? .caution : .neutral)
    }
}

/// The week so far: done of planned as a bar, a mark for each day, and last week beside it.
struct TodayWeekCard: View {
    let week: TodayWeekProgress
    /// The countdown, when the line under the title has no room for it.
    var race: String?

    var body: some View {
        TodayRouteCard(route: BuiltPage.week, hint: TodayText.thisWeek) {
            FloodlitCard(title: TodayText.thisWeek, subtitle: subtitle) {
                Text(done)
                    .font(StrideFont.display(NumeralScale.stat, weight: .semiBold))
                    .foregroundStyle(FloodlitColors.text.color)
                if let fraction = week.fraction {
                    TodayBar(fraction: fraction)
                }
                if !week.days.isEmpty {
                    HStack(alignment: .top, spacing: 0) {
                        ForEach(week.days, id: \.date) { TodayDayMark(day: $0) }
                    }
                }
                if week.weekNumber != nil {
                    Text(TodayText.lastWeek(week.lastWeekText))
                        .font(StrideFont.body(TypeScale.small))
                        .foregroundStyle(FloodlitColors.textMuted.color)
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(TodayID.week)
    }

    private var subtitle: String {
        guard let number = week.weekNumber, let count = week.weekCount else {
            return TodayText.lastWeek(week.lastWeekText)
        }
        return [TodayText.week(number, of: count), race].compactMap { $0 }.joined(separator: " · ")
    }

    /// "10.1 of 48.0 km".
    private var done: String {
        week.plannedText.map { TodayText.progress(TodayFigure(week.doneText).value, of: $0) } ?? week.doneText
    }
}

/// One day of the week: its letter, a mark whose shape says how it went, and a line under today.
private struct TodayDayMark: View {
    let day: TodayWeekDay

    private static let size: CGFloat = 26

    var body: some View {
        VStack(spacing: 6) {
            Text(TodayDates.letter(day.date))
                .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
                .foregroundStyle((day.isToday ? FloodlitColors.text : FloodlitColors.textMuted).color)
                .lineLimit(1)
                .minimumScaleFactor(0.4)
            mark
                .frame(width: Self.size, height: Self.size)
            // Today is marked by position too, not only by its brighter letter.
            Capsule(style: .circular)
                .fill(day.isToday ? FloodlitColors.text.color : .clear)
                .frame(width: 16, height: 3)
        }
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(TodayText.mark(TodayDates.weekday(day.date), TodayText.mark(day)))
        .accessibilityAddTraits(.isStaticText)
    }

    @ViewBuilder private var mark: some View {
        let ring = (day.isToday ? FloodlitColors.text : FloodlitColors.outline).color
        switch day.mark {
        case .done:
            Circle()
                .fill(FloodlitColors.achievement.color)
                .overlay {
                    Image(systemName: "checkmark")
                        .font(.system(size: 13, weight: .bold))
                        .foregroundStyle(FloodlitColors.onAchievement.color)
                }
        case .partial:
            Circle()
                .strokeBorder(ChartColors.form.color, lineWidth: 3)
                .overlay { Circle().fill(ChartColors.form.color).frame(width: 10, height: 10) }
        case .planned:
            Circle()
                .strokeBorder(ring, lineWidth: 2)
                .overlay {
                    // A hard day has a dot in its ring.
                    if day.isHard { Circle().fill(ring).frame(width: 8, height: 8) }
                }
        case .missed, .skipped:
            Capsule(style: .circular).fill(StrideTone.caution.markColor.color).frame(width: 12, height: 3)
        case .rest:
            Circle().fill(FloodlitColors.outline.color).frame(width: 6, height: 6)
        }
    }
}
