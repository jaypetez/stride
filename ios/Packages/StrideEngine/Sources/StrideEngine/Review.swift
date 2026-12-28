import Foundation
internal import StrideEngineKt

// The pages opened from Progress (IOS-133): core:shared's `ReviewSession` puts the week review, running load beside total
// load, and long-run durability together from the stored rows, as Android's screens show them. Everything is text and bars
// the app draws. contracts/science-golden's week-review-screen.json and review-pages.json pin them for the demo season.

/// The rows the pages are worked out from.
public struct ReviewRequest: Codable, Sendable, Equatable {
    /// What today is worked out from: the review shows next week as the Plan page does.
    public var day: DayRequest
    /// Every run's fastest stretches, for the week's records.
    public var efforts: [StoredBestEffort]
    /// What the runner wrote down of a run's weather, by activity id.
    public var conditions: [String: Weather]
    /// Past days a check-in or tired readings held, from the app's own log of the plan's days. Those the kept check-ins
    /// still know are added.
    public var excused: Set<String>

    public struct Weather: Codable, Sendable, Equatable {
        public let altitudeM: Double?
        public let tempC: Double?
        public let dewPointC: Double?

        public init(altitudeM: Double?, tempC: Double?, dewPointC: Double?) {
            self.altitudeM = altitudeM
            self.tempC = tempC
            self.dewPointC = dewPointC
        }
    }

    public init(
        day: DayRequest, efforts: [StoredBestEffort] = [], conditions: [String: Weather] = [:],
        excused: Set<String> = []
    ) {
        self.day = day
        self.efforts = efforts
        self.conditions = conditions
        self.excused = excused
    }
}

// MARK: - The week review

/// One week as text. Dates stay YYYY-MM-DD.
public struct WeekReview: Codable, Sendable, Equatable {
    /// One number of the week; planned text and share (0 to 1) only when the plan asked for it.
    public struct Tile: Codable, Sendable, Equatable {
        public let label: String
        public let valueText: String
        public let plannedText: String?
        public let fraction: Double?
    }

    public struct KeySession: Codable, Sendable, Equatable {
        /// `<date>.<index>`.
        public let key: String
        public let date: String
        public let title: String
        public let stateText: String
        /// The run it was done as.
        public let activityId: Int64?
        public let resultStatus: String?
        public let resultStatusText: String?
        public let resultText: String?
    }

    /// Sleep or resting heart rate against the runner's own normal.
    public struct Vital: Codable, Sendable, Equatable {
        public let label: String
        public let valueText: String
        public let normalText: String
        public let word: String
        public let text: String
    }

    public struct Record: Codable, Sendable, Equatable {
        public let date: String
        public let label: String
        public let timeText: String
        public let detailText: String
    }

    public struct PlanChange: Codable, Sendable, Equatable {
        public let date: String
        public let text: String
    }

    public struct NextSession: Codable, Sendable, Equatable {
        public let key: String
        public let date: String
        public let title: String
        public let whyText: String
        public let detailText: String?
    }

    public let weekStart: String
    public let weekEnd: String
    public let inProgress: Bool
    public let hasPlan: Bool
    public let headline: String
    public let lines: [String]
    /// "4 of 5 runs"; nil when the plan asked for no run yet, or some of the week is not held against it.
    public let keptText: String?
    public let keptFraction: Double?
    public let tiles: [Tile]
    public let keySessions: [KeySession]
    public let vitals: [Vital]
    public let records: [Record]
    public let planChanges: [PlanChange]
    public let nextWeekDistanceText: String?
    public let nextSessions: [NextSession]
    /// Said in place of ``nextSessions`` when a check-in leaves none of them. It names no reason.
    public let nextWeekNote: String?
}

/// Everything on the shared picture of a week. It leaves the phone: nothing about the body, a check-in, a change of the
/// plan or a place is in it (ADR 0011).
public struct WeekShare: Codable, Sendable, Equatable {
    public struct Figure: Codable, Sendable, Equatable {
        public let label: String
        public let valueText: String
    }

    public let weekStart: String
    public let weekEnd: String
    public let headline: String
    public let keptText: String?
    public let figures: [Figure]
    public let records: [Figure]
    public let fileName: String
}

/// One week's page.
public struct WeekReviewPage: Codable, Sendable, Equatable {
    /// Where the week stands from today.
    public enum Week: String, Codable, Sendable {
        case this, last, earlier
    }

    public let review: WeekReview
    /// The week's sentences for under its headline.
    public let lines: [String]
    public let share: WeekShare
    public let week: Week
    /// There is a week with training before this one.
    public let hasPrevious: Bool
    public let hasNext: Bool
}

// MARK: - Running load

public struct RunningLoadHeadline: Codable, Sendable, Equatable {
    /// Running load of the last 7 days, and the total it is part of.
    public let valueText: String
    public let totalText: String
    /// How running compares with usual; nil while that is not known.
    public let statusWord: String?
    public let tone: MetricTone
}

/// The load of the 7 days `from` to `to`.
public struct RunningLoadWeek: Codable, Sendable, Equatable {
    public let from: String
    public let to: String
    public let running: Double
    public let other: Double
    public let runningText: String
    public let totalText: String
}

/// The running-load tile of the Progress hub: a headline and up to 12 weeks, or why there is nothing.
public struct RunningLoadTile: Codable, Sendable, Equatable {
    public let headline: RunningLoadHeadline?
    public let weeks: [Double]
    public let emptyText: String?
}

public struct RunningLoadPage: Codable, Sendable, Equatable {
    /// The biggest single-run jump of the last week.
    public struct Spike: Codable, Sendable, Equatable {
        public let word: String
        public let sentence: String
        /// False when there is nothing to compare the run with yet: that is no jump, and no all-clear either.
        public let jumped: Bool
    }

    /// Nil without any load: ``emptyText`` says why.
    public let headline: RunningLoadHeadline?
    public let emptyText: String?
    /// 7-day weeks ending today, oldest first.
    public let weeks: [RunningLoadWeek]
    public let ticks: [ChartTick]
    public let sentence: String?
    /// This week's running against the usual, "1.12"; nil with too few weeks.
    public let ratioText: String?
    /// Nil only when no run was longer than usual.
    public let spike: Spike?
    public let spikeEvidence: String
    public let method: String
}

// MARK: - Long-run durability

public struct DurabilityPage: Codable, Sendable, Equatable {
    public enum Direction: String, Codable, Sendable, CaseIterable {
        case improving, steady, slipping
        case notEnough = "not_enough"
    }

    /// One compared run: how much pace per heartbeat was lost late on, or gained.
    public struct Point: Codable, Sendable, Equatable {
        public let activityId: Int64?
        public let date: String
        public let lossPct: Double
        /// Without a sign: "4.0".
        public let percentText: String
        public let gained: Bool
    }

    /// A long run left out, and why.
    public struct LeftOut: Codable, Sendable, Equatable {
        public let activityId: Int64?
        public let date: String
        public let text: String
    }

    /// A lane of the chart: `held`, `some_fade` or `faded`.
    public struct Band: Codable, Sendable, Equatable {
        public let key: String
        public let low: Double
        public let high: Double
    }

    public let blockWeeks: Int
    public let direction: Direction
    /// Where it is heading, or how many runs a trend needs.
    public let text: String
    public let caveat: String
    /// Oldest first.
    public let points: [Point]
    /// How many more comparable runs a trend needs.
    public let runsMissing: Int
    public let leftOutCount: Int
    /// The newest of them, newest first.
    public let leftOut: [LeftOut]
    public let bands: [Band]
    public let ticks: [ChartTick]
}

// MARK: - The session

/// The three pages over one read of the rows. Add the runs of ``weekRunIds(_:)`` before ``week(_:)`` and those of
/// ``longRunIds`` before ``durability()``. Use it from one task at a time.
public struct ReviewSession: Sendable {
    private let ref: KotlinRef<StrideEngineKt.ReviewSession>

    fileprivate init(_ session: StrideEngineKt.ReviewSession) {
        ref = KotlinRef(session)
    }

    private static var bridge: ReviewBridge { ReviewBridge.shared }

    /// The Monday of the week `weeks` after that of `date` (nil: today), never after this week's.
    public func monday(of date: String?, weeks: Int = 0) -> String {
        Self.bridge.weekOf(session: ref.value, date: date, weeks: Int32(clamping: weeks))
    }

    /// The runs that were matched to a session of the week of `date`.
    public func weekRunIds(_ date: String?) -> [Int64] {
        ref.value.weekRunIds(date: date).map(\.int64Value)
    }

    /// The runs of the last 16 weeks that are long enough to compare.
    public var longRunIds: [Int64] { ref.value.longRunIds.map(\.int64Value) }

    /// Reads what one run says of its session and of how it held up. Nothing of `streams` and `laps` is kept.
    public func addRun(_ id: Int64, streams: ActivityStreams?, laps: [Lap]) throws {
        let json = try Bridge.json(laps)
        try Bridge.call {
            try Self.bridge.addRun(session: ref.value, id: id, streams: streams?.kotlin, lapsJson: json)
        }
    }

    /// The review of the week of `date`.
    public func week(_ date: String?) throws -> WeekReviewPage {
        try Self.decode(WeekReviewPage.self) { try Self.bridge.weekJson(session: ref.value, date: date) }
    }

    public func runningLoad(_ range: MetricRange) throws -> RunningLoadPage {
        try Self.decode(RunningLoadPage.self) {
            try Self.bridge.runningLoadJson(session: ref.value, range: range.rawValue)
        }
    }

    public func runningLoadTile() throws -> RunningLoadTile {
        try Self.decode(RunningLoadTile.self) { try Self.bridge.runningLoadTileJson(session: ref.value) }
    }

    public func durability() throws -> DurabilityPage {
        try Self.decode(DurabilityPage.self) { try Self.bridge.durabilityJson(session: ref.value) }
    }

    /// The error never carries the text: it is about the runner's body.
    private static func decode<T: Decodable>(_ type: T.Type, _ json: () throws -> String) throws -> T {
        let text = try Bridge.call(json)
        do {
            return try JSONDecoder().decode(T.self, from: Data(text.utf8))
        } catch {
            throw EngineError(message: "could not read the engine's review")
        }
    }
}

extension StrideEngine {
    /// The pages opened from Progress over `request`, the saved `plan` (nil: none) and what is `kept` of the check-ins.
    /// Rows that cannot be read throw: show an error then, and nothing of them.
    public func reviewSession(
        _ request: ReviewRequest, plan: TrainingPlan?, kept: KeptCheckIns, units: Units
    ) throws -> ReviewSession {
        let json = try Bridge.json(request)
        return ReviewSession(
            try Bridge.call {
                try ReviewBridge.shared.session(
                    kept: kept.kotlin, plan: plan?.ref.value, requestJson: json, imperial: units == .imperial)
            })
    }

    /// A stored reason of the plan in the app's own words. Its dates stay YYYY-MM-DD.
    public func plainReason(_ reason: String) -> String {
        ReviewBridge.shared.plainReason(reason: reason)
    }

    /// How one run held up, as engine JSON (`runDurability`).
    public func runDurability(inputJson: String) throws -> String {
        try Bridge.call { try ReviewBridge.shared.runDurability(inputJson: inputJson) }
    }

    /// Where the long runs are heading, as engine JSON (`durabilityTrend`).
    public func durabilityTrend(inputJson: String) throws -> String {
        try Bridge.call { try ReviewBridge.shared.durabilityTrend(inputJson: inputJson) }
    }

    /// How many more comparable long runs a trend needs after `compared`.
    public func durabilityRunsMissing(compared: Int) -> Int {
        Int(ReviewBridge.shared.durabilityRunsMissing(compared: Int32(clamping: compared)))
    }

    /// A run's splits, as engine JSON (`runSplits`).
    public func runSplits(inputJson: String) throws -> String {
        try Bridge.call { try ReviewBridge.shared.runSplits(inputJson: inputJson) }
    }
}
