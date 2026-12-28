import Foundation
internal import StrideEngineKt

// Fuel (IOS-140): core:shared's `DayReader.fuelPage` and `runFuel`, by the rules of Android's pages, and what the runner
// enters. While a check-in holds the race, and for a runner with a health flag, no amount is here. For the app's own screens only.

// MARK: - What the engine advises

/// One serving to take.
public struct FuelIntake: Codable, Sendable, Equatable {
    /// Minutes from the start.
    public let atMin: Int
    /// Where that is at an even pace; only in a race.
    public let atDistanceM: Double?
    public let productId: String
    public let name: String
    public let servings: Int
    public let carbsG: Double
    /// Grams so far, this serving included.
    public let totalG: Double
}

public struct FuelSchedule: Codable, Sendable, Equatable {
    public let targetG: Int
    public let plannedG: Double
    public let plannedGPerHour: Double
    public let intakes: [FuelIntake]
    /// One serving of every product is already more than the target.
    public let servingsTooLarge: Bool
}

/// Drink to thirst, always with the warning not to drink too much.
public struct HydrationGuide: Codable, Sendable, Equatable {
    public let mode: String
    public let ceilingMlPerHour: Double?
    public let warnOverdrinking: Bool
}

/// The carbohydrate rate for the race.
public struct RaceFuel: Codable, Sendable, Equatable {
    public struct Range: Codable, Sendable, Equatable {
        /// "none", "small", "moderate" or "high".
        public let band: String
        public let lowGPerHour: Int
        public let highGPerHour: Int
        /// The top of the range needs a mix of glucose and fructose.
        public let needsMixedSources: Bool
    }

    public let range: Range
    /// What practice works toward.
    public let goalGPerHour: Double
    /// What to take on the day: never above the goal or what practice showed is tolerated.
    public let raceGPerHour: Double
    public let practised: Bool
    /// Practice has not reached the goal, so the race rate is lower.
    public let limitedByPractice: Bool
}

/// Practice on the long runs before the race.
public struct GutTraining: Codable, Sendable, Equatable {
    public struct Step: Codable, Sendable, Equatable, Identifiable {
        public enum Change: String, Codable, Sendable {
            case start, hold, down
            case raise = "up"
        }

        public var id: String { key }
        /// The planned session (`<date>.<index>`).
        public let key: String
        public let date: String
        public let durationMin: Double
        public let gPerHour: Double
        public let totalG: Int
        public let change: Change
    }

    public let goalGPerHour: Double
    public let toleratedGPerHour: Double?
    /// After the first they assume the run before went well.
    public let steps: [Step]
}

/// A long run the runner has done, with what was planned for it, to log.
public struct FuelLogDraft: Codable, Sendable, Equatable {
    public struct Run: Codable, Sendable, Equatable {
        /// YYYY-MM-DD.
        public let date: String
        public let durationMin: Double
        public let activityId: Int64
        public let sessionKey: String?
    }

    public let run: Run
    /// What was planned, 0 when nothing was. Show ``shownG`` instead.
    public let plannedG: Double
    /// A check-in holds the race: the planned amount is not shown, and ``StrideEngine/logged(_:comfort:takenG:)`` needs
    /// what was taken.
    public let plannedHidden: Bool
    /// The planned amount to show; nil: ask what was taken.
    public var shownG: Double? { plannedHidden || plannedG <= 0 ? nil : plannedG }
}

// MARK: - The pages

/// The Fuel page.
public struct FuelPage: Codable, Sendable, Equatable {
    public enum Kind: String, Codable, Sendable {
        /// Training is stopped, or could not be worked out: only the messages.
        case halted
        /// A check-in holds race day: only until when, and the log.
        case held
        /// The runner answered yes to a health question: only the log, and where to ask.
        case hidden
        case noRace = "no_race"
        /// A race without a time to work out amounts for.
        case noTime = "no_time"
        case ready
    }

    /// Fuel for the next long run.
    public struct Session: Codable, Sendable, Equatable {
        public let step: GutTraining.Step
        public let schedule: FuelSchedule
    }

    public struct Amounts: Codable, Sendable, Equatable {
        public let draft: FuelLogDraft?
        public let practice: FuelPracticeCount?
        public let nextRun: Session?
        public let training: GutTraining?
        public let race: RaceFuel?
        public let raceSchedule: FuelSchedule?
        /// The race rate one step down and up; nil at the end of the range.
        public let lessGPerHour: Double?
        public let moreGPerHour: Double?
        /// No practice run was comfortable yet and one upset the stomach: the race starts below the usual first rate.
        public let startsLowerAfterUpset: Bool
        public let products: [FuelProduct]
    }

    public let kind: Kind
    public let messages: [String]
    /// For ``Kind/held``, and while practice waits for a hold to end.
    public let hold: RacePage.Hold?
    /// Nil for ``Kind/halted``, ``Kind/held`` and ``Kind/hidden``.
    public let amounts: Amounts?
    /// Newest first; empty while training is stopped.
    public let log: [FuelLogEntry]
    /// Never drink more than this; nil without a measurement.
    public let ceilingMlPerHour: Double?

    /// What to show when even the engine's page cannot be read.
    static let stopped = FuelPage(
        kind: .halted, messages: [DayReport.unreadable], hold: nil, amounts: nil, log: [], ceilingMlPerHour: nil)
}

/// The fuel log on one run's page; both nil when there is nothing to say.
public struct RunFuel: Codable, Sendable, Equatable {
    public let logged: FuelLogEntry?
    public let draft: FuelLogDraft?
}

extension EngineDay {
    /// The Fuel page, with what the runner entered. It never fails, as ``racePage(_:)``.
    public func fuelPage(_ entries: RaceEntries) -> FuelPage {
        let json = (try? Bridge.json(entries)) ?? ""
        let page = FuelBridge.shared.pageJson(day: ref.value, entriesJson: json)
        return (try? JSONDecoder().decode(FuelPage.self, from: Data(page.utf8))) ?? .stopped
    }

    /// The fuel log on the page of run `activityId`.
    public func runFuel(_ entries: RaceEntries, activityId: Int64) -> RunFuel {
        let json = (try? Bridge.json(entries)) ?? ""
        let fuel = FuelBridge.shared.runJson(day: ref.value, entriesJson: json, activityId: activityId)
        return (try? JSONDecoder().decode(RunFuel.self, from: Data(fuel.utf8))) ?? RunFuel(logged: nil, draft: nil)
    }
}

// MARK: - What the runner enters

extension StrideEngine {
    /// A product to store; nil without a name or with impossible grams.
    public func fuelProduct(id: String, name: String, carbsG: Double) throws -> FuelProduct? {
        try FuelBridge.shared.productJson(id: id, name: name, carbsG: carbsG).map { try Self.entered($0) }
    }

    /// The race rate to store, inside what the engine allows; nil for the default.
    public func fuelRate(_ gPerHour: Double?) -> Double? {
        FuelBridge.shared.rate(gPerHour: gPerHour.map { KotlinDouble(value: $0) }).double
    }

    /// `entry` as it is stored; nil when its numbers make no sense.
    public func fuelLogEntry(_ entry: FuelLogEntry) throws -> FuelLogEntry? {
        let json = try Bridge.json(entry)
        return try Bridge.call { try FuelBridge.shared.logEntryJson(entryJson: json) }.map { try Self.entered($0) }
    }

    /// The entry of the two-tap log; `takenG` nil for the planned amount; throws then while that is hidden.
    /// A second tap changes the same entry.
    public func logged(_ draft: FuelLogDraft, comfort: StomachComfort, takenG: Double? = nil) throws -> FuelLogEntry {
        let json = try Bridge.json(draft)
        return try Self.entered(
            try Bridge.call {
                try FuelBridge.shared.loggedJson(
                    draftJson: json, comfort: comfort.rawValue, takenG: takenG.map { KotlinDouble(value: $0) })
            })
    }

    private static func entered<T: Decodable>(_ json: String) throws -> T {
        do {
            return try JSONDecoder().decode(T.self, from: Data(json.utf8))
        } catch {
            throw EngineError(message: "could not read the engine's fuel entry")
        }
    }
}
