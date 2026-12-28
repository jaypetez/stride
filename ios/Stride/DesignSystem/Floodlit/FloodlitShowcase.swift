import SwiftUI

/// The Floodlit components in every state, one group of them at a time: the source of the previews below, the snapshots
/// (`FloodlitSnapshotTests`) and the accessibility audit (`FloodlitUITests`). Look here for how each is used.
///
/// The strings are sample copy: real screens get their values and texts from the `StrideEngine` facade.
enum FloodlitSample: String, CaseIterable, Sendable {
    case hero
    case heroTones
    case numbers
    case cards
    case buttons
    case controls
    case choices
    case rows
    case status
    case skeletons
    case states
    case stepBars
    case rangeLanes
    case seasonBars
    case splitBars
    case lineCharts
    case lineChartStates
    case linkedCharts
    case trends
}

/// One group of samples, as wide as it may be.
struct FloodlitSampleView: View {
    let sample: FloodlitSample

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.medium) {
            switch sample {
            case .hero, .heroTones, .numbers: HeroSamples(sample: sample)
            case .cards: CardSamples()
            case .buttons: ButtonSamples()
            case .controls: ControlSamples()
            case .choices: ChoiceSamples()
            case .rows: RowSamples()
            case .status: StatusSamples()
            case .skeletons: SkeletonScreen()
            case .states: StateSamples()
            case .stepBars, .rangeLanes, .seasonBars, .splitBars: BarSamples(sample: sample)
            case .lineCharts, .lineChartStates, .linkedCharts: LineChartSamples(sample: sample)
            case .trends: TrendSamples()
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

private struct HeroSamples: View {
    let sample: FloodlitSample

    var body: some View {
        switch sample {
        case .hero:
            StrideHero(
                tag: "Today", title: "Long run with marathon pace", supporting: "16 km at 4:58 /km, about 2 h 18",
                number: HeroNumber(value: "26", unit: "km")
            ) {
                Text("Eat 60 g of carbs an hour")
                    .font(StrideFont.body(TypeScale.small, weight: .semiBold))
            } actions: {
                HeroButton("See the session") {}
                HeroButton("Adjust", icon: .system("slider.horizontal.3"), isQuiet: true) {}
            } trailing: {
                Text("Week 9 of 17")
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(FloodlitColors.onHeroMuted.color)
            }
        case .heroTones:
            StrideHero(
                tone: .caution, tag: "Changed", title: "Easy run",
                number: HeroNumber(value: "8", unit: "km", size: .display),
                actions: {
                    HeroButton("See the session") {}
                    HeroButton("Saving") {}
                        .disabled(true)
                })
            StrideHero(
                tone: .stop, tag: "Stop", title: "Do not run today", supporting: "Chest pain needs a doctor first",
                actions: { HeroButton("What to do now") {} })
            StrideHero(tone: .calm, tag: "Rest", title: "Nothing planned today") {
                StatRow([
                    StatItem(label: "This week", value: "31", unit: "km", spoken: "31 kilometres"),
                    StatItem(label: "Pace", value: "5:36", unit: "/km", spoken: "5 minutes 36 per kilometre"),
                    StatItem(label: "Form", value: "+6", caption: "Fresh", tone: .accent),
                ])
            }
        default:
            HeroNumber(value: "26", unit: "km")
            HeroNumber(value: "3:28:41", size: .display, spoken: "3 hours 28 minutes 41 seconds")
            HeroNumber(value: "5:12", unit: "/km", size: .metric, spoken: "5 minutes 12 per kilometre")
            // Wider than a phone at any text size: it shrinks, and keeps every digit.
            HeroNumber(value: "13:28:41 to 14:02:15", size: .hero)
        }
    }
}

private struct CardSamples: View {
    var body: some View {
        FloodlitCard(title: "Last run", subtitle: "Sunday 1 November, easy run") {
            Text("Your heart rate stayed low for the whole run.")
                .font(StrideFont.body(TypeScale.medium))
            SideBySide {
                FloodlitStatTile(label: "Distance", value: "10.2", unit: "km")
                FloodlitStatTile(
                    label: "Pace", value: "5:19", unit: "/km", spoken: "5 minutes 19 per kilometre",
                    caption: "Best at 4:58 /km")
            }
        } trailing: {
            StatusPill(text: "Done", tone: .positive)
        }
        SectionHeader("This week") {
            StrideButton("See all", kind: .text) {}
        }
        SideBySide {
            FloodlitStatTile(label: "Fitness", value: "48.2", caption: "CTL", icon: .brand(.heartbeat))
            FloodlitStatTile(
                label: "Form", value: "+6", unit: "TSB", caption: "Fresh", icon: .brand(.lightning), tone: .accent)
        }
        StatRow([
            StatItem(label: "Distance", value: "20.5", unit: "km"),
            StatItem(label: "Pace", value: "5:36", unit: "/km", spoken: "5 minutes 36 per kilometre"),
            StatItem(label: "Form", value: "+6", caption: "Fresh", tone: .accent),
        ])
    }
}

private struct ButtonSamples: View {
    var body: some View {
        StrideButton("Connect Garmin", icon: .system("link")) {}
        StrideButton("Connecting", isLoading: true) {}
        StrideButton("Not possible now") {}
            .disabled(true)
        StrideButton("Try demo", kind: .tonal) {}
        StrideButton("Not possible now either", kind: .tonal) {}
            .disabled(true)
        StrideButton("Not now", kind: .text) {}
    }
}

private struct ControlSamples: View {
    @State private var view = "runs"
    @State private var isBibPinned = false

    private static let views = [
        SwitchSegment(value: "overview", label: "Overview", id: "floodlit.segment.overview"),
        SwitchSegment(value: "runs", label: "Runs", id: "floodlit.segment.runs"),
        SwitchSegment(value: "records", label: "Records", id: "floodlit.segment.records"),
    ]

    var body: some View {
        FloodlitSwitch(segments: Self.views, selected: view, groupLabel: "Progress view") { view = $0 }
        SideBySide {
            ActionTile("Send to watch", subtitle: "FIT file", icon: .brand(.watch)) {}
            ActionTile("Ask coach", icon: .brand(.lightning)) {}
        }
        ActionTile("Move the session", subtitle: "Not possible today", icon: .brand(.calendar)) {}
            .disabled(true)
        ChecklistRow("Pin the bib", supporting: "The night before", isChecked: isBibPinned) { isBibPinned = $0 }
        ChecklistRow("Gels packed", isChecked: true) { _ in }
        ChecklistRow("Shoes run in", isChecked: true)
    }
}

private struct ChoiceSamples: View {
    @State private var effort: String? = "okay"
    @State private var places: Set<String> = ["calf", "foot"]

    private static let efforts = [
        SwitchSegment(value: "easy", label: "Easy", id: "floodlit.effort.easy"),
        SwitchSegment(value: "okay", label: "Okay", id: "floodlit.effort.okay"),
        SwitchSegment(value: "hard", label: "Hard", id: "floodlit.effort.hard"),
        SwitchSegment(value: "tooHard", label: "Too hard to finish", id: "floodlit.effort.tooHard"),
    ]
    private static let allPlaces = [
        SwitchSegment(value: "calf", label: "Calf", id: "floodlit.place.calf"),
        SwitchSegment(value: "knee", label: "Knee", id: "floodlit.place.knee"),
        SwitchSegment(value: "foot", label: "Foot", id: "floodlit.place.foot"),
    ]

    var body: some View {
        SectionHeader("How did it feel?")
        ChoiceChips(Self.efforts, selected: effort, groupLabel: "How did it feel?") { effort = $0 }
        SectionHeader("Where does it hurt?")
        ChoiceChips(Self.allPlaces, selected: places, groupLabel: "Where does it hurt?") {
            places.formSymmetricDifference([$0])
        }
    }
}

private struct RowSamples: View {
    @State private var hasReport = true
    @State private var hasRunNews = false

    var body: some View {
        RowGroup {
            LinkRow("Connections", subtitle: "Garmin, 2 hours ago", icon: .brand(.watch)) {}
            SwitchRow("Morning report", subtitle: "Every day at 7:00", isOn: $hasReport)
            SwitchRow("New runs", isOn: $hasRunNews)
            GroupItem {
                Text("Anything else a group holds")
                    .font(StrideFont.body(TypeScale.medium))
            }
            LinkRow("Coach", status: StatusPill(text: "On", tone: .positive)) {}
            LinkRow("Delete everything", icon: .system("trash"), isCritical: true) {}
        }
        RowGroup {
            LinkRow("Not available", icon: .brand(.sneaker)) {}
                .disabled(true)
        }
        // A list beside its open page.
        RowGroup {
            GroupItem {
                HStack(spacing: FloodlitSpacing.large) {
                    Avatar(name: "Sam Rivers", size: 64)
                    Text("Sam Rivers")
                        .font(StrideFont.body(TypeScale.xLarge, weight: .semiBold))
                }
                // The element takes in the avatar, which is a picture and has no place of its own for VoiceOver.
                .contentShape([.interaction, .accessibility], Rectangle())
                .accessibilityElement(children: .combine)
            }
            LinkRow("Appearance", subtitle: "Follows the phone", icon: .system("moon"), isSelected: true) {}
            LinkRow("Notifications", subtitle: "Morning report", icon: .system("bell")) {}
        }
    }
}

private struct StatusSamples: View {
    var body: some View {
        FlowRows(spacing: FloodlitSpacing.small) {
            StatusPill(text: "Fresh", tone: .accent)
            StatusPill(text: "Productive", tone: .positive)
            StatusPill(text: "No range yet")
            StatusPill(text: "Lower than usual", tone: .caution)
            StatusPill(text: "Overreaching", tone: .critical)
        }
        FlowRows(spacing: FloodlitSpacing.small) {
            LeanTag(text: "New PR")
            LeanTag(text: "Race", fill: FloodlitColors.action, ink: FloodlitColors.onAction)
        }
        NoticeCard(
            title: "Your Garmin key expires soon", text: "Paste a new one before 14 January to keep syncing.",
            icon: .system("link")
        ) {
            StrideButton("Update key", kind: .text) {}
        }
        NoticeCard(
            title: "Your plan is paused", text: "Answer the check-in again when you feel better.",
            icon: .system("hand.raised"), tone: .critical)
    }
}

private struct StateSamples: View {
    var body: some View {
        EmptyState(
            title: "No runs yet", message: "Connect Garmin or try the demo to see your training.",
            actionLabel: "Try demo"
        ) {}
        ErrorState(message: "Garmin could not be reached. Check your connection.") {}
        LoadingState(label: "Syncing activities")
    }
}

/// The samples in the running app, one page per group with a Next button, so that a UI test can audit them before any
/// screen uses them. Only in debug builds launched with `-StrideFloodlit`.
struct FloodlitShowcaseScreen: View {
    static let isRequested: Bool = {
        #if DEBUG
            return ProcessInfo.processInfo.arguments.contains("-StrideFloodlit")
        #else
            return false
        #endif
    }()

    @State private var index = 0

    private var sample: FloodlitSample { FloodlitSample.allCases[index % FloodlitSample.allCases.count] }

    var body: some View {
        NavigationStack {
            FloodlitPage {
                FloodlitSampleView(sample: sample)
                    // Clear of the bar's soft edge, where the audit cannot judge contrast.
                    .padding(.top, FloodlitSpacing.xxLarge)
            }
            .id(sample)
            .navigationTitle(sample.rawValue)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .primaryAction) {
                    Button("Next") { index += 1 }
                        .accessibilityIdentifier("floodlit.next")
                }
            }
        }
    }
}

/// A sample on the page, for the previews.
private struct SamplePreview: View {
    let sample: FloodlitSample

    var body: some View {
        FloodlitPage { FloodlitSampleView(sample: sample) }
    }
}

#Preview("Hero") { SamplePreview(sample: .hero) }

#Preview("Hero, dark") { SamplePreview(sample: .hero).preferredColorScheme(.dark) }

#Preview("Hero tones") { SamplePreview(sample: .heroTones) }

#Preview("Numbers") { SamplePreview(sample: .numbers) }

#Preview("Cards") { SamplePreview(sample: .cards) }

#Preview("Cards, dark") { SamplePreview(sample: .cards).preferredColorScheme(.dark) }

#Preview("Buttons") { SamplePreview(sample: .buttons) }

#Preview("Controls") { SamplePreview(sample: .controls) }

#Preview("Controls, dark") { SamplePreview(sample: .controls).preferredColorScheme(.dark) }

#Preview("Choices") { SamplePreview(sample: .choices) }

#Preview("Rows") { SamplePreview(sample: .rows) }

#Preview("Rows, dark") { SamplePreview(sample: .rows).preferredColorScheme(.dark) }

#Preview("Status") { SamplePreview(sample: .status) }

#Preview("Skeletons") { SamplePreview(sample: .skeletons) }

#Preview("States") { SamplePreview(sample: .states) }

#Preview("Largest text") {
    SamplePreview(sample: .controls)
        .dynamicTypeSize(.accessibility5)
}
