import Foundation
import GRDB
import StrideEngine
import Testing

@testable import Stride

/// The stubbed Garmin client for the sync tests (IOS-032): serves a fixed history from memory, the way Android's
/// `FakeGarminClient` does, and can fail, or hold a call open until the test releases it. No network.
actor StubGarminClient: GarminClient {
    private(set) var activities: [RecordedActivity]
    private(set) var wellness: [DailyWellness]
    /// The FIT file every run downloads (nil: a 404).
    var fit: Data?
    /// Thrown by the next ranged calls (activities and wellness).
    var failure: GarminError?
    /// Thrown for the detail of an activity that is not listed.
    private var unlistedDetail = GarminError.http(code: 404)
    /// Thrown by FIT downloads.
    var fitFailure: GarminError?
    private(set) var calls: [String] = []
    private var gate: CheckedContinuation<Void, Never>?
    private var holding = false
    private var entered: CheckedContinuation<Void, Never>?
    /// FIT downloads after this many wait at the gate too (nil: they never wait).
    private var holdFitAfter: Int?
    private var fitCalls = 0

    init(activities: [RecordedActivity], wellness: [DailyWellness], fit: Data?) {
        self.activities = activities
        self.wellness = wellness
        self.fit = fit
    }

    func set(failure: GarminError?) { self.failure = failure }

    func set(fitFailure: GarminError?) { self.fitFailure = fitFailure }

    func set(fit: Data?) { self.fit = fit }

    /// Replaces a served activity (an edit in Garmin Connect).
    func replace(_ activity: RecordedActivity) {
        activities = activities.map { $0.id == activity.id ? activity : $0 }
    }

    /// Stops listing an activity; its detail is then a 404 (deleted in Garmin Connect) or `answer`.
    func remove(_ id: Int64, detail answer: GarminError = .http(code: 404)) {
        activities.removeAll { $0.id == id }
        unlistedDetail = answer
    }

    /// The next ranged call waits until ``release()``.
    func hold() { holding = true }

    /// The FIT download after the first `count` waits until ``release()``.
    func holdFit(after count: Int) { holdFitAfter = count }

    /// Resumes once a call is waiting at the gate.
    func waitUntilHeld() async {
        if gate != nil { return }
        await withCheckedContinuation { entered = $0 }
    }

    func release() {
        holding = false
        gate?.resume()
        gate = nil
    }

    private func pass() async {
        guard holding else { return }
        await withCheckedContinuation { continuation in
            gate = continuation
            entered?.resume()
            entered = nil
        }
    }

    func exchangeToken(apiKey: Secret?) async throws(GarminError) -> GarminAccessToken {
        throw GarminError.keyMissing
    }

    func activities(from start: GarminDay, to end: GarminDay) async throws(GarminError) -> [RecordedActivity] {
        calls.append("activities \(start) \(end)")
        await pass()
        if let failure { throw failure }
        return activities.filter { activity in
            let day = StoreDates.localDate(
                startEpochSec: activity.startEpochSec, timeZone: activity.timeZone, fallback: .gmt)
            return day >= start.description && day <= end.description
        }
    }

    func activityDetail(id: Int64) async throws(GarminError) -> RecordedActivity {
        guard let activity = activities.first(where: { $0.id == id }) else { throw unlistedDetail }
        return activity
    }

    func fitFile(activityID: Int64) async throws(GarminError) -> Data {
        calls.append("fit \(activityID)")
        if let holdFitAfter, fitCalls == holdFitAfter { holding = true }
        fitCalls += 1
        await pass()
        if let fitFailure { throw fitFailure }
        guard let fit else { throw GarminError.http(code: 404) }
        return fit
    }

    func wellness(from start: GarminDay, to end: GarminDay) async throws(GarminError) -> [DailyWellness] {
        calls.append("wellness \(start) \(end)")
        if let failure { throw failure }
        return wellness.filter { $0.date >= start.description && $0.date <= end.description }
    }

    func clearToken() async {}
}

/// A scratch database, preferences suite, pinned clock and syncer over a ``StubGarminClient``.
@MainActor
struct SyncHarness {
    /// The day the demo season (and so the stub's history) ends on.
    static let today = "2026-12-10"
    static let now = Date(timeIntervalSince1970: 1_796_904_000)  // 2026-12-10T12:00:00Z

    let directory: URL
    let suiteName: String
    let holder: StoreHolder
    let preferences: SyncPreferences
    let demo: DemoPreferences
    let clock: StrideClock
    let status = SyncStatus()
    let lock = SyncLock()
    let client: StubGarminClient
    let syncer: GarminSyncer

    /// The demo season as Garmin would answer it: summaries without streams (the FIT step fetches them).
    static func garminHistory() throws -> ([RecordedActivity], [DailyWellness]) {
        let season = try StrideEngine.shared.demoSeason(today: today)
        let activities = season.activities.map(\.activity).map { run in
            RecordedActivity(
                id: run.id, name: run.name, sport: run.sport, startEpochSec: run.startEpochSec,
                timeZone: run.timeZone, durationSec: run.durationSec, movingTimeSec: run.movingTimeSec,
                distanceM: run.distanceM, elevationGainM: run.elevationGainM, avgHr: run.avgHr, maxHr: run.maxHr,
                avgSpeedMps: run.avgSpeedMps, maxSpeedMps: run.maxSpeedMps, avgCadenceSpm: run.avgCadenceSpm,
                calories: run.calories, source: "GARMIN", hasStreams: false, isRaceFlagged: run.isRaceFlagged)
        }
        return (activities, season.wellness)
    }

    /// A 28-day sync window keeps the FIT step to a few weeks of runs.
    init(windowDays: Int = 28, fit: Data? = nil, adapter: any PlanAdapting = NoPlanAdaptation()) throws {
        directory = FileManager.default.temporaryDirectory.appending(
            component: "SyncTests-\(UUID().uuidString)", directoryHint: .isDirectory)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        suiteName = "SyncTests-\(UUID().uuidString)"
        let defaults = try #require(UserDefaults(suiteName: suiteName))
        holder = try StoreHolder(mode: .real, directory: directory)
        preferences = SyncPreferences(defaults: defaults)
        preferences.windowDays = windowDays
        demo = DemoPreferences(defaults: defaults)
        clock = .pinned(at: Self.now, zone: .gmt)
        let (activities, wellness) = try Self.garminHistory()
        let fitData = try fit ?? GarminFixtures.data("fit/easy-run-30min.fit")
        client = StubGarminClient(activities: activities, wellness: wellness, fit: fitData)
        syncer = GarminSyncer(
            client: client, holder: holder, preferences: preferences, demo: demo, clock: clock, status: status,
            lock: lock, adapter: adapter)
    }

    var store: StrideStore { holder.current }

    func count<Record: StoreRecord>(_ type: Record.Type) throws -> Int {
        try store.read { db in try Record.fetchCount(db) }
    }

    /// Saves the plan pinned by sync-recompute.json (it starts inside the demo season).
    func savePlan() throws -> TrainingPlan {
        let plan = try TrainingPlan(json: SyncGolden.planJSON())
        try store.savePlan(id: plan.id, json: plan.json, keepingPrevious: false)
        return plan
    }

    func remove() {
        UserDefaults(suiteName: suiteName)?.removePersistentDomain(forName: suiteName)
        try? FileManager.default.removeItem(at: directory)
    }
}

/// contracts/science-golden/sync-recompute.json, written by core:shared and replayed by Android's Room path.
enum SyncGolden {
    static let url = URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent()  // Sync
        .deletingLastPathComponent()  // StrideTests
        .deletingLastPathComponent()  // ios
        .deletingLastPathComponent()  // repo root
        .appendingPathComponent("contracts/science-golden/sync-recompute.json")

    static func onlyCase() throws -> [String: Any] {
        let root = try #require(try JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
        let cases = try #require(root["cases"] as? [[String: Any]])
        return try #require(cases.first)
    }

    static func input() throws -> [String: Any] {
        try #require(try onlyCase()["input"] as? [String: Any])
    }

    static func planJSON() throws -> String {
        let plan = try #require(try input()["plan"])
        return try #require(String(bytes: try JSONSerialization.data(withJSONObject: plan), encoding: .utf8))
    }

    /// Mismatches between two JSON trees: strings and booleans exactly, numbers within 1e-6 relative (Kotlin/Native
    /// and the JVM may differ in the last bits of a transcendental), absent == null.
    static func diff(_ expected: Any, _ actual: Any, _ path: String = "$") -> [String] {
        if expected is NSNull || actual is NSNull {
            return expected is NSNull && actual is NSNull ? [] : ["\(path): expected \(expected), got \(actual)"]
        }
        if let want = expected as? [String: Any], let got = actual as? [String: Any] {
            return Set(want.keys).union(got.keys).sorted().flatMap { key in
                diff(want[key] ?? NSNull(), got[key] ?? NSNull(), "\(path).\(key)")
            }
        }
        if let want = expected as? [Any], let got = actual as? [Any] {
            guard want.count == got.count else { return ["\(path): expected \(want.count) items, got \(got.count)"] }
            return zip(want, got).enumerated().flatMap { index, pair in diff(pair.0, pair.1, "\(path)[\(index)]") }
        }
        if let want = expected as? String, let got = actual as? String {
            return want == got ? [] : ["\(path): expected \"\(want)\", got \"\(got)\""]
        }
        if let want = expected as? NSNumber, let got = actual as? NSNumber {
            let isBool = { (number: NSNumber) in CFGetTypeID(number) == CFBooleanGetTypeID() }
            if isBool(want) || isBool(got) {
                let same = isBool(want) && isBool(got) && want.boolValue == got.boolValue
                return same ? [] : ["\(path): expected \(want), got \(got)"]
            }
            let (wanted, value) = (want.doubleValue, got.doubleValue)
            let close = abs(wanted - value) <= 1e-9 || abs(wanted - value) <= 1e-6 * max(abs(wanted), abs(value))
            return close ? [] : ["\(path): expected \(wanted), got \(value)"]
        }
        return ["\(path): expected \(expected), got \(actual)"]
    }
}
