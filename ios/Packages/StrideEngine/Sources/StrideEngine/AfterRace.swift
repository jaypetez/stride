import Foundation
internal import StrideEngineKt

// The days after the race (IOS-144): core:shared's `AfterRacePage`, from the same `EngineDay` as Today, so a check-in that
// holds or stops training does so here too. For the app's own screens only.

/// The result, the gentle days and the next goal, as a screen lays them out.
public struct AfterRacePage: Codable, Sendable, Equatable {
    /// How to put the outcome right.
    public enum Correction: String, Codable, Sendable {
        /// The runner said how it went: take that back.
        case change
        /// It was read from a run: the runner can say that they did not finish.
        case notFinished = "not_finished"
    }

    /// What to do today.
    public struct Advice: Codable, Sendable, Equatable {
        public enum Kind: String, Codable, Sendable {
            /// Rest, because of what the runner logged. It never says what that was.
            case held
            case rest
            /// Rest, or an easy run.
            case easy
        }

        public let kind: Kind
        /// At most this long; 0 on a rest day.
        public let maxMinutes: Int
    }

    /// One day of the block.
    public struct Day: Codable, Sendable, Equatable, Identifiable {
        public enum Place: String, Codable, Sendable {
            case past, today, ahead
        }

        public var id: String { date }
        /// YYYY-MM-DD.
        public let date: String
        /// The longest easy run in minutes; nil on a rest day.
        public let maxMinutes: Int?
        public let place: Place
    }

    /// The gentle days, with today as Today has it and the days ahead as the check-ins leave them.
    public struct Block: Codable, Sendable, Equatable {
        public let done: Bool
        /// 1 for the day after the race.
        public let dayNumber: Int
        /// Nil once the block is over, and when no day of it is one to run on.
        public let today: Advice?
        public let days: [Day]
        public let restDays: Int
        /// Days added by what the runner logged.
        public let extendedByDays: Int
        /// Point to a professional.
        public let seeProfessional: Bool
    }

    public struct NextGoal: Codable, Sendable, Equatable {
        /// YYYY-MM-DD, the first day hard training can start again: no goal is to be picked before it. Nil when one can
        /// be.
        public let hardFrom: String?
    }

    public let raceDate: String
    /// The name the runner gave the race.
    public let raceName: String?
    /// Training is stopped: of the race only the result stays, as a record.
    public let stopped: Bool
    /// Nil until it is known: ask how it went, unless ``stopped``.
    public let outcome: RaceOutcome?
    /// Nil when no run of the race was found.
    public let finish: RaceFinish?
    /// Nil when nothing is known, and while ``stopped``.
    public let correction: Correction?
    public let recoveryCard: RacePage.RecoveryCard
    /// Only for ``RacePage/RecoveryCard/block``.
    public let block: Block?
    /// What is next; nil while there is nothing to say of it.
    public let nextGoal: NextGoal?
}

extension EngineDay {
    /// The days after the race, with what the runner entered for it. Nil unless the race is over; a day that cannot be
    /// worked out is a stop on ``racePage(_:)``.
    public func afterRace(_ entries: RaceEntries) -> AfterRacePage? {
        let json = (try? Bridge.json(entries)) ?? ""
        return AfterRaceBridge.shared.pageJson(day: ref.value, entriesJson: json).flatMap {
            try? JSONDecoder().decode(AfterRacePage.self, from: Data($0.utf8))
        }
    }
}
