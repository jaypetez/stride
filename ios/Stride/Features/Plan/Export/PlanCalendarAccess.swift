import EventKit
import Foundation
import StrideEngine

/// A calendar the plan can be added to.
struct PlanCalendarChoice: Identifiable, Equatable, Sendable {
    let id: String
    let title: String
}

/// Whether the app may read and write the user's calendars.
enum PlanCalendarAuthorization: Equatable, Sendable {
    case granted
    /// Never asked: asking shows the system prompt.
    case notDetermined
    /// Turned off (or limited to adding events without a calendar choice): only Settings can change it.
    case denied
}

/// The user's calendars (EventKit in the app, a fake in tests). Nothing here asks for access until
/// ``requestAccess()`` is called, and the export only calls it when the user taps "Add to a calendar".
protocol PlanCalendarAccess: Sendable {
    func authorization() -> PlanCalendarAuthorization
    /// Shows the system prompt; true when access was granted.
    func requestAccess() async throws -> Bool
    /// The calendars that accept new events, the default one first.
    func writableCalendars() -> [PlanCalendarChoice]
    /// Adds `events` to `calendar` as all-day events on their days in `zone`, replacing the plan sessions added to
    /// it before on those days; returns how many were added.
    func add(_ events: [PlanCalendarEvent], to calendar: PlanCalendarChoice, zone: TimeZone) throws -> Int
}

/// ``PlanCalendarAccess`` over EventKit, asking for full access (the user picks the calendar).
final class EventKitPlanCalendarAccess: PlanCalendarAccess, @unchecked Sendable {
    // Made on first use (the screen makes this object on every render); the export uses it from one task at a time.
    private lazy var store = EKEventStore()

    func authorization() -> PlanCalendarAuthorization {
        switch EKEventStore.authorizationStatus(for: .event) {
        case .fullAccess: .granted
        case .notDetermined: .notDetermined
        // Write-only access cannot list calendars: asking again offers full access once.
        case .writeOnly: .notDetermined
        default: .denied
        }
    }

    func requestAccess() async throws -> Bool {
        try await store.requestFullAccessToEvents()
    }

    func writableCalendars() -> [PlanCalendarChoice] {
        let defaultID = store.defaultCalendarForNewEvents?.calendarIdentifier
        return store.calendars(for: .event)
            .filter(\.allowsContentModifications)
            .sorted { lhs, rhs in
                if (lhs.calendarIdentifier == defaultID) != (rhs.calendarIdentifier == defaultID) {
                    return lhs.calendarIdentifier == defaultID
                }
                return lhs.title.localizedStandardCompare(rhs.title) == .orderedAscending
            }
            .map { PlanCalendarChoice(id: $0.calendarIdentifier, title: $0.title) }
    }

    func add(_ events: [PlanCalendarEvent], to choice: PlanCalendarChoice, zone: TimeZone) throws -> Int {
        guard let calendar = store.calendar(withIdentifier: choice.id) else {
            throw CocoaError(.fileNoSuchFile)
        }
        let days = events.compactMap { event in PlanCalendarDays.start(of: event.date, in: zone).map { (event, $0) } }
        guard let first = days.map(\.1).min(), let last = days.map(\.1).max() else { return 0 }
        // Re-adding the plan (a re-plan, a new plan) replaces the sessions added before instead of duplicating them.
        let end = PlanCalendarDays.dayAfter(last, in: zone)
        let range = store.predicateForEvents(withStart: first, end: end, calendars: [calendar])
        for old in store.events(matching: range) where PlanCalendarDays.isPlanLink(old.url) {
            try store.remove(old, span: .thisEvent, commit: false)
        }
        for (event, start) in days {
            let added = EKEvent(eventStore: store)
            added.calendar = calendar
            added.title = event.title
            added.notes = event.notes
            added.isAllDay = true
            added.startDate = start
            added.endDate = start
            added.url = PlanCalendarDays.link(for: event.date)
            try store.save(added, span: .thisEvent, commit: false)
        }
        try store.commit()
        return days.count
    }
}

/// The events' days and links. Day keys come from the engine; this only turns them into dates and `stride://` links.
enum PlanCalendarDays {
    /// Midnight of a YYYY-MM-DD key in `zone`, where an all-day event starts.
    static func start(of key: String, in zone: TimeZone) -> Date? {
        try? Date(key, strategy: Date.ISO8601FormatStyle(timeZone: zone).year().month().day())
    }

    /// The midnight after `date` in `zone`: the end of the search for events added before.
    static func dayAfter(_ date: Date, in zone: TimeZone) -> Date {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = zone
        return calendar.date(byAdding: .day, value: 1, to: date) ?? date
    }

    /// The deep link that opens the day in Stride, `stride://plan/day/<key>`.
    static func link(for key: String) -> URL? {
        URL(string: "\(DeepLink.scheme)://plan/day/\(key)")
    }

    /// Whether an event's link is one Stride added for a plan day.
    static func isPlanLink(_ url: URL?) -> Bool {
        url?.absoluteString.hasPrefix("\(DeepLink.scheme)://plan/day/") == true
    }
}
