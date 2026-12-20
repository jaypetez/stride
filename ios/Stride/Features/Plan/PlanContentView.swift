import StrideEngine
import SwiftUI

/// The saved plan as lanes and splits (Android `PlanContent`, PLAN-050): the header plate, the season strip, the
/// caps of this week (else the first), the pace ladder, then every week's days with their sessions. It opens at
/// this week. The plan-changes banner (IOS-047) opens this week, under its header, or follows the plan header when
/// no week is current; each session shows its status and, with `onMark`, its marks.
///
/// On regular width wide enough for two panes it is ``PlanSplitView`` (IOS-060): the week agenda beside the selected
/// day's steps and paces.
struct PlanContentView: View {
    let view: PlanView
    let today: String
    var repairs: [String] = []
    var adapt: PlanAdaptBannerContent?
    var onMark: ((String, PlanMarkAction) -> Void)?
    var onDelete: () -> Void = {}
    @Environment(\.horizontalSizeClass) private var sizeClass

    var body: some View {
        if sizeClass == .regular {
            GeometryReader { geometry in
                if WideLayout.splits(sizeClass, width: geometry.size.width) {
                    PlanSplitView(
                        view: view, repairs: repairs, adapt: adapt, onMark: onMark, onDelete: onDelete,
                        sideBySide: WideLayout.columns(sizeClass, width: geometry.size.width) == 3)
                } else {
                    stacked
                }
            }
        } else {
            stacked
        }
    }

    /// The iPhone layout: everything in one column.
    private var stacked: some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: Spacing.step4) {
                    // The overview cards lay out together; only the weeks below load lazily.
                    VStack(alignment: .leading, spacing: Spacing.step4) {
                        PlanHeaderCard(view: view, repairs: repairs)
                        if let adapt, view.currentWeekIndex == nil {
                            PlanAdaptBannerCard(content: adapt)
                        }
                        SeasonStripCard(view: view)
                        if let caps = view.caps {
                            CapsCard(caps: caps)
                        }
                        if let ladder = view.ladder {
                            PaceLadderCard(ladder: ladder)
                        }
                    }
                    ForEach(view.weeks, id: \.weekNumber) { week in
                        PlanWeekSection(
                            week: week, view: view, adapt: week.isCurrent ? adapt : nil, onMark: onMark
                        )
                        .id(week.weekNumber)
                    }
                    Button(action: onDelete) {
                        Text(PlanText.delete)
                            .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.strideOutlined)
                    .accessibilityIdentifier(PlanID.deleteBottom)
                }
                .padding(Spacing.step5)
                .frame(maxWidth: 900, alignment: .leading)
                .frame(maxWidth: .infinity)
            }
            .onAppear {
                if let index = view.currentWeekIndex {
                    proxy.scrollTo(view.weeks[index].weekNumber, anchor: .top)
                }
            }
        }
    }
}

/// The header plate: the race and its date (or the build's length), the goal, the summary sentence, the dates.
struct PlanHeaderCard: View {
    let view: PlanView
    let repairs: [String]

    private var title: String {
        if view.isBuild {
            return PlanText.buildTitle(view.weekCount)
        }
        let race =
            view.customDistanceText
            ?? RaceDistance(rawValue: view.distance).map(PlanText.distance) ?? view.distance
        let date = view.raceDate.map { PlanDates.day($0) } ?? ""
        return date.isEmpty ? race : "\(race) · \(date)"
    }

    private var subtitle: String {
        if view.isBuild { return PlanText.buildSubtitle }
        return view.goalTimeText.map(PlanText.goal) ?? PlanText.noGoal
    }

    var body: some View {
        StrideCard(title: title, subtitle: subtitle) {
            PlanBodyText(view.summary, weight: .semiBold)
                .accessibilityIdentifier(PlanID.summary)
            if let summary = view.planSummary {
                PlanBodyText(summary)
            }
            PlanBodyText(
                PlanText.dates(PlanDates.day(view.startDate), view.endDate.map { PlanDates.day($0) } ?? ""),
                muted: true)
            if !repairs.isEmpty {
                Text(PlanText.repairs(repairs.joined(separator: "; ")))
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(BrandColors.warnText.color)
            }
        }
    }
}

/// The season card: the strip and its key.
struct SeasonStripCard: View {
    let view: PlanView

    private var description: String {
        let checkpoints = view.strip.checkpoints.map {
            PlanText.stripCheckpoint(week: $0.weekNumber, from: $0.fromText, to: $0.toText)
        }
        return ([PlanText.stripDescription(view.summary)] + checkpoints).joined(separator: " ")
    }

    var body: some View {
        StrideCard(title: PlanText.stripTitle) {
            SeasonStripChart(strip: view.strip, description: description)
            PlanFlow(spacing: Spacing.step4) {
                key(PlanText.stripPlanned(view.distanceUnit)) {
                    Rectangle().strokeBorder(ChartColors.fitness.color, lineWidth: 1.5)
                }
                key(PlanText.stripDone(view.distanceUnit)) {
                    Rectangle().fill(ChartColors.form.color)
                }
                key(PlanText.stripLetters) { EmptyView() }
            }
            // Visible text must reach VoiceOver (the audit flags hidden text it can see): the key reads as one line.
            .accessibilityElement(children: .combine)
            MethodsLink(.season)
        }
    }

    private func key(_ text: String, @ViewBuilder swatch: () -> some View) -> some View {
        HStack(spacing: Spacing.step2) {
            swatch().frame(width: Spacing.step4, height: Spacing.step4)
            PlanBodyText(text, muted: true)
        }
    }
}

/// Intensity vs caps for one week: easy share, each quality zone's longest session against its cap, the long run.
struct CapsCard: View {
    let caps: PlanCapsView

    var body: some View {
        StrideCard(title: PlanText.capsTitle(caps.weekNumber), subtitle: PlanText.capsSubtitle) {
            VStack(alignment: .leading, spacing: Spacing.step4) {
                ForEach(Array(caps.rows.enumerated()), id: \.offset) { _, row in
                    CapsBarRow(row: row)
                }
            }
            MethodsLink(.caps)
        }
    }
}

/// The five Daniels paces on one slow-to-fast axis, per km (or mile) and per 400 m.
struct PaceLadderCard: View {
    let ladder: PlanLadderView

    var body: some View {
        StrideCard(title: PlanText.ladderTitle, subtitle: PlanText.ladderSubtitle(ladder.vdotText)) {
            VStack(alignment: .leading, spacing: Spacing.step4) {
                ForEach(ladder.lanes, id: \.letter) { lane in
                    PaceLadderLane(lane: lane, ladder: ladder)
                }
                if let slow = ladder.ticks.first, let fast = ladder.ticks.last {
                    HStack {
                        PlanBodyText("\(slow.label) \(ladder.unit)", muted: true)
                        Spacer()
                        PlanBodyText("\(fast.label) \(ladder.unit)", muted: true)
                    }
                    .accessibilityElement(children: .combine)
                }
            }
            PlanFlow(spacing: Spacing.step4) {
                MethodsLink(.paces)
                MethodsLink(.vdot)
            }
        }
    }
}
