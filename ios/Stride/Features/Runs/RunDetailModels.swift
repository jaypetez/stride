import Foundation
import StrideEngine

// The run page's models (IOS-042); the runs list's are in RunsModels.swift.

/// One activity (Android `ActivityDetailScreen`): stats, route, load, charts, HR zones, splits, efficiency.
struct RunDetailModel: Sendable, Equatable {
    let id: Int64
    let name: String
    /// "Sun 1 Nov · 07:05 · Run".
    let subtitle: String
    let tiles: [RunTile]
    /// The stored route line, when the privacy trim leaves something to draw; nil hides the route card.
    let route: RouteModel?
    let load: RunLoadModel?
    let heartRate: RunChartSeries?
    let pace: RunChartSeries?
    let zones: RunZonesModel?
    let splits: RunSplitsModel?
    let efficiency: [RunExplained]
    /// "GARMIN" or "DEMO": which attribution the screen shows.
    let source: String
}

/// A headline stat: its label, the engine's value text and unit, and its icon.
struct RunTile: Sendable, Equatable, Identifiable {
    let label: String
    let value: String
    let unit: String?
    let icon: StrideIcon

    var id: String { label }
}

/// The route card's data: the stored line and the trim it is drawn with offline, the engine's trimmed line and
/// bounds for the MapKit map (MAP-021), and what VoiceOver reads for the card.
struct RouteModel: Sendable, Equatable {
    let polyline: String
    let trimMetres: Int
    let map: RouteMapGeometry
    /// "Route map of this 10.23 km run, with the start marked in green and the finish in amber".
    let summary: String
    /// What the full-screen map draws (MAP-022): the same trimmed line with its markers and pace stretches.
    let layers: RouteLayers
    /// The markers' unit, for the map's key.
    let units: Units
}

/// The training-load card.
struct RunLoadModel: Sendable, Equatable {
    let value: String
    /// "rTSS (pace)", "TRIMP (heart rate)" or "Duration estimate".
    let method: String
    /// "rTSS", "TRIMP" or "Duration estimate".
    let methodShort: String
    let explanation: String
    /// The intensity factor, when there is one.
    let intensity: String?
}

/// A line chart over time: HR or pace, downsampled by the engine. `points` skips the gaps.
struct RunChartSeries: Sendable, Equatable {
    enum Kind: Sendable, Equatable {
        case heartRate
        case pace
    }

    let kind: Kind
    let title: String
    let subtitle: String
    /// What VoiceOver reads for the chart: its title and range.
    let summary: String
    let points: [RunChartPoint]
    /// Elapsed seconds at each drawn point (the x axis's value descriptions).
    let timeSec: [Double]
    let ticks: [TimeTick]
    /// The smallest and largest value, for the audio graph's y axis.
    let range: ChartRange
    let units: Units
}

/// One drawn chart point: its index on the time axis and its value.
struct RunChartPoint: Sendable, Equatable, Identifiable {
    let index: Int
    let value: Double

    var id: Int { index }
}

/// The time-in-zone card.
struct RunZonesModel: Sendable, Equatable {
    let rows: [RunZoneRow]
    /// What VoiceOver reads for the bars.
    let summary: String
}

/// One zone bar: "Z2", its length against the widest bar (0...1), "42% · 12m".
struct RunZoneRow: Sendable, Equatable, Identifiable {
    let zone: Int
    let label: String
    let fraction: Double
    let valueText: String

    var id: Int { zone }
}

/// The splits card: per lap from the watch.
struct RunSplitsModel: Sendable, Equatable {
    /// "km" or "mi": the distance column's heading.
    let distanceUnit: String
    let rows: [RunSplitRow]
}

/// One lap: number, distance, pace, HR and elevation gain, as text ("–" when missing).
struct RunSplitRow: Sendable, Equatable, Identifiable {
    let number: String
    let distance: String
    let pace: String
    let heartRate: String
    let elevation: String

    var id: String { number }
}

/// A labelled value with its explanation (the efficiency card).
struct RunExplained: Sendable, Equatable, Identifiable {
    let label: String
    let value: String
    let text: String

    var id: String { label }
}
