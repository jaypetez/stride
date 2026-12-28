import Foundation
import GRDB
import StrideEngine
import Testing

@testable import Stride

/// The export and "Delete all data" over every table (IOS-113). `data-export.json` holds the rows and the export
/// core:shared makes of them; Android's `ExportRowsParityTest` puts the same rows in Room and must get the same export.
@Suite("Export of the entered rows")
struct ExportRowsTests {
    // MARK: - One input, both platforms

    @Test("The rows in this database give the export Android gives for the same rows", arguments: 0..<3)
    func sameExportAsAndroid(index: Int) throws {
        let golden = try ExportGolden.load(index)
        let store = try StrideStore.inMemory()
        try store.write { db in
            for row in golden.rows {
                try row.insert(db)
            }
        }
        let json = try YouDataExporter.json(store, profile: RunnerProfile(), at: golden.exportedAt)
        let export = try JSONSerialization.jsonObject(with: Data(json.utf8))
        let differences = SyncGolden.diff(golden.output, export)
        #expect(differences.isEmpty, "\(golden.name): \(differences.prefix(10).joined(separator: "\n"))")
    }

    @Test("A plan eased for pain keeps its days and names no cause, and a session that hurt has no feel")
    func noHealthAnswer() throws {
        let store = try StrideStore.inMemory()
        let golden = try ExportGolden.load(0)
        try store.write { db in
            for row in golden.rows {
                try row.insert(db)
            }
        }
        // The answers are in the rows: the runner's own plan says why it was eased.
        #expect(try store.savedPlan()?.planJson.contains("Knee pain check-in") == true)
        #expect(try store.strengthLog(from: "2026-01-01").contains { $0.feel == "hurt" })

        let json = try YouDataExporter.json(store, profile: RunnerProfile(), at: golden.exportedAt)
        let text = json.lowercased()
        for word in ["pain", "hurt", "knee", "\"cause\"", "until you are well"] {
            #expect(!text.contains(word), "\(word)")
        }
        #expect(json.contains("Check-in"))
        #expect(json.contains("\"2026-12-16\""), "the last rest day of the hold")
        // The morning's answers are the runner's own numbers, in the file they make.
        #expect(json.contains("\"soreness\": 5"))
        #expect(try StrideEngine.shared.readDataExport(json).format == "stride-export")
    }

    // MARK: - Every table

    @Test("Every table is in the export, or named as left out with the reason")
    func everyTableIsListed() throws {
        let store = try StrideStore.inMemory()
        let tables = try store.read { db in try LiveSchema.tableNames(db) }
        let leftOut = YouDataExporter.tablesNotExported
        #expect(YouDataExporter.exportedTables.union(leftOut.keys) == tables, "add a new table to one of the lists")
        #expect(YouDataExporter.exportedTables.isDisjoint(with: leftOut.keys))
        #expect(leftOut.values.allSatisfy { !$0.isEmpty })
    }

    @Test("The rows of an exported table are in the export, and those of the others are not")
    func theListsAreTrue() throws {
        let exported = try Self.exportWithout(nil)
        for table in YouDataExporter.exportedTables {
            #expect(try Self.exportWithout(table) != exported, "\(table) is not in the export")
        }
        for table in YouDataExporter.tablesNotExported.keys {
            #expect(try Self.exportWithout(table) == exported, "\(table) is in the export")
        }
    }

    @Test("Deleting all data empties every table")
    func deleteAllEmptiesEveryTable() async throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        try harness.holder.current.write { db in
            for sample in StoreSamples.all {
                try sample.insert(db)
            }
        }
        let filled = try harness.rowCounts()
        let listed = YouDataExporter.exportedTables.union(YouDataExporter.tablesNotExported.keys)
        #expect(Set(filled.keys) == listed)
        #expect(filled.values.allSatisfy { $0 == 1 }, "a row in every table first")

        try await YouDataEraser.wipeEverything(services: harness.services)

        let counts = try harness.rowCounts()
        #expect(Set(counts.keys) == listed)
        #expect(counts.values.allSatisfy { $0 == 0 })
    }

    /// The export of a store with a row in every table (the plan is the golden's), after deleting `table`'s rows.
    private static func exportWithout(_ table: String?) throws -> String {
        let golden = try ExportGolden.load(0)
        let filled = Set(golden.rows.map { type(of: $0).databaseTableName })
        let store = try StrideStore.inMemory()
        try store.write { db in
            for sample in StoreSamples.all where !filled.contains(type(of: sample).databaseTableName) {
                try sample.insert(db)
            }
            for row in golden.rows {
                try row.insert(db)
            }
            if let table {
                try db.execute(sql: "DELETE FROM \(table.quotedDatabaseIdentifier)")
            }
        }
        return try YouDataExporter.json(store, profile: RunnerProfile(), at: golden.exportedAt)
    }
}

/// One case of contracts/science-golden/data-export.json, its rows as this app's records.
struct ExportGolden {
    let name: String
    let exportedAt: String
    let rows: [any StoreRecord]
    let output: [String: Any]

    static func load(_ index: Int) throws -> ExportGolden {
        let url = SyncGolden.url.deletingLastPathComponent().appendingPathComponent("data-export.json")
        let root = try #require(try JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
        let cases = try #require(root["cases"] as? [[String: Any]])
        try #require(cases.count == 3)
        let input = try #require(cases[index]["input"] as? [String: Any])
        return ExportGolden(
            name: try #require(cases[index]["name"] as? String),
            exportedAt: try #require(input["exportedAt"] as? String),
            rows: try records(try #require(input["entered"] as? [String: Any])),
            output: try #require(cases[index]["output"] as? [String: Any]))
    }

    private static func records(_ entered: [String: Any]) throws -> [any StoreRecord] {
        let types: [String: any StoreRecord.Type] = [
            "fuelSettings": FuelSettingsRecord.self, "fuelProducts": FuelProductRecord.self,
            "fuelLog": FuelLogRecord.self, "raceChecklist": RaceChecklistRecord.self,
            "selfReports": SelfReportRecord.self, "timeTrials": TimeTrialRecord.self,
            "raceConditions": RaceConditionsRecord.self, "runFeels": RunFeelRecord.self,
            "strengthPreferences": StrengthPreferencesRecord.self, "strengthLog": StrengthLogRecord.self,
            "racePlans": RacePlanRecord.self, "shoes": ShoeRecord.self, "shoeDefaults": ShoeDefaultRecord.self,
            "runShoes": RunShoeRecord.self, "plan": SavedPlanRecord.self, "planProgress": PlanProgressRecord.self,
            "planOverrides": PlanProgressOverrideRecord.self,
        ]
        return try entered.keys.sorted().flatMap { key -> [any StoreRecord] in
            let type = try #require(types[key], "a table of the golden this test does not know: \(key)")
            let value = try #require(entered[key])
            return try decode(type, value as? [Any] ?? [value])
        }
    }

    private static func decode<Record: StoreRecord>(_ type: Record.Type, _ rows: [Any]) throws -> [any StoreRecord] {
        try JSONDecoder().decode([Record].self, from: JSONSerialization.data(withJSONObject: rows))
    }
}
