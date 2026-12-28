import Foundation

// What the runner enters for the race pages (IOS-140), as core:shared's `RacePlanInputs`, `RaceEntries` and `FuelLogEntry`
// are stored.

// MARK: - What the runner enters

/// How the race went, when the runner said so.
public enum RaceOutcome: String, Codable, Sendable {
    case finished
    case notFinished = "not_finished"
    case notStarted = "not_started"
}

/// A point on the course: distance from the start and elevation, m.
public struct CoursePoint: Codable, Sendable, Equatable {
    public let distanceM: Double
    public let elevationM: Double

    public init(distanceM: Double, elevationM: Double) {
        self.distanceM = distanceM
        self.elevationM = elevationM
    }
}

/// Everything the runner enters about one race, as it is stored.
public struct RacePlanInputs: Codable, Sendable, Equatable {
    /// YYYY-MM-DD.
    public var raceDate: String
    /// The time to pace for, s; nil for the goal time, else the prediction.
    public var targetSec: Double?
    public var negativeSplit = false
    /// Splits per mile (true) or km (false); nil follows the app's units.
    public var mileSplits: Bool?
    /// The gun, HH:mm in the phone's zone.
    public var startTime: String?
    public var conditions: ExpectedConditions?
    public var courseName: String?
    public var course: [CoursePoint]?
    /// The runner saved their splits.
    public var splitsReady = false
    /// When the runner crossed the start line (ISO-8601), tapped on race day.
    public var startedAt: String?
    public var outcome: RaceOutcome?
    /// The runner's answer to the gentle days after the race; nil when they have not said.
    public var recoveryWanted: Bool?

    public init(raceDate: String) {
        self.raceDate = raceDate
    }
}

/// A change to one item of the race-week list, or an item of the runner's own (then `text` is set).
public struct RaceChecklistEdit: Codable, Sendable, Equatable {
    public var itemId: String
    public var text: String?
    /// Moves the item, 0 to 7 days before the race.
    public var daysBefore: Int?
    public var hidden: Bool
    /// When it was ticked (ISO-8601); nil while it is open.
    public var doneAt: String?

    public init(
        itemId: String, text: String? = nil, daysBefore: Int? = nil, hidden: Bool = false, doneAt: String? = nil
    ) {
        self.itemId = itemId
        self.text = text
        self.daysBefore = daysBefore
        self.hidden = hidden
        self.doneAt = doneAt
    }
}

/// What the runner eats or drinks on a run.
public struct FuelProduct: Codable, Sendable, Equatable, Identifiable {
    public var id: String
    public var name: String
    /// Carbohydrate in one serving, g.
    public var carbsG: Double

    public init(id: String, name: String, carbsG: Double) {
        self.id = id
        self.name = name
        self.carbsG = carbsG
    }
}

/// How the stomach took it.
public enum StomachComfort: String, Codable, Sendable, CaseIterable {
    case good, mild, bad
}

/// One logged fuelled run.
public struct FuelLogEntry: Codable, Sendable, Equatable, Identifiable {
    public var id: String
    /// YYYY-MM-DD.
    public var date: String
    public var durationMin: Double
    /// Carbohydrate planned and taken over the whole run, g.
    public var plannedG: Double
    public var takenG: Double
    public var comfort: StomachComfort
    public var note: String?
    public var activityId: Int64?
    /// The planned session it belongs to (`<date>.<index>`).
    public var sessionKey: String?
    public var sweatLossMlPerHour: Int?

    public init(
        id: String, date: String, durationMin: Double, plannedG: Double, takenG: Double, comfort: StomachComfort,
        note: String? = nil, activityId: Int64? = nil, sessionKey: String? = nil, sweatLossMlPerHour: Int? = nil
    ) {
        self.id = id
        self.date = date
        self.durationMin = durationMin
        self.plannedG = plannedG
        self.takenG = takenG
        self.comfort = comfort
        self.note = note
        self.activityId = activityId
        self.sessionKey = sessionKey
        self.sweatLossMlPerHour = sweatLossMlPerHour
    }
}

/// What the runner entered for the race pages, beside the race itself (``RacePlanInputs``) and the training data.
public struct RaceEntries: Codable, Sendable, Equatable {
    /// The runner answered yes to a health-screening question: no fuel amount is shown.
    public var hasHealthFlags: Bool
    public var checklist: [RaceChecklistEdit]
    public var products: [FuelProduct]
    public var fuelLog: [FuelLogEntry]
    /// The race rate the runner chose, g/h.
    public var gPerHour: Double?

    public init(
        hasHealthFlags: Bool, checklist: [RaceChecklistEdit] = [], products: [FuelProduct] = [],
        fuelLog: [FuelLogEntry] = [], gPerHour: Double? = nil
    ) {
        self.hasHealthFlags = hasHealthFlags
        self.checklist = checklist
        self.products = products
        self.fuelLog = fuelLog
        self.gPerHour = gPerHour
    }
}
