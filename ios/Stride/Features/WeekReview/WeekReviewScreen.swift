import StrideEngine
import SwiftUI

/// One week's review and the weeks beside it.
struct WeekPage: Sendable {
    let page: WeekReviewPage
    /// The Monday before and after; nil where there is no week to open.
    let previous: String?
    let next: String?
    /// The Monday of today's week.
    let current: String

    /// What to read to open the week of `monday`: nil for this week, so that the page follows today and does not stay
    /// behind when a new week begins.
    func target(_ monday: String) -> String? {
        monday == current ? nil : monday
    }

    /// Reads the week of `monday`, nil for the week of today.
    static func of(_ monday: String?) -> ReviewLoader<WeekPage>.Make {
        { rows in
            let page = try rows.week(monday)
            let start = page.review.weekStart
            return WeekPage(
                page: page, previous: page.hasPrevious ? rows.session.monday(of: start, weeks: -1) : nil,
                next: page.hasNext ? rows.session.monday(of: start, weeks: 1) : nil,
                current: rows.session.monday(of: nil))
        }
    }
}

/// The week review, pushed on a stack.
struct WeekReviewRoute: View {
    @State private var loader: ReviewLoader<WeekPage>

    init(weekStart: String?) {
        _loader = State(initialValue: ReviewLoader(source: .live, make: WeekPage.of(weekStart)))
    }

    var body: some View {
        WeekReviewScreen(loader: loader)
            .task { await loader.loadIfOld() }
            .reloadsOnDataChange { await loader.load() }
    }
}

/// The week review (Android `WeekReviewScreen`): what the plan asked for and what happened, then the key sessions, how
/// the body did, records, what changed in the plan and what matters next week. Every sentence is the engine's; a part
/// without anything to say is left out.
struct WeekReviewScreen: View {
    let loader: ReviewLoader<WeekPage>
    @State private var sharing: SharedWeek?

    var body: some View {
        LoadedPage(loader: loader) { shown in
            content(shown)
        }
        .navigationTitle(WeekText.title)
        .toolbar {
            ToolbarItem(placement: .primaryAction) {
                if let share = loader.page?.page.share {
                    Button {
                        sharing = SharedWeek(share)
                    } label: {
                        Image(systemName: "square.and.arrow.up")
                    }
                    .accessibilityLabel(WeekText.share)
                    .accessibilityIdentifier(WeekID.share)
                }
            }
        }
        .sheet(item: $sharing) { WeekShareSheet(week: $0) }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(Route.week().screenID)
    }

    private func content(_ shown: WeekPage) -> some View {
        let page = shown.page
        let review = page.review
        return FloodlitPage {
            WeekSwitcher(shown: shown) { open($0, from: shown) }
            WeekHero(review: review, lines: page.lines)
            WeekFigures(tiles: review.tiles)
            if !review.keySessions.isEmpty {
                WeekKeySessions(sessions: review.keySessions)
            }
            if !review.vitals.isEmpty {
                WeekVitals(vitals: review.vitals)
            }
            if !review.records.isEmpty {
                WeekRecords(records: review.records)
            }
            if !review.planChanges.isEmpty {
                WeekPlanChanges(changes: review.planChanges)
            }
            if !review.nextSessions.isEmpty || review.nextWeekNote != nil {
                WeekNext(review: review)
            }
        }
    }

    /// The week shown stays until the other one is there.
    private func open(_ monday: String, from shown: WeekPage) {
        Task {
            await loader.load(WeekPage.of(shown.target(monday)))
            guard let page = loader.page?.page, page.review.weekStart == monday else { return }
            let words = [WeekText.name(page.week), WeekText.dates(page.review.weekStart, page.review.weekEnd)]
            AccessibilityNotification.Announcement(words.compactMap { $0 }.joined(separator: ", ")).post()
        }
    }
}

/// The week's dates between the arrows to the weeks beside it.
private struct WeekSwitcher: View {
    let shown: WeekPage
    let open: (String) -> Void

    var body: some View {
        let review = shown.page.review
        HStack(spacing: FloodlitSpacing.small) {
            arrow("chevron.backward", WeekText.previous, WeekID.previous, to: shown.previous)
            VStack(spacing: FloodlitSpacing.xxSmall) {
                Text(WeekText.dates(review.weekStart, review.weekEnd))
                    .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                    .foregroundStyle(FloodlitColors.text.color)
                if let name = WeekText.name(shown.page.week) {
                    Text(name)
                        .font(StrideFont.body(TypeScale.small))
                        .foregroundStyle(FloodlitColors.textMuted.color)
                }
            }
            .multilineTextAlignment(.center)
            .frame(maxWidth: .infinity)
            .accessibilityElement(children: .combine)
            arrow("chevron.forward", WeekText.next, WeekID.next, to: shown.next)
        }
        .ownHeight()
    }

    private func arrow(_ symbol: String, _ label: String, _ id: String, to monday: String?) -> some View {
        Button {
            if let monday {
                open(monday)
            }
        } label: {
            GlyphImage(.system(symbol), size: 20)
                .foregroundStyle((monday == nil ? FloodlitColors.textMuted : FloodlitColors.action).color)
                .opacity(monday == nil ? 0.5 : 1)
                .frame(minWidth: 48, minHeight: 48)
                .contentShape(Rectangle())
        }
        .buttonStyle(.floodlitPress)
        .disabled(monday == nil)
        .accessibilityLabel(label)
        .accessibilityIdentifier(id)
    }
}

/// The week in one line, with what was kept of the plan. A week that is not over is never judged short.
private struct WeekHero: View {
    let review: WeekReview
    let lines: [String]

    var body: some View {
        StrideHero(
            tone: review.keptText == nil ? .calm : .go, tag: review.inProgress ? WeekText.soFar : nil,
            title: review.headline,
            number: review.keptText.map { HeroNumber(value: $0, size: .display, animatesChanges: false) }
        ) {
            if let kept = review.keptFraction {
                ShareBar(share: kept, fill: FloodlitColors.achievement.color, track: .black.opacity(0.28), height: 10)
            }
            ForEach(lines, id: \.self) { line in
                Text(line)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(FloodlitColors.onHeroMuted.color)
            }
        }
    }
}

/// How much of a whole is there, 0 to 1. VoiceOver skips it: the words beside it say the same.
struct ShareBar: View {
    let share: Double
    let fill: Color
    let track: Color
    var height: CGFloat = 8

    var body: some View {
        Capsule(style: .circular)
            .fill(track)
            .overlay(alignment: .leading) {
                GeometryReader { proxy in
                    Capsule(style: .circular)
                        .fill(fill)
                        .frame(width: proxy.size.width * min(max(share, 0), 1))
                }
            }
            .frame(height: height)
            .clipShape(Capsule(style: .circular))
            .accessibilityHidden(true)
    }
}

#Preview("Week review") {
    NavigationStack {
        WeekReviewRoute(weekStart: nil)
    }
}
