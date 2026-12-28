// Where the race page draws its lane and bars (IOS-141, core:shared's `RaceRange` and `RaceBuildBars`). Places, not
// numbers to read: the texts are ``CockpitPrediction``'s and ``CockpitGoal``'s own.

/// The predicted range and the goal on one lane, 0 (fastest) to 1 (slowest).
public struct RaceRange: Codable, Sendable, Equatable {
    public let low: Double
    public let median: Double
    public let high: Double
    /// Nil without a goal time.
    public let goal: Double?
}

/// How full the bars of "Your build so far" and the taper are, 0 to 1; nil draws none.
public struct RaceBuildBars: Codable, Sendable, Equatable {
    public let longRuns: Double?
    public let marathonPace: Double?
    /// The time run at marathon pace so far; nil when the plan has none.
    public let marathonPaceDoneText: String?
    public let practice: Double?
    /// When to end a longer long run, whatever its distance; nil when none is still to come.
    public let longerRunStop: String?
    /// One for each week of the taper.
    public let taper: [Double]
}
