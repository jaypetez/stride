import Foundation
import StrideEngine

/// The VDOT card's words (IOS-045), from the `Vdot` String Catalog: Android's `fitness_vdot_*`, `fitness_prediction*`
/// and `race_*` strings. Every number arrives formatted by the engine; dates are formatted for the reader's locale.
enum VdotText {
    private static func text(_ value: String.LocalizationValue) -> String {
        String(localized: value, table: "Vdot")
    }

    static var title: String { text("VDOT progression & race estimates") }
    static func current(_ vdot: String) -> String { text("Current VDOT \(vdot)") }
    static func predicted(_ goal: String) -> String { text("Predicted \(goal)") }
    static func predictedRange(low: String, high: String) -> String { text("80% range \(low)–\(high) · estimate") }
    static func goalNeeds(time: String, vdot: String) -> String { text("Goal \(time) needs VDOT \(vdot).") }
    static var series: String { text("VDOT (changes only on evidence)") }
    static var band: String { text("80% estimate to race day") }
    static var goalLine: String { text("Goal VDOT") }
    static var today: String { text("Today") }
    /// The key to the marks, and to the goal-race times at the end side when the chart has any.
    static func key(times: Bool) -> String {
        let marks = text(
            """
            Filled dot: evidence that set your VDOT. Hollow dot: evidence that did not change it. Square: a training \
            break.
            """)
        return times ? "\(marks) \(text("The end-side labels are the goal-race time at each VDOT."))" : marks
    }
    static var tableShow: String { text("Show as table") }
    static var tableHide: String { text("Hide table") }
    static var tableDate: String { text("Date") }
    static var tableVdot: String { text("VDOT") }
    static var tableEvidence: String { text("Evidence") }
    static var tableBand: String { text("Goal time, 80% range") }
    static func range(_ low: String, _ high: String) -> String { text("\(low)–\(high)") }
    static var predictions: String { text("Race predictions — estimates") }
    static func predictionRange(low: String, high: String) -> String { text("80% \(low)–\(high)") }
    static var predictionsNote: String {
        text(
            """
            Fused estimates (Daniels VDOT and Riegel; Vickers and Tanda for the marathon) with an 80% range. Real \
            results depend on training for the distance, course, weather and pacing.
            """)
    }
    static var chartTitle: String { text("VDOT progression") }
    /// The chart's visible axis words for its one accessibility element.
    static func axisWords(dates: String, values: String, times: String) -> String {
        times.isEmpty
            ? text("Axis dates: \(dates). Axis values: \(values). Today.")
            : text("Axis dates: \(dates). Axis values: \(values). Goal-race times: \(times). Today.")
    }
    static var dateAxis: String { text("Date") }

    /// A race's name: the engine's standard key, else its length in the runner's units (Android `raceLabel`).
    static func race(_ key: String?, distance: String) -> String {
        switch key {
        case "5k": text("5K")
        case "10k": text("10K")
        case "half": text("Half marathon")
        case "marathon": text("Marathon")
        default: distance
        }
    }

    /// The same for a race of `metres`: "Half marathon", "12.0 km", "7.5 mi".
    static func race(metres: Double, units: Units) -> String {
        let engine = StrideEngine.shared
        return race(
            engine.raceDistance(forMetres: metres)?.rawValue,
            distance: "\(engine.distance(metres, units: units, decimals: 1)) \(engine.distanceUnit(units))")
    }

    /// The goal race's name: its own name, else its distance's.
    static func goalName(_ goal: VdotGoalModel?) -> String {
        guard let goal else { return "" }
        return goal.name ?? race(goal.race, distance: goal.distanceText)
    }

    /// One piece of evidence as a phrase (Android `evidenceText`).
    static func evidence(_ row: VdotEvidenceRow) -> String {
        let phrase: String
        switch row.kind {
        case "start":
            phrase = text("carried in at \(row.vdotText)")
        case "break":
            phrase = text("\(row.gapDays)-day break (× \(row.factorText))")
        case "checkpoint":
            phrase = text("plan checkpoint, VDOT \(row.vdotText)")
        case "time_trial":
            if let distance = row.distanceText, let time = row.timeText {
                phrase = text("time trial \(distance) in \(time), VDOT \(row.vdotText)")
            } else {
                phrase = text("time trial, VDOT \(row.vdotText)")
            }
        default:
            if let distance = row.distanceText, let time = row.timeText {
                phrase = text("race \(distance) in \(time), VDOT \(row.vdotText)")
            } else {
                phrase = text("race, VDOT \(row.vdotText)")
            }
        }
        return row.used || row.kind == "start" ? phrase : text("\(phrase) (not used)")
    }

    /// A step's evidence, joined.
    static func evidence(_ rows: [VdotEvidenceRow], separator: String) -> String {
        rows.map { evidence($0) }.joined(separator: separator)
    }

    /// A step for the chart's spoken summary: "VDOT 39.4, race 8.6 km in 43:00, VDOT 39.4".
    static func stepEntry(_ step: VdotStepRow) -> String {
        text("VDOT \(step.vdotText), \(evidence(step.evidence, separator: ", "))")
    }

    /// The chart's spoken summary (Android `vdotSummary`): the window, the steps, now; the prediction, the goal and
    /// the band's last width.
    static func summary(_ progression: VdotProgressionModel) -> String {
        let from = FitnessDates.shortDate(progression.from)
        let until = FitnessDates.shortDate(progression.asOf)
        let now = progression.steps.last?.vdotText ?? ""
        let count = progression.steps.count
        var parts: [String] = []
        if count == 1 {
            parts.append(text("VDOT from \(from) to \(until): 1 step, changing only on evidence; now \(now)."))
        } else {
            parts.append(
                text("VDOT from \(from) to \(until): \(count) steps, changing only on evidence; now \(now)."))
        }
        let name = goalName(progression.goal)
        if let prediction = progression.prediction {
            let median = prediction.medianText
            let low = prediction.lowText
            let high = prediction.highText
            parts.append(text("Predicted \(name) \(median) (80% range \(low)–\(high))."))
        }
        if let time = progression.goal?.goalTimeText, let vdot = progression.goal?.goalVdotText {
            parts.append(goalNeeds(time: time, vdot: vdot))
        }
        if let raceDate = progression.bandRaceDate, let last = progression.band.last {
            let date = FitnessDates.shortDate(raceDate)
            parts.append(
                text("The estimate band to race day \(date) widens to \(last.lowTimeText)–\(last.highTimeText)."))
        }
        return parts.joined(separator: " ")
    }
}
