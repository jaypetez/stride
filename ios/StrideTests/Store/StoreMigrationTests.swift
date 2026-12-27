import Foundation
import GRDB
import StrideEngine
import Testing

@testable import Stride

/// Upgrading a database with rows in it (IOS-113): from every version that was released or on `main`, every row and
/// every column is still there, and the schema is the one a new install gets and Room's latest.
@Suite("Store migrations")
struct StoreMigrationTests {
    /// The migrations an installed app may already have run, in the order they shipped. Never edit this list.
    private static let shipped = ["v1", "v2", "v3", "v4", "v5", "ios1", "v6"]

    @Test("The migrations that shipped keep their names and order")
    func shippedMigrationsStay() {
        #expect(Array(StoreSchema.allMigrationIdentifiers.prefix(Self.shipped.count)) == Self.shipped)
    }

    @Test(
        "From every earlier database, all rows stay and the schema is the latest",
        arguments: StoreSchema.allMigrationIdentifiers.dropLast())
    func upgradeKeepsEveryRow(from identifier: String) throws {
        let queue = try DatabaseQueue()
        let migrator = StoreSchema.migrator()
        try migrator.migrate(queue, upTo: identifier)
        let before = try queue.write { db in
            for sample in StoreSamples.all {
                try Self.insert(sample, in: db)
            }
            return try Self.contents(db)
        }
        #expect(before.values.allSatisfy { $0.rows.count == 1 }, "a row in every table of \(identifier)")

        try migrator.migrate(queue)

        let fresh = try StrideStore.inMemory()
        let room = try RoomSchema.load(version: StoreSchema.roomVersion).tables
        try queue.read { db in
            #expect(try migrator.completedMigrations(db) == StoreSchema.allMigrationIdentifiers)
            for (table, stored) in before {
                let after = try Self.rows(of: table, columns: stored.columns, in: db)
                #expect(after == stored.rows, "rows of \(table)")
            }
            let tables = try LiveSchema.tableNames(db)
            #expect(tables == Set(room.keys).union(StoreSchema.iosOnlyTables))
            for table in tables {
                let shape = try LiveSchema.shape(of: table, in: db)
                let installed = try fresh.read { try LiveSchema.shape(of: table, in: $0) }
                #expect(shape == installed, "new install: \(table)")
                if let expected = room[table] {
                    #expect(shape == expected, "Room: \(table)")
                }
                if before[table] == nil {
                    #expect(try Self.count(table, in: db) == 0, "\(table) starts empty")
                }
            }
            #expect(try Row.fetchAll(db, sql: "PRAGMA foreign_key_check").isEmpty)
        }
    }

    @Test("Upgrading one step at a time ends with the same rows as upgrading at once")
    func stepByStep() throws {
        let queue = try DatabaseQueue()
        let migrator = StoreSchema.migrator()
        try migrator.migrate(queue, upTo: "v1")
        try queue.write { db in
            for sample in StoreSamples.all {
                try Self.insert(sample, in: db)
            }
        }
        for identifier in StoreSchema.allMigrationIdentifiers.dropFirst() {
            let before = try queue.read { db in try Self.contents(db) }
            try migrator.migrate(queue, upTo: identifier)
            try queue.read { db in
                for (table, stored) in before {
                    let after = try Self.rows(of: table, columns: stored.columns, in: db)
                    #expect(after == stored.rows, "\(table) at \(identifier)")
                }
            }
        }
    }

    @Test("A version 6 file with runs, wellness and a plan opens after the update with nothing lost")
    func versionSixFileOpens() throws {
        let directory = try TemporaryDirectory()
        defer { directory.remove() }
        let url = StoreFiles.databaseURL(.real, in: directory.url)
        // The demo season and an engine's plan, as a sync and the plan screen leave them.
        let source = try PlanFixture.storeWithPlan()
        let old = try DatabaseQueue(path: url.path(percentEncoded: false))
        try StoreSchema.migrator().migrate(old, upTo: "v6")
        let runs = try source.activitiesChronological()
        let wellness = try source.read { db in try DailyWellnessRecord.order(Column("date")).fetchAll(db) }
        let plan = try #require(try source.savedPlan())
        try old.write { db in
            for row in runs { try Self.insert(row, in: db) }
            for row in wellness { try Self.insert(row, in: db) }
            try Self.insert(plan, in: db)
        }
        try old.close()

        let store = try StrideStore.open(.real, in: directory.url)

        #expect(runs.count > 1 && wellness.count > 1)
        #expect(try store.activitiesChronological() == runs)
        #expect(try store.read { db in try DailyWellnessRecord.order(Column("date")).fetchAll(db) } == wellness)
        #expect(try store.savedPlan() == plan)
        #expect(try PlanLoader.load(context: PlanFixture.context(store)).saved != nil)
        // The new tables take rows at once.
        try store.saveSelfReport(StoreSamples.selfReport)
        #expect(try store.selfReport(date: StoreSamples.selfReport.date) == StoreSamples.selfReport)
        // The upgraded file is still kept out of iCloud and device backups.
        let values = try URL(filePath: url.path(percentEncoded: false)).resourceValues(
            forKeys: [.isExcludedFromBackupKey])
        #expect(values.isExcludedFromBackup == true)
    }

    // MARK: - Rows of any version

    /// A table's columns, and the values of its rows in that order.
    private struct Contents {
        let columns: [String]
        let rows: [[DatabaseValue]]
    }

    /// Inserts the columns of `record` that this version of its table has; nothing when it has no such table.
    private static func insert(_ record: any StoreRecord, in db: Database) throws {
        let table = type(of: record).databaseTableName
        guard try db.tableExists(table) else { return }
        let existing = Set(try db.columns(in: table).map(\.name))
        let values = try record.databaseDictionary.filter { existing.contains($0.key) }
        let columns = values.keys.sorted()
        let names = columns.map(\.quotedDatabaseIdentifier).joined(separator: ", ")
        let marks = columns.map { _ in "?" }.joined(separator: ", ")
        try db.execute(
            sql: "INSERT INTO \(table.quotedDatabaseIdentifier) (\(names)) VALUES (\(marks))",
            arguments: StatementArguments(columns.compactMap { values[$0] }))
    }

    private static func contents(_ db: Database) throws -> [String: Contents] {
        var result: [String: Contents] = [:]
        for table in try LiveSchema.tableNames(db) {
            let columns = try db.columns(in: table).map(\.name)
            result[table] = Contents(columns: columns, rows: try rows(of: table, columns: columns, in: db))
        }
        return result
    }

    private static func rows(of table: String, columns: [String], in db: Database) throws -> [[DatabaseValue]] {
        let names = columns.map(\.quotedDatabaseIdentifier).joined(separator: ", ")
        return try Row.fetchAll(db, sql: "SELECT \(names) FROM \(table.quotedDatabaseIdentifier)")
            .map { Array($0.databaseValues) }
    }

    private static func count(_ table: String, in db: Database) throws -> Int {
        try Int.fetchOne(db, sql: "SELECT COUNT(*) FROM \(table.quotedDatabaseIdentifier)") ?? 0
    }
}
