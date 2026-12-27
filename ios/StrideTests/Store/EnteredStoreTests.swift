import Foundation
import GRDB
import StrideEngine
import Testing

@testable import Stride

/// The rows a runner fills by hand (IOS-113): read and written as Android's DAOs do, moved with a run that another
/// record replaces, and never touched by demo mode.
@Suite("Entered rows")
struct EnteredStoreTests {
    // MARK: - Reads and writes

    @Test("Fuel products, the log and the goal are saved, listed in order and deleted")
    func fuel() throws {
        let store = try StrideStore.inMemory()
        var later = StoreSamples.fuelProduct
        later.id = "a-drink"
        later.createdAt = "2026-12-03T08:00:00Z"
        try store.saveFuelProduct(later)
        try store.saveFuelProduct(StoreSamples.fuelProduct)
        #expect(try store.fuelProducts() == [StoreSamples.fuelProduct, later])
        later.name = "Drink mix"
        try store.saveFuelProduct(later)
        try store.deleteFuelProduct(id: StoreSamples.fuelProduct.id)
        #expect(try store.fuelProducts() == [later])

        var newer = StoreSamples.fuelLog
        newer.id = "log-2"
        newer.date = "2026-12-09"
        try store.saveFuelLog(StoreSamples.fuelLog)
        try store.saveFuelLog(newer)
        #expect(try store.fuelLog() == [newer, StoreSamples.fuelLog])
        try store.deleteFuelLog(id: newer.id)
        #expect(try store.fuelLog() == [StoreSamples.fuelLog])

        #expect(try store.fuelSettings() == nil)
        try store.saveFuelSettings(FuelSettingsRecord(goalGPerHour: 50))
        try store.saveFuelSettings(StoreSamples.fuelSettings)
        #expect(try store.fuelSettings() == StoreSamples.fuelSettings)
    }

    @Test("A race's checklist and plan change one row in one step and keep the rest of it")
    func races() throws {
        let store = try StrideStore.inMemory()
        let race = "2027-03-07"
        try store.updateRaceChecklistItem(raceDate: race, itemId: "shoes") { $0.doneAt = "2027-03-05" }
        try store.updateRaceChecklistItem(raceDate: race, itemId: "bib") { $0.hidden = true }
        try store.updateRaceChecklistItem(raceDate: race, itemId: "shoes") { $0.text = "Race shoes" }
        try store.updateRaceChecklistItem(raceDate: "2027-05-01", itemId: "bib") { $0.hidden = true }
        let items = try store.raceChecklist(raceDate: race)
        #expect(items.map(\.itemId) == ["shoes", "bib"])
        #expect(items.first?.doneAt == "2027-03-05" && items.first?.text == "Race shoes")
        try store.deleteRaceChecklistItem(raceDate: race, itemId: "bib")
        #expect(try store.raceChecklist(raceDate: race).map(\.itemId) == ["shoes"])
        #expect(try store.raceChecklist(raceDate: "2027-05-01").count == 1)

        try store.updateRacePlan(raceDate: race) { $0.startTime = "09:30" }
        try store.updateRacePlan(raceDate: race) { $0.targetSec = 2_700 }
        try store.updateRacePlan(raceDate: "2026-10-04") { $0.outcome = "finished" }
        #expect(try store.racePlan(raceDate: race)?.startTime == "09:30")
        #expect(try store.racePlan(raceDate: race)?.targetSec == 2_700)
        #expect(try store.racePlans().map(\.raceDate) == ["2026-10-04", race])

        try store.saveRaceConditions(StoreSamples.raceConditions)
        #expect(try store.raceConditions() == [StoreSamples.raceConditions])
        try store.deleteRaceConditions(activityId: StoreSamples.raceConditions.activityId)
        #expect(try store.raceConditions().isEmpty)

        var earlier = StoreSamples.timeTrial
        earlier.id = "trial-0"
        earlier.date = "2026-10-14"
        try store.saveTimeTrial(StoreSamples.timeTrial)
        try store.saveTimeTrial(earlier)
        #expect(try store.timeTrials() == [earlier, StoreSamples.timeTrial])
        try store.deleteTimeTrial(id: earlier.id)
        #expect(try store.timeTrials() == [StoreSamples.timeTrial])
    }

    @Test("How a run and a morning felt are saved, replaced and deleted")
    func feelings() throws {
        let store = try StrideStore.inMemory()
        try store.saveRunFeel(StoreSamples.runFeel)
        #expect(try store.runFeel(activityId: 100) == StoreSamples.runFeel)
        try store.deleteRunFeel(activityId: 100)
        #expect(try store.runFeel(activityId: 100) == nil)

        var next = StoreSamples.selfReport
        next.date = "2026-12-03"
        try store.saveSelfReport(next)
        try store.saveSelfReport(StoreSamples.selfReport)
        #expect(try store.selfReports(from: "2026-12-02", to: "2026-12-03") == [StoreSamples.selfReport, next])
        #expect(try store.selfReports(from: "2026-12-03", to: "2026-12-31") == [next])
        next.energy = 5
        try store.saveSelfReport(next)
        #expect(try store.selfReport(date: next.date) == next)
        try store.deleteSelfReport(date: next.date)
        #expect(try store.selfReport(date: next.date) == nil)
    }

    @Test("Strength sessions get an id, newest first, and recorded ones are replaced from a day on")
    func strength() throws {
        let store = try StrideStore.inMemory()
        try store.saveStrengthPreferences(StoreSamples.strengthPreferences)
        #expect(try store.strengthPreferences() == StoreSamples.strengthPreferences)

        let first = try store.addStrengthLog(StoreSamples.strengthLog)
        var session = StoreSamples.strengthLog
        session.loggedAt = "2026-12-05T18:00:00Z"
        let second = try store.addStrengthLog(session)
        #expect(first != second)
        #expect(try store.strengthLog(from: "2026-12-01").map(\.id) == [second, first])
        try store.updateStrengthFeel(id: second, feel: "easy")
        #expect(try store.strengthLog(from: "2026-12-01").map(\.feel) == ["easy", "hurt"])
        try store.deleteStrengthLog(id: first)
        #expect(try store.strengthLog(from: "2026-12-01").map(\.id) == [second])
        #expect(try store.strengthLog(from: "2026-12-02").isEmpty)

        let kept = StrengthRecordedRecord(recordId: "old", date: "2026-11-01", durationSec: 600)
        try store.replaceRecordedStrength(from: "2026-11-01", with: [kept, StoreSamples.strengthRecorded])
        try store.replaceRecordedStrength(from: "2026-12-01", with: [])
        #expect(try store.recordedStrength(from: "2026-01-01") == [kept])
    }

    @Test("Shoes, the default over time and the shoe of a run")
    func shoes() throws {
        let store = try StrideStore.inMemory()
        var older = StoreSamples.shoe
        older.id = "shoe-0"
        older.createdAt = "2026-01-01T08:00:00Z"
        try store.saveShoe(StoreSamples.shoe)
        try store.saveShoe(older)
        #expect(try store.shoes() == [older, StoreSamples.shoe])
        try store.deleteShoe(id: older.id)
        #expect(try store.shoes() == [StoreSamples.shoe])

        let none = ShoeDefaultRecord(fromEpochSec: 1_765_000_000, shoeId: nil)
        try store.replaceShoeDefaults(with: [none, StoreSamples.shoeDefault])
        #expect(try store.shoeDefaults() == [StoreSamples.shoeDefault, none])
        try store.replaceShoeDefaults(with: [none])
        #expect(try store.shoeDefaults() == [none])

        try store.saveShoePicks([RunShoeRecord(activityId: 200, shoeId: nil), StoreSamples.runShoe])
        #expect(try store.shoePicks().map(\.activityId) == [100, 200])
        try store.deleteShoePick(activityId: 200)
        #expect(try store.shoePicks() == [StoreSamples.runShoe])
    }

    // MARK: - A run that goes or is replaced

    /// A store with a run, id 100, and everything the runner said about it.
    private static func storeWithAnswers() throws -> StrideStore {
        let store = try StrideStore.inMemory()
        try store.write { db in
            for sample in StoreSamples.all {
                try sample.insert(db)
            }
        }
        return store
    }

    /// The activity each answer about a run belongs to, by table.
    private static func answeredRuns(_ store: StrideStore) throws -> [String: [Int64]] {
        let tables = ["race_override", "race_conditions", "run_feel", "run_shoe", "fuel_log"]
        return try store.read { db in
            var result: [String: [Int64]] = [:]
            for table in tables {
                result[table] = try Int64.fetchAll(
                    db, sql: "SELECT activity_id FROM \(table) WHERE activity_id IS NOT NULL ORDER BY activity_id")
            }
            return result
        }
    }

    @Test("When another record of a run replaces it, everything the runner said about it moves along")
    func answersFollowTheReplacement() throws {
        let store = try Self.storeWithAnswers()
        try store.write { db in try StrideStore.replaceActivities([100: 200], in: db) }
        #expect(
            try Self.answeredRuns(store) == [
                "race_override": [200], "race_conditions": [200], "run_feel": [200], "run_shoe": [200],
                "fuel_log": [200],
            ])
        #expect(try store.runFeel(activityId: 200)?.note == StoreSamples.runFeel.note)
    }

    @Test("What the runner said about the new record wins")
    func answersOnTheReplacementWin() throws {
        let store = try Self.storeWithAnswers()
        var own = StoreSamples.runFeel
        own.activityId = 200
        own.note = "On the new record"
        try store.saveRunFeel(own)
        try store.write { db in try StrideStore.replaceActivities([100: 200], in: db) }
        #expect(try store.read { db in try RunFeelRecord.fetchAll(db) } == [own])
    }

    @Test("A deleted run takes the answers about it along; what was eaten that day stays")
    func deletedRun() throws {
        let store = try Self.storeWithAnswers()
        try store.deleteActivities(ids: [100])
        #expect(
            try Self.answeredRuns(store) == [
                "race_override": [], "race_conditions": [], "run_feel": [], "run_shoe": [], "fuel_log": [100],
            ])
    }

    // MARK: - Demo mode

    @Test("Starting and leaving demo mode never writes to or deletes the runner's own rows")
    func demoLeavesRealRows() throws {
        let directory = try TemporaryDirectory()
        defer { directory.remove() }
        let suite = "EnteredStoreTests-\(UUID().uuidString)"
        let defaults = try #require(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        let holder = try StoreHolder(mode: .real, directory: directory.url)
        try holder.current.write { db in
            for sample in StoreSamples.all {
                try sample.insert(db)
            }
        }
        let real = try DatabaseDigest.sha256(holder.current)
        let demo = DemoMode(
            holder: holder, preferences: DemoPreferences(defaults: defaults),
            clock: .pinned(at: PlanFixture.now, zone: .gmt), syncPreferences: SyncPreferences(defaults: defaults))

        try demo.enter()
        #expect(holder.mode == .demo)
        try holder.current.read { db in
            for sample in StoreSamples.entered {
                let table = type(of: sample).databaseTableName
                let count = try Int.fetchOne(db, sql: "SELECT COUNT(*) FROM \(table)")
                #expect(count == 0, "\(table) in demo")
            }
        }
        // What is entered in demo mode goes with it.
        try holder.current.saveSelfReport(StoreSamples.selfReport)
        try demo.exit()
        #expect(holder.mode == .real)
        #expect(try DatabaseDigest.sha256(holder.current) == real)
    }
}
