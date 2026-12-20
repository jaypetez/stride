import Foundation
import StrideEngine

/// The Progress hub's and metric pages' words (NAV-031), from the `Progress` String Catalog: Android's `progress_*`
/// and `metric_*` strings. Every number arrives from the engine (`metricTiles` / `metricDetail`, already rounded to
/// the catalogue's decimals) and is printed by the engine's formatters; this only puts words around it.
enum ProgressText {
    private static func text(_ value: String.LocalizationValue) -> String {
        progressString(value)
    }

    static var loading: String { text("Loading progress") }
    static var calculating: String { text("Calculating fitness…") }
    static var importingHistory: String {
        text("Still importing your history — fitness will fill in as older runs arrive.")
    }
    static var failedTitle: String { text("Couldn't load this screen") }
    static var failedMessage: String { text("Stride couldn't read your data. It is still on this device; try again.") }
    static var tryAgain: String { text("Try again") }
    static var noData: String { text("no data yet") }
    static var opensDetails: String { text("Opens details") }
    static var rangeLabel: String { text("Range") }
    static var meansHeading: String { text("What it means") }
    static var methodHeading: String { text("How Stride works it out") }
    static var relatedHeading: String { text("Related") }
    static var readMethod: String { text("Read the method") }
    static var askCoach: String { text("Ask the coach about this") }
    static var notFound: String { text("This metric does not exist.") }
    /// The Progress switch's group label (NAV-032).
    static var switchLabel: String { text("Progress view") }

    /// A Progress view's segment label (NAV-032).
    static func section(_ section: ProgressSection) -> String {
        switch section {
        case .overview: text("Overview")
        case .runs: text("Runs")
        case .records: text("Records")
        }
    }

    static func group(_ group: MetricGroup) -> String {
        switch group {
        case .formLoad: text("Form and load")
        case .body: text("Body")
        case .performance: text("Performance")
        case .history: text("History")
        }
    }

    /// A metric's display name; the race estimate names its race (`race`, e.g. "Half marathon") when it has one.
    static func name(_ id: MetricId, race: String? = nil) -> String {
        guard id == .racePrediction else { return id.progressName }
        return race.map { text("\($0) estimate") } ?? text("Race estimate")
    }

    /// How Stride works a metric out: one sentence, no numbers (Android `metric_method_*`).
    static func method(_ id: MetricId) -> String { id.progressMethod }

    /// The range switch's label and its spoken form.
    static func range(_ range: MetricRange) -> (label: String, spoken: String) {
        switch range {
        case .fourWeeks: (text("4w"), text("4 weeks"))
        case .threeMonths: (text("3m"), text("3 months"))
        case .oneYear: (text("1y"), text("1 year"))
        case .all: (text("All"), text("All time"))
        }
    }

    /// The chart's text alternative.
    static func chartSummary(name: String, range: String, points: Int) -> String {
        points == 1 ? text("\(name) over \(range): 1 point.") : text("\(name) over \(range): \(points) points.")
    }

    // MARK: Units and change, around the engine's text

    static var unitBpm: String { text("bpm") }
    static var unitMs: String { text("ms") }
    static var unitHours: String { text("h") }
    static var unitPercent: String { text("%") }
    static func unitWeeks(_ count: Int) -> String { count == 1 ? text("week") : text("weeks") }
    static func spokenBpm(_ number: String) -> String { text("\(number) beats per minute") }
    static func spokenMs(_ number: String) -> String { text("\(number) milliseconds") }
    static func spokenHours(_ number: String) -> String { text("\(number) hours") }
    static func spokenPercent(_ number: String) -> String { text("\(number) percent") }
    static func spokenPace(_ pace: String, imperial: Bool) -> String {
        imperial ? text("\(pace) per mile") : text("\(pace) per kilometre")
    }
    static func spokenDistance(_ distance: String, imperial: Bool) -> String {
        imperial ? text("\(distance) miles") : text("\(distance) kilometres")
    }
    static func spokenWeeks(_ number: String, count: Int) -> String {
        count == 1 ? text("\(number) week") : text("\(number) weeks")
    }

    /// The change line as shown (with an arrow) and as spoken (in words).
    static func change(_ direction: MetricDirection, size: String, week: Bool) -> (shown: String, spoken: String) {
        switch (direction, week) {
        case (.up, true): (text("↑ \(size) since last week"), text("up \(size) since last week"))
        case (.up, false): (text("↑ \(size) since last month"), text("up \(size) since last month"))
        case (.down, true): (text("↓ \(size) since last week"), text("down \(size) since last week"))
        case (.down, false): (text("↓ \(size) since last month"), text("down \(size) since last month"))
        case (.flat, true): (text("No change since last week"), text("No change since last week"))
        case (.flat, false): (text("No change since last month"), text("No change since last month"))
        }
    }
}

/// A metric's words, kept as properties so each 13-way switch stays out of a function.
extension MetricId {
    /// The display name; ``ProgressText/name(_:race:)`` names the race estimate's race.
    var progressName: String {
        switch self {
        case .form: progressString("Form")
        case .fitness: progressString("Fitness")
        case .fatigue: progressString("Fatigue")
        case .loadRatio: progressString("Load ratio")
        case .restingHr: progressString("Resting HR")
        case .hrv: progressString("HRV")
        case .sleep: progressString("Sleep")
        case .vdot: progressString("VDOT")
        case .racePrediction: progressString("Race estimate")
        case .trainingPaces: progressString("Threshold pace")
        case .weeklyVolume: progressString("Weekly volume")
        case .intensity: progressString("Easy running")
        case .streak: progressString("Week streak")
        }
    }

    /// How Stride works it out: one sentence, no numbers (Android `metric_method_*`).
    var progressMethod: String {
        switch self {
        case .form:
            progressString(
                "Form is yesterday's fitness minus yesterday's fatigue, from the training load of every run (TSB).")
        case .fitness:
            progressString(
                "Fitness is your average daily training load over about 6 weeks, weighted towards recent days (CTL).")
        case .fatigue:
            progressString(
                "Fatigue is your average daily training load over about a week, weighted towards recent days (ATL).")
        case .loadRatio:
            progressString(
                """
                The load ratio divides the last 7 days of training load by the last 28 days (acute:chronic workload \
                ratio).
                """)
        case .restingHr:
            progressString(
                "Your latest morning resting HR, judged against your own 30-day baseline and its normal range.")
        case .hrv: progressString("Your overnight HRV, its 7-day average judged against your own 30-day baseline.")
        case .sleep: progressString("Your nightly sleep, its 7-day average against the 7 hours adults need.")
        case .vdot:
            progressString(
                "VDOT is Jack Daniels' fitness number, set by races and time trials and estimated from training.")
        case .racePrediction:
            progressString(
                "The estimate fuses Daniels' VDOT tables with Riegel's formula (Vickers and Tanda for the marathon).")
        case .trainingPaces: progressString("Your training paces come from Daniels' tables at your current VDOT.")
        case .weeklyVolume:
            progressString("Distance in the 7 days ending on each point, so the latest point is never a part week.")
        case .intensity:
            progressString(
                """
                The share of your training time in the easy heart-rate zones over the last 7 days, against the 80/20 \
                rule.
                """)
        case .streak: progressString("Weeks in a row, Monday to Sunday, with at least one run.")
        }
    }
}

/// A string from the `Progress` String Catalog.
private func progressString(_ value: String.LocalizationValue) -> String {
    String(localized: value, table: "Progress")
}
