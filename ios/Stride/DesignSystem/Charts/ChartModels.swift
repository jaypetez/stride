import SwiftUI

/// One line of a `LineChart`.
struct LineSeries: Sendable {
    let name: String
    /// One value per sample; nil, or a value that is not a number, is a gap. All series of a chart have the same
    /// samples.
    let values: [Double?]
    let color: ColorToken
    /// The latest value as text, written after the name.
    var latest: String?
    /// A thin, pale line without a name of its own, e.g. the raw samples behind a trend.
    var isFaint = false
    /// Reads a faint line's values too, after its name: the day itself, beside its trend.
    var isFaintRead = false
    /// The finished text of sample `index`. Only asked for samples that have a value.
    let text: @Sendable (Int) -> String

    /// Whether VoiceOver and the picked moment say this line's values.
    var isRead: Bool { !isFaint || isFaintRead }

    /// The text of sample `index`, nil in a gap.
    func words(at index: Int) -> String? {
        guard values.indices.contains(index), values[index]?.isFinite == true else { return nil }
        return text(index)
    }
}

/// A finished label on the upright axis, with a hairline across the plot. The engine picks the round values.
struct ValueLabel: Hashable, Sendable {
    let value: Double
    let text: String
}

/// A finished label under the plot, e.g. a date under its sample.
struct SampleLabel: Hashable, Sendable {
    let index: Int
    let text: String
}

/// A shaded lane from `low` to `high` with a name: "Fresh", "Usual range". An open end is `.infinity`.
struct ValueBand: Hashable, Sendable {
    let name: String
    let low: Double
    let high: Double
    let color: ColorToken
    /// The band's edges as text, e.g. "5 to 20", for the key and for VoiceOver.
    var rangeText: String?

    var words: String { [name, rangeText].compactMap { $0 }.joined(separator: " ") }
}

/// A dashed line across the plot, named in the key: a goal, a baseline, a limit.
struct ValueLine: Hashable, Sendable {
    let name: String
    let value: Double
    let color: ColorToken
    /// The value as text.
    var valueText: String?

    var words: String { [name, valueText].compactMap { $0 }.joined(separator: " ") }
}

/// A sample of the first series set off with a triangle, named in the key: "Spike", "Race".
struct SampleMark: Hashable, Sendable {
    let index: Int
    let name: String
    let color: ColorToken
}

/// A series as the plot draws it: its samples as places from the top (0) to the bottom (1).
struct PlotLine: Equatable, Sendable {
    let color: ColorToken
    let dash: [CGFloat]
    let isFaint: Bool
    let places: [CGFloat?]

    var latest: Int? { places.lastIndex { $0 != nil } }
}

/// A chart's still picture: all places worked out, so that moving the scrubber redraws none of it.
struct PlotModel: Equatable, Sendable {
    struct Band: Equatable, Sendable {
        let color: ColorToken
        let top: CGFloat
        let bottom: CGFloat
        /// Nil when the name stands in the key instead.
        let name: String?
        let corner: UnitPoint
    }

    struct Rule: Equatable, Sendable {
        let color: ColorToken
        let place: CGFloat
    }

    struct Mark: Equatable, Sendable {
        let color: ColorToken
        let index: Int
        let place: CGFloat
    }

    let count: Int
    let lines: [PlotLine]
    let bands: [Band]
    let grid: [CGFloat]
    let zero: CGFloat?
    let rules: [Rule]
    let marks: [Mark]
    /// Bars from the lower edge instead of lines.
    var hasBars = false

    var isEmpty: Bool { lines.allSatisfy { $0.latest == nil } }
    /// The last sample with a value, which is read before anything is picked.
    var latest: Int { lines.compactMap(\.latest).max() ?? 0 }

    /// How far along the plot sample `index` is, 0 to 1.
    func along(_ index: Int) -> CGFloat {
        SamplePlaces.along(index, of: count, inSlots: hasBars)
    }

    /// The strokes that tell the lines apart without their colours: whole, dashed, dotted, dash and dot. More than four
    /// strong lines are too many for one chart: the fifth looks like the first.
    static let dashes: [[CGFloat]] = [[], [8, 6], [0.1, 6], [8, 6, 0.1, 6]]

    /// The dash of each of `series`; the faint ones are whole and do not count.
    static func dashes(for series: [LineSeries]) -> [[CGFloat]] {
        var strong = 0
        return series.map { line in
            guard !line.isFaint else { return [] }
            strong += 1
            return dashes[(strong - 1) % dashes.count]
        }
    }
}
