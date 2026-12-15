internal import StrideEngineKt

// The Runs screens (IOS-042): display text for every number, the runs list's months and race medals, and what the
// activity detail draws (charts, HR-zone bars, the offline route). The Kotlin side is core:shared's `RunsFormat` and
// `RunsView`, which Android's `RunsParityTest` holds to the Android Runs screens on the whole demo season.

/// An activity's start, for grouping the runs list by month.
public struct RunStart: Codable, Sendable, Equatable {
    public let id: Int64
    public let startEpochSec: Int64
    /// An IANA zone or offset; nil: the phone's zone.
    public let timeZone: String?

    public init(id: Int64, startEpochSec: Int64, timeZone: String?) {
        self.id = id
        self.startEpochSec = startEpochSec
        self.timeZone = timeZone
    }
}

/// One month of the runs list: newest month first, activities newest first within it.
public struct RunsMonth: Sendable, Equatable, Identifiable {
    public let year: Int
    /// 1 (January) to 12.
    public let month: Int
    public let activityIds: [Int64]
    /// `yyyy-MM`.
    public let key: String

    public var id: String { key }
}

/// A scorer verdict for one activity (`race_result.is_race`).
public struct RaceFlag: Codable, Sendable, Equatable {
    public let activityId: Int64
    public let isRace: Bool

    public init(activityId: Int64, isRace: Bool) {
        self.activityId = activityId
        self.isRace = isRace
    }
}

/// The user's race verdict for one activity (`race_override.verdict`: "confirmed" or "rejected").
public struct RaceVerdict: Codable, Sendable, Equatable {
    public let activityId: Int64
    public let verdict: String

    public init(activityId: Int64, verdict: String) {
        self.activityId = activityId
        self.verdict = verdict
    }
}

/// The smallest and largest finite value of a chart series.
public struct ChartRange: Sendable, Equatable {
    public let min: Double
    public let max: Double
}

/// A labelled point on a chart's time axis: the drawn point's index and its elapsed time as text.
public struct TimeTick: Sendable, Equatable {
    public let index: Int
    public let label: String
}

/// An activity's HR and pace over time, downsampled to at most 240 points; NaN is a gap.
public struct RunCharts: Sendable, Equatable {
    /// Elapsed seconds at the start of each drawn point.
    public let timeSec: [Double]
    public let heartRate: [Double]?
    /// Seconds per km.
    public let paceSecPerKm: [Double]?
    /// Where to label the time axis.
    public let ticks: [TimeTick]
    public let heartRateRange: ChartRange?
    public let paceRange: ChartRange?

    /// Equal when every field matches; a gap (NaN) equals a gap.
    public static func == (lhs: Self, rhs: Self) -> Bool {
        same(lhs.timeSec, rhs.timeSec) && same(lhs.heartRate, rhs.heartRate)
            && same(lhs.paceSecPerKm, rhs.paceSecPerKm) && lhs.ticks == rhs.ticks
            && lhs.heartRateRange == rhs.heartRateRange && lhs.paceRange == rhs.paceRange
    }

    private static func same(_ lhs: [Double]?, _ rhs: [Double]?) -> Bool {
        guard let lhs, let rhs else { return lhs == nil && rhs == nil }
        return lhs.count == rhs.count && zip(lhs, rhs).allSatisfy { $0 == $1 || ($0.isNaN && $1.isNaN) }
    }
}

/// One heart-rate zone bar.
public struct ZoneBar: Sendable, Equatable {
    /// 1 to 5.
    public let zone: Int
    /// The zone's share of all zone time, 0...1.
    public let share: Double
    /// The bar's length against the widest bar, 0...1.
    public let fraction: Double
    public let seconds: Double
}

/// The offline route drawing in a box: the points in view coordinates, start first.
public struct RouteDrawing: Sendable, Equatable {
    public let xs: [Double]
    public let ys: [Double]
}

/// The tiled route map's line (MAP-021, Android's `RouteTileMap`): the stored route with the privacy trim applied, in
/// decimal degrees, start first, with the bounds the camera fits. The app hands these to MapKit unchanged.
public struct RouteMapGeometry: Sendable, Equatable {
    public let points: [RoutePoint]
    public let south: Double
    public let west: Double
    public let north: Double
    public let east: Double

    public init(points: [RoutePoint], south: Double, west: Double, north: Double, east: Double) {
        self.points = points
        self.south = south
        self.west = west
        self.north = north
        self.east = east
    }

    /// Where the drawn line starts (after the trim).
    public var start: RoutePoint? { points.first }
    /// Where the drawn line finishes (after the trim).
    public var finish: RoutePoint? { points.last }
}

/// A pace-coloured stretch of the full-screen map (MAP-022): its band's id ("slow", "E", "M", "T", "I", "R") and its
/// points in decimal degrees.
public struct RoutePaceLine: Sendable, Equatable {
    public let band: String
    public let points: [RoutePoint]
}

/// A whole km (or mile) marker of the full-screen map (MAP-022): its label ("1", "2"...) and where it sits.
public struct RouteMarker: Sendable, Equatable {
    public let label: String
    public let point: RoutePoint
}

/// What the full-screen route map draws (MAP-022, Android's `RouteMapLayers`): the trimmed line with its bounds, its
/// pace-band stretches, its markers and the bands the legend lists (slow to fast). All from the engine.
public struct RouteLayers: Sendable, Equatable {
    public let geometry: RouteMapGeometry
    /// Empty without timing, distance or a VDOT.
    public let segments: [RoutePaceLine]
    /// Empty without timing and distance.
    public let markers: [RouteMarker]
    public let bands: [String]

    let ref: KotlinRef<StrideEngineKt.EngineRouteLayers>

    /// Equal when every drawn value matches.
    public static func == (lhs: Self, rhs: Self) -> Bool {
        lhs.geometry == rhs.geometry && lhs.segments == rhs.segments && lhs.markers == rhs.markers
            && lhs.bands == rhs.bands
    }
}

/// One pace stretch in view coordinates: its band's id and its drawing.
public struct RoutePaceDrawing: Sendable, Equatable {
    public let band: String
    public let drawing: RouteDrawing
}

/// The full-screen map's offline drawing in a box (MAP-022): the line, each pace stretch and the markers' centres
/// (in ``RouteLayers/markers`` order), all in the line's frame.
public struct RouteLayersDrawing: Sendable, Equatable {
    public let line: RouteDrawing
    public let segments: [RoutePaceDrawing]
    public let markers: RouteDrawing?
}

extension Bridge {
    static var runs: RunsBridge { RunsBridge.shared }

    static func kotlinArray(_ values: [Double]) -> KotlinDoubleArray {
        let array = KotlinDoubleArray(size: Int32(values.count))
        for (index, value) in values.enumerated() {
            array.set(index: Int32(index), value: value)
        }
        return array
    }
}

// MARK: - Display text

extension StrideEngine {
    /// 10234 m -> "10.23" (km) or "6.36" (mi).
    public func distance(_ metres: Double, units: Units, decimals: Int = 2) -> String {
        text { try Bridge.runs.distance(metres: metres, imperial: units == .imperial, decimals: Int32(decimals)) }
    }

    /// "km" or "mi".
    public func distanceUnit(_ units: Units) -> String {
        Bridge.runs.distanceUnit(imperial: units == .imperial)
    }

    /// "10.23 km".
    public func distanceWithUnit(_ metres: Double, units: Units, decimals: Int = 2) -> String {
        text {
            try Bridge.runs.distanceWithUnit(metres: metres, imperial: units == .imperial, decimals: Int32(decimals))
        }
    }

    /// "123 m" or "404 ft".
    public func elevation(_ metres: Double, units: Units) -> String {
        text { try Bridge.runs.elevation(metres: metres, imperial: units == .imperial) }
    }

    /// Seconds -> "1:02:03" or "54:12".
    public func duration(_ seconds: Double) -> String {
        text { try Bridge.runs.duration(seconds: seconds) }
    }

    /// Seconds -> "5h 20m" or "42m".
    public func durationShort(_ seconds: Double) -> String {
        text { try Bridge.runs.durationShort(seconds: seconds) }
    }

    /// "/km" or "/mi".
    public func paceUnit(_ units: Units) -> String {
        Bridge.runs.paceUnit(imperial: units == .imperial)
    }

    /// A speed (m/s) as a pace, "5:19" per km or mile; "–" when not moving.
    public func pace(speedMps: Double?, units: Units) -> String {
        text { try Bridge.runs.pace(speedMps: speedMps.map { KotlinDouble(value: $0) }, imperial: units == .imperial) }
    }

    /// "5:19 /km".
    public func paceWithUnit(speedMps: Double?, units: Units) -> String {
        text {
            let speedMps = speedMps.map { KotlinDouble(value: $0) }
            return try Bridge.runs.paceWithUnit(speedMps: speedMps, imperial: units == .imperial)
        }
    }

    /// A pace given in seconds per km, per km or mile.
    public func pace(secPerKm: Double?, units: Units) -> String {
        text {
            let secPerKm = secPerKm.map { KotlinDouble(value: $0) }
            return try Bridge.runs.paceFromSecPerKm(secPerKm: secPerKm, imperial: units == .imperial)
        }
    }

    /// A value with `decimals` digits after the point, as Android prints it.
    public func number(_ value: Double, decimals: Int = 1) -> String {
        text { try Bridge.runs.number(value: value, decimals: Int32(decimals)) }
    }

    /// A 0...1 share as "42%".
    public func percent(_ fraction: Double, decimals: Int = 0) -> String {
        text { try Bridge.runs.percent(fraction: fraction, decimals: Int32(decimals)) }
    }

    /// The text of a missing value ("–").
    public var missingValue: String { Bridge.runs.missing() }

    /// A formatter call's text; the formatters only refuse a nonsensical digit count, which reads as missing.
    private func text(_ body: () throws -> String) -> String {
        (try? Bridge.call(body)) ?? missingValue
    }
}

// MARK: - Runs list and activity detail

extension StrideEngine {
    /// Whether a sport ("RUN", "CYCLE"...) is a run: only runs show a pace in the runs list.
    public func isRun(sport: String) -> Bool {
        Bridge.runs.isRun(sport: sport)
    }

    /// The sport's label ("Run", "Trail run", "Ride"...).
    public func sportLabel(_ sport: String) -> String {
        Bridge.runs.sportLabel(sport: sport)
    }

    /// The runs list's months, newest first, each activity in the month of its own zone (`fallbackZone`, an IANA
    /// id, when it has none).
    public func runMonths(_ runs: [RunStart], fallbackZone: String) throws -> [RunsMonth] {
        let json = try Bridge.json(runs)
        return try Bridge.call { try Bridge.runs.months(runsJson: json, fallbackZone: fallbackZone) }
            .map { m in
                RunsMonth(
                    year: Int(m.year), month: Int(m.month), activityIds: m.activityIds.map { $0.int64Value },
                    key: m.key)
            }
    }

    /// The activities that carry a race medal: the scorer's verdict unless the user overrode it.
    public func raceActivityIds(results: [RaceFlag], overrides: [RaceVerdict]) throws -> Set<Int64> {
        let resultsJson = try Bridge.json(results)
        let overridesJson = try Bridge.json(overrides)
        let ids = try Bridge.call {
            try Bridge.runs.raceActivityIds(resultsJson: resultsJson, overridesJson: overridesJson)
        }
        return Set(ids.map { $0.int64Value })
    }

    /// The downsampled HR and pace charts of an activity's streams (per-sample channels aligned with `timeSec`, NaN
    /// for a gap); nil when there is nothing to chart.
    public func runCharts(timeSec: [Double], heartRate: [Double]?, speedMps: [Double]?) throws -> RunCharts? {
        let charts = try Bridge.call {
            try Bridge.runs.charts(
                timeSec: Bridge.kotlinArray(timeSec), heartRate: heartRate.map(Bridge.kotlinArray),
                speedMps: speedMps.map(Bridge.kotlinArray))
        }
        guard let charts else { return nil }
        func doubles(_ list: [KotlinDouble]?) -> [Double]? { list?.map { $0.doubleValue } }
        func range(_ r: StrideEngineKt.ChartRange?) -> ChartRange? { r.map { ChartRange(min: $0.min, max: $0.max) } }
        return RunCharts(
            timeSec: charts.timeSec.map { $0.doubleValue }, heartRate: doubles(charts.heartRate),
            paceSecPerKm: doubles(charts.paceSecPerKm),
            ticks: charts.ticks.map { TimeTick(index: Int($0.index), label: $0.label) },
            heartRateRange: range(charts.heartRateRange), paceRange: range(charts.paceRange))
    }

    /// The HR-zone bars of the stored `hr_zone_seconds` column (comma-separated seconds per zone); empty without
    /// heart rate.
    public func zoneBars(storedZoneSeconds: String?) -> [ZoneBar] {
        Bridge.runs.zoneBars(storedZoneSeconds: storedZoneSeconds).map {
            ZoneBar(zone: Int($0.zoneNumber), share: $0.share, fraction: $0.fraction, seconds: $0.seconds)
        }
    }

    /// The offline route drawing (Android's `RouteCard`): the stored line with the privacy trim applied, projected
    /// into a `width` x `height` box with `padding`. Nil when there is no route or the trim leaves nothing.
    public func routeDrawing(
        polyline: String?, trimMetres: Int, width: Double, height: Double, padding: Double
    ) throws -> RouteDrawing? {
        let drawing = try Bridge.call {
            try Bridge.runs.routeDrawing(
                polyline: polyline, trimMetres: Int32(clamping: trimMetres), width: width, height: height,
                padding: padding)
        }
        return drawing.map { d in
            RouteDrawing(xs: d.xs.map { $0.doubleValue }, ys: d.ys.map { $0.doubleValue })
        }
    }

    /// The tiled route map's line (MAP-021): the stored line decoded, the privacy trim applied, with its bounds. Nil
    /// when there is no route or the trim leaves nothing (`RunsView.routeMap`).
    public func routeMap(polyline: String?, trimMetres: Int) throws -> RouteMapGeometry? {
        let route = try Bridge.call {
            try Bridge.runs.routeMap(polyline: polyline, trimMetres: Int32(clamping: trimMetres))
        }
        return route.map { r in
            RouteMapGeometry(
                points: r.points.map { RoutePoint(lat: $0.lat, lng: $0.lng) }, south: r.bounds.south,
                west: r.bounds.west, north: r.bounds.north, east: r.bounds.east)
        }
    }

    /// Whether a stored route still has something to draw after the privacy trim (the route card is hidden when not).
    public func hasRouteDrawing(polyline: String?, trimMetres: Int) throws -> Bool {
        try Bridge.call { try Bridge.runs.hasRouteDrawing(polyline: polyline, trimMetres: Int32(clamping: trimMetres)) }
    }

    /// The runs-list thumbnail (MAP-022, Android's `RouteThumbnail`): the stored line trimmed, simplified to at most
    /// 64 points and projected into a `width` x `height` box with `padding`. Nil when there is nothing to draw.
    public func routeThumbnail(
        polyline: String?, trimMetres: Int, width: Double, height: Double, padding: Double
    ) throws -> RouteDrawing? {
        let drawing = try Bridge.call {
            try Bridge.runs.routeThumbnail(
                polyline: polyline, trimMetres: Int32(clamping: trimMetres), width: width, height: height,
                padding: padding)
        }
        return drawing.map { d in RouteDrawing(xs: d.xs.map { $0.doubleValue }, ys: d.ys.map { $0.doubleValue }) }
    }

    /// The full-screen map's layers (MAP-022): the stored line trimmed, with km or mile markers (needs the stored
    /// `distanceM` and `timeSec` channels) and pace-band stretches (also needs a `vdot`). Nil when there is no route
    /// or the trim leaves nothing.
    public func routeLayers(
        polyline: String?, distanceM: [Double]?, timeSec: [Double]?, trimMetres: Int, units: Units, vdot: Double?
    ) throws -> RouteLayers? {
        let layers = try Bridge.call {
            try Bridge.runs.routeLayers(
                polyline: polyline, distanceM: distanceM.map(Bridge.kotlinArray),
                timeSec: timeSec.map(Bridge.kotlinArray),
                trimMetres: Int32(clamping: trimMetres), imperial: units == .imperial,
                vdot: vdot.map { KotlinDouble(value: $0) })
        }
        guard let layers else { return nil }
        let route = layers.route
        return RouteLayers(
            geometry: RouteMapGeometry(
                points: route.points.map { RoutePoint(lat: $0.lat, lng: $0.lng) }, south: route.bounds.south,
                west: route.bounds.west, north: route.bounds.north, east: route.bounds.east),
            segments: layers.segments.map { s in
                RoutePaceLine(band: s.band, points: s.points.map { RoutePoint(lat: $0.lat, lng: $0.lng) })
            },
            markers: layers.markers.map { m in
                RouteMarker(label: m.label, point: RoutePoint(lat: m.position.lat, lng: m.position.lng))
            },
            bands: layers.bands, ref: KotlinRef(layers))
    }

    /// `layers` projected into a `width` x `height` box with `padding`: the full-screen map's offline drawing.
    public func routeLayersDrawing(
        _ layers: RouteLayers, width: Double, height: Double, padding: Double
    ) throws -> RouteLayersDrawing {
        let drawing = try Bridge.call {
            try Bridge.runs.routeLayersDrawing(layers: layers.ref.value, width: width, height: height, padding: padding)
        }
        let segments = zip(drawing.segmentBands, drawing.segments).map { band, d in
            RoutePaceDrawing(
                band: band, drawing: RouteDrawing(xs: d.xs.map { $0.doubleValue }, ys: d.ys.map { $0.doubleValue }))
        }
        let line = drawing.line
        return RouteLayersDrawing(
            line: RouteDrawing(xs: line.xs.map { $0.doubleValue }, ys: line.ys.map { $0.doubleValue }),
            segments: segments,
            markers: drawing.markers.map { d in
                RouteDrawing(xs: d.xs.map { $0.doubleValue }, ys: d.ys.map { $0.doubleValue })
            })
    }

    /// The VDOT a saved plan paces its sessions at (the plan screen's pace ladder); nil on a legacy plan.
    public func planVdot(_ plan: TrainingPlan) -> Double? {
        Bridge.runs.planVdot(plan: plan.ref.value)?.doubleValue
    }
}
