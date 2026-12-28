import Foundation
import GRDB
import StrideEngine
import Testing

@testable import Stride

/// A run's page beside the saved plan (IOS-130): the session it was, and what is said of the next runs.
@Suite("Run page and plan")
struct RunDetailPlanTests {
    private func page(_ id: Int64, _ store: StrideStore, plan: PlanContext) throws -> RunDetailModel? {
        try RunsLoader.detail(activityId: id, context: RunsFixture.context(store, plan: plan))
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
        let runs = try store.planProgress(planId: saved.planId).entries.compactMap {
            $0.activityId.flatMap { Int64($0) }
        }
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
}
