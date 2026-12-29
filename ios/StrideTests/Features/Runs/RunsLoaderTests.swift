import Foundation
import GRDB
import StrideEngine
import Testing

@testable import Stride

/// The runs list's data (IOS-042; a run's page is in RunDetailTests): the demo season read from the store, grouped and formatted by the engine,
/// with the same wording as Android's Runs screens.
@Suite("Runs loader", .appCheckInsStayEmpty)
struct RunsLoaderTests {
    private let engine = StrideEngine.shared

    @Test("The list holds every activity, newest month first and newest first within a month")
    func listGroupsTheSeasonByMonth() throws {
        let store = try RunsFixture.store()
        let model = try RunsLoader.list(context: RunsFixture.context(store))
        let activities = try store.read { db in
            try ActivityRecord.order(Column("start_epoch_sec").desc).fetchAll(db)
        }
        let months = try #require(model.filters.first).months
        #expect(model.rows.map(\.id) == activities.map(\.id))
        #expect(months.map(\.id) == months.map(\.id).sorted(by: >))
        #expect(months.first?.id == "2026-12")
        #expect(months.first?.title == "December 2026")
        #expect(months.first?.totals == "6 runs · 65.6 km · 5h 51m")
        let imperial = try RunsLoader.list(context: RunsFixture.context(store, units: .imperial))
        #expect(imperial.filters.first?.months.first?.totals == "6 runs · 40.7 mi · 5h 51m")
    }

    @Test("A row shows the engine's distance, time and pace, and says that a run was a race once that is stored")
    func rowsCarryEngineText() throws {
        let store = try RunsFixture.store()
        let run = try RunsFixture.routedRun(in: store)
        let before = try #require(try row(run.id, in: store))
        #expect(!before.isRace && before.session == nil)
        #expect(before.lead == engine.distance(run.distanceM, units: .metric))
        #expect(before.leadUnit == "km")
        let time = engine.duration(run.movingTimeSec ?? run.durationSec)
        let pace = engine.paceWithUnit(speedMps: run.avgSpeedMps, units: .metric)
        #expect(before.rest == "\(time) · \(pace)")
        #expect(!before.spoken.contains("Race"))

        try RunsFixture.addDerivedRows(for: run.id, in: store)
        let after = try #require(try row(run.id, in: store))
        #expect(after.isRace)
        #expect(
            after.spoken
                == "\(run.name), Race, \(after.lead) km, \(time) · \(pace), \(after.when)")

        let imperial = try RunsLoader.list(context: RunsFixture.context(store, units: .imperial))
        let mile = try #require(imperial.rows.first { $0.id == run.id })
        #expect(mile.lead == engine.distance(run.distanceM, units: .imperial))
        #expect(mile.leadUnit == "mi")
    }

    @Test("A ride shows no pace and says what it was")
    func ridesHaveNoPace() throws {
        let store = try RunsFixture.store()
        let model = try RunsLoader.list(context: RunsFixture.context(store))
        let rides = try store.read { db in try ActivityRecord.filter(Column("sport") == "CYCLE").fetchAll(db) }
        #expect(!rides.isEmpty)
        for ride in rides {
            let row = try #require(model.rows.first { $0.id == ride.id })
            #expect(row.rest == engine.duration(ride.movingTimeSec ?? ride.durationSec))
            #expect(row.when.hasSuffix(" · Ride"))
        }
    }

    @Test("Only filters that change the list are offered, each with its own runs and month totals")
    func filters() throws {
        let store = try RunsFixture.store()
        let context = RunsFixture.context(store)
        #expect(try RunsLoader.list(context: context).filters.map(\.label) == ["All", "Runs", "Ride"])

        let run = try RunsFixture.routedRun(in: store)
        try RunsFixture.addDerivedRows(for: run.id, in: store)
        let model = try RunsLoader.list(context: context)
        #expect(model.filters.map(\.label) == ["All", "Runs", "Races", "Ride"])
        let races = try #require(model.filter("races"))
        #expect(races.months.flatMap(\.rows).map(\.id) == [run.id])
        #expect(races.months.first?.totals.hasPrefix("1 run · ") == true)
        let rides = try #require(model.filter("cycle")?.months)
        #expect(rides.flatMap(\.rows).allSatisfy { $0.sport == "CYCLE" })
        #expect(rides.first?.totals.contains(rides.first?.rows.count == 1 ? "1 activity" : " activities") == true)
        // The last race was taken back: its filter is gone, and everything is shown.
        #expect(model.filter("swim")?.id == RunsFilterModel.everything)
    }

    @Test("A run that was a planned session says how it went; a plan that cannot be read costs only that")
    func planMarks() throws {
        let store = try PlanFixture.adaptStore("runs-list").0
        let context = RunsFixture.context(store)
        let marked = try RunsLoader.list(context: context).rows.filter { $0.session != nil }
        let plan = try #require(try store.savedPlan())
        let progress = try store.planProgress(planId: plan.planId)
        let matched = progress.entries.compactMap { $0.activityId.flatMap { Int64($0) } }
        #expect(!matched.isEmpty)
        #expect(Set(marked.map(\.id)) == Set(matched))
        #expect(marked.allSatisfy { ["Plan: Done", "Plan: Partly done"].contains($0.session) })

        try store.savePlan(id: plan.planId, json: "{}", keepingPrevious: false)
        let rows = try RunsLoader.list(context: context).rows
        #expect(!rows.isEmpty && rows.allSatisfy { $0.session == nil })
    }

    @Test("While training is stopped the list and the records show what was measured, and no target or estimate")
    func aStopChangesNothing() throws {
        let (store, plan) = try PlanFixture.adaptStore("runs-stop")
        try RacesFixture.recompute(store)
        let context = RunsFixture.context(store)
        let records = RacesFixture.context(store)
        let before = (try RunsLoader.list(context: context), try RacesLoader.load(context: records))
        try plan.checkIns.answer(.cardiac, store.mode, clock: plan.clock)
        #expect(plan.checkIns.summary(store.mode, clock: plan.clock).stopped)
        let list = try RunsLoader.list(context: context)
        #expect(list == before.0)
        #expect(try RacesLoader.load(context: records) == before.1)

        let activities = try store.read { db in try ActivityRecord.fetchAll(db) }
        #expect(activities.count == list.rows.count)
        for activity in activities where activity.sport == "RUN" && activity.distanceM > 0 {
            let row = try #require(list.rows.first { $0.id == activity.id })
            let time = engine.duration(activity.movingTimeSec ?? activity.durationSec)
            #expect(row.rest == "\(time) · \(engine.paceWithUnit(speedMps: activity.avgSpeedMps, units: .metric))")
        }
    }

    @Test("A run's day and time are in its own zone")
    func dayTimeUsesTheActivityZone() {
        let context = RunsFixture.context(nil)
        // 2026-11-30T23:30Z: a Monday in London, already Tuesday in Tokyo.
        #expect(RunsLoader.dayTime(1_796_081_400, zone: "Europe/London", context: context) == "Mon 30 Nov · 23:30")
        #expect(RunsLoader.dayTime(1_796_081_400, zone: "Asia/Tokyo", context: context) == "Tue 1 Dec · 08:30")
        #expect(RunsLoader.dayTime(1_796_081_400, zone: nil, context: context) == "Mon 30 Nov · 23:30")
    }

    @Test("Demo mode stores the season's routes, the line only")
    func demoRoutesAreStored() throws {
        let store = try RunsFixture.store()
        let routes = try store.read { db in try RouteRecord.fetchAll(db) }
        #expect(!routes.isEmpty)
        for route in routes {
            #expect(route.pointCount == (try engine.decodeRoute(route.polyline)).count)
            #expect(route.timeSec == nil && route.distanceM == nil)
        }
    }

    @Test("Units read as metric unless set to imperial")
    func unitsSetting() throws {
        let defaults = try #require(UserDefaults(suiteName: "RunsLoaderTests.units"))
        defaults.removePersistentDomain(forName: "RunsLoaderTests.units")
        let setting = UnitsSetting(defaults: defaults)
        #expect(setting.units == .metric)
        setting.units = .imperial
        #expect(setting.units == .imperial)
        defaults.set("furlongs", forKey: UnitsSetting.storageKey)
        #expect(setting.units == .metric)
    }

    @Test("MapKit tiles never load in the test host or with -StrideNoMapTiles")
    func mapTilesAreOffInTests() {
        #expect(!RouteMapTiles.enabled)
        #expect(RouteMapTiles.allowed(arguments: [], isTestHost: false))
        #expect(!RouteMapTiles.allowed(arguments: [RouteMapTiles.disableArgument], isTestHost: false))
        #expect(!RouteMapTiles.allowed(arguments: [], isTestHost: true))
    }

    @Test("A routed run's row carries the engine's thumbnail; a run without GPS has none")
    func rowsCarryThumbnails() throws {
        let store = try RunsFixture.store()
        let run = try RunsFixture.routedRun(in: store)
        let thumbnail = try #require(try row(run.id, in: store)?.thumbnail)
        #expect(thumbnail.xs.count >= 2 && thumbnail.xs.count <= 64)
        #expect(thumbnail.xs.allSatisfy { (0...RunThumbnailBox.size).contains($0) })
        let routed = try store.read { db in Set(try RouteRecord.fetchAll(db).map(\.activityId)) }
        let rows = try RunsLoader.list(context: RunsFixture.context(store)).rows
        for listed in rows {
            #expect((listed.thumbnail != nil) == routed.contains(listed.id))
        }
    }

    private func row(_ id: Int64, in store: StrideStore) throws -> RunRowModel? {
        try RunsLoader.list(context: RunsFixture.context(store)).rows.first { $0.id == id }
    }
}
