import GRDB

// The rows a runner fills by hand (IOS-113), as Android's Room stores them. They carry what was entered, unchanged:
// what an unknown value means is decided once, in core:shared (`EnteredRows.kt`).

/// What the runner eats or drinks on a run (`fuel_product`; Android `FuelProductEntity`).
struct FuelProductRecord: StoreRecord {
    static let databaseTableName = "fuel_product"

    var id: String
    var name: String
    var carbsG: Double
    var createdAt: String
}

/// What the runner took on a long run. `comfort` is `good`, `mild` or `bad` (`fuel_log`; Android `FuelLogEntity`).
struct FuelLogRecord: StoreRecord {
    static let databaseTableName = "fuel_log"

    var id: String
    var date: String
    var durationMin: Double
    var plannedG: Double
    var takenG: Double
    var comfort: String
    var note: String?
    var activityId: Int64?
    var sessionKey: String?
    var sweatLossMlPerHour: Int?
}

/// The runner's fuel choices: one row, with ``rowId`` (`fuel_settings`; Android `FuelSettingsEntity`).
struct FuelSettingsRecord: StoreRecord {
    static let databaseTableName = "fuel_settings"
    /// The id of the only row.
    static let rowId: Int64 = 1

    var id: Int64 = FuelSettingsRecord.rowId
    var goalGPerHour: Double?
}

/// A change to one item of a race's checklist, or an item of the runner's own (`race_checklist`; Android
/// `RaceChecklistEntity`).
struct RaceChecklistRecord: StoreRecord {
    static let databaseTableName = "race_checklist"

    var raceDate: String
    var itemId: String
    var text: String?
    var daysBefore: Int?
    var hidden: Bool
    var doneAt: String?
}

/// A morning's answers, 1 to 5. They never go to Anthropic or a log (`self_report`; Android `SelfReportEntity`).
struct SelfReportRecord: StoreRecord {
    static let databaseTableName = "self_report"

    var date: String
    var energy: Int
    var soreness: Int
    var stress: Int
    var recordedAt: String
}

/// A time trial the runner entered (`time_trial`; Android `TimeTrialEntity`).
struct TimeTrialRecord: StoreRecord {
    static let databaseTableName = "time_trial"

    var id: String
    var date: String
    var distanceM: Double
    var timeSec: Double
    var altitudeM: Double?
    var tempC: Double?
    var dewPointC: Double?
    var createdAt: String
}

/// The altitude and weather of a race (`race_conditions`; Android `RaceConditionsEntity`).
struct RaceConditionsRecord: StoreRecord {
    static let databaseTableName = "race_conditions"

    var activityId: Int64
    var altitudeM: Double?
    var tempC: Double?
    var dewPointC: Double?
    var setAt: String
}

/// How hard a run felt (1 to 10) and the runner's note on it (`run_feel`; Android `RunFeelEntity`).
struct RunFeelRecord: StoreRecord {
    static let databaseTableName = "run_feel"

    var activityId: Int64
    var effort: Int?
    var note: String?
    var updatedAt: String
}

/// What strength sessions to plan (`strength_preferences`; Android `StrengthPreferencesEntity`): one row, with
/// ``rowId``. `avoidDays` is comma separated, 1 = Monday to 7 = Sunday.
struct StrengthPreferencesRecord: StoreRecord {
    static let databaseTableName = "strength_preferences"
    /// The id of the only row.
    static let rowId: Int64 = 1

    var id: Int64 = StrengthPreferencesRecord.rowId
    var sessionsPerWeek: Int
    var equipment: String
    var minutes: Int
    var avoidDays: String
    var startedOn: String?
}

/// A strength session done (`strength_log`; Android `StrengthLogEntity`). `feel` is `easy`, `right`, `hard` or `hurt`.
/// `hurt` is a pain answer: core:shared's `DataExport` leaves it out, and nothing else may send it anywhere (ADR 0011).
struct StrengthLogRecord: StoreRecord {
    static let databaseTableName = "strength_log"

    /// Nil until it is inserted.
    var id: Int64?
    var date: String
    var sessionId: String
    var durationSec: Int
    var completed: Bool
    var feel: String?
    var loggedAt: String
}

/// A strength session a watch recorded (`strength_recorded`; Android `StrengthRecordedEntity`).
struct StrengthRecordedRecord: StoreRecord {
    static let databaseTableName = "strength_recorded"

    var recordId: String
    var date: String
    var durationSec: Int
}

/// What the runner entered about a race (`race_plan`; Android `RacePlanEntity`). `course` is `distance,elevation` pairs
/// in metres separated by spaces, which the engine reads.
struct RacePlanRecord: StoreRecord {
    static let databaseTableName = "race_plan"

    var raceDate: String
    var targetSec: Double?
    var negativeSplit: Bool
    var mileSplits: Bool?
    var startTime: String?
    var tempC: Double?
    var dewPointC: Double?
    var courseName: String?
    var course: String?
    var splitsReady: Bool
    var startedAt: String?
    var outcome: String?
    var recoveryWanted: Bool?
}

/// A pair of shoes (`shoe`; Android `ShoeEntity`).
struct ShoeRecord: StoreRecord {
    static let databaseTableName = "shoe"

    var id: String
    var name: String
    var startKm: Double
    var retireLimitKm: Double
    var forRaces: Bool
    var retiredAt: String?
    var createdAt: String
}

/// From when a shoe is the default one; nil for none (`shoe_default`; Android `ShoeDefaultEntity`).
struct ShoeDefaultRecord: StoreRecord {
    static let databaseTableName = "shoe_default"

    var fromEpochSec: Int64
    var shoeId: String?
}

/// The shoe the runner picked for a run; nil for none (`run_shoe`; Android `RunShoeEntity`).
struct RunShoeRecord: StoreRecord {
    static let databaseTableName = "run_shoe"

    var activityId: Int64
    var shoeId: String?
}
