import CryptoKit
import Foundation
import GRDB
import Testing

@testable import Stride

/// Demo mode (IOS-026): the shared season fills the demo database, a pinned clock makes it identical run to run,
/// it matches `demo-season.json`, and leaving demo mode returns to the untouched real database.
@Suite("DemoMode")
struct DemoModeTests {
    /// The golden's day, pinned the way a UI test or Maestro flow pins it.
    static let pinnedArguments = ["Stride", "-StrideNow", "2026-12-10T12:00:00Z", "-StrideDemo"]

    // MARK: - Launch arguments

    @Test("-StrideNow pins the clock, in UTC unless -StrideTimeZone says otherwise")
    func launchArgumentsPinTheClock() throws {
        let pinned = LaunchOptions(arguments: Self.pinnedArguments)
        #expect(pinned.demo)
        #expect(pinned.clock.today == "2026-12-10")
        #expect(pinned.clock.now == pinned.clock.now)
        #expect(pinned.clock.zone.secondsFromGMT() == 0)

        let auckland = LaunchOptions(arguments: Self.pinnedArguments + ["-StrideTimeZone", "Pacific/Auckland"])
        #expect(auckland.clock.today == "2026-12-11")

        let fractional = LaunchOptions(arguments: ["Stride", "-StrideNow", "2026-12-10T23:30:00.250-02:00"])
        #expect(fractional.clock.today == "2026-12-11")

        let none = LaunchOptions(arguments: ["Stride"])
        #expect(none.now == nil)
        #expect(!none.demo)
        #expect(LaunchOptions(arguments: ["Stride", "-StrideNow", "yesterday"]).now == nil)
    }

    // MARK: - Determinism

    @Test("With the pinned clock, two runs produce identical database contents")
    func pinnedRunsAreIdentical() throws {
        let first = try Harness(arguments: Self.pinnedArguments)
        defer { first.remove() }
        let second = try Harness(arguments: Self.pinnedArguments)
        defer { second.remove() }

        try first.demo.enter()
        try second.demo.enter()
        let digest = try DatabaseDigest.sha256(first.holder.current)
        #expect(try first.holder.current.read { db in try ActivityRecord.fetchCount(db) } > 0)
        #expect(digest == (try DatabaseDigest.sha256(second.holder.current)))

        // Leaving and entering again rebuilds the same rows.
        try first.demo.exit()
        try first.demo.enter()
        #expect(digest == (try DatabaseDigest.sha256(first.holder.current)))
    }

    // MARK: - Parity with demo-season.json

    @Test("The demo database holds exactly the season in demo-season.json")
    func demoSeasonMatchesGolden() throws {
        let golden = try DemoGolden.load()
        let harness = try Harness(
            arguments: ["Stride", "-StrideNow", "\(golden.today)T12:00:00Z", "-StrideTimeZone", "Europe/London"])
        defer { harness.remove() }
        try harness.demo.enter()

        let store = harness.holder.current
        let activities = try store.read { db in try ActivityRecord.order(Column("id")).fetchAll(db) }
        let laps = try store.read { db in try LapRecord.fetchAll(db) }
        let streams = try store.read { db in try StreamRecord.fetchAll(db) }
        let wellness = try store.read { db in try DailyWellnessRecord.order(Column("date")).fetchAll(db) }

        var failures: [String] = []
        // The golden lists activities in generator order (not by id): pair them with rows by id.
        let keyed = golden.activities.map { activity in
            ((activity["id"] as? NSNumber)?.int64Value ?? -1, activity)
        }
        let goldenById = Dictionary(keyed) { first, _ in first }
        #expect(goldenById.count == golden.activities.count)
        #expect(Set(activities.map(\.id)) == Set(goldenById.keys))
        for row in activities {
            let label = "activity \(row.id)"
            guard let expected = goldenById[row.id] else {
                failures.append("\(label): not in the golden")
                continue
            }
            failures += DemoGolden.diff(expected, Self.fields(of: row), label)
            #expect(row.source == "DEMO")
            let rowLaps = laps.filter { $0.activityId == row.id }
            let lapTotals = try #require(expected["laps"] as? [String: Any])
            failures += DemoGolden.diff(lapTotals, ["count": rowLaps.count], label + " laps")
            failures += DemoGolden.diff(
                lapTotals, ["distanceM": rowLaps.map(\.distanceM).reduce(0, +)], label + " laps", tolerance: 1e-9)
            failures += Self.streamDiff(expected["streams"], streams.first { $0.activityId == row.id }, label)
        }
        let expectedWellness = golden.wellness
        #expect(wellness.count == expectedWellness.count)
        for (row, expected) in zip(wellness, expectedWellness) {
            failures += DemoGolden.diff(expected, Self.fields(of: row), "wellness \(row.date)")
        }
        // The season ends on the pinned day.
        #expect(wellness.last?.date == golden.today)
        #expect(failures.isEmpty, "\(failures.prefix(20).joined(separator: "\n"))")
    }

    // MARK: - Turning it off

    @Test("Leaving demo mode reopens the untouched real database and deletes the demo file")
    func exitReturnsToRealDatabase() throws {
        let harness = try Harness(arguments: Self.pinnedArguments)
        defer { harness.remove() }
        let real = Self.realActivity
        try harness.holder.current.write { db in try real.insert(db) }

        try harness.demo.enter()
        #expect(harness.demo.isOn)
        #expect(harness.holder.mode == .demo)
        let demoRows = try harness.holder.current.read { db in try ActivityRecord.fetchAll(db) }
        #expect(!demoRows.isEmpty)
        #expect(!demoRows.contains { $0.id == real.id })
        #expect(demoRows.allSatisfy { $0.source == "DEMO" })

        try harness.demo.exit()
        #expect(!harness.demo.isOn)
        #expect(harness.holder.mode == .real)
        #expect(try harness.holder.current.read { db in try ActivityRecord.fetchAll(db) } == [real])
        #expect(try harness.holder.current.read { db in try DailyWellnessRecord.fetchCount(db) } == 0)
        let demoFile = StoreFiles.databaseURL(.demo, in: harness.directory)
        #expect(!FileManager.default.fileExists(atPath: demoFile.path(percentEncoded: false)))
    }

    @Test("An empty real database stays empty after a demo session")
    func emptyRealDatabaseStaysEmpty() throws {
        let harness = try Harness(arguments: Self.pinnedArguments)
        defer { harness.remove() }
        try harness.demo.enter()
        try harness.demo.exit()
        #expect(try harness.holder.current.read { db in try ActivityRecord.fetchCount(db) } == 0)
    }

    // MARK: - Restoring at launch

    @Test("Restore reopens the same demo data on the same day and does nothing when demo mode is off")
    func restoreReopensDemo() throws {
        let harness = try Harness(arguments: Self.pinnedArguments)
        defer { harness.remove() }
        try harness.demo.restore()
        #expect(harness.holder.mode == .real)

        try harness.demo.enter()
        let digest = try DatabaseDigest.sha256(harness.holder.current)

        // A relaunch: a new holder opens the real database, restore switches back.
        let relaunched = try harness.relaunch(arguments: Self.pinnedArguments)
        try relaunched.demo.restore()
        #expect(relaunched.holder.mode == .demo)
        #expect(digest == (try DatabaseDigest.sha256(relaunched.holder.current)))
    }

    @Test("Restore on a later day rebuilds the season to end on that day")
    func restoreOnLaterDayRebuilds() throws {
        let harness = try Harness(arguments: Self.pinnedArguments)
        defer { harness.remove() }
        try harness.demo.enter()

        let nextDay = try harness.relaunch(arguments: ["Stride", "-StrideNow", "2026-12-11T12:00:00Z"])
        try nextDay.demo.restore()
        #expect(nextDay.holder.mode == .demo)
        #expect(nextDay.preferences.seasonDay == "2026-12-11")
        let last = try nextDay.holder.current.read { db in
            try DailyWellnessRecord.order(Column("date").desc).fetchOne(db)
        }
        #expect(last?.date == "2026-12-11")
    }

    @Test("Entering demo mode runs the recompute, so the daily series ends today (IOS-044)")
    func enterFillsTheDailySeries() throws {
        let harness = try Harness(arguments: Self.pinnedArguments)
        defer { harness.remove() }
        try harness.demo.enter()
        let last = try harness.holder.current.read { db in
            try DailyLoadRecord.order(Column("date").desc).fetchOne(db)
        }
        #expect(last?.date == "2026-12-10")
        #expect(try harness.holder.current.read { db in try ActivityMetricsRecord.fetchCount(db) } > 0)
    }

    @Test("-StrideDemo starts in demo mode; without it, start only restores")
    func startHonoursTheDemoArgument() throws {
        let plain = try Harness(arguments: ["Stride", "-StrideNow", "2026-12-10T12:00:00Z"])
        defer { plain.remove() }
        try plain.demo.start(with: LaunchOptions(arguments: ["Stride", "-StrideNow", "2026-12-10T12:00:00Z"]))
        #expect(!plain.demo.isOn)
        #expect(plain.holder.mode == .real)

        let demo = try Harness(arguments: Self.pinnedArguments)
        defer { demo.remove() }
        try demo.demo.start(with: LaunchOptions(arguments: Self.pinnedArguments))
        #expect(demo.demo.isOn)
        #expect(demo.holder.mode == .demo)
        #expect(demo.preferences.seasonDay == "2026-12-10")
    }

    // MARK: - Helpers

    static let realActivity = ActivityRecord(
        id: 1, name: "My own run", sport: "RUN", startEpochSec: 1_764_662_400, localDate: "2025-12-02",
        timeZone: "Europe/London", durationSec: 1_800, movingTimeSec: 1_790, distanceM: 5_000,
        elevationGainM: nil, avgHr: nil, maxHr: nil, avgSpeedMps: nil, maxSpeedMps: nil, avgCadenceSpm: nil,
        calories: nil, source: "GARMIN", hasStreams: false, isRaceFlagged: false)

    /// The golden's activity summary keys, read from the stored row.
    static func fields(of row: ActivityRecord) -> [String: Any?] {
        [
            "id": row.id, "name": row.name, "sport": row.sport, "startEpochSec": row.startEpochSec,
            "timeZone": row.timeZone, "durationSec": row.durationSec, "movingTimeSec": row.movingTimeSec,
            "distanceM": row.distanceM, "elevationGainM": row.elevationGainM, "avgHr": row.avgHr,
            "maxHr": row.maxHr, "avgSpeedMps": row.avgSpeedMps, "maxSpeedMps": row.maxSpeedMps,
            "avgCadenceSpm": row.avgCadenceSpm, "calories": row.calories, "source": row.source,
            "hasStreams": row.hasStreams, "isRaceFlagged": row.isRaceFlagged,
        ]
    }

    static func fields(of row: DailyWellnessRecord) -> [String: Any?] {
        [
            "date": row.date, "restingHr": row.restingHr, "hrvLastNightMs": row.hrvLastNightMs,
            "hrvWeeklyAvgMs": row.hrvWeeklyAvgMs, "hrvStatus": row.hrvStatus, "sleepSec": row.sleepSec,
            "sleepScore": row.sleepScore, "stressAvg": row.stressAvg, "bodyBatteryHigh": row.bodyBatteryHigh,
            "bodyBatteryLow": row.bodyBatteryLow, "steps": row.steps, "weightKg": row.weightKg,
            "source": row.source,
        ]
    }

    /// Each golden stream digest (count, first, last) against the stored,
    /// float32-packed channel; a missing golden means no stream row.
    static func streamDiff(_ golden: Any?, _ row: StreamRecord?, _ label: String) -> [String] {
        guard let golden = golden as? [String: Any] else {
            return row == nil ? [] : ["\(label): unexpected stream row"]
        }
        guard let row else { return ["\(label): stream row missing"] }
        let channels: [String: Data?] = [
            "timeSec": row.timeSec, "heartRate": row.heartRate, "speedMps": row.speedMps,
            "distanceM": row.distanceM, "altitudeM": row.altitudeM, "cadenceSpm": row.cadenceSpm,
        ]
        var failures: [String] = []
        for (name, data) in channels {
            let context = "\(label) stream \(name)"
            guard let digest = golden[name] as? [String: Any] else {
                if data != nil { failures.append("\(context): unexpected channel") }
                continue
            }
            guard let data else {
                failures.append("\(context): channel missing")
                continue
            }
            let samples = StreamCodec.decode(data)
            failures += DemoGolden.diff(digest, ["count": samples.count], context)
            // Stored as float32, as on Android: compare to float32 precision.
            failures += DemoGolden.diff(
                digest, ["first": samples.first, "last": samples.last], context, tolerance: 1e-6)
        }
        if (golden["timeSec"] as? [String: Any])?["count"] as? Int != row.sampleCount {
            failures.append("\(label): sampleCount \(row.sampleCount)")
        }
        return failures
    }
}

/// A scratch store directory, preferences suite and demo controller.
private struct Harness {
    let directory: URL
    let suiteName: String
    let holder: StoreHolder
    let preferences: DemoPreferences
    let demo: DemoMode

    init(arguments: [String]) throws {
        let directory = FileManager.default.temporaryDirectory.appending(
            component: "DemoModeTests-\(UUID().uuidString)", directoryHint: .isDirectory)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        try self.init(directory: directory, suiteName: "DemoModeTests-\(UUID().uuidString)", arguments: arguments)
    }

    private init(directory: URL, suiteName: String, arguments: [String]) throws {
        self.directory = directory
        self.suiteName = suiteName
        let defaults = try #require(UserDefaults(suiteName: suiteName))
        holder = try StoreHolder(mode: .real, directory: directory)
        preferences = DemoPreferences(defaults: defaults)
        demo = DemoMode(
            holder: holder, preferences: preferences, clock: LaunchOptions(arguments: arguments).clock,
            syncPreferences: SyncPreferences(defaults: defaults))
    }

    /// The same files and preferences opened again, as after a relaunch.
    func relaunch(arguments: [String]) throws -> Harness {
        try Harness(directory: directory, suiteName: suiteName, arguments: arguments)
    }

    func remove() {
        UserDefaults(suiteName: suiteName)?.removePersistentDomain(forName: suiteName)
        try? FileManager.default.removeItem(at: directory)
    }
}

/// A SHA-256 over every row of every table, in a fixed order, so two
/// databases hash equal only if they hold the same values.
enum DatabaseDigest {
    static func sha256(_ store: StrideStore) throws -> Data {
        try store.read { db in
            var hasher = SHA256()
            let tables = try String.fetchAll(
                db,
                sql: """
                    SELECT name FROM sqlite_master WHERE type = 'table'
                    AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'grdb_%' ORDER BY name
                    """)
            for table in tables {
                hasher.update(data: Data("table \(table)\n".utf8))
                let columns = try db.columns(in: table).count
                let order = (1...columns).map { "\($0)" }.joined(separator: ", ")
                let sql = "SELECT * FROM \(table.quotedDatabaseIdentifier) ORDER BY \(order)"
                let rows = try Row.fetchCursor(db, sql: sql)
                while let row = try rows.next() {
                    for value in row.databaseValues {
                        hasher.update(data: bytes(value))
                    }
                    hasher.update(data: Data("\n".utf8))
                }
            }
            return Data(hasher.finalize())
        }
    }

    private static func bytes(_ value: DatabaseValue) -> Data {
        switch value.storage {
        case .null:
            Data("N;".utf8)
        case .int64(let int):
            Data("I\(int);".utf8)
        case .double(let double):
            Data("D\(double.bitPattern);".utf8)
        case .string(let string):
            Data("S\(string.utf8.count):\(string);".utf8)
        case .blob(let blob):
            Data("B\(blob.count):".utf8) + blob
        }
    }
}

/// `contracts/science-golden/demo-season.json`, read from the repository (the
/// simulator runs on the Mac's file system), and the comparison rules of the
/// engine's golden tests: strings and booleans exactly, numbers within a
/// tolerance, absent == null.
enum DemoGolden {
    static let url = URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent()  // Demo
        .deletingLastPathComponent()  // StrideTests
        .deletingLastPathComponent()  // ios
        .deletingLastPathComponent()  // repository root
        .appending(path: "contracts/science-golden/demo-season.json")

    struct Season {
        let today: String
        let activities: [[String: Any]]
        let wellness: [[String: Any]]
    }

    static func load() throws -> Season {
        let root = try #require(
            try JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
        let cases = try #require(root["cases"] as? [[String: Any]])
        // The default-seed case: the one both apps load (the facade's nil seed).
        let first = try #require(cases.first)
        let input = try #require(first["input"] as? [String: Any])
        let output = try #require(first["output"] as? [String: Any])
        return Season(
            today: try #require(input["today"] as? String),
            activities: try #require(output["activities"] as? [[String: Any]]),
            wellness: try #require(output["wellness"] as? [[String: Any]]))
    }

    /// Mismatches between the golden's values and `actual` for every key of `actual`.
    static func diff(
        _ golden: [String: Any], _ actual: [String: Any?], _ label: String, tolerance: Double = 0
    ) -> [String] {
        actual.sorted { $0.key < $1.key }.compactMap { key, value in
            let expected = golden[key]
            return same(expected, value, tolerance: tolerance)
                ? nil : "\(label).\(key): expected \(String(describing: expected)), got \(String(describing: value))"
        }
    }

    private static func same(_ expected: Any?, _ actual: Any?, tolerance: Double) -> Bool {
        if expected == nil || expected is NSNull { return actual == nil }
        guard let actual else { return false }
        if let text = expected as? String { return (actual as? String) == text }
        guard let number = expected as? NSNumber else { return false }
        switch actual {
        case let flag as Bool:
            return number.boolValue == flag
        case let int as Int64:
            return number.int64Value == int
        case let int as Int:
            return number.intValue == int
        case let double as Double:
            let gap = abs(number.doubleValue - double)
            return gap <= tolerance * max(1, abs(double))
        default:
            return false
        }
    }
}
