import Foundation
import GRDB
import StrideEngine

/// Reads the Runs screens' data from the store and turns it into text (IOS-042). Every number comes from the
/// store (written by the engine) or the engine, and every number is formatted by the engine (`RunsFormat`, the twin
/// of Android's `Format`); Swift only picks the wording and formats dates for the phone's locale (ADR 0012).
enum RunsLoader {
    // MARK: - Runs list

    /// The runs list: every activity, newest month first, newest first within a month.
    static func list(context: RunsContext, engine: StrideEngine = .shared) throws -> RunsListModel {
        guard let store = context.store() else { return RunsListModel(months: []) }
        let rows = try store.read { db in
            ListRows(
                activities: try ActivityRecord.order(Column("start_epoch_sec").desc).fetchAll(db),
                metrics: try ActivityMetricsRecord.fetchAll(db),
                results: try RaceResultRecord.fetchAll(db),
                overrides: try RaceOverrideRecord.fetchAll(db))
        }
        let lines = try store.routePolylines()
        let races = try engine.raceActivityIds(
            results: rows.results.map { RaceFlag(activityId: $0.activityId, isRace: $0.isRace) },
            overrides: rows.overrides.map { RaceVerdict(activityId: $0.activityId, verdict: $0.verdict) })
        var loads: [Int64: Double] = [:]
        for metrics in rows.metrics {
            loads[metrics.activityId] = metrics.load
        }
        var byId: [Int64: ActivityRecord] = [:]
        for activity in rows.activities {
            byId[activity.id] = activity
        }
        let starts = rows.activities.map {
            RunStart(id: $0.id, startEpochSec: $0.startEpochSec, timeZone: $0.timeZone)
        }
        let units = context.units()
        let trimMetres = context.trimMetres()
        var sections: [RunsMonthSection] = []
        for month in try engine.runMonths(starts, fallbackZone: context.zone.identifier) {
            var monthRows: [RunRowModel] = []
            for id in month.activityIds {
                guard let activity = byId[id] else { continue }
                let item = RunItem(activity: activity, load: loads[id], isRace: races.contains(id))
                var model = row(item, units: units, context: context, engine: engine)
                model.thumbnail = try? engine.routeThumbnail(
                    polyline: lines[id], trimMetres: trimMetres, width: RunThumbnailBox.size,
                    height: RunThumbnailBox.size, padding: RunThumbnailBox.padding)
                monthRows.append(model)
            }
            let title = monthTitle(year: month.year, month: month.month, locale: context.locale)
            sections.append(RunsMonthSection(id: month.key, title: title, rows: monthRows))
        }
        return RunsListModel(months: sections)
    }

    private struct ListRows {
        let activities: [ActivityRecord]
        let metrics: [ActivityMetricsRecord]
        let results: [RaceResultRecord]
        let overrides: [RaceOverrideRecord]
    }

    private struct RunItem {
        let activity: ActivityRecord
        let load: Double?
        let isRace: Bool
    }

    private static func row(_ item: RunItem, units: Units, context: RunsContext, engine: StrideEngine) -> RunRowModel {
        let activity = item.activity
        var metrics = [
            engine.distanceWithUnit(activity.distanceM, units: units),
            engine.duration(activity.movingTimeSec ?? activity.durationSec),
        ]
        if engine.isRun(sport: activity.sport) {
            metrics.append(engine.paceWithUnit(speedMps: activity.avgSpeedMps, units: units))
        }
        if let load = item.load {
            metrics.append("Load \(engine.number(load, decimals: 0))")
        }
        let when = dayTime(activity.startEpochSec, zone: activity.timeZone, context: context)
        return RunRowModel(id: activity.id, name: activity.name, when: when, metrics: metrics, isRace: item.isRace)
    }

    // MARK: - Activity detail

    /// One activity's detail, or nil when it is no longer in the store.
    static func detail(
        activityId: Int64, context: RunsContext, engine: StrideEngine = .shared
    ) throws -> RunDetailModel? {
        guard let store = context.store() else { return nil }
        let found = try store.read { db -> DetailRows? in
            guard let activity = try ActivityRecord.fetchOne(db, key: activityId) else { return nil }
            let laps = LapRecord.filter(Column("activity_id") == activityId).order(Column("lap_index"))
            return DetailRows(
                activity: activity,
                metrics: try ActivityMetricsRecord.fetchOne(db, key: activityId),
                laps: try laps.fetchAll(db),
                streams: try StreamRecord.fetchOne(db, key: activityId),
                route: try RouteRecord.fetchOne(db, key: activityId),
                plan: try SavedPlanRecord.fetchOne(db, key: SavedPlanRecord.Slot.current))
        }
        guard let rows = found else { return nil }
        let units = context.units()
        let activity = rows.activity
        let charts = try rows.streams.flatMap { stream in
            try engine.runCharts(
                timeSec: StreamCodec.decode(stream.timeSec),
                heartRate: stream.heartRate.map(StreamCodec.decode),
                speedMps: stream.speedMps.map(StreamCodec.decode))
        }
        let when = dayTime(activity.startEpochSec, zone: activity.timeZone, context: context)
        return RunDetailModel(
            id: activity.id,
            name: activity.name,
            subtitle: "\(when) · \(engine.sportLabel(activity.sport))",
            tiles: RunsText.tiles(activity, units: units, engine: engine),
            route: try route(
                rows.route,
                RouteOptions(
                    distance: engine.distanceWithUnit(activity.distanceM, units: units), units: units,
                    trimMetres: context.trimMetres(), vdot: planVdot(rows.plan, engine: engine)),
                engine: engine),
            load: rows.metrics.map { RunsText.load($0, engine: engine) },
            heartRate: charts.flatMap { RunsText.heartRate($0, units: units, engine: engine) },
            pace: charts.flatMap { RunsText.pace($0, units: units, engine: engine) },
            zones: RunsText.zones(rows.metrics?.hrZoneSeconds, engine: engine),
            splits: RunsText.splits(rows.laps, units: units, engine: engine),
            efficiency: rows.metrics.map { RunsText.efficiency($0, engine: engine) } ?? [],
            source: activity.source)
    }

    private struct DetailRows {
        let activity: ActivityRecord
        let metrics: ActivityMetricsRecord?
        let laps: [LapRecord]
        let streams: StreamRecord?
        let route: RouteRecord?
        let plan: SavedPlanRecord?
    }

    /// What the route card and the full-screen map are drawn with besides the stored route.
    private struct RouteOptions {
        let distance: String
        let units: Units
        let trimMetres: Int
        let vdot: Double?
    }

    /// The pace the full-screen map colours the line against (MAP-022): the saved Daniels plan's training VDOT, the
    /// pace ladder the plan screen shows. Android uses Fitness's resolved VDOT; iOS has no resolver yet, so without a
    /// plan (or with an unreadable one) the line stays plain.
    private static func planVdot(_ record: SavedPlanRecord?, engine: StrideEngine) -> Double? {
        guard let record, let plan = try? TrainingPlan(json: record.planJson) else { return nil }
        return engine.planVdot(plan)
    }

    /// The route card's line: shown only when the activity has a GPS route and the privacy trim (MAP-003) leaves
    /// something to draw. A treadmill, indoor or manual run has no route, so no card and no empty map frame.
    private static func route(
        _ record: RouteRecord?, _ options: RouteOptions, engine: StrideEngine
    ) throws -> RouteModel? {
        let trimMetres = options.trimMetres
        guard let record, let map = try engine.routeMap(polyline: record.polyline, trimMetres: trimMetres) else {
            return nil
        }
        let layers = try engine.routeLayers(
            polyline: record.polyline, distanceM: record.distanceM.map(StreamCodec.decode),
            timeSec: record.timeSec.map(StreamCodec.decode), trimMetres: trimMetres, units: options.units,
            vdot: options.vdot)
        guard let layers else { return nil }
        return RouteModel(
            polyline: record.polyline, trimMetres: trimMetres, map: map,
            summary: RunsText.routeSummary(options.distance), layers: layers, units: options.units)
    }

    // MARK: - Dates (presentation: the phone's locale and the activity's zone)

    /// "Sun 1 Nov · 07:05" (en-GB) or "Sun, Nov 1 · 7:05 AM" (en-US), in the activity's own zone.
    static func dayTime(_ startEpochSec: Int64, zone: String?, context: RunsContext) -> String {
        let timeZone = zone.flatMap(StoreDates.zone) ?? context.zone
        let date = Date(timeIntervalSince1970: TimeInterval(startEpochSec))
        let calendar = Calendar(identifier: .gregorian)
        let base = Date.FormatStyle(locale: context.locale, calendar: calendar, timeZone: timeZone)
        let day = base.weekday(.abbreviated).day().month(.abbreviated).format(date)
        let time = base.hour().minute().format(date)
        return "\(day) · \(time)"
    }

    /// "November 2026": a month header.
    static func monthTitle(year: Int, month: Int, locale: Locale) -> String {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = .gmt
        guard let date = calendar.date(from: DateComponents(year: year, month: month, day: 1)) else {
            return ""
        }
        return Date.FormatStyle(locale: locale, calendar: calendar, timeZone: .gmt).month(.wide).year().format(date)
    }
}
