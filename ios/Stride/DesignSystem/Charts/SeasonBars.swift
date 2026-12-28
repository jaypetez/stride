import SwiftUI

/// One week of a `SeasonBars`: `planned` and `done` in the same unit.
struct SeasonBar: Hashable, Sendable {
    enum Kind: Sendable {
        case normal
        /// This week: a brighter bar with a pointer under it.
        case current
        /// The race week: a dot over the bar.
        case race
    }

    /// What the week is, for VoiceOver: "Week 9, 31 of 46 kilometres".
    let label: String
    let planned: Double
    var done: Double = 0
    var kind: Kind = .normal
}

/// The season at a glance: a leaning bar per week. The planned part is an outline with a pale fill, the done part
/// rises inside it as a solid one. `startLabel` and `endLabel` stand under the two ends. `summary` must say it in
/// words: "Week 9 of 17, 31 of 46 kilometres done". Works on a hero and on a card.
struct SeasonBars: View {
    let weeks: [SeasonBar]
    let summary: String
    var height: CGFloat = 88
    var startLabel: String?
    var endLabel: String?

    @Environment(\.heroTone) private var heroTone
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private var most: Double { weeks.map { max($0.planned, $0.done) }.max() ?? 0 }

    var body: some View {
        VStack(spacing: FloodlitSpacing.xSmall) {
            if most > 0 {
                bars
                if startLabel != nil || endLabel != nil {
                    ends
                }
            } else {
                EmptyChart(height: height)
            }
        }
        .ownHeight()
        .barVoice(summary: summary, items: weeks.map(\.label), graph: graph)
    }

    private var bars: some View {
        let ink = (heroTone == nil ? FloodlitColors.text : FloodlitColors.onHero).color
        // Lime as a fill only: in light it is the darker chart lime, unless the bars stand on a hero.
        let done = (heroTone == nil ? ChartColors.form : FloodlitColors.achievement).color
        let normal = weeks.map { $0.kind == .current ? 0 : $0.planned / most }
        let current = weeks.map { $0.kind == .current ? $0.planned / most : 0 }
        let finished = weeks.map { $0.done / most }
        return ChartEntry { progress in
            ZStack {
                WeekBarsShape(shares: normal, progress: progress).fill(ink.opacity(0.2))
                WeekBarsShape(shares: current, progress: progress).fill(ink.opacity(0.4))
                WeekBarsShape(shares: normal, progress: progress).stroke(ink.opacity(0.5), lineWidth: 1)
                WeekBarsShape(shares: current, progress: progress).stroke(ink, lineWidth: 1)
                WeekBarsShape(shares: finished, progress: progress).fill(done)
                WeekMarksShape(weeks: weeks, most: most).fill(ink)
            }
        }
        .flipsForRightToLeftLayoutDirection(true)
        .frame(maxWidth: .infinity, minHeight: height, maxHeight: height)
    }

    private var ends: some View {
        // Side by side a long word would break at the accessibility text sizes.
        let layout =
            dynamicTypeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(spacing: FloodlitSpacing.xxSmall))
            : AnyLayout(HStackLayout(alignment: .top, spacing: FloodlitSpacing.small))
        return layout {
            Text(startLabel ?? "")
                .frame(maxWidth: .infinity, alignment: .leading)
            Text(endLabel ?? "")
                .multilineTextAlignment(.trailing)
                .frame(maxWidth: .infinity, alignment: .trailing)
        }
        .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
        .foregroundStyle((heroTone == nil ? FloodlitColors.textMuted : FloodlitColors.onHeroMuted).color)
    }

    var graph: ChartAudioGraph {
        let weeks = weeks
        let most = most > 0 ? most : 1
        func series(_ name: String, _ value: (SeasonBar) -> Double) -> ChartAudioGraph.Series {
            ChartAudioGraph.Series(
                name: name,
                points: weeks.enumerated().map { index, week in
                    ChartAudioPoint(index: index, value: value(week), text: week.label)
                })
        }
        return ChartAudioGraph(
            title: FloodlitText.season, summary: summary, alongTitle: FloodlitText.week, count: weeks.count,
            along: { weeks[$0].label }, valueTitle: FloodlitText.volume, values: 0...most,
            value: { FloodlitText.percent($0 / most) },
            series: [series(FloodlitText.planned, \.planned), series(FloodlitText.done, \.done)])
    }
}

/// Where the weeks of a `SeasonBars` stand. Above the bars is room for the race's dot, under them for the pointer.
private struct WeekPlaces {
    static let mark: CGFloat = 8
    private static let gap: CGFloat = 4
    private static let widest: CGFloat = 28

    let base: CGFloat
    let room: CGFloat
    private let slot: CGFloat
    let width: CGFloat
    private let left: CGFloat

    init(count: Int, in rect: CGRect) {
        base = rect.maxY - Self.mark - Self.gap
        room = max(base - rect.minY - Self.mark - Self.gap, 1)
        slot = max(rect.width - room * LeanShape.shift, 1) / CGFloat(max(count, 1))
        width = min(slot * 0.72, Self.widest)
        left = rect.minX
    }

    func left(of index: Int) -> CGFloat {
        left + CGFloat(index) * slot + (slot - width) / 2
    }
}

/// The weeks' bars, each `shares` of the full height. A share of 0 draws nothing.
private struct WeekBarsShape: Shape {
    let shares: [Double]
    var progress: CGFloat

    var animatableData: CGFloat {
        get { progress }
        set { progress = newValue }
    }

    func path(in rect: CGRect) -> Path {
        var path = Path()
        let places = WeekPlaces(count: shares.count, in: rect)
        for (index, share) in shares.enumerated() where share > 0 {
            path.addLeanBar(
                left: places.left(of: index), width: places.width,
                top: places.base - places.room * CGFloat(share) * progress, base: places.base)
        }
        return path
    }
}

/// The pointer under this week and the dot over the race week.
private struct WeekMarksShape: Shape {
    let weeks: [SeasonBar]
    let most: Double

    func path(in rect: CGRect) -> Path {
        var path = Path()
        let places = WeekPlaces(count: weeks.count, in: rect)
        let mark = WeekPlaces.mark
        for (index, week) in weeks.enumerated() {
            let centre = places.left(of: index) + places.width / 2
            switch week.kind {
            case .normal:
                break
            case .current:
                path.move(to: CGPoint(x: centre, y: rect.maxY - mark))
                path.addLine(to: CGPoint(x: centre + mark / 2, y: rect.maxY))
                path.addLine(to: CGPoint(x: centre - mark / 2, y: rect.maxY))
                path.closeSubpath()
            case .race:
                let height = places.room * CGFloat(max(week.planned, week.done) / most)
                path.addEllipse(
                    in: CGRect(
                        x: centre + height * LeanShape.shift - mark / 2, y: places.base - height - mark - 2,
                        width: mark, height: mark))
            }
        }
        return path
    }
}
