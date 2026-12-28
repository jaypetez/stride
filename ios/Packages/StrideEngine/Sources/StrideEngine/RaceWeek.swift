import Foundation
internal import StrideEngineKt

// Race week and race day (IOS-140): core:shared's `DayReader.raceWeek`, the race clock and the checklist, by the rules of
// Android's pages. A race that a check-in holds has no session, target or serving here. For the app's own screens only.

// MARK: - The seven days before the race

/// One thing to tick off.
public struct RaceChecklistItem: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    /// YYYY-MM-DD.
    public let date: String
    public let daysBefore: Int
    /// "logistics", "kit", "fuel", "plan", "body" or "own".
    public let category: String
    /// The runner's wording; nil for the app's own words for ``id``.
    public let text: String?
    public let done: Bool
    /// Open, and its day has passed.
    public let overdue: Bool
}

/// The days with what to tick off, and when to take fuel in the race.
public struct RaceWeekModel: Codable, Sendable, Equatable {
    public enum Phase: String, Codable, Sendable {
        case before, after
        case raceWeek = "race_week"
        case raceDay = "race_day"
    }

    /// A run as the plan has it; the page shows ``RaceWeekPage/Ahead/sessions``, which today's rules went over.
    public struct Session: Codable, Sendable, Equatable {
        public let type: String
        public let title: String
        public let targetDistanceM: Double?
        public let targetDurationSec: Double?
    }

    public struct Day: Codable, Sendable, Equatable, Identifiable {
        public var id: String { date }
        /// YYYY-MM-DD.
        public let date: String
        /// 7 to 0, race day.
        public let daysBefore: Int
        public let isToday: Bool
        public let sessions: [Session]
        public let items: [RaceChecklistItem]
    }

    public struct Week: Codable, Sendable, Equatable {
        public let raceDate: String
        public let phase: Phase
        public let daysToRace: Int
        /// Seven days before the race to race morning, always 8 days.
        public let days: [Day]
        public let doneCount: Int
        public let itemCount: Int
        public let plannedKm: Double
    }

    public let raceName: String?
    public let week: Week
    public let race: Session?
    /// Nil when amounts are hidden, or without a race time.
    public let fuel: FuelSchedule?
    public let hydration: HydrationGuide
    /// Amounts are hidden: point to a professional instead.
    public let seeProfessional: Bool
}

/// Race week and race day.
public struct RaceWeekPage: Codable, Sendable, Equatable {
    public struct Ahead: Codable, Sendable, Equatable {
        public let raceDate: String
        /// The runner's own name for the race, else its distance.
        public let raceName: String
        /// "3 days to go".
        public let countdownText: String
        public let week: RaceWeekModel
        /// The runs of those days in plain words, by date. A day that is not known yet has none.
        public let sessions: [String: [SessionModel]]
        /// The keys of the sessions to say what they are for: the first of each kind.
        public let explained: [String]
        /// What the saved plan had for today, when Today eased it or ruled it out.
        public let todayWas: String?
        public let isRaceDay: Bool
        /// The gun, HH:mm.
        public let startTime: String?
        /// The start was tapped, not only planned.
        public let started: Bool
        /// When the race clock counts from; nil without a start.
        public let startEpochSec: Int64?
        public let target: RaceTarget?
        public let pacing: RaceDayModel?
        /// The split to look at first.
        public let firstMark: RaceDaySplit?
        /// The warning signs to stop for, one line each.
        public let stopSigns: [String]
    }

    public let state: RaceState
    /// Only for ``RacePage/Kind/ahead``.
    public let ahead: Ahead?
}

// MARK: - The race clock

/// What the plan says for this moment, read from the phone's clock alone: say "by the plan", never "you are".
public struct RaceClock: Codable, Sendable, Equatable {
    public enum Phase: String, Codable, Sendable {
        /// `unset`: no start time yet, or not race day. `over`: long past the target, the screen stops counting.
        case unset, before, running, over
    }

    public let phase: Phase
    /// "1 h 12 min" until the start.
    public let toStartText: String?
    /// "1:04:31" since the start.
    public let elapsedText: String?
    /// The next serving and "12 min" until it ("now" within the minute); nil when none is left.
    public let nextFuel: FuelIntake?
    public let nextFuelInText: String?
    /// "45 min": when it is due on the race clock.
    public let nextFuelAtText: String?
    /// The next split mark by its own time; nil past the finish.
    public let nextSplit: RaceDaySplit?

    static let unset = RaceClock(
        phase: .unset, toStartText: nil, elapsedText: nil, nextFuel: nil, nextFuelInText: nil, nextFuelAtText: nil,
        nextSplit: nil)
}

/// ``RaceWeekPage`` with its clock: read the clock each second while race day is on screen.
public struct EngineRaceWeek: Sendable {
    public let page: RaceWeekPage
    private let ref: KotlinRef<StrideEngineKt.RaceWeekPage>

    fileprivate init(_ week: StrideEngineKt.RaceWeekPage) {
        ref = KotlinRef(week)
        let json = RaceWeekBridge.shared.pageJson(page: week)
        page =
            (try? JSONDecoder().decode(RaceWeekPage.self, from: Data(json.utf8)))
            ?? RaceWeekPage(state: .stopped, ahead: nil)
    }

    /// Without a number unless it is race day and the race is not held.
    public func clock(epochSec: Int64) -> RaceClock {
        guard page.ahead != nil else { return .unset }
        let json = RaceWeekBridge.shared.clockJson(page: ref.value, nowEpochSec: epochSec)
        return (try? JSONDecoder().decode(RaceClock.self, from: Data(json.utf8))) ?? .unset
    }
}

extension EngineDay {
    /// Race week and race day, with what the runner entered for the race. It never fails, as ``racePage(_:)``.
    public func raceWeek(_ entries: RaceEntries) -> EngineRaceWeek {
        let json = (try? Bridge.json(entries)) ?? ""
        return EngineRaceWeek(RaceWeekBridge.shared.page(day: ref.value, entriesJson: json))
    }
}

// MARK: - The start

extension StrideEngine {
    /// `inputs` with the start put at `time` (HH:mm in `zone`), typed at `epochSec`. A start that was tapped stays one,
    /// also past midnight; else it is the planned start.
    public func starting(
        _ inputs: RacePlanInputs, at time: String, epochSec: Int64, zone: TimeZone
    ) throws -> RacePlanInputs {
        let stored = try Bridge.json(inputs)
        let json = try Bridge.call {
            try RaceWeekBridge.shared.startingAtJson(
                inputsJson: stored, time: time, nowEpochSec: epochSec, zone: zone.identifier)
        }
        do {
            return try JSONDecoder().decode(RacePlanInputs.self, from: Data(json.utf8))
        } catch {
            throw EngineError(message: "could not read the engine's race plan")
        }
    }
}

// MARK: - The checklist

extension StrideEngine {
    /// The runner's own item is deleted; one of the engine's list is hidden.
    public func isOwnItem(_ id: String) -> Bool { RaceWeekBridge.shared.isOwnItem(itemId: id) }

    /// The item to tick with the splits (``RacePlanInputs/splitsReady``): both say the same.
    public var pacePlanItem: String { RaceWeekBridge.shared.pacePlanItem() }

    /// `item` with other words and another day; blank words go back to the app's own.
    public func reworded(_ item: RaceChecklistEdit, text: String?, daysBefore: Int) throws -> RaceChecklistEdit {
        let stored = try Bridge.json(item)
        return try Self.item(
            try Bridge.call {
                try RaceWeekBridge.shared.rewordedJson(
                    itemJson: stored, text: text, daysBefore: Int32(clamping: daysBefore))
            })
    }

    /// A new item of the runner's own; nil when `text` is blank.
    public func ownItem(newId: String, text: String, daysBefore: Int) throws -> RaceChecklistEdit? {
        try RaceWeekBridge.shared.ownItemJson(newId: newId, text: text, daysBefore: Int32(clamping: daysBefore))
            .map { try Self.item($0) }
    }

    private static func item(_ json: String) throws -> RaceChecklistEdit {
        do {
            return try JSONDecoder().decode(RaceChecklistEdit.self, from: Data(json.utf8))
        } catch {
            throw EngineError(message: "could not read the engine's checklist item")
        }
    }
}
