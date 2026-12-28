import Foundation
import GRDB
import StrideEngine

/// Reads the runs list from the store and turns it into text (IOS-042); a run's own page is in RunDetailModel.swift.
/// Every number comes from the store (written by the engine) or the engine, and every number is formatted by the engine
/// (`RunsFormat`, the twin of Android's `Format`); Swift only picks the wording and formats dates for the phone's locale
/// (ADR 0012).
enum RunsLoader {
    // MARK: - Runs list

    /// The runs list: every activity, newest month first, newest first within a month, under each of its filters.
    static func list(context: RunsContext, engine: StrideEngine = .shared) throws -> RunsListModel {
        guard let store = context.store() else { return RunsListModel() }
        let units = context.units()
        // A plan that cannot be read only costs the marks, not the list.
        let plan = try store.savedPlan().flatMap { try? TrainingPlan(json: $0.planJson) }
        let progress = try plan.map { try store.planProgress(planId: $0.id).entries } ?? []
        let request = try store.read { db in
            RunsListRequest(
                activities: try ActivityRecord.order(Column("start_epoch_sec").desc).fetchAll(db)
                    .map(RecordedActivity.init),
                results: try RaceResultRecord.fetchAll(db)
                    .map { RaceFlag(activityId: $0.activityId, isRace: $0.isRace) },
                overrides: try RaceOverrideRecord.fetchAll(db)
                    .map { RaceVerdict(activityId: $0.activityId, verdict: $0.verdict) },
                progress: progress, zone: context.zone.identifier, imperial: units == .imperial)
        }
        let list = try engine.runsList(request, plan: plan, past: context.past(store.mode))
        let lines = try store.routePolylines()
        let trimMetres = context.trimMetres()
        var rows: [Int64: RunRowModel] = [:]
        for item in list.rows {
            var listed = row(item, context: context)
            listed.thumbnail = try? engine.routeThumbnail(
                polyline: lines[item.id], trimMetres: trimMetres, width: RunThumbnailBox.size,
                height: RunThumbnailBox.size, padding: RunThumbnailBox.padding)
            rows[item.id] = listed
        }
        return RunsListModel(
            filters: list.filters.map { filter in
                RunsFilterModel(
                    id: filter.key, label: RunsListText.filter(filter),
                    months: filter.months.map { month in
                        RunsMonthSection(
                            id: month.key,
                            title: monthTitle(year: month.year, month: month.month, locale: context.locale),
                            totals: RunsListText.totals(month), rows: month.activityIds.compactMap { rows[$0] })
                    })
            })
    }

    private static func row(_ item: RunsListRow, context: RunsContext) -> RunRowModel {
        let day = dayTime(item.startEpochSec, zone: item.timeZone, context: context)
        let rest = [item.time, item.pace].compactMap { $0 }
        return RunRowModel(
            id: item.id, name: item.name, sport: item.sport,
            when: [day, item.sportLabel].compactMap { $0 }.joined(separator: " · "), lead: item.lead,
            leadUnit: item.leadUnit, rest: rest.isEmpty ? nil : rest.joined(separator: " · "), isRace: item.isRace,
            session: item.session.map(RunsListText.session))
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
