import StrideEngine
import Testing

@testable import Stride

/// The "What Stride sends" rows put Android's words around the engine's values and change none of them.
@Suite("Coach text")
struct CoachTextTests {
    @Test(
        "Rows read as on Android",
        arguments: [
            (CoachFactLine(key: "distance", values: ["10.01", "km"]), "Distance", "10.01 km"),
            (CoachFactLine(key: "duration", values: ["50.0"]), "Duration", "50.0 min"),
            (CoachFactLine(key: "avg_pace", values: ["5:00", "km"]), "Average pace", "5:00 /km"),
            (CoachFactLine(key: "avg_hr", values: ["151.4"]), "Average HR", "151.4 bpm"),
            (CoachFactLine(key: "load", values: ["68.4", "rTSS (pace)"]), "Training load", "68.4 (rTSS (pace))"),
            (CoachFactLine(key: "load", values: ["68.4"]), "Training load", "68.4"),
            (CoachFactLine(key: "zone_minutes", values: ["2.0", "25.0"]), "HR zone minutes", "2.0 / 25.0"),
            (CoachFactLine(key: "decoupling", values: ["3.8"]), "Aerobic decoupling", "3.8%"),
            (CoachFactLine(key: "tsb", values: ["-8.7", "Neutral"]), "Form (TSB)", "-8.7 · Neutral"),
            (
                CoachFactLine(key: "this_week", values: ["20.13", "mi", "4", "210.5"]), "This week",
                "20.13 mi · 4 runs · load 210.5"
            ),
            (
                CoachFactLine(key: "last_week", values: ["5.0", "km", "1", "30.0"]), "Last week",
                "5.0 km · 1 run · load 30.0"
            ),
            (CoachFactLine(key: "plan_week", values: ["5", "12", "Phase II"]), "Plan week", "5 of 12 · Phase II"),
            (
                CoachFactLine(key: "plan_vdot", values: ["46.2", "profile", "45.0"]), "VDOT",
                "46.2 (profile) · plan paced at 45.0"
            ),
            (CoachFactLine(key: "plan_vdot_only", values: ["45.0"]), "VDOT", "Plan paced at 45.0"),
            (CoachFactLine(key: "paces", values: ["E 6:03", "T 4:38", "/km"]), "Paces", "E 6:03 · T 4:38 /km"),
            (CoachFactLine(key: "today", values: ["Intervals", "10 min E"]), "Today", "Intervals: 10 min E"),
            (CoachFactLine(key: "adaptations", values: ["A", "B"]), "Plan changes", "A; B"),
            (CoachFactLine(key: "ctl", values: ["52.4"]), "Fitness (CTL)", "52.4"),
        ])
    func rows(line: CoachFactLine, label: String, text: String) {
        #expect(line.label == label)
        #expect(line.text == text)
    }

    @Test("Every message has words")
    func messages() {
        let all: [CoachMessage] = [
            .caveatNotAccepted, .keyEmpty, .keyMissing, .keychain, .numbersRejected, .llm(.noConsent),
            .llm(.invalidKey), .llm(.rateLimited), .llm(.overloaded), .llm(.network), .llm(.refused),
            .llm(.modelUnavailable), .llm(.failed("HTTP 418")),
        ]
        for message in all {
            #expect(!CoachText.message(message).isEmpty)
        }
        #expect(CoachText.message(.llm(.failed("HTTP 418"))).contains("HTTP 418"))
        #expect(CoachText.removed(1) == "1 sentence removed because it quoted numbers Stride didn't compute.")
        for subject in CoachSubject.allCases {
            #expect(!CoachText.subject(subject).isEmpty)
            #expect(!CoachText.explain(subject).isEmpty)
            #expect(!CoachText.noData(subject).isEmpty)
        }
    }
}
