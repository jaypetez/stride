import Foundation

// The days after the race (IOS-140), part of ``RacePage``: core:shared's `RecoveryModel`, already held or paused by what the
// check-ins say.

/// The gentle block after the race, with today as Today has it and the days ahead as the check-ins leave them.
public struct RaceRecovery: Codable, Sendable, Equatable {
    public struct Day: Codable, Sendable, Equatable {
        /// YYYY-MM-DD.
        public let date: String
        /// "rest" or "easy".
        public let type: String
        /// At most this long; 0 on a rest day.
        public let maxMinutes: Int
        public let stage: String
        /// A check-in turned this day into rest and made the block a day longer.
        public let held: Bool
    }

    public struct Block: Codable, Sendable, Equatable {
        public enum Status: String, Codable, Sendable {
            case upcoming, active, halted, done
        }

        public let raceDate: String
        public let status: Status
        public let startDate: String
        public let endDate: String
        public let baseDays: Int
        public let extendedByDays: Int
        public let easyDays: Int
        public let days: [Day]
        /// Pain keeps coming back, or a warning sign was reported: point to a professional.
        public let seeProfessional: Bool
        public let offerNextGoal: Bool
        /// Always "convention": weakly evidenced, and labelled so on screen.
        public let evidence: String
    }

    public struct Conflict: Codable, Sendable, Equatable {
        public let date: String
        public let type: String
    }

    public let block: Block
    /// Nil once the block is over.
    public let today: Day?
    /// 1 for the day after the race.
    public let dayNumber: Int
    public let totalDays: Int
    /// The first day a next plan may hold a hard session.
    public let nextPlanFrom: String
    public let offerNextGoal: Bool
    /// Hard, long or race sessions of the next plan that fall inside the block.
    public let conflicts: [Conflict]
}
