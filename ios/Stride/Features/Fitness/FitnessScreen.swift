import StrideEngine
import SwiftUI

/// Accessibility identifiers shared with the UI tests.
enum FitnessID {
    static let pmc = "fitness.pmc"
    static let acwr = "fitness.acwr"
    static let restingHr = "fitness.restingHr"
    static let intensity = "fitness.intensity"
    static let vdot = "fitness.vdot"
    static let vdotChart = "fitness.vdot.chart"
    static let vdotTable = "fitness.vdot.table"
    static let vdotTableRows = "fitness.vdot.tableRows"
    static let calendar = "fitness.calendar"
    static let zones = "fitness.zones"
    static let empty = "fitness.empty"
    static let retry = "fitness.retry"

    static func range(_ key: String) -> String { "fitness.range.\(key)" }
}

/// The Fitness destination: the screen over the app's database, loaded when it appears.
struct FitnessRoute: View {
    @State private var model = FitnessModel(source: .live)

    var body: some View {
        FitnessScreen(model: model)
            .task { await model.load() }
            .refreshable { await model.load() }
    }
}

/// Fitness (IOS-044; Android `FitnessScreen`, MVP-016, RACE-020, RACE-024): the PMC with its ranges, ACWR, resting
/// HR, the weekly intensity split, VDOT progression and race estimates (IOS-045), the training calendar and the
/// zones. Every value, tick and number comes from the engine's ``FitnessScreenModel``; this view only lays it out.
struct FitnessScreen: View {
    let model: FitnessModel

    var body: some View {
        content
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            .background(BrandColors.background.color.ignoresSafeArea())
            .navigationTitle(Route.fitness.title)
            .navigationBarTitleDisplayMode(.inline)
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(Route.fitness.screenID)
    }

    @ViewBuilder private var content: some View {
        switch model.phase {
        case .loading:
            FitnessMessage(title: "Loading…", message: nil, showsProgress: true)
        case .calculating:
            FitnessMessage(title: "Calculating fitness…", message: nil, showsProgress: true)
        case .failed:
            FitnessMessage(
                title: "Couldn't load this screen",
                message: "Stride couldn't read your data. It is still on this device; try again.",
                retry: { Task { await model.retry() } })
        case .empty:
            FitnessMessage(
                title: "No fitness data yet",
                message: "Fitness, fatigue and form appear once a few runs have synced.",
                icon: .fire
            )
            .accessibilityIdentifier(FitnessID.empty)
        case .ready:
            if let screen = model.screen {
                FitnessCards(screen: screen, importingHistory: model.importingHistory) { key in
                    model.select(range: key)
                }
            }
        }
    }
}

/// The cards, in Android's order. On compact width they are one readable column; on regular width (IOS-060) the PMC
/// takes the full width (its chart grows wider, not taller) and the other cards follow in two or three columns.
struct FitnessCards: View {
    let screen: FitnessScreenModel
    let importingHistory: Bool
    let onSelectRange: (String) -> Void
    @Environment(\.horizontalSizeClass) private var sizeClass

    var body: some View {
        if sizeClass == .regular {
            GeometryReader { geometry in
                cards(columns: WideLayout.columns(sizeClass, width: geometry.size.width))
            }
        } else {
            cards(columns: 1)
        }
    }

    private func cards(columns: Int) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Spacing.step4) {
                if importingHistory {
                    Text("Still importing your history — fitness will fill in as older runs arrive.")
                        .font(StrideFont.body(TypeScale.medium))
                        .foregroundStyle(BrandColors.textMuted.color)
                        .accessibilityAddTraits(.updatesFrequently)
                }
                FitnessRangeChips(ranges: screen.ranges, selected: screen.range, onSelect: onSelectRange)
                if let pmc = screen.pmc {
                    PmcCard(card: pmc)
                }
                if columns > 1 {
                    FitnessCardGrid(columns: columns, spacing: Spacing.step4) {
                        otherCards
                    }
                } else {
                    otherCards
                }
            }
            .padding(.horizontal, Spacing.step5)
            .padding(.vertical, Spacing.step3)
            // A readable column on a narrow window; the wide layout grows to the window, up to a limit.
            .frame(maxWidth: columns > 1 ? WideLayout.maxContentWidth : FitnessLayout.maxContentWidth)
            .frame(maxWidth: .infinity)
        }
    }

    /// Every card after the PMC.
    @ViewBuilder private var otherCards: some View {
        if let acwr = screen.acwr {
            AcwrCard(card: acwr)
        }
        if let restingHr = screen.restingHr {
            RestingHrCard(card: restingHr)
        }
        if !probeOn("noIntensity"), let intensity = screen.intensity {
            IntensityCard(card: intensity)
        }
        if !probeOn("noVdot"), let vdot = screen.vdot {
            VdotCard(card: vdot)
        }
        if let calendar = screen.calendar {
            TrainingCalendarCard(card: calendar)
        }
        if let zones = screen.zones {
            FitnessZonesCard(card: zones)
        }
    }
}

/// Layout constants of the Fitness screen (points, not training numbers).
enum FitnessLayout {
    static let maxContentWidth: CGFloat = 720
    static let chartHeight: CGFloat = 200
    static let smallChartHeight: CGFloat = 160
    static let minimumHitTarget: CGFloat = 44
    static let lineWidth: CGFloat = 2
}

/// The PMC / ACWR windows as chips (Android `RangeChips`), each at least 44 pt tall.
struct FitnessRangeChips: View {
    let ranges: [FitnessRangeOption]
    let selected: String
    let onSelect: (String) -> Void

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: Spacing.step3) {
                ForEach(ranges, id: \.key) { option in
                    let isSelected = option.key == selected
                    Button {
                        onSelect(option.key)
                    } label: {
                        Text(Self.label(option.key))
                            .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                            .foregroundStyle((isSelected ? BrandColors.onAccent : BrandColors.text).color)
                            .padding(.horizontal, Spacing.step5)
                            .frame(minHeight: FitnessLayout.minimumHitTarget)
                            .background(isSelected ? BrandColors.accent.color : Color.clear, in: Capsule())
                            .overlay {
                                Capsule().strokeBorder(BrandColors.border.color, lineWidth: 1)
                            }
                            .contentShape(Capsule())
                            // A pointer over the chip lifts it (IOS-060).
                            .hoverEffect(.highlight)
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(isSelected ? [.isSelected] : [])
                    .accessibilityIdentifier(FitnessID.range(option.key))
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Time range")
    }

    /// The chip text for an engine range key.
    static func label(_ key: String) -> String {
        switch key {
        case "SIX_WEEKS": "6 weeks"
        case "THREE_MONTHS": "3 months"
        case "SIX_MONTHS": "6 months"
        case "ONE_YEAR": "1 year"
        default: key
        }
    }
}

/// A full-screen state: loading, calculating, empty or failed (with "Try again").
struct FitnessMessage: View {
    let title: String
    let message: String?
    var showsProgress = false
    var icon: StrideIcon?
    var retry: (() -> Void)?

    var body: some View {
        ScrollView {
            VStack(spacing: Spacing.step4) {
                if showsProgress {
                    ProgressView()
                        .tint(BrandColors.accentText.color)
                }
                if let icon {
                    icon.image
                        .resizable()
                        .scaledToFit()
                        .frame(width: Spacing.step10, height: Spacing.step10)
                        .foregroundStyle(BrandColors.accentText.color)
                        .accessibilityHidden(true)
                }
                Text(title)
                    .font(StrideFont.body(TypeScale.large, weight: .semiBold))
                    .foregroundStyle(BrandColors.text.color)
                    .multilineTextAlignment(.center)
                if let message {
                    Text(message)
                        .font(StrideFont.body(TypeScale.medium))
                        .foregroundStyle(BrandColors.textMuted.color)
                        .multilineTextAlignment(.center)
                }
                if let retry {
                    Button("Try again", action: retry)
                        .buttonStyle(StridePrimaryButtonStyle())
                        .accessibilityIdentifier(FitnessID.retry)
                }
            }
            .padding(Spacing.step7)
            .frame(maxWidth: .infinity)
        }
    }
}

/// Temporary probe switch, never merged.
nonisolated func probeOn(_ name: String) -> Bool { ProcessInfo.processInfo.arguments.contains("-p-" + name) }
