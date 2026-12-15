import Foundation
import StrideEngine
import SwiftUI

/// Where the Runs screens read from (IOS-042): the open database and the user's settings. Previews and tests pass
/// their own; the app reads ``AppServices`` and `UserDefaults`.
struct RunsContext: Sendable {
    var store: @Sendable () -> StrideStore?
    var units: @Sendable () -> Units
    var trimMetres: @Sendable () -> Int
    /// The phone's zone: an activity recorded without one is shown in it.
    var zone: TimeZone
    var locale: Locale = .autoupdatingCurrent

    static let live = RunsContext(
        store: { AppServices.holder?.current },
        units: { UnitsSetting().units },
        trimMetres: { RouteTrimSetting().metres },
        zone: AppServices.clock.zone)
}

extension EnvironmentValues {
    @Entry var runsContext: RunsContext = .live
}

/// A screen's data: loading, loaded, or not readable (Android's `ErrorState` with "Try again", AUD-032).
enum RunsLoad<Model: Sendable & Equatable>: Sendable, Equatable {
    case loading
    case loaded(Model)
    case failed
}

// MARK: - Runs list

/// The runs list (Android `ActivitiesUiState`): every activity, newest month first.
struct RunsListModel: Sendable, Equatable {
    var months: [RunsMonthSection]
}

/// One month of runs, under its "November 2026" header.
struct RunsMonthSection: Sendable, Equatable, Identifiable {
    /// `yyyy-MM`.
    let id: String
    let title: String
    let rows: [RunRowModel]
}

/// One row of the runs list. Every value is text the engine formatted.
struct RunRowModel: Sendable, Equatable, Identifiable {
    let id: Int64
    let name: String
    /// "Sun 1 Nov · 07:05", in the activity's own zone.
    let when: String
    /// Distance, time, pace (runs only) and load (when computed), in that order.
    let metrics: [String]
    /// A race after the user's verdicts (RACE-016): the row shows the medal.
    let isRace: Bool
    /// The route thumbnail (MAP-022), drawn offline in a ``RunThumbnailBox/size`` box; nil without a route.
    var thumbnail: RouteDrawing?
}

// MARK: - Activity detail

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
