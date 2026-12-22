import StrideEngine
import SwiftUI

// The "Lanes and splits" drawings (IOS-046, Android `PlanLanes.kt`): the season strip, the caps bars, the pace
// ladder and the workout glyph. Every length is an engine fraction (0-1) or a glyph's design units scaled to the
// frame; colour always comes with a letter or a word, and each drawing has one VoiceOver label.

/// The `chart.zones` colour of a zone index (E, M, T, I, R), the axis colour without one.
@MainActor
func planZoneColor(_ zoneIndex: Int?) -> Color {
    ZoneBadge.colorToken(forZoneIndex: zoneIndex).color
}

/// The size of the drawings, in points (a layout choice, not a training number).
enum PlanChartSize {
    static let stripHeight: CGFloat = 96
    static let barGap: CGFloat = 2
    static let track: CGFloat = 12
    static let tick: CGFloat = 3
    static let glyphWidth: CGFloat = 64
    static let glyphHeight: CGFloat = 20
    static let laneMinWidth: CGFloat = 8
}

// MARK: - Season strip

/// Planned (outlined) and completed (filled) distance per week on one scale, the Daniels phase bands underneath,
/// the race week flagged and this week marked.
struct SeasonStripChart: View {
    let strip: PlanStripView
    let description: String

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step2) {
            GeometryReader { geometry in
                let count = max(strip.columns.count, 1)
                let slot = geometry.size.width / CGFloat(count)
                HStack(alignment: .bottom, spacing: 0) {
                    ForEach(Array(strip.columns.enumerated()), id: \.offset) { index, column in
                        bar(column, index: index, height: geometry.size.height)
                            .frame(width: slot)
                    }
                }
            }
            .frame(height: PlanChartSize.stripHeight)
            bands
        }
        // The drawing is hidden; one clear element over it reads the whole strip as an image, so none of the
        // drawing's own text reaches VoiceOver or the audit, and the description is not judged as on-screen text.
        .accessibilityHidden(true)
        .overlay {
            Rectangle()
                .fill(.clear)
                .contentShape(Rectangle())
                .accessibilityElement()
                .accessibilityLabel(description)
                .accessibilityAddTraits(.isImage)
        }
    }

    private func bar(_ column: StripColumnView, index: Int, height: CGFloat) -> some View {
        let isToday = index == strip.todayIndex
        let isRace = index == strip.raceIndex
        return ZStack(alignment: .bottom) {
            if isToday {
                Rectangle()
                    .fill(BrandColors.accent.color.opacity(0.18))
            }
            Rectangle()
                .strokeBorder(ChartColors.fitness.color, lineWidth: 1)
                .frame(height: max(column.plannedFraction * height, 1))
            Rectangle()
                .fill(ChartColors.form.color)
                .frame(height: column.completedFraction * height)
            if isRace {
                StrideIcon.flagCheckered.image
                    .resizable()
                    .scaledToFit()
                    .frame(width: Spacing.step4, height: Spacing.step4)
                    .foregroundStyle(BrandColors.text.color)
                    .frame(maxHeight: .infinity, alignment: .top)
            }
        }
        .padding(.horizontal, PlanChartSize.barGap / 2)
        .overlay(alignment: .bottom) {
            if !column.qualityLetters.isEmpty {
                StripLetters(letters: column.qualityLetters.joined())
            }
        }
    }

    /// The phase bands as labelled spans under the bars.
    private var bands: some View {
        GeometryReader { geometry in
            let count = max(strip.columns.count, 1)
            let slot = geometry.size.width / CGFloat(count)
            ZStack(alignment: .topLeading) {
                ForEach(Array(strip.bands.enumerated()), id: \.offset) { _, band in
                    let span = CGFloat(band.to - band.from + 1) * slot
                    Text(band.phase)
                        .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
                        .foregroundStyle(BrandColors.text.color)
                        .minimumScaleFactor(0.5)
                        .lineLimit(1)
                        .accessibilityHidden(true)
                        .frame(width: max(span - PlanChartSize.barGap, 0))
                        .background(BrandColors.surfaceRaised.color, in: RoundedRectangle(cornerRadius: Radius.small))
                        .offset(x: CGFloat(band.from) * slot + PlanChartSize.barGap / 2)
                }
            }
        }
        .frame(height: Spacing.step6)
    }
}

/// A column's quality letters, drawn into a `Canvas` on the card's surface: never on the bar's fill (text on
/// surface keeps well over 4.5:1), and never an accessibility element of its own. The strip's one VoiceOver label
/// says the same.
struct StripLetters: View {
    let letters: String

    var body: some View {
        Canvas { context, size in
            // `resolve` takes a Text, so the canvas picks the Bold Text face itself.
            let font = StrideFont.body(TypeScale.xSmall, weight: .bold)
            let label = context.resolve(
                Text(letters)
                    .font(font.font(for: context.environment.legibilityWeight))
                    .foregroundStyle(BrandColors.text.color))
            let measured = label.measure(in: size)
            let width = min(measured.width, size.width)
            let box = CGRect(
                x: (size.width - width) / 2, y: size.height - measured.height, width: width, height: measured.height)
            context.fill(Path(box), with: .color(BrandColors.surface.color))
            context.draw(label, in: box)
        }
        .accessibilityHidden(true)
    }
}

// MARK: - Caps bars

/// One caps row: the zone (or "Long"), the bar of its binding session with the cap's tick, and the value in words.
struct CapsBarRow: View {
    let row: CapsRowView

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step2) {
            HStack(spacing: Spacing.step3) {
                if let letter = row.letter {
                    ZoneBadge(letter: letter, zoneIndex: row.zoneIndex)
                } else {
                    Text(PlanText.capsLong)
                        .font(StrideFont.body(TypeScale.small, weight: .bold))
                        .foregroundStyle(BrandColors.text.color)
                }
                PlanTrack(fraction: row.fraction, mark: row.capFraction, color: barColor)
            }
            Text(valueText)
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(BrandColors.textMuted.color)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(row.letter.map(PlanText.zone) ?? PlanText.capsLong): \(valueText)")
    }

    private var barColor: Color {
        row.letter == nil ? BrandColors.textMuted.color : planZoneColor(row.zoneIndex)
    }

    /// "34.8 km easy, 80% of the week", or "4.7 km of 4.7 km · near cap".
    var valueText: String {
        if row.easy {
            return PlanText.capsEasy(row.kmText, share: row.shareText ?? "")
        }
        let value = PlanText.capsValue(row.kmText, cap: row.capKmText ?? "")
        return row.status.map { "\(value) · \(PlanText.capStatus($0))" } ?? value
    }
}

/// A horizontal track filled to `fraction` (0-1), with an optional tick at `mark`.
struct PlanTrack: View {
    let fraction: Double
    var mark: Double?
    let color: Color

    var body: some View {
        GeometryReader { geometry in
            let width = geometry.size.width
            ZStack(alignment: .leading) {
                Capsule().fill(ChartColors.grid.color)
                Capsule()
                    .fill(color)
                    .frame(width: min(max(fraction, 0), 1) * width)
                if let mark {
                    Rectangle()
                        .fill(BrandColors.text.color)
                        .frame(width: PlanChartSize.tick)
                        .offset(x: min(max(mark, 0), 1) * width - PlanChartSize.tick / 2)
                }
            }
        }
        .frame(height: PlanChartSize.track)
        .accessibilityHidden(true)
    }
}

// MARK: - Pace ladder

/// One lane of the pace ladder: its span on the shared slow-to-fast axis and its paces per unit and per 400 m.
struct PaceLadderLane: View {
    let lane: LadderLaneView
    let ladder: PlanLadderView

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step2) {
            HStack(spacing: Spacing.step3) {
                ZoneBadge(letter: lane.letter, zoneIndex: lane.zoneIndex)
                GeometryReader { geometry in
                    let width = geometry.size.width
                    let start = lane.from * width
                    let span = max((lane.to - lane.from) * width, PlanChartSize.laneMinWidth)
                    ZStack(alignment: .leading) {
                        Capsule().fill(ChartColors.grid.color)
                        Capsule()
                            .fill(planZoneColor(lane.zoneIndex))
                            .frame(width: span)
                            .offset(x: min(start, width - span))
                    }
                }
                .frame(height: PlanChartSize.track)
                .accessibilityHidden(true)
            }
            Text(valueText)
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(BrandColors.text.color)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(PlanText.zone(lane.letter)): \(valueText)")
    }

    var valueText: String {
        PlanText.ladderValue(lane.label, unit: ladder.unit, per400: lane.per400Label, per400Unit: ladder.per400Unit)
    }
}

// MARK: - Workout glyph

/// A session's shape from the engine's glyph: one bar per segment, bottom-aligned, in its zone colour. Decorative:
/// the steps text says the same.
struct WorkoutGlyphView: View {
    let glyph: WorkoutGlyph

    var body: some View {
        let scaleX = PlanChartSize.glyphWidth / max(glyph.width, 1)
        let scaleY = PlanChartSize.glyphHeight / max(glyph.height, 1)
        ZStack(alignment: .topLeading) {
            ForEach(Array(glyph.segments.enumerated()), id: \.offset) { _, segment in
                if segment.level > 0 {
                    Rectangle()
                        .fill(segmentColor(segment))
                        .frame(width: segment.w * scaleX, height: segment.h * scaleY)
                        .offset(x: segment.x * scaleX, y: segment.y * scaleY)
                }
            }
        }
        .frame(width: PlanChartSize.glyphWidth, height: PlanChartSize.glyphHeight, alignment: .topLeading)
        .accessibilityHidden(true)
    }

    private func segmentColor(_ segment: GlyphSegment) -> Color {
        guard let zoneIndex = segment.zoneIndex else { return ChartColors.axis.color.opacity(0.45) }
        return planZoneColor(zoneIndex)
    }
}
