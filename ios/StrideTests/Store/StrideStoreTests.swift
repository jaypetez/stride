import Foundation
import GRDB
import StrideEngine
import Testing

@testable import Stride

/// The on-device database (IOS-024): the schema mirrors Room's latest
/// version, the file is protected and kept out of backup, and demo and real data
/// never mix. `StoreMigrationTests` upgrades databases with rows in them.
@Suite("StrideStore")
struct StrideStoreTests {
    // MARK: - Schema parity with Room

    @Test("Each migration reaches the matching Room schema version", arguments: 1...StoreSchema.roomVersion)
    func migrationMatchesRoom(version: Int) throws {
        let queue = try DatabaseQueue()
        try StoreSchema.migrator().migrate(queue, upTo: "v\(version)")
        let room = try RoomSchema.load(version: version)
        #expect(room.database.version == version)
        try queue.read { db in
            let live = try LiveSchema.tableNames(db).subtracting(StoreSchema.iosOnlyTables)
            #expect(live == Set(room.tables.keys))
            for (table, expected) in room.tables {
                let actual = try LiveSchema.shape(of: table, in: db)
                #expect(actual == expected, "table \(table)")
            }
        }
    }

    @Test("The migrations are one per Room version, with the iOS-only ones in the order they shipped")
    func migrationIdentifiers() throws {
        let store = try StrideStore.inMemory()
        let applied = try store.read { db in try StoreSchema.migrator().completedMigrations(db) }
        #expect(applied == StoreSchema.allMigrationIdentifiers)
        #expect(Set(applied) == Set(StoreSchema.migrationIdentifiers + StoreSchema.iosMigrationIdentifiers))
        #expect(StoreSchema.migrationIdentifiers.count == StoreSchema.roomVersion)
        #expect(applied.count == StoreSchema.roomVersion + StoreSchema.iosMigrationIdentifiers.count)
    }

    @Test("Every table has a record type whose columns are exactly the table's")
    func recordsCoverEveryTable() throws {
        let store = try StrideStore.inMemory()
        let room = try RoomSchema.load(version: StoreSchema.roomVersion)
        let samples = StoreSamples.all
        let recordTables = Set(samples.map { type(of: $0).databaseTableName })
        #expect(recordTables == Set(room.tables.keys).union(StoreSchema.iosOnlyTables))
        try store.read { db in
            for sample in samples {
                let table = type(of: sample).databaseTableName
                let columns = try db.columns(in: table).map(\.name)
                let encoded = try sample.databaseDictionary.keys
                #expect(Set(encoded) == Set(columns), "record for \(table)")
            }
        }
    }

    @Test("Every record round-trips through its table unchanged")
    func recordsRoundTrip() throws {
        let store = try StrideStore.inMemory()
        try store.write { db in
            for sample in StoreSamples.all {
                let unchanged = try Self.roundTrips(sample, in: db)
                #expect(unchanged, "\(type(of: sample))")
            }
        }
    }

    private static func roundTrips<Record: StoreRecord>(_ record: Record, in db: Database) throws -> Bool {
        try record.insert(db)
        return try Record.fetchAll(db) == [record]
    }

    @Test("Deleting an activity deletes its laps, streams, metrics and route, as Room's foreign keys do")
    func cascadeDelete() throws {
        let store = try StrideStore.inMemory()
        try store.write { db in
            for sample in StoreSamples.all {
                try sample.insert(db)
            }
            _ = try ActivityRecord.deleteOne(db, key: StoreSamples.activity.id)
        }
        let counts = try store.read { db in
            [
                try LapRecord.fetchCount(db),
                try StreamRecord.fetchCount(db),
                try ActivityMetricsRecord.fetchCount(db),
                try RaceResultRecord.fetchCount(db),
                try BestEffortRecord.fetchCount(db),
                try RouteRecord.fetchCount(db),
                try DailyWellnessRecord.fetchCount(db),
            ]
        }
        // Children of the activity are gone; the wellness day has no parent.
        #expect(counts == [0, 0, 0, 0, 0, 0, 1])
    }

    // MARK: - Files at rest

    @Test("The database file is protected until first unlock and excluded from backup")
    func fileProtectionAndBackup() throws {
        let directory = try TemporaryDirectory()
        defer { directory.remove() }
        let store = try StrideStore.open(.real, in: directory.url)
        let url = try #require(store.url)
        #expect(url.lastPathComponent == "stride.sqlite")
        #expect(StoreFiles.protection == .completeUntilFirstUserAuthentication)

        for item in [url, directory.url] {
            let path = item.path(percentEncoded: false)
            #if !targetEnvironment(simulator)
                // The simulator has no Data Protection and reports no class for
                // any file, so the class is read back only on a device; the
                // simulator run checks the class StoreFiles applies (above).
                let attributes = try FileManager.default.attributesOfItem(atPath: path)
                let protection = attributes[.protectionKey] as? FileProtectionType
                #expect(protection == .completeUntilFirstUserAuthentication, "\(item.lastPathComponent)")
            #endif
            let values = try URL(filePath: path).resourceValues(forKeys: [.isExcludedFromBackupKey])
            #expect(values.isExcludedFromBackup == true, "\(item.lastPathComponent)")
        }
    }

    @Test("Demo and real data live in separate files and never mix")
    func demoAndRealAreSeparate() throws {
        let directory = try TemporaryDirectory()
        defer { directory.remove() }
        let holder = try StoreHolder(mode: .real, directory: directory.url)
        var real = StoreSamples.activity
        real.id = 1
        try holder.current.write { db in try real.insert(db) }

        try holder.switchTo(.demo)
        #expect(holder.mode == .demo)
        #expect(holder.current.url?.lastPathComponent == "stride-demo.sqlite")
        #expect(try holder.current.read { db in try ActivityRecord.fetchCount(db) } == 0)
        var demo = StoreSamples.activity
        demo.id = 2
        try holder.current.write { db in try demo.insert(db) }

        try holder.switchTo(.real)
        #expect(try holder.current.read { db in try ActivityRecord.fetchAll(db) } == [real])

        try holder.switchTo(.demo)
        #expect(try holder.current.read { db in try ActivityRecord.fetchAll(db) } == [demo])

        try holder.discardDemo()
        #expect(holder.mode == .real)
        let demoPath = StoreFiles.databaseURL(.demo, in: directory.url).path(percentEncoded: false)
        #expect(FileManager.default.fileExists(atPath: demoPath) == false)
        #expect(try holder.current.read { db in try ActivityRecord.fetchAll(db) } == [real])
    }

    // MARK: - Sync upserts

    @Test("A day synced again without an endpoint's fields keeps what an earlier sync stored (#931)")
    func wellnessUpsertKeepsStoredFields() throws {
        let store = try StrideStore.inMemory()
        let full = StoreSamples.wellness
        _ = try store.upsertWindow(
            [],
            wellness: [
                DailyWellness(
                    date: full.date, restingHr: full.restingHr, hrvLastNightMs: full.hrvLastNightMs,
                    hrvWeeklyAvgMs: full.hrvWeeklyAvgMs, hrvStatus: full.hrvStatus, sleepSec: full.sleepSec,
                    sleepScore: full.sleepScore, stressAvg: full.stressAvg, bodyBatteryHigh: full.bodyBatteryHigh,
                    bodyBatteryLow: full.bodyBatteryLow, steps: full.steps, weightKg: full.weightKg,
                    source: full.source)
            ], fallbackZone: .gmt)

        // The HRV and sleep endpoints failed this time: only the daily summary answered, with a new resting HR.
        let partial = DailyWellness(
            date: full.date, restingHr: 52, hrvLastNightMs: nil, hrvWeeklyAvgMs: nil, hrvStatus: nil, sleepSec: nil,
            sleepScore: nil, stressAvg: nil, bodyBatteryHigh: nil, bodyBatteryLow: nil, steps: nil, weightKg: nil,
            source: full.source)
        _ = try store.upsertWindow([], wellness: [partial], fallbackZone: .gmt)

        var expected = full
        expected.restingHr = 52
        // A sync never writes Android's Health Connect note.
        expected.healthConnectFields = nil
        #expect(try store.read { db in try DailyWellnessRecord.fetchAll(db) } == [expected])
    }

    // MARK: - Saved plan

    @Test("A re-plan keeps one previous revision, undo restores it, and old progress is cleared")
    func savedPlanRevisions() throws {
        let store = try StrideStore.inMemory()
        #expect(try store.savedPlan() == nil)

        try store.savePlan(id: "plan-a", json: #"{"id":"plan-a"}"#, keepingPrevious: false)
        try store.write { db in
            try Self.progress(planId: "plan-a").insert(db)
            try Self.progress(planId: "plan-old").insert(db)
        }
        try store.savePlan(id: "plan-a", json: #"{"id":"plan-a","rev":1}"#, keepingPrevious: false)
        #expect(try store.previousPlan() == nil)
        #expect(try store.read { db in try PlanProgressRecord.fetchAll(db).map(\.planId) } == ["plan-a"])

        try store.savePlan(id: "plan-b", json: #"{"id":"plan-b"}"#, keepingPrevious: true)
        #expect(try store.savedPlan()?.planId == "plan-b")
        #expect(try store.previousPlan()?.planJson == #"{"id":"plan-a","rev":1}"#)
        #expect(try store.read { db in try PlanProgressRecord.fetchCount(db) } == 0)

        let restored = try store.restorePreviousPlan()
        #expect(restored?.planId == "plan-a")
        #expect(try store.savedPlan()?.planJson == #"{"id":"plan-a","rev":1}"#)
        #expect(try store.previousPlan() == nil)
        #expect(try store.restorePreviousPlan() == nil)

        try store.write { db in try Self.progress(planId: "plan-a").insert(db) }
        try store.deletePlan()
        #expect(try store.savedPlan() == nil)
        #expect(try store.read { db in try PlanProgressRecord.fetchCount(db) } == 0)
        #expect(try store.deletedPlan() == nil)
    }

    @Test("A deleted plan can be brought back until another plan is saved, and nothing reads it meanwhile")
    func deletedPlan() throws {
        let store = try StrideStore.inMemory()
        #expect(try !store.deletePlanForUndo() && !store.restoreDeletedPlan())
        try store.savePlan(id: "plan-a", json: #"{"id":"plan-a"}"#, keepingPrevious: false)
        try store.savePlan(id: "plan-a", json: #"{"id":"plan-a","rev":2}"#, state: "second", keepingPrevious: true)
        try store.write { db in try Self.progress(planId: "plan-a").insert(db) }
        let saved = try store.savedPlan()

        #expect(try store.deletePlanForUndo())
        #expect(try store.savedPlan() == nil && store.previousPlan() == nil)
        #expect(try store.read { db in try PlanProgressRecord.fetchCount(db) } == 0)
        #expect(try store.deletedPlan()?.planId == "plan-a")

        #expect(try store.restoreDeletedPlan())
        #expect(try store.savedPlan() == saved)
        #expect(try store.previousPlan()?.planJson == #"{"id":"plan-a"}"#)
        #expect(try store.read { db in try PlanProgressRecord.fetchAll(db).map(\.planId) } == ["plan-a"])
        #expect(try store.read { db in try SavedPlanRecord.fetchCount(db) } == 2)

        try store.deletePlanForUndo()
        try store.savePlan(id: "plan-b", json: #"{"id":"plan-b"}"#, keepingPrevious: false)
        #expect(try store.deletedPlan() == nil && !store.restoreDeletedPlan())
        #expect(try store.read { db in try SavedPlanRecord.fetchCount(db) } == 1)

        // Deleted for good, as all data is.
        try store.deletePlanForUndo()
        try store.deletePlan()
        #expect(try store.deletedPlan() == nil)
    }

    @Test("Each revision keeps its adaptation state, and undo stores the state the engine gives")
    func savedPlanStates() throws {
        let store = try StrideStore.inMemory()
        try store.savePlan(id: "plan-a", json: #"{"id":"plan-a"}"#, state: "first", keepingPrevious: false)
        try store.savePlanState("first, checked")
        #expect(try store.savedPlan()?.stateJson == "first, checked")

        try store.savePlan(id: "plan-a", json: #"{"id":"plan-a","rev":2}"#, state: "second", keepingPrevious: true)
        #expect(try store.previousPlan()?.stateJson == "first, checked")

        let restored = try store.restorePreviousPlan(json: #"{"id":"plan-a","rev":3}"#, state: "undone")
        #expect(restored?.stateJson == "undone")
        #expect(try store.savedPlan()?.stateJson == "undone")
        #expect(try store.savedPlan()?.planJson == #"{"id":"plan-a","rev":3}"#)
    }

    private static func progress(planId: String) -> PlanProgressRecord {
        var record = StoreSamples.planProgress
        record.planId = planId
        return record
    }
}

/// A scratch directory under the temporary directory, removed by the test.
struct TemporaryDirectory {
    let url: URL

    init() throws {
        url = FileManager.default.temporaryDirectory.appending(
            component: "StrideStoreTests-\(UUID().uuidString)", directoryHint: .isDirectory)
        try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
    }

    func remove() {
        try? FileManager.default.removeItem(at: url)
    }
}
