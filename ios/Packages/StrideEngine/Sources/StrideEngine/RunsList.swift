internal import StrideEngineKt

// The redesigned runs list and Records page (IOS-131, Android's `ActivitiesScreen` and `RacesScreen`): core:shared's
// `runsList` and `recordsPage` over the stored rows. Both cross as JSON: they are display data, every number is text.

/// What the runs list is made of, as stored.
public struct RunsListRequest: Codable, Sendable, Equatable {
    public var activities: [RecordedActivity]
    /// The scorer's verdicts and the runner's own, which win.
    public var results: [RaceFlag]
    public var overrides: [RaceVerdict]
    /// The stored progress of the saved plan.
    public var progress: [ProgressRow]
    /// The phone's zone, for an activity without one.
    public var zone: String
    public var imperial: Bool

    public init(
        activities: [RecordedActivity], results: [RaceFlag] = [], overrides: [RaceVerdict] = [],
        progress: [ProgressRow] = [], zone: String, imperial: Bool = false
    ) {
        self.activities = activities
        self.results = results
        self.overrides = overrides
        self.progress = progress
        self.zone = zone
        self.imperial = imperial
    }
}

/// The whole runs list as text; the words around it and the dates are the screen's.
public struct RunsList: Codable, Sendable, Equatable {
    /// Every filter worth showing with the months it leaves; the first shows everything. Empty without activities.
    public let filters: [RunsListFilter]
    /// Every activity, newest first.
    public let rows: [RunsListRow]
}

/// "all", "runs", "races", or one sport other than running with its name in ``sport``.
public struct RunsListFilter: Codable, Sendable, Equatable {
    public let key: String
    public let sport: String?
    public let months: [RunsListMonth]
}

/// One month: ``count`` runs (activities when ``ofRuns`` is false), their distance if they have one, and their time.
public struct RunsListMonth: Codable, Sendable, Equatable {
    /// `yyyy-MM`.
    public let key: String
    public let year: Int
    public let month: Int
    public let count: Int
    public let ofRuns: Bool
    public let distance: String?
    public let time: String
    /// Its rows, newest first.
    public let activityIds: [Int64]
}

public struct RunsListRow: Codable, Sendable, Equatable {
    public let id: Int64
    public let name: String
    /// As ``RecordedActivity/sport``, for the icon.
    public let sport: String
    /// The sport's word, when it is not a plain run.
    public let sportLabel: String?
    public let startEpochSec: Int64
    public let timeZone: String?
    /// The row's big number: the distance, or the time of an activity without one.
    public let lead: String
    public let leadUnit: String?
    /// The time, when ``lead`` is the distance.
    public let time: String?
    /// The measured pace, of runs only.
    public let pace: String?
    public let isRace: Bool
    /// How the planned session it was matched to went: "Done", "Partly done".
    public let session: String?
}

/// What the Records page is made of, as stored.
public struct RecordsPageRequest: Codable, Sendable, Equatable {
    public var results: [StoredRaceResult]
    public var overrides: [RaceVerdict]
    public var efforts: [StoredBestEffort]
    /// Today, YYYY-MM-DD: a record of the last week is new.
    public var asOf: String
    public var imperial: Bool

    public init(
        results: [StoredRaceResult], overrides: [RaceVerdict], efforts: [StoredBestEffort], asOf: String,
        imperial: Bool = false
    ) {
        self.results = results
        self.overrides = overrides
        self.efforts = efforts
        self.asOf = asOf
        self.imperial = imperial
    }
}

/// The whole Records page; every number is text, the words around it and the dates are the screen's.
public struct RecordsPage: Codable, Sendable, Equatable {
    /// The runs that may have been a race and nobody has judged, newest first.
    public let toConfirm: [RecordsRun]
    /// The record set last; nil without a record.
    public let latest: RecordsBest?
    /// The other records, shortest distance first.
    public let records: [RecordsBest]
    /// The distances still to run, by key.
    public let missing: [String]
    /// Every race, after the runner's verdicts.
    public let history: [RecordsRun]
    /// The runs the runner said were no race.
    public let rejected: [RecordsRun]
}

/// A run that is, may be or is not a race.
public struct RecordsRun: Codable, Sendable, Equatable {
    public let activityId: Int64
    public let name: String
    /// YYYY-MM-DD.
    public let date: String
    public let distance: String
    public let distanceUnit: String
    public let time: String
    /// Nil when the pace is not to be trusted.
    public let vdot: String?
    /// How sure the scorer is: "82%".
    public let confidence: String
    /// Why the scorer thinks so, strongest first, at most three.
    public let reasons: [String]
    public let isRace: Bool
    /// The runner's own verdict, "confirmed" or "rejected"; nil when the scorer decided.
    public let verdict: String?
}

/// The best time over a distance.
public struct RecordsBest: Codable, Sendable, Equatable {
    /// "400m", "1k", "1mi", "5k", "10k", "half" or "marathon".
    public let distance: String
    public let time: String
    public let activityId: Int64
    public let activityName: String
    /// YYYY-MM-DD.
    public let date: String
    /// Not set this year, so the date is shown with its year.
    public let otherYear: Bool
    /// The time of a whole race; else the fastest stretch of a run.
    public let ofRace: Bool
    /// Set within the last week.
    public let isNew: Bool
    /// What it took off the record before it; nil without a gain.
    public let gain: String?
}

extension StrideEngine {
    /// The runs list with its filters, month totals and plan marks; `plan` is the saved plan. With what `past` knows, no
    /// run of a day that a check-in or tired readings eased is marked as less than the plan.
    public func runsList(_ request: RunsListRequest, plan: TrainingPlan? = nil, past: PlanPast? = nil) throws
        -> RunsList
    {
        let json = try Bridge.json(request)
        let kept = past?.kept ?? .nothing
        let list = try Bridge.call {
            try RunsListBridge.shared.list(
                requestJson: json, plan: plan?.ref.value, kept: kept.kotlin, log: past?.log.text,
                today: past?.today ?? "")
        }
        return try MetricsJSON.decode(RunsList.self, list, "runs list")
    }

    /// The Records page: the runs to confirm, the records and the races.
    public func recordsPage(_ request: RecordsPageRequest) throws -> RecordsPage {
        let json = try Bridge.json(request)
        let page = try Bridge.call { try RunsListBridge.shared.records(requestJson: json) }
        return try MetricsJSON.decode(RecordsPage.self, page, "records page")
    }
}
