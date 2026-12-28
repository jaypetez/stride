import Foundation
internal import StrideEngineKt

/// What an import has brought in so far (IOS-135; core:shared's `ImportedRuns`, as on Android): the last step of the
/// first start sums it up. The distance is finished text.
public struct ImportedRuns: Sendable, Equatable {
    public let runs: Int
    /// The day of the oldest run (YYYY-MM-DD); nil without runs.
    public let since: String?
    /// The longest run, "21.1", in ``distanceUnit``; nil when no run has a distance.
    public let longest: String?
    /// "km" or "mi".
    public let distanceUnit: String
    /// Runs that look like races, for the runner to confirm in Progress.
    public let races: Int

    public init(runs: Int = 0, since: String? = nil, longest: String? = nil, distanceUnit: String = "", races: Int = 0)
    {
        self.runs = runs
        self.since = since
        self.longest = longest
        self.distanceUnit = distanceUnit
        self.races = races
    }
}

extension StrideEngine {
    /// Counts what is stored: runs only, and the runs the race scorer or the runner takes for races. `zone` is the
    /// device's, an IANA id.
    public func importedRuns(
        _ activities: [RecordedActivity], results: [StoredRaceResult], overrides: [RaceVerdict], zone: String,
        units: Units
    ) throws -> ImportedRuns {
        let activitiesJson = try Bridge.json(activities)
        let resultsJson = try Bridge.json(results)
        let overridesJson = try Bridge.json(overrides)
        let found = try Bridge.call {
            try ImportedRunsBridge.shared.importedRuns(
                activitiesJson: activitiesJson, resultsJson: resultsJson, overridesJson: overridesJson, zoneId: zone,
                imperial: units == .imperial)
        }
        return ImportedRuns(
            runs: Int(found.runs), since: found.since, longest: found.longest, distanceUnit: found.distanceUnit,
            races: Int(found.races))
    }
}
