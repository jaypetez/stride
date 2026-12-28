import Foundation
import GRDB
import StrideEngine
import Synchronization
import Testing

@testable import Stride

/// A run's page (IOS-130): the demo season read from the store into the engine's page. RunPageBridgeTests holds the
/// engine's side to Android's.
@Suite("Run page")
struct RunDetailTests {
    private let engine = StrideEngine.shared

    private func page(
        _ id: Int64, _ store: StrideStore?, trimMetres: Int = 0, plan: PlanContext? = nil
    ) throws -> RunDetailModel? {
        try RunsLoader.detail(
            activityId: id, context: RunsFixture.context(store, trimMetres: trimMetres, plan: plan))
    }

    @Test("A demo run has its figures, traces, splits, route and laps")
    func demoRun() throws {
        let store = try RunsFixture.store()
        let run = try RunsFixture.routedRun(in: store)
        let model = try #require(try page(run.id, store))
        let shown = model.page
        #expect(shown.name == run.name && model.when.hasSuffix(" · \(engine.sportLabel(run.sport))"))
        #expect(shown.lead.value == engine.distance(run.distanceM, units: .metric) && shown.lead.unit == "km")
        #expect(shown.figures.map(\.kind).prefix(3) == [.time, .pace, .heartRate])
        #expect(shown.figures[0].value == engine.duration(run.movingTimeSec ?? run.durationSec))
        #expect(shown.traces.map(\.kind) == [.pace, .heartRate, .elevation])
        #expect(shown.moments.count <= 240 && shown.traces.allSatisfy { $0.values.count == shown.moments.count })
        #expect(!shown.detail.splits.isEmpty && !shown.laps.isEmpty)
        #expect(shown.load == nil && shown.zones.isEmpty && shown.detail.session == nil)
        #expect(shown.splitBands.count == shown.detail.splits.count, "judged by the fitness, without a plan")

        let route = try #require(model.route)
        #expect(!route.layers.markers.isEmpty && !route.layers.segments.isEmpty)
        #expect(route.page.hero.markers.count <= 5)
        #expect(route.small.spots.count == shown.moments.count)
        #expect(route.position(at: 0) != nil && route.position(at: nil) == nil && route.position(at: 9_999) == nil)
        #expect(RunsText.attribution(source: shown.source) == "Synthetic demo data — not from Garmin")
    }

    @Test("Stored metrics fill the load and the zones, and the runner's verdict says what is a race")
    func metricsAndRace() throws {
        let store = try RunsFixture.store()
        let run = try RunsFixture.routedRun(in: store)
        try RunsFixture.addDerivedRows(for: run.id, in: store)
        let shown = try #require(try page(run.id, store)).page
        #expect(shown.isRace)
        let load = try #require(shown.load)
        #expect(RunsText.method(load.method) == "rTSS (pace)")
        #expect(load.figures.map(\.value) == ["87", "0.90", "1.42", "3.8"])
        #expect(load.figures.last?.unit == "%")
        #expect(shown.zones.map(\.number) == [1, 2, 3, 4, 5])
        #expect(shown.zones[1].fraction == 1 && shown.zones[1].shareText == "44%" && shown.zones[1].timeText == "20m")
        #expect(RunsText.zonesSummary(shown.zones).hasPrefix("Time in heart-rate zones: zone 1 11%, zone 2 44%"))

        try store.write { db in
            try RaceOverrideRecord(activityId: run.id, verdict: "NOT_RACE", setAt: "2026-12-10T12:00:00Z").save(db)
        }
        #expect(try page(run.id, store)?.page.isRace == false)
    }

    @Test("A route nobody may see is no route; a run without GPS has none; a missing run is nil")
    func edges() throws {
        let store = try RunsFixture.store()
        let run = try RunsFixture.routedRun(in: store)
        try store.write { db in
            // About 111 m long: the 200 m trim at each end leaves nothing to draw.
            let short = RouteRecord(
                activityId: run.id, polyline: "_riyH?gE?", pointCount: 2, timeSec: nil, distanceM: nil)
            try short.save(db)
        }
        #expect(try #require(try page(run.id, store, trimMetres: 200)).route == nil)
        #expect(try page(run.id, store)?.route != nil)
        try store.write { db in _ = try RouteRecord.deleteOne(db, key: run.id) }
        #expect(try #require(try page(run.id, store)).route == nil)
        #expect(try page(-1, store) == nil)
        #expect(try page(run.id, nil) == nil)
        #expect(try RunsLoader.list(context: RunsFixture.context(nil)).filters.isEmpty)
    }

    @Test("A run's session is linked and compared; a mark on the session changes the link, as on Android")
    func linkAndUnlink() throws {
        let planned = try RunsFixture.planned("link")
        let (store, plan) = (planned.store, planned.plan)
        let run = planned.run
        let matched = try #require(try page(run, store, plan: plan)).page.detail
        let session = try #require(matched.session)
        #expect(matched.execution != nil)
        #expect(["Done", "Partly done"].contains(session.statusText))
        let route = RunSessionLink.route(session)
        guard case .session(let date, let index) = route else {
            Issue.record("the link opens \(route)")
            return
        }
        #expect("\(date).\(index)" == session.key)

        // The session page's "Clear the mark" takes the run off its session. The matcher may give the run to the session
        // of a day beside it, so the page is held to what is stored.
        try PlanAdaptLoader.mark(
            session.key, action: .unlink, store: store, preferences: plan.preferences, clock: plan.clock)
        #expect(try linked(run, store) != session.key)
        let after = try #require(try page(run, store, plan: plan)).page.detail
        #expect(after.session?.key == (try linked(run, store)))
        #expect((after.execution == nil) == (after.session == nil))
        #expect(after.splits == matched.splits)

        try PlanAdaptLoader.mark(
            session.key, action: .done, store: store, preferences: plan.preferences, clock: plan.clock)
        #expect(try linked(run, store) == session.key)
        let again = try #require(try page(run, store, plan: plan)).page.detail
        #expect(again.session?.key == session.key && again.session?.statusText == "Done")
        #expect(again.execution == matched.execution)
    }

    /// The session the store has for `run`.
    private func linked(_ run: Int64, _ store: StrideStore) throws -> String? {
        let saved = try #require(try store.savedPlan())
        return try store.planProgress(planId: saved.planId).entries.first { $0.activityId == String(run) }?.sessionKey
    }

    @Test("While training is stopped the run and its result stay, and nothing is said about the next runs")
    func aStopKeepsTheRecord() throws {
        let planned = try RunsFixture.planned("stop")
        let (store, plan) = (planned.store, planned.plan)
        try Self.lengthenRuns(in: store)
        let runs = try store.read { db in try ActivityRecord.fetchAll(db) }.map(\.id)
        let before = try runs.map { try #require(try page($0, store, plan: plan)) }
        #expect(before.contains { $0.page.load?.figures.contains { $0.kind == .decoupling } == true })
        #expect(before.contains { ($0.page.detail.execution?.summary ?? "").localizedStandardContains("next") })
        try plan.checkIns.answer(.cardiac, store.mode, clock: plan.clock)
        #expect(plan.checkIns.summary(store.mode, clock: plan.clock).stopped)

        for (id, was) in zip(runs, before) {
            let now = try #require(try page(id, store, plan: plan))
            #expect(now.route == was.route && now.when == was.when)
            #expect(now.page.lead == was.page.lead && now.page.figures == was.page.figures)
            #expect(now.page.traces == was.page.traces && now.page.load == was.page.load)
            #expect(now.page.detail.splits == was.page.detail.splits && now.page.detail.fade == was.page.detail.fade)
            #expect(now.page.detail.session == was.page.detail.session)
            #expect(now.page.detail.execution?.status == was.page.detail.execution?.status)
            #expect(now.page.detail.execution?.steps == was.page.detail.execution?.steps)
            let words =
                [now.page.detail.execution?.summary, now.page.detail.fade?.text].compactMap { $0 }
                + (now.page.detail.execution?.notes ?? [])
            for word in ["next", "tomorrow", "carb", "fuel"] {
                #expect(!words.contains { $0.localizedStandardContains(word) }, "\(words)")
            }
            for word in ["suggest", "building", "adding", "should"] {
                #expect(!Self.loadWords(now.page).contains { $0.localizedStandardContains(word) }, "\(word)")
            }
        }
    }

    /// As on Android's page: the runner was told to do less, so the harder session says nothing of the run.
    @Test("A run of a day that was eased is not compared with its session, and the runs list agrees")
    func anEasedDayHoldsNothingAgainstTheRun() throws {
        let planned = try RunsFixture.planned("eased")
        let (store, plan, run) = (planned.store, planned.plan, planned.run)
        func mark() throws -> String? {
            try RunsLoader.list(context: RunsFixture.context(store, plan: plan)).rows.first { $0.id == run }?.session
        }
        let before = try #require(try page(run, store, plan: plan)).page.detail
        #expect(before.execution != nil)
        #expect(try mark() != nil)
        let key = try #require(before.session?.key)
        let entries = try store.planProgress(planId: try #require(try store.savedPlan()).planId).entries
        let date = try #require(entries.first { $0.sessionKey == key }?.date)
        #expect(date < plan.clock.today)

        plan.checkIns.changeDays(store.mode) { _ in PlanDayLog(stored: #"{"excused":["\#(date)"]}"#) }
        let eased = try #require(try page(run, store, plan: plan)).page.detail
        #expect(eased.session == nil && eased.execution == nil)
        #expect(eased.headline == before.headline && eased.splits == before.splits)
        #expect(try mark() == nil)
    }

    /// Longer than their sessions, which the page answers with advice for the next easy day.
    private static func lengthenRuns(in store: StrideStore) throws {
        try store.write { db in
            try db.execute(
                sql: "UPDATE activity SET distance_m = distance_m * 1.5, duration_sec = duration_sec * 1.5, "
                    + "moving_time_sec = moving_time_sec * 1.5")
        }
    }

    /// What the page says about each number behind the load.
    private static func loadWords(_ page: RunPage) -> [String] {
        guard let load = page.load else { return [] }
        return load.figures.compactMap { RunsText.meaning($0.kind, method: load.method) }
    }

    @Test("A plan that cannot be read costs the page its session, not the run")
    func anUnreadablePlanCostsOnlyTheSession() throws {
        let planned = try RunsFixture.planned("unreadable")
        let (store, plan) = (planned.store, planned.plan)
        let run = planned.run
        let saved = try #require(try store.savedPlan())
        try store.savePlan(id: saved.planId, json: "{}", keepingPrevious: false)
        let shown = try #require(try page(run, store, plan: plan)).page
        #expect(shown.detail.session == nil && shown.detail.execution == nil)
        #expect(!shown.traces.isEmpty && !shown.detail.splits.isEmpty)
    }

    @Test("When only today cannot be worked out, the run and its session stay, without advice for the next runs")
    func aDayThatFailsCostsOnlyTheAdvice() throws {
        let planned = try RunsFixture.planned("lost-day")
        let (store, plan) = (planned.store, planned.plan)
        try Self.lengthenRuns(in: store)
        let saved = try #require(try store.savedPlan())
        let runs = try store.planProgress(planId: saved.planId).entries.compactMap { $0.activityId.flatMap { Int64($0) } }
        let before = try runs.map { try #require(try page($0, store, plan: plan)).page.detail }
        #expect(before.contains { ($0.execution?.summary ?? "").localizedStandardContains("next") })

        // The plan itself can be read, and its past days too, but nobody can place the days from today on.
        let today = plan.clock.today
        var root = try #require(try JSONSerialization.jsonObject(with: Data(saved.planJson.utf8)) as? [String: Any])
        root["startDate"] = "never"
        let weeks = try #require(root["weeks"] as? [[String: Any]])
        root["weeks"] = try weeks.map { week in
            var week = week
            week["days"] = try #require(week["days"] as? [[String: Any]]).map { day in
                (day["date"] as? String ?? "") < today ? day : day.filter { $0.key != "date" }
            }
            return week
        }
        let json = try #require(String(data: try JSONSerialization.data(withJSONObject: root), encoding: .utf8))
        try store.savePlan(id: saved.planId, json: json, state: saved.stateJson, keepingPrevious: false)
        let day = try TodayLoader(store, context: plan).load()
        #expect(!day.planUnreadable && day.report.answer.kind == .halted)

        for (id, was) in zip(runs, before) {
            let now = try #require(try page(id, store, plan: plan)).page.detail
            #expect(now.session == was.session && now.execution?.status == was.execution?.status)
            #expect(now.execution?.summary.localizedStandardContains("next") != true)
        }
    }

    @Test("The coach opened from the page is not sent the note about how the run felt")
    func theCoachNeverGetsTheNote() async throws {
        let directory = try TemporaryDirectory()
        defer { directory.remove() }
        let holder = try StoreHolder(mode: .real, directory: directory.url)
        let store = holder.current
        try DemoMode.load(into: store, today: RunsFixture.today, fallbackZone: .gmt)
        let run = try RunsFixture.routedRun(in: store).id
        try RunsFixture.addDerivedRows(for: run, in: store)
        let clock = StrideClock.pinned(at: PlanFixture.now, zone: .gmt)
        let coach = StoreCoachFactsSource(holder: holder, clock: clock)
        let before = try #require(try await coach.facts(for: .activity, activityId: run))
        let pageBefore = try page(run, store)

        let feels = RunFeelStore(store: { store }, clock: clock, checkIns: CheckInStore())
        #expect(feels.save(run, effort: 9, note: "Zebra crossing").saved)
        #expect(try #require(try await coach.facts(for: .activity, activityId: run)).json == before.json)
        #expect(!before.json.contains("Zebra"))
        // The page does not hold it either: only its own card reads the answer.
        #expect(try page(run, store) == pageBefore)
    }

    /// Two hours with a sample a second and every channel.
    private func twoHours(in store: StrideStore) throws -> Int64 {
        let run = try RunsFixture.routedRun(in: store)
        let seconds = (0..<7_200).map(Double.init)
        let streams = ActivityStreams(
            activityId: run.id, timeSec: seconds, heartRate: seconds.map { 140 + sin($0 / 300) * 12 },
            speedMps: seconds.map { 3 + cos($0 / 500) * 0.3 }, distanceM: seconds.map { $0 * 3 },
            altitudeM: seconds.map { 50 + sin($0 / 900) * 40 }, cadenceSpm: seconds.map { _ in 172 })
        try store.write { db in
            try StreamRecord(streams).save(db)
            try db.execute(
                sql: "UPDATE activity SET duration_sec = 7200, moving_time_sec = 7200, distance_m = 21600 WHERE id = ?",
                arguments: [run.id])
        }
        return run.id
    }

    @Test("A two-hour run is read and thinned off the main thread, and a drag only reads what is ready")
    @MainActor
    func aLongRunNeverBlocksTheMainThread() async throws {
        let store = try RunsFixture.store()
        let id = try twoHours(in: store)
        let onMain = Mutex<[Bool]>([])
        var context = RunsFixture.context(store)
        context.store = {
            onMain.withLock { $0.append(Thread.isMainThread) }
            return store
        }
        let reading = context
        let load = NewestLoad<RunDetailModel?>()
        await load.load { try RunsLoader.detail(activityId: id, context: reading) }
        let reads = onMain.withLock { $0 }
        #expect(!reads.isEmpty && !reads.contains(true))
        guard case .loaded(let loaded) = load.state, let model = loaded else {
            Issue.record("the run could not be read")
            return
        }
        let count = model.page.moments.count
        #expect(count > 100 && count <= 240)
        #expect(model.page.traces.count == 3)
        // Everything a picked moment shows is there for each of them.
        #expect(model.page.traces.allSatisfy { $0.values.count == count && $0.texts.count == count })
        #expect(try #require(model.route).small.spots.count == count)

        // A reload keeps the page while it reads, and with it an open sheet.
        let (started, start) = AsyncStream.makeStream(of: Void.self)
        let (released, release) = AsyncStream.makeStream(of: Void.self)
        async let again: Void = load.load {
            start.finish()
            for await _ in released {}
            return try RunsLoader.detail(activityId: id, context: reading)
        }
        for await _ in started {}
        #expect(load.state == .loaded(model))
        release.finish()
        await again
        #expect(load.state == .loaded(model))
    }

    @Test("The words are Android's")
    func words() {
        #expect(RunsText.attribution(source: "GARMIN") == "Data from Garmin Connect")
        #expect(RunsText.attribution(source: "FIT_IMPORT") == "Imported from a FIT file")
        #expect(RunsText.attribution(source: "APPLE_HEALTH") == "Read from Apple Health")
        #expect(RunsText.asked("1.0 km", at: "3:56–4:02 /km") == "Asked: 1.0 km at 3:56–4:02 /km")
        #expect(RunsText.asked("3:00", at: nil) == "Asked: 3:00")
        #expect(RunsText.showAll(9) == "Show all 9 steps")
        for method in ["rtss", "trimp", "duration"] {
            for kind in [RunFigure.Kind.load, .intensity, .efficiency, .decoupling] {
                let meaning = RunsText.meaning(kind, method: method)
                #expect(meaning?.hasSuffix(".") == true && meaning?.hasPrefix("load.") == false)
            }
        }
        #expect(RunsText.meaning(.decoupling, method: "rtss")?.hasSuffix("over 10 % is a lot.") == true)
        #expect(RunsText.fullMapSummary(markers: 0).hasSuffix("start and finish marked"))
        #expect(RunsText.fullMapSummary(markers: 1).hasSuffix("1 distance marker"))
        #expect(RunsText.fullMapSummary(markers: 7).hasSuffix("7 distance markers"))
        #expect(RunsText.markersKey(.imperial) == "Markers every mile")
        #expect(RunsText.legendSummary(["E", "T"]) == "Pace bands: E · Easy, T · Threshold")
        #expect(RouteBandColors.color("T") == ChartColors.routeBandT)
    }

    @Test("Every step status has its own mark, and only a hit is green")
    func statuses() {
        #expect(Set(StepStatus.allCases.map(\.icon)).count == StepStatus.allCases.count)
        #expect(StepStatus.allCases.filter { $0.tone == .positive } == [.onTarget])
    }
}
