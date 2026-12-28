import GRDB

// Reads and writes of the rows a runner fills by hand (IOS-113), with the order and the one-step changes of Android's
// DAOs. Rows only: an update passes the stored row through a closure in one transaction, so two quick edits of the same
// row never undo each other.

// MARK: - Fuel (Android `FuelDao`)

extension StrideStore {
    /// The runner's products, in the order they were added.
    func fuelProducts() throws -> [FuelProductRecord] {
        try read { db in try FuelProductRecord.order(Column("created_at"), Column("id")).fetchAll(db) }
    }

    func saveFuelProduct(_ product: FuelProductRecord) throws {
        try write { db in try product.save(db) }
    }

    func deleteFuelProduct(id: String) throws {
        try write { db in _ = try FuelProductRecord.deleteOne(db, key: id) }
    }

    /// What the runner took on runs, newest first.
    func fuelLog() throws -> [FuelLogRecord] {
        try read { db in try FuelLogRecord.order(Column("date").desc, Column("id")).fetchAll(db) }
    }

    func saveFuelLog(_ entry: FuelLogRecord) throws {
        try write { db in try entry.save(db) }
    }

    func deleteFuelLog(id: String) throws {
        try write { db in _ = try FuelLogRecord.deleteOne(db, key: id) }
    }

    func fuelSettings() throws -> FuelSettingsRecord? {
        try read { db in try FuelSettingsRecord.fetchOne(db, key: FuelSettingsRecord.rowId) }
    }

    func saveFuelSettings(_ settings: FuelSettingsRecord) throws {
        try write { db in try settings.save(db) }
    }
}

// MARK: - Races (Android `FuelDao`, `RacePlanDao`, `RaceDao`)

extension StrideStore {
    /// The changes to a race's checklist, in the order they were made.
    func raceChecklist(raceDate: String) throws -> [RaceChecklistRecord] {
        try read { db in
            try RaceChecklistRecord.filter(Column("race_date") == raceDate).order(Column.rowID).fetchAll(db)
        }
    }

    /// Changes one checklist item in one step; an item without a row starts as an unchanged one.
    func updateRaceChecklistItem(
        raceDate: String, itemId: String, _ change: (inout RaceChecklistRecord) -> Void
    ) throws {
        try write { db in
            let stored = try RaceChecklistRecord.fetchOne(db, key: Self.checklistKey(raceDate, itemId))
            var item = stored ?? RaceChecklistRecord(raceDate: raceDate, itemId: itemId, hidden: false)
            change(&item)
            try item.save(db)
        }
    }

    func deleteRaceChecklistItem(raceDate: String, itemId: String) throws {
        try write { db in
            _ = try RaceChecklistRecord.deleteOne(db, key: Self.checklistKey(raceDate, itemId))
        }
    }

    private static func checklistKey(
        _ raceDate: String, _ itemId: String
    ) -> [String: (any DatabaseValueConvertible)?] {
        ["race_date": raceDate, "item_id": itemId]
    }

    /// What the runner entered about the race on `raceDate`.
    func racePlan(raceDate: String) throws -> RacePlanRecord? {
        try read { db in try RacePlanRecord.fetchOne(db, key: raceDate) }
    }

    /// Every race's entries, oldest race first.
    func racePlans() throws -> [RacePlanRecord] {
        try read { db in try RacePlanRecord.order(Column("race_date")).fetchAll(db) }
    }

    /// Changes one race's row in one step; a race without a row starts as an empty one.
    func updateRacePlan(raceDate: String, _ change: (inout RacePlanRecord) throws -> Void) throws {
        try write { db in
            let stored = try RacePlanRecord.fetchOne(db, key: raceDate)
            var plan = stored ?? RacePlanRecord(raceDate: raceDate, negativeSplit: false, splitsReady: false)
            try change(&plan)
            try plan.save(db)
        }
    }

    /// The altitude and weather of races, by activity.
    func raceConditions() throws -> [RaceConditionsRecord] {
        try read { db in try RaceConditionsRecord.order(Column("activity_id")).fetchAll(db) }
    }

    func saveRaceConditions(_ conditions: RaceConditionsRecord) throws {
        try write { db in try conditions.save(db) }
    }

    func deleteRaceConditions(activityId: Int64) throws {
        try write { db in _ = try RaceConditionsRecord.deleteOne(db, key: activityId) }
    }

    /// The runner's time trials, oldest first.
    func timeTrials() throws -> [TimeTrialRecord] {
        try read { db in try TimeTrialRecord.order(Column("date"), Column("id")).fetchAll(db) }
    }

    func saveTimeTrial(_ trial: TimeTrialRecord) throws {
        try write { db in try trial.save(db) }
    }

    func deleteTimeTrial(id: String) throws {
        try write { db in _ = try TimeTrialRecord.deleteOne(db, key: id) }
    }
}

// MARK: - How a run or a morning felt (Android `RunFeelDao`, `SelfReportDao`)

extension StrideStore {
    func runFeel(activityId: Int64) throws -> RunFeelRecord? {
        try read { db in try RunFeelRecord.fetchOne(db, key: activityId) }
    }

    func saveRunFeel(_ feel: RunFeelRecord) throws {
        try write { db in try feel.save(db) }
    }

    func deleteRunFeel(activityId: Int64) throws {
        try write { db in _ = try RunFeelRecord.deleteOne(db, key: activityId) }
    }

    func selfReport(date: String) throws -> SelfReportRecord? {
        try read { db in try SelfReportRecord.fetchOne(db, key: date) }
    }

    /// The mornings from `start` to `end` (YYYY-MM-DD, both included), oldest first.
    func selfReports(from start: String, to end: String) throws -> [SelfReportRecord] {
        try read { db in
            try SelfReportRecord.filter(Column("date") >= start && Column("date") <= end).order(Column("date"))
                .fetchAll(db)
        }
    }

    /// Every morning, oldest first.
    func selfReports() throws -> [SelfReportRecord] {
        try read { db in try SelfReportRecord.order(Column("date")).fetchAll(db) }
    }

    func saveSelfReport(_ report: SelfReportRecord) throws {
        try write { db in try report.save(db) }
    }

    func deleteSelfReport(date: String) throws {
        try write { db in _ = try SelfReportRecord.deleteOne(db, key: date) }
    }
}

// MARK: - Strength (Android `StrengthDao`)

extension StrideStore {
    func strengthPreferences() throws -> StrengthPreferencesRecord? {
        try read { db in try StrengthPreferencesRecord.fetchOne(db, key: StrengthPreferencesRecord.rowId) }
    }

    func saveStrengthPreferences(_ preferences: StrengthPreferencesRecord) throws {
        try write { db in try preferences.save(db) }
    }

    /// The sessions done from `start` (YYYY-MM-DD) on, newest first.
    func strengthLog(from start: String) throws -> [StrengthLogRecord] {
        try read { db in
            try StrengthLogRecord.filter(Column("date") >= start).order(Column("logged_at").desc, Column("id").desc)
                .fetchAll(db)
        }
    }

    /// Adds a session (its `id` is not used) and returns the new row's id.
    func addStrengthLog(_ session: StrengthLogRecord) throws -> Int64 {
        try write { db in
            var row = session
            row.id = nil
            try row.insert(db)
            return db.lastInsertedRowID
        }
    }

    func updateStrengthFeel(id: Int64, feel: String?) throws {
        try write { db in
            try db.execute(sql: "UPDATE strength_log SET feel = ? WHERE id = ?", arguments: [feel, id])
        }
    }

    func deleteStrengthLog(id: Int64) throws {
        try write { db in _ = try StrengthLogRecord.deleteOne(db, key: id) }
    }

    /// The sessions a watch recorded from `start` (YYYY-MM-DD) on, oldest first.
    func recordedStrength(from start: String) throws -> [StrengthRecordedRecord] {
        try read { db in
            try StrengthRecordedRecord.filter(Column("date") >= start).order(Column("date")).fetchAll(db)
        }
    }

    /// Replaces the recorded sessions from `start` on: one deleted at its source goes here too.
    func replaceRecordedStrength(from start: String, with sessions: [StrengthRecordedRecord]) throws {
        try write { db in
            _ = try StrengthRecordedRecord.filter(Column("date") >= start).deleteAll(db)
            for session in sessions {
                try session.save(db)
            }
        }
    }
}

// MARK: - Shoes (Android `ShoeDao`)

extension StrideStore {
    /// The runner's shoes, in the order they were added.
    func shoes() throws -> [ShoeRecord] {
        try read { db in try ShoeRecord.order(Column("created_at"), Column("id")).fetchAll(db) }
    }

    func saveShoe(_ shoe: ShoeRecord) throws {
        try write { db in try shoe.save(db) }
    }

    func deleteShoe(id: String) throws {
        try write { db in _ = try ShoeRecord.deleteOne(db, key: id) }
    }

    /// Which shoe is the default one from when, oldest first.
    func shoeDefaults() throws -> [ShoeDefaultRecord] {
        try read { db in try ShoeDefaultRecord.order(Column("from_epoch_sec")).fetchAll(db) }
    }

    func replaceShoeDefaults(with defaults: [ShoeDefaultRecord]) throws {
        try write { db in
            _ = try ShoeDefaultRecord.deleteAll(db)
            for row in defaults {
                try row.save(db)
            }
        }
    }

    /// The shoe picked for single runs, by activity.
    func shoePicks() throws -> [RunShoeRecord] {
        try read { db in try RunShoeRecord.order(Column("activity_id")).fetchAll(db) }
    }

    func saveShoePicks(_ picks: [RunShoeRecord]) throws {
        try write { db in
            for pick in picks {
                try pick.save(db)
            }
        }
    }

    func deleteShoePick(activityId: Int64) throws {
        try write { db in _ = try RunShoeRecord.deleteOne(db, key: activityId) }
    }
}
