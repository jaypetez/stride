import Foundation
internal import StrideEngineKt

// Race pacing (IOS-140): core:shared's `DayReader.pacingPage`, the rules Android's pacing page is put together with, and what
// the page changes. A race that a check-in holds has no splits, no target and no band here. For the app's own screens only.

// MARK: - The race's state

/// The head of every page about the race: which state it is in, with what a check-in leaves of it.
public struct RaceState: Codable, Sendable, Equatable {
    public let kind: RacePage.Kind
    public let hasPlan: Bool
    /// Why training is stopped; empty while it is not.
    public let messages: [String]
    /// For ``RacePage/Kind/held``, and for ``RacePage/Kind/ahead`` when a hold ends before the race.
    public let hold: RacePage.Hold?

    /// What to show when even the engine's page cannot be read.
    static let stopped = RaceState(kind: .halted, hasPlan: true, messages: [DayReport.unreadable], hold: nil)
}

/// The finish time to pace and fuel for.
public struct RaceTarget: Codable, Sendable, Equatable {
    public enum Source: String, Codable, Sendable {
        /// `chosen`: a time the runner set themselves.
        case goal, prediction, chosen
    }

    public let sec: Double
    public let source: Source
    /// The goal is rated out of reach for now: it is only used when the runner picks it.
    public let goalTooFast: Bool
}

// MARK: - The splits

/// One km or mile (the last may be shorter).
public struct RaceDaySplit: Codable, Sendable, Equatable, Identifiable {
    public var id: Int { index }
    public let index: Int
    /// "5", or the distance at the finish, "42.2".
    public let label: String
    public let endM: Double
    public let timeSec: Double
    public let timeText: String
    public let cumulativeSec: Double
    public let cumulativeText: String
    public let paceText: String
    /// "+1.2%"; nil without a course.
    public let gradeText: String?
    public let gainM: Double
    public let lossM: Double
}

/// Race-day splits, ready to show. The split times add up to ``targetSec``.
public struct RaceDayModel: Codable, Sendable, Equatable {
    public struct Halves: Codable, Sendable, Equatable {
        public let firstSec: Double
        public let secondSec: Double
        public let text: String
    }

    public struct Course: Codable, Sendable, Equatable {
        public let gainM: Double
        public let lossM: Double
        public let text: String
    }

    /// Form on race morning; an estimate that assumes the rest of the plan is run as written.
    public struct Form: Codable, Sendable, Equatable {
        /// "ready", "tired" or "very_rested".
        public let status: String
        public let statusText: String
        public let form: Double
        public let formText: String
        public let note: String
    }

    public let raceName: String
    public let distanceM: Double
    public let distanceText: String
    public let strategy: String
    public let strategyText: String
    /// The time asked for.
    public let goalSec: Double
    public let goalText: String
    /// What the splits add up to: the goal, slowed for the heat.
    public let targetSec: Double
    public let targetText: String
    public let averagePaceText: String
    /// Too hot to pace: there are no splits, run by effort.
    public let byEffort: Bool
    public let halves: Halves?
    public let splits: [RaceDaySplit]
    public let course: Course?
    public let heat: HeatView?
    public let form: Form?
    public let notes: [CockpitNote]
    /// A compact pace band as plain text, for sharing.
    public let bandText: String
}

// MARK: - The course, the forecast and the band

/// The course as a hill profile, with the planned pace per split as a stepped line. A view only scales it to its size.
public struct CoursePicture: Codable, Sendable, Equatable {
    public struct Hill: Codable, Sendable, Equatable {
        /// 0 to 1 along the course.
        public let x: Double
        /// 0 to 1.
        public let height: Double
    }

    public struct Step: Codable, Sendable, Equatable {
        /// Where the split ends, 0 to 1 along the course.
        public let end: Double
        /// 0 to 1, faster is higher.
        public let height: Double
    }

    public let hills: [Hill]
    /// Empty when it is too hot to pace.
    public let pace: [Step]
    public let lowText: String
    public let highText: String
    /// Nil without ``pace``.
    public let slowestText: String?
    public let fastestText: String?
}

/// The forecast's two steppers: what they show, and what to store for one degree less or more. Nil is a step that cannot
/// be taken.
public struct WeatherSteps: Codable, Sendable, Equatable {
    public let tempText: String
    public let dewText: String
    public let cooler: ExpectedConditions?
    public let warmer: ExpectedConditions?
    public let drier: ExpectedConditions?
    public let moreHumid: ExpectedConditions?
}

/// ``RaceDayModel/bandText`` in the parts the printed band is laid out from.
public struct PaceBand: Codable, Sendable, Equatable {
    /// "5 km" and the clock there, "24:37".
    public struct Row: Codable, Sendable, Equatable {
        public let label: String
        public let timeText: String
    }

    public let title: String
    public let strategyText: String
    public let rows: [Row]
}

// MARK: - The page

/// The race pacing page.
public struct PacingPage: Codable, Sendable, Equatable {
    /// A time the runner can go back to with one tap.
    public struct Choice: Codable, Sendable, Equatable {
        /// What to store as ``RacePlanInputs/targetSec``; nil is the default.
        public let targetSec: Double?
        /// Ask first: the goal is rated out of reach for now, and is only raced on purpose.
        public let ask: Bool
    }

    public struct Ahead: Codable, Sendable, Equatable {
        public let raceDate: String
        public let distanceM: Double
        public let goal: CockpitGoal
        public let prediction: CockpitPrediction?
        /// Nil when there is no time to pace for.
        public let target: RaceTarget?
        /// Nil without a time to pace for, and when it cannot be paced (``problem``).
        public let splits: RaceDayModel?
        /// Why it cannot be paced, shown as is.
        public let problem: String?
        /// The splits five at a time; nil when they are few enough to show at once.
        public let brief: [RaceDaySplit]?
        public let perMile: Bool
        public let negativeSplit: Bool
        public let conditions: ExpectedConditions?
        /// What to store when the runner adds a forecast.
        public let firstConditions: ExpectedConditions
        /// Nil without ``conditions``.
        public let weather: WeatherSteps?
        public let hasCourse: Bool
        public let courseName: String?
        /// Nil without a course.
        public let coursePicture: CoursePicture?
        /// The band to share or print; nil without splits.
        public let band: PaceBand?
        /// The runner saved their splits.
        public let ready: Bool
        /// Back to the goal time; nil when it is the one in use, or there is none.
        public let toGoal: Choice?
        /// To the likely time; nil when it is the one in use, or there is no goal to choose it over.
        public let toPrediction: Choice?
    }

    public let state: RaceState
    /// Only for ``RacePage/Kind/ahead``.
    public let ahead: Ahead?
}

/// A course file read for one race: the course, or why it is not used (shown as is).
public struct CourseFile: Codable, Sendable, Equatable {
    /// As it is stored, a point every 100 m.
    public let course: [CoursePoint]?
    public let problem: String?
}

extension EngineDay {
    /// The pacing page, with what the runner entered for the race. It never fails, as ``racePage(_:)``.
    public func pacingPage(_ entries: RaceEntries) -> PacingPage {
        let json = (try? Bridge.json(entries)) ?? ""
        let page = RacePacingBridge.shared.pageJson(day: ref.value, entriesJson: json)
        return (try? JSONDecoder().decode(PacingPage.self, from: Data(page.utf8)))
            ?? PacingPage(state: .stopped, ahead: nil)
    }
}

extension StrideEngine {
    /// `inputs` with the target `minutes` later or earlier, from what is stored, or from the time `shownSec` on screen
    /// before the first change.
    public func stepped(_ inputs: RacePlanInputs, minutes: Int, shownSec: Double?) throws -> RacePlanInputs {
        let stored = try Bridge.json(inputs)
        let json = try Bridge.call {
            try RacePacingBridge.shared.steppedJson(
                inputsJson: stored, minutes: Int32(clamping: minutes),
                shownSec: shownSec.map { KotlinDouble(value: $0) })
        }
        do {
            return try JSONDecoder().decode(RacePlanInputs.self, from: Data(json.utf8))
        } catch {
            throw EngineError(message: "could not read the engine's race plan")
        }
    }

    /// The item of the race-week list that is ticked with the splits.
    public var pacePlanItem: String { RacePacingBridge.shared.pacePlanItem() }

    /// A file with more bytes than this is never a course: stop reading there and pass nil to
    /// ``course(gpx:distanceM:units:)``.
    public var maxCourseBytes: Int { Int(RacePacingBridge.shared.maxCourseBytes()) }

    /// The course in a GPX file, for the race of `distanceM`. A broken, too large (`gpx` is nil) or unrelated file is
    /// refused with a reason; it never fails. Nothing leaves the phone.
    public func course(gpx: Data?, distanceM: Double, units: Units) -> CourseFile {
        let text = gpx.map { String(decoding: $0, as: UTF8.self) }
        let json = RacePacingBridge.shared.courseJson(gpx: text, distanceM: distanceM, imperial: units == .imperial)
        return (try? JSONDecoder().decode(CourseFile.self, from: Data(json.utf8)))
            ?? CourseFile(course: nil, problem: "The file could not be read.")
    }

    /// "45 min" or "2 h 10 min" into the race.
    public func raceMinute(_ minute: Int) -> String {
        RacePacingBridge.shared.raceMinute(minute: Int32(clamping: minute))
    }
}
