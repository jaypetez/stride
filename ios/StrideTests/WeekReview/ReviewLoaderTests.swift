import Foundation
import StrideEngine
import Synchronization
import Testing

@testable import Stride

/// The pages opened from Progress (IOS-133) over the app's database: the numbers core:shared's goldens pin, a check-in
/// that reaches them at once, and what cannot be read.
@MainActor
@Suite("Week review, running load and durability")
struct ReviewLoaderTests {
    private let engine = StrideEngine.shared

    private static func golden(_ file: String, _ name: String, _ function: String) throws -> Any {
        let url = FitnessGolden.url.deletingLastPathComponent().appendingPathComponent(file)
        let root = try #require(try JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
        let cases = try #require(root["cases"] as? [[String: Any]])
        let found = try #require(cases.first { $0["fn"] as? String == function && $0["name"] as? String == name })
        return try #require(found["output"])
    }

    private func expectSame(_ expected: Any, _ value: some Encodable, _ name: String) throws {
        let differences = SyncGolden.diff(expected, try MetricTilesGolden.tree(value))
        #expect(differences.isEmpty, "\(name): \(differences.prefix(20).joined(separator: "\n"))")
    }

    @Test("The synced demo season gives the pages the goldens pin")
    func pagesMatchTheGoldens() throws {
        let weeks: [(String, String?)] = [
            ("a finished week", ReviewFixture.lastWeek), ("the week in progress", nil),
        ]
        for (name, monday) in weeks {
            let page = try #require(try ReviewFixture.week(monday).page).page
            try expectSame(try Self.golden("week-review-screen.json", name, "weekReviewPage"), page, name)
        }
        let load = try #require(try ReviewFixture.load().page?.ranges[.threeMonths])
        try expectSame(try Self.golden("review-pages.json", "three months", "runningLoadPage"), load, "running load")
        let durability = try #require(try ReviewFixture.durability().page)
        let expected = try Self.golden("review-pages.json", "the demo season", "durabilityPage")
        try expectSame(expected, durability, "durability")
        let hub = try #require(try ReviewFixture.hub().page)
        try expectSame(expected, hub.durability, "the durability tile")
        let tile = try Self.golden("review-pages.json", "the demo season", "runningLoadTile")
        try expectSame(tile, hub.load, "the running-load tile")
    }

    @Test("The arrows lead to the week before and after, never past this week, and the page follows them")
    func theWeeksBeside() async throws {
        let loader = ReviewLoader(source: try ReviewFixture.source(), make: WeekPage.of(nil))
        await loader.loadIfOld()
        let now = try #require(loader.page)
        #expect(now.page.week == .this && now.next == nil && now.previous == ReviewFixture.lastWeek)
        await loader.load(WeekPage.of(now.previous))
        let before = try #require(loader.page)
        #expect(before.page.week == .last && before.next == now.page.review.weekStart)
        // A reload after a sync stays on the week that was picked, and nothing new reads nothing.
        await loader.load()
        #expect(loader.page?.page == before.page && loader.reads == 3)
        await loader.loadIfOld()
        #expect(loader.reads == 3)
    }

    @Test("A stop leaves no session of next week, at once, until a clinician cleared the runner")
    func aStopReachesNextWeek() async throws {
        let store = CheckInStore()
        let clock = FitnessFixture.clock
        let loader = ReviewLoader(
            source: try FitnessFixture.syncedSource(checkIns: { store.kept($0) }), make: WeekPage.of(nil))
        await loader.load()
        let plain = try #require(loader.page?.page.review)
        #expect(!plain.nextSessions.isEmpty && plain.nextWeekNote == nil)

        try store.answer(.cardiac, .real, clock: clock)
        let loading = Task { await loader.load() }
        while loader.page?.page.review.nextSessions.isEmpty == false { await Task.yield() }
        #expect(loader.page?.page.review.nextSessions.first == nil, "nothing of before the answer")
        await loading.value
        // Nor does deleting the answer, or a restart, bring the sessions back.
        try store.deleteIllness(in: try StrideStore.inMemory(.real), clock: clock)
        await loader.loadIfOld()
        let again = ReviewLoader(
            source: try FitnessFixture.syncedSource(checkIns: { store.kept($0) }), make: WeekPage.of(nil))
        await again.load()
        for page in [loader.page, again.page] {
            let review = try #require(page?.page.review)
            #expect(review.nextSessions.isEmpty && review.nextWeekDistanceText == nil)
            #expect(review.nextWeekNote == engine.trainingPaused)
        }

        try store.clinicianCleared(.real, clock: clock)
        await loader.loadIfOld()
        #expect(loader.page?.page.review.nextSessions.isEmpty == false)
    }

    @Test("An answer that cannot be read is a stop on every later day")
    func anUnreadableAnswerIsAStop() throws {
        for offset in [0, 1, 7, 30] {
            let instant = Date(timeIntervalSince1970: 1_796_904_000 + Double(offset) * 86_400)
            let source = try FitnessFixture.syncedSource(
                checkIns: { _ in .unreadable }, clock: .pinned(at: instant, zone: .gmt))
            let review = try #require(ReviewFixture.loaded(source, WeekPage.of(nil)).page?.page.review)
            #expect(review.nextSessions.isEmpty, "\(offset) days on")
        }
    }

    @Test("A week with an illness in it is not held against the runner, and names no reason")
    func aHeldWeekIsNotJudged() throws {
        let plain = try #require(try ReviewFixture.week().page?.page)
        let held = try #require(try ReviewFixture.week(checkIn: .systemic, on: "2026-12-01").page?.page)
        #expect(plain.review.keptText != nil)
        #expect(held.review.keptText == nil && held.share.keptText == nil)
        #expect(held.share.figures == plain.share.figures)
        let words = String(describing: held)
        #expect(!words.contains(#/(?i)\b(pain|ill|illness|sick|fever|injur\w*|symptoms?)\b/#))
    }

    @Test("A cleared stop and pain hold their week too, the picture says no more, and older weeks are not compared")
    func clearedStopsAndPain() throws {
        let plain = try #require(try ReviewFixture.week(under: .nothing))
        let day = "2026-12-01"
        func sore(_ severity: PainReport.Severity, note: String? = nil) throws -> KeptCheckIns {
            let report = PainReport(area: .knee, severity: severity, changesStride: false, note: note)
            return try engine.painAnswered(.nothing, report: report, today: day, plans: []).kept
        }
        let cleared = try engine.clearedByClinician(try FitnessFixture.kept(.cardiac, on: day), today: "2026-12-08")
        for kept in [cleared, try sore(.severe), try sore(.mild, note: "severe pain at night")] {
            // From the text, as after a restart.
            let held = try #require(try ReviewFixture.week(under: KeptCheckIns(stored: kept.stored)))
            #expect(
                held.review.keptText == nil && held.share.keptText == nil && !held.review.headline.contains("did not"))
            #expect(held.share.figures == plain.share.figures)
            #expect(!String(describing: held).contains(#/(?i)\b(pain|knee|ill|illness|sick|clinician|symptoms?)\b/#))
        }
        // The days are kept for eight weeks: what an older week asked for in the end is not known.
        let later = StrideClock.pinned(at: FitnessFixture.clock.now.addingTimeInterval(28 * 86_400), zone: .gmt)
        let source = try FitnessFixture.syncedSource(clock: later)
        for (monday, compared) in [("2026-11-16", true), ("2026-11-09", false)] {
            let old = try #require(ReviewFixture.loaded(source, WeekPage.of(monday)).page?.page.review)
            #expect((old.keptText != nil) == compared, "\(monday)")
        }
    }

    @Test("Other units and other rows reach a page that was left open")
    func newUnitsAndRows() async throws {
        let season = try FitnessFixture.synced.get()
        let profile = Mutex(season.profile)
        let isDemo = Mutex(false)
        let demo = try StrideStore.inMemory(.demo)
        let source = FitnessSource(
            store: { isDemo.withLock { $0 } ? demo : season.store }, profile: { profile.withLock { $0 } },
            checkIns: { _ in .nothing }, clock: FitnessFixture.clock)
        let loader = ReviewLoader(source: source, make: WeekPage.of(ReviewFixture.lastWeek))
        await loader.loadIfOld()
        let distance = try #require(loader.page?.page.share.figures.first)
        #expect(distance.valueText.hasSuffix("km"))
        profile.withLock { $0.unitSystem = "IMPERIAL" }
        await loader.loadIfOld()
        #expect(loader.page?.page.share.figures.first?.valueText.hasSuffix("mi") == true)
        isDemo.withLock { $0 = true }
        await loader.loadIfOld()
        #expect(loader.phase == .ready && loader.page?.page.review.hasPlan == false && loader.reads == 3)
    }

    @Test("A saved plan that cannot be read is an error, not a week without a plan")
    func anUnreadablePlanFails() async throws {
        let store = try StrideStore.inMemory(.real)
        try store.savePlan(id: "broken", json: "{}", keepingPrevious: false)
        let loader = ReviewLoader(source: FitnessFixture.source(store), make: WeekPage.of(nil))
        await loader.load()
        #expect(loader.phase == .failed && loader.page == nil)
        await loader.retry()
        #expect(loader.phase == .failed && loader.reads == 2)
    }

    @Test("Two views that ask at once share one load")
    func oneLoadForTwo() async throws {
        let loader = HubReviews.loader(try ReviewFixture.source())
        async let first: Void = loader.load()
        async let second: Void = loader.load()
        _ = await (first, second)
        #expect(loader.reads == 1 && loader.phase == .ready)
    }

    @Test("Back a week and forward again follows today")
    func backAndForwardFollowsToday() throws {
        let last = try #require(try ReviewFixture.week().page)
        let next = try #require(last.next)
        #expect(last.target(next) == nil, "this week's Monday is not kept, so the page turns with the week")
        let previous = try #require(last.previous)
        #expect(last.target(previous) == previous)
    }

    @Test("Without any rows each page says why it is empty")
    func nothingStored() throws {
        let source = FitnessFixture.source(nil)
        let load = try #require(ReviewFixture.loaded(source) { try RunningLoadPages($0) }.page)
        for page in load.ranges.values {
            #expect(page.headline == nil && page.emptyText?.isEmpty == false)
        }
        let durability = try #require(ReviewFixture.loaded(source) { try $0.durability() }.page)
        #expect(durability.points.isEmpty && durability.text.contains("\(durability.runsMissing)"))
        #expect(ReviewFixture.loaded(source, WeekPage.of(nil)).page?.previous == nil)
        let hub = HubReviews.loader(source)
        hub.loadNow()
        for group in [MetricGroup.formLoad, .performance] {
            #expect(hub.tile(in: group)?.words.empty?.isEmpty == false)
        }
        #expect(hub.tile(in: .body) == nil && hub.tile(in: .history) == nil)
    }
}
