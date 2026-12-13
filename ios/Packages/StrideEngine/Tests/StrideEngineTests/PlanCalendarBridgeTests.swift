import Foundation
import StrideEngine
import Testing

/// The plan's calendar export (IOS-049): every case of plan-calendar.json through the facade. The file is
/// Kotlin-generated from core:shared's `PlanCalendar`, which Android's `PlanViewModel` exports with (and Android's
/// `PlanBuilderParityTest` checks its own plan's export against it), so a match here means the iOS `.ics` is byte for
/// byte Android's.
@Suite struct PlanCalendarBridgeTests {
    let engine = StrideEngine.shared

    @Test func planCalendarGoldenMatches() throws {
        try Golden.replay(
            "plan-calendar.json",
            [
                "planCalendar": { c in
                    let plan = try TrainingPlan(json: try c.json("plan"))
                    let units: Units = (c.input["imperial"] as? Bool) == true ? .imperial : .metric
                    let ics = try engine.planCalendarIcs(
                        plan, timeZone: c.string("timeZone"), now: try #require(c.string("now")), units: units)
                    let events = try engine.planCalendarEvents(plan, units: units)
                    return [
                        "fileName": engine.planCalendarFileName, "ics": ics, "events": try Golden.tree(events),
                    ] as [String: Any]
                },
            ])
    }

    /// The exact bytes, not only equal strings: CRLF line endings and UTF-8 ("·", "–") as Android writes the file.
    @Test func theIcsBytesAreTheGoldenBytes() throws {
        for c in try Golden.cases("plan-calendar.json") {
            let plan = try TrainingPlan(json: try c.json("plan"))
            let units: Units = (c.input["imperial"] as? Bool) == true ? .imperial : .metric
            let ics = try engine.planCalendarIcs(
                plan, timeZone: c.string("timeZone"), now: try #require(c.string("now")), units: units)
            let expected = try #require((c.output as? [String: Any])?["ics"] as? String)
            #expect(Data(ics.utf8) == Data(expected.utf8), "\(c.name)")
            #expect(ics.hasPrefix("BEGIN:VCALENDAR\r\n"))
            #expect(ics.hasSuffix("END:VCALENDAR\r\n"))
        }
    }

    @Test func theClockStampsEveryEvent() throws {
        let c = try #require(try Golden.cases("plan-calendar.json").first)
        let plan = try TrainingPlan(json: try c.json("plan"))
        let ics = try engine.planCalendarIcs(plan, timeZone: "Europe/London", epochSec: 1_796_904_000, units: .metric)
        #expect(ics.contains("DTSTAMP:20261210T120000Z\r\n"))
        #expect(ics.contains("X-WR-TIMEZONE:Europe/London\r\n"))
        #expect(throws: EngineError.self) {
            try engine.planCalendarIcs(plan, timeZone: nil, now: "not a time", units: .metric)
        }
    }

    @Test func eventsAreTheIcsSessions() throws {
        let c = try #require(try Golden.cases("plan-calendar.json").first)
        let plan = try TrainingPlan(json: try c.json("plan"))
        let events = try engine.planCalendarEvents(plan, units: .metric)
        let ics = try engine.planCalendarIcs(plan, timeZone: nil, now: "2026-12-10T12:00:00Z", units: .metric)
        let starts = ics.components(separatedBy: "\r\n").filter { $0.hasPrefix("DTSTART;VALUE=DATE:") }
        #expect(!events.isEmpty)
        #expect(starts.count == events.count)
        #expect(Set(events.map(\.id)).count == events.count)
        #expect(events.allSatisfy { $0.key.hasPrefix($0.date + ".") && !$0.title.isEmpty })
    }
}
