import StrideEngine
import SwiftUI

// The "Lanes and splits" drawings (IOS-046, Android `PlanLanes.kt`): the bars of the limits, the pace ladder
// and the workout glyph. Every length is an engine fraction (0-1) or a glyph's design units scaled to the
// frame; colour always comes with a letter or a word, and each drawing has one VoiceOver label.

/// The `chart.zones` colour of a zone index (E, M, T, I, R), the axis colour without one.
@MainActor
func planZoneColor(_ zoneIndex: Int?) -> Color {
    ZoneBadge.colorToken(forZoneIndex: zoneIndex).color
}

/// The size of the drawings, in points (a layout choice, not a training number).
enum PlanChartSize {
    static let track: CGFloat = 12
    static let tick: CGFloat = 3
    static let glyphWidth: CGFloat = 64
    static let glyphHeight: CGFloat = 20
    static let laneMinWidth: CGFloat = 8
}

// MARK: - Track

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
