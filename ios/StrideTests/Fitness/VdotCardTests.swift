import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The VDOT card (IOS-045): the synced demo season with its saved half-marathon plan gives the card core:shared pins
/// in fitness-screen.json (Android's VdotCard values), and the words around the engine's numbers read as Android's.
@MainActor
@Suite("VDOT card")
struct VdotCardTests {
    /// One evidence row as the engine sends it; `extra` adds or replaces fields.
    private func evidence(
        _ kind: String, used: Bool = true, vdot: String, extra: [String: Any] = [:]
    ) throws -> VdotEvidenceRow {
        var fields: [String: Any] = ["kind": kind, "used": used, "vdotText": vdot, "gapDays": 0, "factorText": "1.000"]
        fields.merge(extra) { _, new in new }
        let data = try JSONSerialization.data(withJSONObject: fields)
        return try JSONDecoder().decode(VdotEvidenceRow.self, from: data)
    }

    @Test("The demo season shows the history, the plan's goal with its band, and four estimates")
    func demoSeason() throws {
        let card = try #require(try FitnessFixture.screen().vdot)
        let progression = try #require(card.progression)
        let chart = try #require(progression.chart)
        #expect(card.currentVdotText != nil)
        #expect(progression.goal?.race == "half")
        #expect(progression.prediction != nil)
        #expect(!progression.band.isEmpty)
        #expect(chart.goalVdot != nil)
        #expect(chart.points.count == progression.steps.count)
        #expect(card.predictions.count == 4)
        #expect(VdotText.goalName(progression.goal) == "Half marathon")
    }

    @Test("The chart's spoken summary names the window, the steps, the prediction, the goal and the band")
    func summary() throws {
        let progression = try #require(try FitnessFixture.screen().vdot?.progression)
        let summary = VdotText.summary(progression)
        #expect(summary.contains("\(progression.steps.count) steps, changing only on evidence"))
        let prediction = try #require(progression.prediction)
        #expect(summary.contains("Predicted Half marathon \(prediction.medianText)"))
        let goalTime = try #require(progression.goal?.goalTimeText)
        #expect(summary.contains("Goal \(goalTime) needs VDOT"))
        let last = try #require(progression.band.last)
        #expect(summary.contains("widens to \(last.lowTimeText)–\(last.highTimeText)"))
    }

    @Test("The chart's spoken axes name every date, VDOT and goal-race time it draws")
    func axisWords() throws {
        let chart = try #require(try FitnessFixture.screen().vdot?.progression?.chart)
        let words = VdotChartWords.describe(chart)
        #expect(words.contains("Axis values: 32, 34, 36, 38, 40, 42, 44."))
        #expect(words.contains("Goal-race times: 2:13:55, 2:07:17, 2:01:18, 1:55:51, 1:50:54, 1:46:22, 1:42:12."))
        #expect(chart.xTicks.count == 5)
        for tick in chart.xTicks {
            #expect(words.contains(FitnessDates.shortDate(tick.date)))
        }
        #expect(words.hasSuffix("Today."))
    }

    @Test("Evidence reads as Android's: a race with its effort, a break with its factor, unused evidence marked")
    func evidenceWords() throws {
        let race = try evidence("race", vdot: "39.4", extra: ["distanceText": "8.6 km", "timeText": "43:00"])
        #expect(VdotText.evidence(race) == "race 8.6 km in 43:00, VDOT 39.4")
        let unused = try evidence("race", used: false, vdot: "36.4")
        #expect(VdotText.evidence(unused) == "race, VDOT 36.4 (not used)")
        let pause = try evidence("break", vdot: "–", extra: ["gapDays": 21, "factorText": "0.970"])
        #expect(VdotText.evidence(pause) == "21-day break (× 0.970)")
        let start = try evidence("start", used: false, vdot: "41.9")
        #expect(VdotText.evidence(start) == "carried in at 41.9")
        let trial = try evidence("time_trial", vdot: "40.0")
        #expect(VdotText.evidence(trial) == "time trial, VDOT 40.0")
        let checkpoint = try evidence("checkpoint", vdot: "40.5")
        #expect(VdotText.evidence(checkpoint) == "plan checkpoint, VDOT 40.5")
    }

    @Test("Races are named by the engine's key, else by distance")
    func raceNames() {
        #expect(VdotText.race("5k", distance: "5.0 km") == "5K")
        #expect(VdotText.race("marathon", distance: "42.2 km") == "Marathon")
        #expect(VdotText.race(nil, distance: "7.5 mi") == "7.5 mi")
        #expect(VdotText.race(metres: 21_097.5, units: .imperial) == "Half marathon")
        #expect(VdotText.race(metres: 12_000, units: .metric) == "12.0 km")
        #expect(VdotText.race(metres: 12_000, units: .imperial) == "7.5 mi")
        #expect(VdotText.goalName(nil).isEmpty)
    }
}
