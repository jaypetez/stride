import CoreTransferable
import Foundation
import Observation
import StrideEngine
import UniformTypeIdentifiers

/// The plan's `.ics` file (Android `PlanCalendarExporter`'s `stride-plan.ics`) as `ShareLink` hands it over: the
/// engine's bytes, as UTF-8, typed as an iCalendar file so Calendar and other calendar apps offer to open it.
struct PlanCalendarFile: Transferable, Equatable, Sendable {
    let fileName: String
    let ics: String

    static var transferRepresentation: some TransferRepresentation {
        // A file, not data, so the receiver sees the engine's file name ("stride-plan.ics"), as on Android.
        FileRepresentation(exportedContentType: .calendarEvent) { file in
            let folder = FileManager.default.temporaryDirectory.appendingPathComponent("calendar", isDirectory: true)
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            let url = folder.appendingPathComponent(file.fileName)
            try Data(file.ics.utf8).write(to: url, options: .atomic)
            return SentTransferredFile(url)
        }
    }
}

/// Reads the saved plan and turns it into the calendar export. The engine writes the `.ics` and the events
/// (core:shared `PlanCalendar`, as Android); Swift only reads the store and passes the clock, zone and units.
enum PlanExportLoader {
    /// The saved plan as the `.ics` file, stamped with the context's clock, with the days a check-in holds as shown; nil
    /// without a saved plan and while a check-in stops training.
    static func file(context: PlanContext, engine: StrideEngine = .shared) throws -> PlanCalendarFile? {
        guard let saved = try savedPlan(context, engine) else { return nil }
        let ics = try engine.heldPlanIcs(
            saved.plan, progress: saved.progress, checkIn: saved.checkIn, today: context.clock.today,
            timeZone: context.clock.zone.identifier, epochSec: context.clock.epochSec, units: context.units())
        guard let ics else { return nil }
        return PlanCalendarFile(fileName: engine.planCalendarFileName, ics: ics)
    }

    /// The same sessions as calendar events; empty when there is no ``file(context:engine:)``.
    static func events(context: PlanContext, engine: StrideEngine = .shared) throws -> [PlanCalendarEvent] {
        guard let saved = try savedPlan(context, engine) else { return [] }
        let plan = try engine.exportedPlan(
            saved.plan, progress: saved.progress, checkIn: saved.checkIn, today: context.clock.today)
        guard let plan else { return [] }
        return try engine.planCalendarEvents(plan, units: context.units())
    }

    private struct Saved {
        let plan: TrainingPlan
        let progress: PlanProgress
        /// The kept check-in as it is stored.
        let checkIn: String?
    }

    private static func savedPlan(_ context: PlanContext, _ engine: StrideEngine) throws -> Saved? {
        guard let store = context.store(), let record = try store.savedPlan() else { return nil }
        return Saved(
            plan: try TrainingPlan(json: record.planJson),
            progress: try engine.planProgress(
                planId: record.planId, rows: try store.planProgress(planId: record.planId)),
            checkIn: context.checkIns.text(store.mode))
    }
}

/// Where "Add to a calendar" is (Android has only the share sheet; EventKit is the iOS extra).
enum PlanCalendarStep: Equatable, Sendable {
    case idle
    /// Waiting for the system prompt or the store.
    case working
    /// Pick one of these calendars.
    case choosing([PlanCalendarChoice])
    /// Access is off: point to Settings and the file.
    case denied
    case added(count: Int, calendar: String)
    case failed(String)
}

/// The calendar export's model: the `.ics` for `ShareLink`, and the optional EventKit flow, which asks for calendar
/// access only when the user taps "Add to a calendar" and handles a refusal.
@MainActor
@Observable
final class PlanExportModel {
    private(set) var file: PlanCalendarFile?
    private(set) var step: PlanCalendarStep = .idle

    private let context: PlanContext
    private let access: any PlanCalendarAccess
    private let engine: StrideEngine

    init(context: PlanContext, access: any PlanCalendarAccess, engine: StrideEngine = .shared) {
        self.context = context
        self.access = access
        self.engine = engine
    }

    /// Writes the `.ics` for the saved plan (again after a change), off the main actor.
    func prepare() async {
        let context = context
        let engine = engine
        file = await Task.detached { try? PlanExportLoader.file(context: context, engine: engine) }.value
    }

    /// "Add to a calendar": asks for access if it was never asked, then offers the writable calendars.
    func startAdding() async {
        step = .working
        switch access.authorization() {
        case .denied:
            step = .denied
            return
        case .notDetermined:
            let granted = (try? await access.requestAccess()) ?? false
            guard granted else {
                step = .denied
                return
            }
        case .granted:
            break
        }
        let calendars = access.writableCalendars()
        step = calendars.isEmpty ? .failed(PlanExportText.noCalendars) : .choosing(calendars)
    }

    /// Adds every session to `calendar`.
    func add(to calendar: PlanCalendarChoice) async {
        step = .working
        let context = context
        let engine = engine
        let access = access
        let count = await Task.detached { () -> Int? in
            guard let events = try? PlanExportLoader.events(context: context, engine: engine) else { return nil }
            return try? access.add(events, to: calendar, zone: context.clock.zone)
        }.value
        if let count {
            step = .added(count: count, calendar: calendar.title)
        } else {
            step = .failed(PlanExportText.failedMessage)
        }
    }

    /// Closes the chooser or the message.
    func dismiss() {
        step = .idle
    }
}
