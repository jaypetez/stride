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
    static var today: String { text("Today") }
    static var failedTitle: String { text("Couldn't load this screen") }
    static var failedMessage: String { text("Stride couldn't read your data. It is still on this device; try again.") }
    static var noData: String { text("no data yet") }
    static var opensDetails: String { text("Opens details") }
    static var rangeLabel: String { text("Range") }
    static var meansHeading: String { text("What it means") }
    static var methodHeading: String { text("How Stride works it out") }
    static var relatedHeading: String { text("Related") }
    static var readMethod: String { text("Read the method") }
    static var askCoach: String { text("Ask the coach about this") }
    static var seeRunningLoad: String { text("See running load beside total load") }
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
        case .formLoad: text("Load")
        case .body: text("Body")
        case .performance: text("Race fitness")
        case .history: text("Consistency")
        }
    }

    /// A metric's display name; the race estimate names its race (`race`, e.g. "Half marathon") when it has one.
    static func name(_ id: MetricId, race: String? = nil) -> String {
        guard id == .racePrediction else { return id.progressName }
        return race.map { text("\($0) estimate") } ?? text("Race estimate")
    }

    /// The range switch's label and its spoken form.
    static func range(_ range: MetricRange) -> (label: String, spoken: String) {
        switch range {
        case .fourWeeks: (text("4 wk"), text("4 weeks"))
        case .threeMonths: (text("3 mo"), text("3 months"))
        case .oneYear: (text("1 yr"), text("1 year"))
        case .all: (text("All"), text("All time"))
        }
    }

    /// The chart's text alternative.
    static func chartSummary(name: String, range: String, points: Int) -> String {
        points == 1 ? text("\(name) over \(range): 1 point.") : text("\(name) over \(range): \(points) points.")
    }

    // MARK: The metric pages' chart

    static var trend: String { text("7-day average") }
    static var eachDay: String { text("Each day") }
    static var latestDay: String { text("Latest day") }
    static var pickedDay: String { text("On this day. Tap the chart again to go back.") }
    static func span(_ low: String, _ high: String) -> String { text("\(low) to \(high)") }

    /// The name of the lane of what is normal for the runner.
    static func normalBand(_ id: MetricId) -> String {
        id == .loadRatio ? text("Usual range") : text("Your normal")
    }

    /// The name of a dashed value, by the engine's key.
    static func limit(_ key: String) -> String {
        switch key {
        case "spike": text("Very high")
        case "baseline": text("Your average")
        default: text("Target")
        }
    }

    // MARK: Units and change, around the engine's text

    static var unitBpm: String { text("bpm") }
    static var unitMs: String { text("ms") }
    static var unitHours: String { text("h") }
    static var unitPercent: String { text("%") }
    static func unitWeeks(_ count: Int) -> String { count == 1 ? text("week") : text("weeks") }
    static func spokenMinus(_ number: String) -> String { text("minus \(number)") }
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
}

/// The hero's words (Android's `hero_*` strings).
enum HeroText {
    /// What form's status means for the runner: a headline and one sentence, which on a day a check-in rests is
    /// without advice. Nil without a status.
    static func meaning(_ statusKey: String?, resting: Bool) -> (title: String, sentence: String)? {
        switch statusKey {
        case "fresh":
            (progressString("You are fresh"), fresh(resting))
        case "neutral":
            (progressString("You are in balance"), balance(resting))
        case "optimal":
            (progressString("You are building fitness"), building(resting))
        case "overreaching":
            (progressString("You are carrying a lot of fatigue"), tired(resting))
        default: nil
        }
    }

    static var empty: String { progressString("Your fitness will show here") }

    /// The chart in words; every number is already text.
    static func chart(from: String, until: String, fitness: (first: String, now: String), fatigue: String) -> String {
        progressString(
            """
            Fitness and fatigue from \(from) to \(until). Fitness went from \(fitness.first) to \(fitness.now). \
            Fatigue is \(fatigue) now.
            """)
    }

    static func day(_ date: String, fitness: String, fatigue: String, form: String) -> String {
        progressString("\(date): fitness \(fitness), fatigue \(fatigue), form \(form)")
    }

    private static func fresh(_ resting: Bool) -> String {
        resting
            ? progressString("Your fitness is above your fatigue.")
            : progressString("Your fitness is above your fatigue: a good time for a race or a hard session.")
    }

    private static func balance(_ resting: Bool) -> String {
        resting
            ? progressString("You started today neither rested nor worn down.")
            : progressString("You started today neither rested nor worn down. Train as planned.")
    }

    private static func building(_ resting: Bool) -> String {
        resting
            ? progressString("Fatigue is above your fitness.")
            : progressString("Fatigue is above your fitness, as it should be in the middle of training.")
    }

    private static func tired(_ resting: Bool) -> String {
        resting
            ? progressString("Fatigue is far above your fitness.")
            : progressString("Fatigue is far above your fitness. Easy days and rest help most now.")
    }
}

/// The words of the cards a metric page reuses (Android's `fitness_*` strings).
enum FitnessText {
    static var intensityTitle: String { progressString("Intensity distribution") }
    static func intensitySubtitle(easy: String, target: String) -> String {
        progressString("Easy share this week \(easy) % · target ~\(target) %")
    }
    static var easy: String { progressString("Easy") }
    static var moderate: String { progressString("Moderate") }
    static var hard: String { progressString("Hard") }
    static func target(_ easy: String) -> String { progressString("\(easy)/20 target") }
    static func share(_ name: String, _ percent: String) -> String { progressString("\(name) \(percent) %") }
    static func percent(_ number: String) -> String { progressString("\(number) percent") }
    static var week: String { progressString("Week") }
    static var shareOfTime: String { progressString("Share of running time") }

    static func intensitySummary(_ card: IntensityCardModel) -> String {
        let weeks = card.weeks.count
        let over =
            weeks == 1
            ? progressString("Weekly easy, moderate and hard running time over 1 week.")
            : progressString("Weekly easy, moderate and hard running time over \(weeks) weeks.")
        let now = progressString(
            """
            This week \(card.latestEasy) percent easy, \(card.latestModerate) moderate, \(card.latestHard) hard; \
            target \(card.targetText) percent easy.
            """)
        return "\(over) \(now)"
    }

    /// The words a chart's axes show, for its accessibility label.
    static func axes(dates: String, values: String) -> String {
        progressString("Axis dates: \(dates). Axis values: \(values).")
    }

    static var zonesTitle: String { progressString("Your zones") }
    static var heartRateZones: String { progressString("Heart rate (bpm)") }
    static func paceZones(_ unit: String) -> String { progressString("Pace (\(unit))") }
    static func slowerThan(_ pace: String) -> String { progressString("slower than \(pace)") }

    static var calendarTitle: String { progressString("Training calendar") }
    static func calendarSubtitle(active: Int, weeks: Int) -> String {
        active == 1
            ? progressString("1 active day in the last \(weeks) weeks")
            : progressString("\(active) active days in the last \(weeks) weeks")
    }
    static func calendar(_ card: CalendarCardModel, from: String, until: String) -> String {
        let days = progressString(
            """
            Training calendar heatmap from \(from) to \(until); darker means more load. Days trained: \
            \(card.activeDays).
            """)
        let streaks = progressString(
            """
            Day streak: \(card.currentDays), longest \(card.longestDays). Week streak: \(card.currentWeeks), longest \
            \(card.longestWeeks).
            """)
        return "\(days) \(streaks)"
    }
    static func calendarGrid(months: String, days: String) -> String {
        progressString("Columns are weeks, marked \(months). Rows are days, marked \(days).")
    }
    static var dayStreak: String { progressString("Day streak") }
    static var weekStreak: String { progressString("Week streak") }
    static func longest(_ count: Int) -> String { progressString("Longest \(count)") }
    static var less: String { progressString("Less") }
    static var more: String { progressString("More") }
    static var calendarKey: String {
        progressString("Colour key: from less load (lighter cells) to more load (darker cells).")
    }
}

/// A string from the `Progress` String Catalog.
private func progressString(_ value: String.LocalizationValue) -> String {
    String(localized: value, table: "Progress")
}
