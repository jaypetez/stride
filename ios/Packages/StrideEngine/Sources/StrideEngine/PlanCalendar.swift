import Foundation
internal import StrideEngineKt

// The plan's calendar export (IOS-049): the `.ics` file and the same sessions as calendar events, from core:shared's
// `PlanCalendar`, the code Android's `PlanViewModel` exports with. `contracts/science-golden/plan-calendar.json` pins
// both, so the two apps export the same bytes for the same plan, clock and units.

/// One session as an all-day calendar event: the day, title and notes of its VEVENT in the `.ics`.
public struct PlanCalendarEvent: Codable, Sendable, Equatable, Identifiable {
    /// `<date>.<index>`, the session's plan-progress key.
    public let key: String
    /// YYYY-MM-DD.
    public let date: String
    public let title: String
    /// The steps with pace ranges, the targets, the VDOT, the week and the safety line.
    public let notes: String

    public var id: String { key }
}

extension StrideEngine {
    static var calendar: PlanCalendarBridge { PlanCalendarBridge.shared }

    /// The exported file's name, "stride-plan.ics".
    public var planCalendarFileName: String { Self.calendar.fileName() }

    /// The plan as iCalendar text (RFC 5545): one all-day event per session with its steps and pace ranges in
    /// `units`, `timeZone` (an IANA id) as the calendar's time zone and `now` (ISO-8601) as every `DTSTAMP`.
    public func planCalendarIcs(_ plan: TrainingPlan, timeZone: String?, now: String, units: Units) throws -> String {
        try Bridge.call {
            try Self.calendar.ics(plan: plan.ref.value, timeZone: timeZone, now: now, imperial: units == .imperial)
        }
    }

    /// The plan as iCalendar text stamped at a whole-second instant, `epochSec` (the phone's clock).
    public func planCalendarIcs(
        _ plan: TrainingPlan, timeZone: String?, epochSec: Int64, units: Units
    ) throws -> String {
        try Bridge.call {
            try Self.calendar.icsAt(
                plan: plan.ref.value, timeZone: timeZone, epochSec: epochSec, imperial: units == .imperial)
        }
    }

    /// The sessions ``planCalendarIcs(_:timeZone:now:units:)`` writes, in the same order and with the same text,
    /// for adding to a calendar with EventKit.
    public func planCalendarEvents(_ plan: TrainingPlan, units: Units) throws -> [PlanCalendarEvent] {
        try Bridge.call { try Self.calendar.events(plan: plan.ref.value, imperial: units == .imperial) }
            .map { PlanCalendarEvent(key: $0.key, date: $0.date, title: $0.title, notes: $0.notes) }
    }
}
