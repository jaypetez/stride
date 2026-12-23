import Foundation
import StrideEngine

/// The activity detail's wording around the engine's numbers, the same as Android's `ActivityDetailScreen` strings
/// (`feature/activities/src/main/res/values/strings.xml`). Every value is engine text; nothing here is maths.
enum RunsText {
    static let bpm = "bpm"
    static let spm = "spm"

    /// The headline stats: distance, time, pace, then average HR, elevation and cadence when recorded.
    static func tiles(_ activity: ActivityRecord, units: Units, engine: StrideEngine) -> [RunTile] {
        var tiles = [
            RunTile(
                label: "Distance", value: engine.distance(activity.distanceM, units: units),
                unit: engine.distanceUnit(units), icon: .path),
            RunTile(
                label: "Time", value: engine.duration(activity.movingTimeSec ?? activity.durationSec), unit: nil,
                icon: .timer),
            RunTile(
                label: "Pace", value: engine.pace(speedMps: activity.avgSpeedMps, units: units),
                unit: engine.paceUnit(units), icon: .sneakerMove),
        ]
        if let avgHr = activity.avgHr {
            let value = engine.number(avgHr, decimals: 0)
            tiles.append(RunTile(label: "Avg HR", value: value, unit: bpm, icon: .heartbeat))
        }
        if let gain = activity.elevationGainM {
            let value = engine.elevation(gain, units: units)
            tiles.append(RunTile(label: "Elevation", value: value, unit: nil, icon: .mountains))
        }
        if let cadence = activity.avgCadenceSpm {
            let value = engine.number(cadence, decimals: 0)
            tiles.append(RunTile(label: "Cadence", value: value, unit: spm, icon: .sneaker))
        }
        return tiles
    }

    /// The training-load card; the stored method is "rtss", "trimp" or (anything else) a duration estimate.
    static func load(_ metrics: ActivityMetricsRecord, engine: StrideEngine) -> RunLoadModel {
        let value = engine.number(metrics.load, decimals: 0)
        let intensity = metrics.intensityFactor.map { engine.number($0, decimals: 2) }
        switch metrics.loadMethod {
        case "rtss":
            return RunLoadModel(
                value: value, method: "rTSS (pace)", methodShort: "rTSS",
                explanation: "Pace-based: grade-adjusted pace relative to your threshold, weighted by duration. "
                    + "100 ≈ one hour at threshold.",
                intensity: intensity)
        case "trimp":
            return RunLoadModel(
                value: value, method: "TRIMP (heart rate)", methodShort: "TRIMP",
                explanation: "Heart-rate based (Banister TRIMP): no reliable pace, so load comes from heart-rate "
                    + "reserve and duration.",
                intensity: intensity)
        default:
            return RunLoadModel(
                value: value, method: "Duration estimate", methodShort: "Duration estimate",
                explanation: "Estimated from duration only: no usable pace or heart rate for this activity.",
                intensity: intensity)
        }
    }

    /// Heart rate over time, or nil without heart rate.
    static func heartRate(_ charts: RunCharts, units: Units, engine: StrideEngine) -> RunChartSeries? {
        guard let values = charts.heartRate, let range = charts.heartRateRange else { return nil }
        let low = engine.number(range.min, decimals: 0)
        let high = engine.number(range.max, decimals: 0)
        return RunChartSeries(
            kind: .heartRate, title: "Heart rate", subtitle: "bpm over time",
            summary: "Heart rate over time, from \(low) to \(high) \(bpm)", points: points(values),
            timeSec: charts.timeSec, ticks: charts.ticks, range: range, units: units)
    }

    /// Pace over time (faster is higher), or nil without speed.
    static func pace(_ charts: RunCharts, units: Units, engine: StrideEngine) -> RunChartSeries? {
        guard let values = charts.paceSecPerKm, let range = charts.paceRange else { return nil }
        let fastest = engine.pace(secPerKm: range.min, units: units)
        let slowest = engine.pace(secPerKm: range.max, units: units)
        return RunChartSeries(
            kind: .pace, title: "Pace", subtitle: "\(engine.distanceUnit(units)) pace over time · faster is higher",
            summary: "Pace over time, from \(fastest) to \(slowest) \(engine.paceUnit(units))",
            points: points(values), timeSec: charts.timeSec, ticks: charts.ticks, range: range, units: units)
    }

    /// The drawn points, gaps (NaN) left out.
    private static func points(_ values: [Double]) -> [RunChartPoint] {
        values.enumerated().filter { $0.element.isFinite }.map { RunChartPoint(index: $0.offset, value: $0.element) }
    }

    /// Time in heart-rate zones, or nil without heart rate.
    static func zones(_ storedZoneSeconds: String?, engine: StrideEngine) -> RunZonesModel? {
        let bars = engine.zoneBars(storedZoneSeconds: storedZoneSeconds)
        guard !bars.isEmpty else { return nil }
        let rows = bars.map { bar in
            RunZoneRow(
                zone: bar.zone, label: "Z\(bar.zone)", fraction: bar.fraction,
                valueText: "\(engine.percent(bar.share)) · \(engine.durationShort(bar.seconds))")
        }
        let parts = bars.map { "zone \($0.zone) \(engine.percent($0.share))" }
        return RunZonesModel(rows: rows, summary: "Time in heart-rate zones: " + parts.joined(separator: ", "))
    }

    /// The watch's laps, or nil without laps.
    static func splits(_ laps: [LapRecord], units: Units, engine: StrideEngine) -> RunSplitsModel? {
        guard !laps.isEmpty else { return nil }
        let missing = engine.missingValue
        let rows = laps.map { lap in
            RunSplitRow(
                number: String(lap.lapIndex + 1),
                distance: engine.distance(lap.distanceM, units: units),
                pace: engine.pace(speedMps: lap.avgSpeedMps, units: units),
                heartRate: lap.avgHr.map { engine.number($0, decimals: 0) } ?? missing,
                elevation: lap.elevationGainM.map { "+" + engine.elevation($0, units: units) } ?? missing)
        }
        return RunSplitsModel(distanceUnit: engine.distanceUnit(units), rows: rows)
    }

    /// Efficiency factor and aerobic decoupling, when computed.
    static func efficiency(_ metrics: ActivityMetricsRecord, engine: StrideEngine) -> [RunExplained] {
        var rows: [RunExplained] = []
        if let factor = metrics.efficiencyFactor {
            rows.append(
                RunExplained(
                    label: "Efficiency factor", value: engine.number(factor, decimals: 2),
                    text: "Grade-adjusted speed (m/min) per heartbeat. A rising EF at the same effort means your "
                        + "aerobic fitness is improving."))
        }
        if let decoupling = metrics.decouplingPct {
            rows.append(
                RunExplained(
                    label: "Aerobic decoupling", value: "\(engine.number(decoupling, decimals: 1)) %",
                    text: "How far pace and heart rate drifted apart from the first half to the second. Under 5 % "
                        + "is good; over 10 % suggests building more base before adding intensity."))
        }
        return rows
    }

    /// The source line under the detail (Garmin brand guidelines): Garmin data is attributed, an imported file
    /// (IOS-034) and Apple Health (IOS-090) say so, demo data says it is synthetic.
    static func attribution(source: String) -> String {
        switch source {
        case "GARMIN":
            "Data from Garmin Connect"
        case StrideStore.importSource:
            "Imported from a FIT file"
        case StrideStore.healthSource:
            "Read from Apple Health"
        default:
            "Synthetic demo data — not from Garmin"
        }
    }

    /// What VoiceOver reads for the route card (MAP-021): the run's distance (the engine's text) and where the start
    /// and finish markers are.
    static func routeSummary(_ distance: String) -> String {
        "Route map of this \(distance) run, with the start marked in green and the finish in amber"
    }

    // MARK: - Full-screen route map (MAP-022, Android's `route_map_*` strings)

    /// What VoiceOver reads for the full-screen map; `markers` is the engine's marker count.
    static func fullMapSummary(markers: Int) -> String {
        switch markers {
        case 0: "Full-screen route map of this run, with start and finish marked"
        case 1: "Full-screen route map of this run, with start, finish and 1 distance marker"
        default: "Full-screen route map of this run, with start, finish and \(markers) distance markers"
        }
    }

    /// What the markers mark.
    static func markersKey(_ units: Units) -> String {
        units == .imperial ? "Markers every mile" : "Markers every kilometre"
    }

    /// A pace band's legend label, by the engine's band id.
    static func bandLabel(_ band: String) -> String {
        switch band {
        case "slow": "Slower than easy"
        case "E": "E · Easy"
        case "M": "M · Marathon"
        case "T": "T · Threshold"
        case "I": "I · Interval"
        case "R": "R · Repetition"
        default: band
        }
    }

    /// What VoiceOver reads for the legend: "Pace bands: E · Easy, T · Threshold".
    static func legendSummary(_ bands: [String]) -> String {
        "Pace bands: " + bands.map(bandLabel).joined(separator: ", ")
    }
}
