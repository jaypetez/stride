import Foundation
internal import StrideEngineKt

// The race page (IOS-140): core:shared's `DayReader.racePage`, the rules Android's race pages are put together with. It
// comes from the same `EngineDay` as Today, so a check-in that holds or stops training does so here too. For the app's own
// screens only.

// MARK: - Before the race

/// How the goal time compares with the prediction. `rating` is nil when it cannot be judged.
public struct CockpitGoal: Codable, Sendable, Equatable {
    public enum Rating: String, Codable, Sendable {
        case realistic, stretch, unrealistic
    }

    public let timeSec: Double?
    public let timeText: String?
    public let paceText: String?
    public let rating: Rating?
    public let ratingText: String
    public let summary: String
    /// Predicted minus goal, s: positive when the goal is faster than the prediction.
    public let gapSec: Double?
    public let gapText: String?
}

/// The predicted finish: a median and the range 8 races in 10 should fall in.
public struct CockpitPrediction: Codable, Sendable, Equatable {
    public let medianSec: Double
    public let lowSec: Double
    public let highSec: Double
    public let medianText: String
    public let rangeText: String
    public let paceText: String
    public let basisText: String
    /// Why this is only a rough guess; nil when it rests on enough.
    public let evidenceText: String?
}

/// The long runs so far and to come.
public struct CockpitLongRuns: Codable, Sendable, Equatable {
    public let thresholdM: Double
    public let thresholdText: String
    public let longestM: Double?
    public let longestText: String?
    public let longestDate: String?
    public let count: Int
    public let countText: String
    public let plannedCount: Int
    public let plannedText: String
    public let marathonPaceDoneSec: Double
    public let marathonPacePlannedSec: Double
    public let marathonPaceText: String?
    /// "2 still to come": the longer long runs ahead.
    public let longerText: String?
}

/// One thing worth knowing.
public struct CockpitNote: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let text: String
}

/// The easier weeks before the race.
public struct CockpitTaper: Codable, Sendable, Equatable {
    public struct Week: Codable, Sendable, Equatable {
        public let weekNumber: Int
        public let volumeKm: Double
        public let volumeText: String
        /// The cut from a normal week, 0 to 1.
        public let cut: Double
        public let cutText: String
        public let runs: Int
    }

    public let lengthDays: Int
    /// YYYY-MM-DD, the first taper day.
    public let startDate: String
    public let startText: String
    public let started: Bool
    public let meanCut: Double
    public let summary: String
    public let weeks: [Week]
}

/// One line of what still needs doing; `statusText` is always there, so a status never relies on colour.
public struct CockpitItem: Codable, Sendable, Equatable, Identifiable {
    public enum Status: String, Codable, Sendable {
        case done
        case onTrack = "on_track"
        case toDo = "to_do"
        case later, attention
    }

    /// Where it leads: "goal_time" to the goal, "fitness_check" to the races, "pacing_plan" and "forecast" to pacing,
    /// "fuel" to fuel, "race_week" to race week, any other to the plan.
    public let id: String
    public let title: String
    public let status: Status
    public let statusText: String
    public let text: String
}

/// The goal race at a glance. All text is ready to show.
public struct RaceCockpit: Codable, Sendable, Equatable {
    public let planId: String
    public let raceName: String
    /// The race's own name, when the runner gave one.
    public let eventName: String?
    /// YYYY-MM-DD.
    public let raceDate: String
    public let raceDateText: String
    public let distanceM: Double
    public let distanceText: String
    public let daysToRace: Int
    public let countdownText: String
    public let goal: CockpitGoal
    /// Nil without anything to predict from.
    public let prediction: CockpitPrediction?
    public let longRuns: CockpitLongRuns
    /// What is worth knowing; empty when nothing is.
    public let advisories: [CockpitNote]
    public let taper: CockpitTaper?
    /// What still needs doing, fuel practice and race week too, in the order to show it.
    public let checklist: [CockpitItem]
}

/// Fuel practice so far, counted from logged runs only.
public struct FuelPracticeCount: Codable, Sendable, Equatable {
    public let done: Int
    public let total: Int
}

// MARK: - After the race

/// The finished race, from the runner's own run. The official time may differ: say so.
public struct RaceFinish: Codable, Sendable, Equatable {
    public let raceName: String
    public let eventName: String?
    public let raceDateText: String
    public let timeSec: Double
    public let timeText: String
    public let distanceText: String
    public let paceText: String
    /// "1:19 faster than your goal"; nil without a goal time, or when the run was not the full distance.
    public let goalText: String?
    public let goalMet: Bool
    public let fullDistance: Bool
}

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

// MARK: - The page

/// The race page. Exactly one of ``Kind`` holds, and nothing it leaves out may be shown from elsewhere.
public struct RacePage: Codable, Sendable, Equatable {
    public enum Kind: String, Codable, Sendable {
        /// No plan, or one without a race.
        case none
        /// Training is stopped, or could not be worked out: only the messages.
        case halted
        /// A check-in holds race day: only until when.
        case held
        case ahead, passed
    }

    /// Until when a check-in holds the runner. It names no answer.
    public struct Hold: Codable, Sendable, Equatable {
        /// YYYY-MM-DD, the last held day.
        public let until: String
        /// Pain shortens today further: name no minutes.
        public let painToo: Bool
    }

    public struct Ahead: Codable, Sendable, Equatable {
        public let cockpit: RaceCockpit
        /// The race is within seven days, or today.
        public let isRaceWeek: Bool
        /// Nil without fuel practice in the plan.
        public let practice: FuelPracticeCount?
        /// Nil without a prediction.
        public let range: RaceRange?
        public let bars: RaceBuildBars
    }

    /// What the page says about the gentle days after the race.
    public enum RecoveryCard: String, Codable, Sendable {
        /// Nothing: how the race went is not known, or it was not started.
        case none
        /// Training is stopped: no day is drawn, offered or announced.
        case paused
        case block
        /// A check-in rests today: no easy day is offered or promised yet.
        case rest
        /// The runner has none: they may start one.
        case offer
        /// It starts tomorrow.
        case tomorrow
    }

    public struct Passed: Codable, Sendable, Equatable {
        public let raceDate: String
        /// The name the runner gave the race.
        public let raceName: String?
        /// Nil until it is known: ask how it went.
        public let outcome: RaceOutcome?
        /// The runner said so, and can take it back; else it was read from their run.
        public let outcomeEntered: Bool
        /// Nil when no run of the race was found.
        public let finish: RaceFinish?
        public let recoveryCard: RecoveryCard
        /// Only for ``RecoveryCard/block``.
        public let recovery: RaceRecovery?
        /// Offer to pick the next goal.
        public let nextGoal: Bool
    }

    public let kind: Kind
    /// There is a plan; with ``Kind/none`` it builds fitness without a race.
    public let hasPlan: Bool
    /// Why training is stopped; empty while it is not.
    public let messages: [String]
    /// For ``Kind/held``, and for ``Kind/ahead`` when a hold ends before the race.
    public let hold: Hold?
    /// Only for ``Kind/ahead``.
    public let ahead: Ahead?
    /// Only for ``Kind/passed``.
    public let passed: Passed?

    /// What to show when even the engine's page cannot be read.
    static let stopped = RacePage(
        kind: .halted, hasPlan: true, messages: [DayReport.unreadable], hold: nil, ahead: nil, passed: nil)
}

extension EngineDay {
    /// The race page, with what the runner entered for it; what they entered about the race itself is ``DayRequest/racePlan``.
    /// It never fails: what cannot be worked out is a stop, without any target.
    public func racePage(_ entries: RaceEntries) -> RacePage {
        let json = (try? Bridge.json(entries)) ?? ""
        let page = RaceHubBridge.shared.pageJson(day: ref.value, entriesJson: json)
        return (try? JSONDecoder().decode(RacePage.self, from: Data(page.utf8))) ?? .stopped
    }
}
