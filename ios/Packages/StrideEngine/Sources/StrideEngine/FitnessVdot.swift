import Foundation

// The VDOT card of the Fitness screen (IOS-045): core:shared `vdotCard` over `fitnessVdot`, the functions Android's
// InsightsRepository uses for its VdotCard (PLAN-065). The card arrives inside ``FitnessScreenModel`` as display
// data: chart values, axis ticks and every number already formatted; dates as ISO keys (the app formats them for the
// reader's locale) and epoch days on the chart's x axis. contracts/science-golden's fitness-screen.json pins it for
// the demo season.

/// A corner of the step line: epoch `day`, `vdot`.
public struct VdotChartPoint: Codable, Sendable, Equatable {
    public let day: Int64
    public let vdot: Double
}

/// One evidence point; `mark` is "used" (a filled dot), "unused" (a hollow dot) or "break" (a hollow square).
public struct VdotChartMark: Codable, Sendable, Equatable {
    public let day: Int64
    public let vdot: Double
    public let mark: String
}

/// One point of the forward estimate band.
public struct VdotChartBandPoint: Codable, Sendable, Equatable {
    public let day: Int64
    public let low: Double
    public let median: Double
    public let high: Double
}

/// A lane at `vdot`, labelled `label` on the leading side and `endLabel` (the goal-race time) on the trailing side.
public struct VdotChartTick: Codable, Sendable, Equatable {
    public let vdot: Double
    public let label: String
    public let endLabel: String?
}

/// A split mark on the date axis at epoch `day`; `date` is its YYYY-MM-DD key.
public struct VdotChartDateTick: Codable, Sendable, Equatable {
    public let day: Int64
    public let date: String
}

/// The progression chart (Android `ProgressionChartData`).
public struct VdotChartModel: Codable, Sendable, Equatable {
    public let fromDay: Int64
    /// Today: the step line is held to here and a rule marks it.
    public let todayDay: Int64
    /// The last day drawn: race day with a band, else today.
    public let endDay: Int64
    public let yMin: Double
    public let yMax: Double
    /// One point per history step, where each value starts (the audio graph's data).
    public let points: [VdotChartPoint]
    /// The step line's corners in drawing order: it moves only on evidence and is held to today.
    public let stepLine: [VdotChartPoint]
    public let marks: [VdotChartMark]
    public let band: [VdotChartBandPoint]
    /// The dashed goal line; nil for none.
    public let goalVdot: Double?
    public let yTicks: [VdotChartTick]
    public let xTicks: [VdotChartDateTick]
}

/// One piece of evidence for a step. `kind`: "start", "break", "checkpoint", "race" or "time_trial";
/// `distanceText` and `timeText` are both set or both nil.
public struct VdotEvidenceRow: Codable, Sendable, Equatable {
    public let kind: String
    public let used: Bool
    /// The evidence's VDOT, or "–".
    public let vdotText: String
    public let distanceText: String?
    public let timeText: String?
    /// A break's length in days.
    public let gapDays: Int
    /// A break's factor ("0.970").
    public let factorText: String
}

/// One step of the history: from `date` (YYYY-MM-DD) the VDOT was `vdotText`, because of `evidence`.
public struct VdotStepRow: Codable, Sendable, Equatable {
    public let date: String
    public let vdotText: String
    public let evidence: [VdotEvidenceRow]
}

/// One week of the band: the VDOT range and the goal-race time range on `date`.
public struct VdotBandRow: Codable, Sendable, Equatable {
    public let date: String
    public let lowVdotText: String
    public let highVdotText: String
    public let lowTimeText: String
    public let highTimeText: String
}

/// The goal race: its `name`, else its standard `race` key ("5k", "10k", "half", "marathon"), else
/// `distanceText` ("12.0 km", "7.5 mi"). `goalTimeText` and `goalVdotText` are both set or both nil.
public struct VdotGoalModel: Codable, Sendable, Equatable {
    public let name: String?
    public let race: String?
    public let distanceText: String
    public let goalTimeText: String?
    public let goalVdotText: String?
}

/// The predicted goal-race time with its 80% range.
public struct VdotPredictionModel: Codable, Sendable, Equatable {
    public let medianText: String
    public let lowText: String
    public let highText: String
}

/// The VDOT history part of the card.
public struct VdotProgressionModel: Codable, Sendable, Equatable {
    /// The window, YYYY-MM-DD.
    public let from: String
    public let asOf: String
    public let prediction: VdotPredictionModel?
    public let goal: VdotGoalModel?
    /// Nil when there is nothing to draw: the card shows `reason` instead of the chart and the table.
    public let chart: VdotChartModel?
    public let reason: String?
    public let bandReason: String?
    public let steps: [VdotStepRow]
    /// The band's race day; nil without a band.
    public let bandRaceDate: String?
    public let band: [VdotBandRow]
}

/// One fused race estimate: `race` is the standard key ("5k", "10k", "half", "marathon"), else nil (`distanceText` names it).
/// `lowText` and `highText` (the 80% range) are both set or both nil.
public struct VdotEstimateRow: Codable, Sendable, Equatable {
    public let race: String?
    public let distanceText: String
    public let timeText: String
    public let lowText: String?
    public let highText: String?
}

/// The VDOT progression and race estimates card (Android `VdotCard`).
public struct VdotCardModel: Codable, Sendable, Equatable {
    /// "Current VDOT `currentVdotText`"; nil with nothing to go on.
    public let currentVdotText: String?
    public let progression: VdotProgressionModel?
    public let predictions: [VdotEstimateRow]
}
