import Foundation
internal import StrideEngineKt

// The redesigned Progress hub and metric pages (#1244): core:shared `progressHub` and `progressPage`, whose lines,
// normal ranges and hero days Android's Progress draws too. `checkIn` is the text the app keeps and never reads
// (`checkInState(_:today:)`): while it stops training no pace and no race time comes back, and on a day it rests no
// page says what to do. contracts/science-golden's progress-screen.json pins them for the demo season.

/// A tile's small line, over the runner's normal range when there is one.
public struct MetricLine: Codable, Sendable, Equatable {
    public let id: MetricId
    /// Oldest first; nil on a day without a value. Empty while the metric is not shown.
    public let values: [Double?]
    public let normalLow: Double?
    public let normalHigh: Double?
}

/// One day of the hub's hero: its numbers, and the 7-day averages the lines are drawn from.
public struct SeasonPoint: Codable, Sendable, Equatable {
    public let date: String
    public let fitness: Double
    public let fatigue: Double
    public let form: Double
    public let fitnessTrend: Double
    public let fatigueTrend: Double
}

/// The Progress hub.
public struct ProgressHub: Codable, Sendable, Equatable {
    public let asOf: String
    /// A check-in stops training: ``MetricTile/stopped`` tiles say so in place of a pace or a race time.
    public let stopped: Bool
    /// A check-in rests today or stops training: nothing says what to do with the numbers.
    public let resting: Bool
    /// Every tile, in catalogue order.
    public let tiles: [MetricTile]
    /// Each tile's line, in the same order.
    public let lines: [MetricLine]
    /// About three months, oldest first; empty without load.
    public let season: [SeasonPoint]
}

/// A shaded lane of a metric's chart.
public struct MetricChartBand: Codable, Sendable, Equatable {
    /// `normal`, or for form one of its status keys.
    public let key: String
    public let low: Double
    public let high: Double
    /// The edges as text; nil for form, whose lanes are cut to the axis.
    public let lowText: String?
    public let highText: String?
}

/// A dashed value across a metric's chart.
public struct MetricChartLimit: Codable, Sendable, Equatable {
    /// `spike`, `baseline` or `target`.
    public let key: String
    public let value: Double
    public let text: String
}

/// A metric page's chart, beside the page's own series.
public struct MetricChart: Codable, Sendable, Equatable {
    /// The 7-day trend, one value a day of the series; nil for a metric that is not noisy, which draws its series.
    public let trend: [Double?]?
    /// The last day of the series with a value: the headline's.
    public let latest: Int
    /// Bars instead of a line.
    public let bars: Bool
    /// Smaller is better and drawn higher.
    public let inverted: Bool
    public let zeroLine: Bool
    public let bands: [MetricChartBand]
    public let limits: [MetricChartLimit]
    public let ticks: [ChartTick]
}

/// One metric's page.
public struct MetricPage: Codable, Sendable, Equatable {
    public let detail: MetricDetail
    /// "What it means"; nil without one, and on a day a check-in rests.
    public let explanation: String?
    /// "How Stride works it out".
    public let method: String
    /// Nil when there is nothing to draw.
    public let chart: MetricChart?
}

/// The load of seven days.
public struct WeekLoad: Codable, Sendable, Equatable {
    public let from: String
    public let to: String
    public let total: Double
    public let running: Double
    public let other: Double
}

extension MetricTile {
    /// There is a value, but not while training is stopped (core:shared `MetricTile.stopped`): say that instead.
    public var stopped: Bool {
        value == nil && emptyReason == nil
    }
}

extension MetricTilesSession {
    /// The hub under `checkIn`.
    public func hub(checkIn: String?) throws -> ProgressHub {
        let json = try Bridge.call { try ProgressBridge.shared.hub(session: ref.value, checkIn: checkIn) }
        return try MetricsJSON.decode(ProgressHub.self, json, "progress hub")
    }

    /// `id`'s page over `range` under `checkIn`, its axis in `units`.
    public func page(_ id: MetricId, range: MetricRange, checkIn: String?, units: Units) throws -> MetricPage {
        let json = try Bridge.call {
            try ProgressBridge.shared.page(
                session: ref.value, id: id.rawValue, range: range.rawValue, checkIn: checkIn,
                imperial: units == .imperial)
        }
        return try MetricsJSON.decode(MetricPage.self, json, "metric page")
    }
}

extension FitnessSession {
    /// ``screen(range:imperial:)`` for a metric page's cards; without a pace, a race time or a goal while `stopped`.
    public func cards(range: String?, stopped: Bool, units: Units) throws -> FitnessScreenModel {
        let json = try Bridge.call {
            try ProgressBridge.shared.cards(
                session: ref.value, range: range, stopped: stopped, imperial: units == .imperial)
        }
        return try MetricsJSON.decode(FitnessScreenModel.self, json, "metric cards")
    }
}

extension StrideEngine {
    /// What stands in place of a pace or a race time while training is stopped.
    public var trainingPaused: String {
        ProgressBridge.shared.paused()
    }

    /// The word for a status key of `id`, e.g. for a lane of form's chart; nil for a key it does not have.
    public func statusWord(_ id: MetricId, key: String) -> String? {
        MetricsBridge.shared.statusWord(id: id.rawValue, statusKey: key)
    }

    /// `value` with its sign: "+0.9", "−9.3"; zero has none.
    public func signed(_ value: Double, decimals: Int) -> String {
        (try? Bridge.call { try ProgressBridge.shared.signed(value: value, decimals: Int32(decimals)) }) ?? "–"
    }

    /// The 7-day trend of a daily series, oldest first; nil where the week before holds too few values.
    public func metricTrend(_ series: [MetricSeriesPoint]) throws -> [MetricSeriesPoint] {
        let input = try Bridge.json(series)
        let json = try Bridge.call { try ProgressBridge.shared.trend(seriesJson: input) }
        return try MetricsJSON.decode([MetricSeriesPoint].self, json, "metric trend")
    }

    /// Up to `weeks` seven-day loads ending on `asOf`, oldest first. `rowsJson` is the engine's `SportLoad` array.
    public func weeklyLoadSplit(rowsJson: String, asOf: String, weeks: Int) throws -> [WeekLoad] {
        let json = try Bridge.call {
            try ProgressBridge.shared.weeklyLoadSplit(rowsJson: rowsJson, asOf: asOf, weeks: Int32(weeks))
        }
        return try MetricsJSON.decode([WeekLoad].self, json, "weekly load")
    }
}
