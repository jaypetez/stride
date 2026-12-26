import Foundation
internal import StrideEngineKt

// The Today widget and the Siri answer (IOS-092): core:shared's `TodayWidgets`, which contracts/science-golden/
// today-widget.json pins. It reads the Today session the app already builds: today's sessions after the adaptation
// rules in the plan screen's own words (title, totals, step text, pace ranges), the plan week's progress and the
// sentence Siri answers with. The app writes it to its app group for the widget and reads `answer` for the App Intent;
// it computes nothing (ADR 0012).

/// One session as the widget shows it.
public struct TodayWidgetSession: Codable, Sendable, Equatable {
    /// The plan screen's title, or the suggested workout's.
    public let title: String
    /// The plan screen's totals, "39m · 7.5 km".
    public let detailsText: String?
    /// The plan screen's step text (Daniels notation); the suggested workout's description.
    public let stepsText: String?
    /// The pace ranges in one line with their zone letters and the unit, "E 6:03–5:23 · I 4:16 /km".
    public let paceText: String?
    /// The pace ranges one by one, as the plan screen's zone badges show them.
    public let paces: [TodayWidgetPace]

    public init(
        title: String, detailsText: String?, stepsText: String?, paceText: String?, paces: [TodayWidgetPace]
    ) {
        self.title = title
        self.detailsText = detailsText
        self.stepsText = stepsText
        self.paceText = paceText
        self.paces = paces
    }
}

/// A session's pace range in one Daniels zone, "6:03–5:23".
public struct TodayWidgetPace: Codable, Sendable, Equatable {
    public let letter: String
    public let zoneIndex: Int
    public let label: String

    public init(letter: String, zoneIndex: Int, label: String) {
        self.letter = letter
        self.zoneIndex = zoneIndex
        self.label = label
    }
}

/// The week so far: the plan week's completed distance against its planned distance, else this week's distance.
public struct TodayWidgetWeek: Codable, Sendable, Equatable {
    /// The plan's week number; nil without a plan.
    public let weekNumber: Int?
    /// "20.4 km" run so far.
    public let doneText: String
    /// "48.0 km" planned; nil without a plan.
    public let plannedText: String?
    /// Done over planned, 0 to 1, for a gauge; nil without a plan.
    public let fraction: Double?

    public init(weekNumber: Int?, doneText: String, plannedText: String?, fraction: Double?) {
        self.weekNumber = weekNumber
        self.doneText = doneText
        self.plannedText = plannedText
        self.fraction = fraction
    }
}

/// The widget's snapshot and the Siri answer for one day.
public struct TodayWidget: Codable, Sendable, Equatable {
    /// The local day it is for (YYYY-MM-DD).
    public let date: String
    /// "session", "done" (a held day already run), "rest", "halted", "suggested" (no plan)
    /// or "empty" (no plan and no runs).
    public let kind: String
    /// What to run today; empty on a rest day, a held day already run, when halted and with no data.
    public let sessions: [TodayWidgetSession]
    /// The planned titles, only when the adaptation rules changed today.
    public let planned: [String]
    /// A message under the widget's title; nil: the widget's own words. Nil when halted too, so no symptom is named
    /// outside the app (#1130).
    public let note: String?
    public let week: TodayWidgetWeek
    /// What Siri and Shortcuts answer to "What's my run today?".
    public let answer: String

    public init(
        date: String, kind: String, sessions: [TodayWidgetSession], planned: [String], note: String?,
        week: TodayWidgetWeek, answer: String
    ) {
        self.date = date
        self.kind = kind
        self.sessions = sessions
        self.planned = planned
        self.note = note
        self.week = week
        self.answer = answer
    }
}

extension TodayEngineSession {
    /// The widget's snapshot and the Siri answer for this session's day, in miles when `imperial`. Add the streams of
    /// ``streamIds`` first, as for ``report(imperial:)``.
    public func widget(imperial: Bool) throws -> TodayWidget {
        let json = try Bridge.call { try TodayWidgetBridge.shared.widgetJson(session: ref.value, imperial: imperial) }
        do {
            return try JSONDecoder().decode(TodayWidget.self, from: Data(json.utf8))
        } catch {
            throw EngineError(message: "could not read the engine's Today widget: \(error)")
        }
    }
}
