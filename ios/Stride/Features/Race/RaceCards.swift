import StrideEngine
import SwiftUI

/// The goal against the prediction, in words, and what the prediction rests on.
struct RaceGoalCard: View {
    let goal: CockpitGoal
    /// Nil without a prediction.
    let basis: String?

    private var tone: StrideTone {
        switch goal.rating {
        case .realistic: .positive
        case .stretch, .unrealistic: .caution
        case nil: .neutral
        }
    }

    /// "8:12 faster than the prediction. ..."
    private var summary: String {
        [goal.gapText.map { "\($0)." }, goal.summary].compactMap { $0 }.joined(separator: " ")
    }

    var body: some View {
        FloodlitCard(
            title: goal.timeText.map(RaceText.goal) ?? RaceText.goalNone, subtitle: goal.paceText.map(RaceText.goalPace)
        ) {
            CheckInLine(summary)
            CheckInLine(basis ?? RaceText.predictionHelp, isQuiet: true)
        } trailing: {
            StatusPill(text: goal.ratingText, tone: tone)
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(RaceID.goal)
    }
}

/// One fact: what, how much, and a bar that says the same as its words.
private struct RaceFact: View {
    let label: String
    let value: String
    var caption: String?
    var fraction: Double?

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
            SideBySide {
                Text(label)
                    .font(StrideFont.body(TypeScale.medium))
                    .frame(maxWidth: .infinity, alignment: .leading)
                UnitText(value)
                    .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
            }
            .foregroundStyle(FloodlitColors.text.color)
            if let fraction {
                PlanTrack(fraction: fraction, color: ChartColors.form.color)
            }
            if let caption {
                CheckInLine(caption, isQuiet: true)
            }
        }
        .accessibilityElement(children: .combine)
    }
}

/// Long runs, marathon pace, fuel practice and the taper: what the build has done so far.
struct RaceBuildCard: View {
    let ahead: RacePage.Ahead

    var body: some View {
        let runs = ahead.cockpit.longRuns
        let bars = ahead.bars
        FloodlitCard(title: RaceText.buildTitle) {
            RaceFact(
                label: RaceText.longest, value: runs.longestText ?? RaceText.noneYet,
                // No bar: no long run was done and none is planned.
                caption: bars.longRuns == nil ? nil : "\(runs.countText). \(runs.plannedText).",
                fraction: bars.longRuns)
            if let longer = runs.longerText {
                RaceFact(label: RaceText.longerRuns, value: longer, caption: bars.longerRunStop)
            }
            if let text = runs.marathonPaceText, let done = bars.marathonPaceDoneText {
                RaceFact(
                    label: RaceText.marathonPace, value: done, caption: "\(text).", fraction: bars.marathonPace)
            }
            if let practice = ahead.practice {
                fuel(practice)
            }
            if let taper = ahead.cockpit.taper {
                RaceFact(label: RaceText.taper, value: taper.startText)
            }
        }
    }

    /// Fuel practice leads to the fuel page once the app has it.
    @ViewBuilder private func fuel(_ practice: FuelPracticeCount) -> some View {
        let fact = RaceFact(
            label: RaceText.fuelPractice, value: RaceText.practice(practice.done, of: practice.total),
            fraction: ahead.bars.practice)
        if let route = BuiltPage.fuel {
            NavigationLink(value: route) {
                HStack(spacing: FloodlitSpacing.medium) {
                    fact
                    GlyphImage(.system("chevron.forward"), size: 14)
                        .foregroundStyle(FloodlitColors.textMuted.color)
                }
                .frame(minHeight: 48)
            }
            .buttonStyle(.floodlitPress)
            .accessibilityIdentifier(RaceID.openFuel)
        } else {
            fact
        }
    }
}

/// The easier weeks before the race, each against a normal one.
struct RaceTaperCard: View {
    let taper: CockpitTaper
    let bars: [Double]

    var body: some View {
        FloodlitCard(title: RaceText.taper, subtitle: taper.summary) {
            ForEach(taper.weeks.indices, id: \.self) { index in
                let week = taper.weeks[index]
                RaceFact(
                    label: RaceText.taperWeek(week.weekNumber), value: week.volumeText, caption: week.cutText,
                    fraction: bars.indices.contains(index) ? bars[index] : nil)
            }
        }
    }
}

/// Where a line of what still needs doing leads.
enum RaceLead: Equatable {
    case page(Route)
    case plan
    /// Its page is not in the app yet.
    case nowhere

    init(_ id: String) {
        switch id {
        case "goal_time": self = Self.page(ifBuilt: BuiltPage.planEdit)
        case "fitness_check": self = .page(.races)
        case "pacing_plan", "forecast": self = Self.page(ifBuilt: BuiltPage.racePacing)
        case "fuel": self = Self.page(ifBuilt: BuiltPage.fuel)
        case "race_week": self = Self.page(ifBuilt: BuiltPage.raceDay)
        default: self = .plan
        }
    }

    private static func page(ifBuilt route: Route?) -> RaceLead { route.map(RaceLead.page) ?? .nowhere }
}

/// What still needs doing, each with its status in words.
struct RaceTodoList: View {
    let items: [CockpitItem]
    var actions = RaceActions()

    private var done: Int { items.count { $0.status == .done } }

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.medium) {
            SectionHeader(RaceText.todoTitle) {
                Text(RaceText.todoCount(done, of: items.count))
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(FloodlitColors.textMuted.color)
            }
            RowGroup {
                ForEach(items) { item in
                    row(item)
                        .accessibilityIdentifier(RaceID.todo(item.id))
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(RaceID.checklist)
    }

    @ViewBuilder private func row(_ item: CockpitItem) -> some View {
        let pill = StatusPill(text: item.statusText, tone: item.status.tone)
        switch RaceLead(item.id) {
        case .page(let route):
            NavigationLink(value: route) {
                LinkRowLabel(item.title, subtitle: item.text, icon: item.status.icon, status: pill)
            }
            .buttonStyle(.floodlitPress)
        case .plan:
            LinkRow(
                item.title, subtitle: item.text, icon: item.status.icon, status: pill, action: actions.onOpenPlan)
        case .nowhere:
            GroupItem {
                SideBySide(alignment: .center, spacing: FloodlitSpacing.large) {
                    IconTile(icon: item.status.icon, tint: FloodlitColors.textMuted)
                    VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                        Text(item.title)
                            .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                        UnitText(item.text)
                            .font(StrideFont.body(TypeScale.small))
                            .foregroundStyle(FloodlitColors.textMuted.color)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    pill
                }
                .accessibilityElement(children: .combine)
            }
        }
    }
}

extension CockpitItem.Status {
    var tone: StrideTone {
        switch self {
        case .done, .onTrack: .positive
        case .toDo: .accent
        case .later: .neutral
        case .attention: .caution
        }
    }

    var icon: StrideGlyph {
        switch self {
        case .done: .system("checkmark.circle")
        case .onTrack: .system("chart.line.uptrend.xyaxis")
        case .toDo: .system("circle")
        case .later: .system("clock")
        case .attention: .system("exclamationmark.triangle")
        }
    }
}
