import StrideEngine
import SwiftUI
import UIKit

/// Accessibility identifiers of the calendar export, shared with the tests.
enum PlanExportID {
    static let menu = "plan.export"
    static let share = "plan.export.share"
    static let add = "plan.export.add"
}

/// The plan's export menu: "Add to calendar" (IOS-049, Android's calendar action on the plan screen) shares the
/// engine's `.ics` with `ShareLink` or adds the sessions straight to a calendar the user picks (EventKit, which asks
/// for access only here); "Send to Apple Watch" (IOS-091) schedules the coming week in the Workout app.
struct PlanExportMenu: View {
    /// The saved plan's id and revision: a new plan, a re-plan or an undo writes the file again.
    let planId: String
    let revision: Int
    let today: String
    /// What the check-ins leave of the plan: the file is written again when it changes.
    let checkIn: CheckInSummary?
    let context: PlanContext
    @State private var model: PlanExportModel
    @State private var watchOpen = false
    @Environment(\.openURL) private var openURL

    init(
        planId: String, revision: Int, today: String, checkIn: CheckInSummary? = nil, context: PlanContext,
        access: any PlanCalendarAccess = EventKitPlanCalendarAccess()
    ) {
        self.planId = planId
        self.revision = revision
        self.today = today
        self.checkIn = checkIn
        self.context = context
        _model = State(wrappedValue: PlanExportModel(context: context, access: access))
    }

    /// What the file is written for: a re-plan keeps the plan's id, so the revision is part of it (#926).
    static func fileKey(planId: String, revision: Int) -> String { "\(planId)#\(revision)" }

    var body: some View {
        Menu {
            if let file = model.file {
                ShareLink(item: file, preview: SharePreview(PlanExportText.preview)) {
                    Label(PlanExportText.share, systemImage: "square.and.arrow.up")
                }
                .accessibilityIdentifier(PlanExportID.share)
            }
            Button(PlanExportText.addToCalendar, systemImage: "calendar.badge.plus") {
                Task { await model.startAdding() }
            }
            .accessibilityIdentifier(PlanExportID.add)
            WatchSendMenuItem(open: $watchOpen)
        } label: {
            Label(PlanExportText.menu, systemImage: "calendar")
        }
        .accessibilityIdentifier(PlanExportID.menu)
        .task(id: Self.fileKey(planId: planId, revision: revision)) { await model.prepare() }
        .onChange(of: checkIn) { Task { await model.prepare() } }
        .watchSend(planId: planId, revision: revision, today: today, open: $watchOpen, context: context)
        .confirmationDialog(
            PlanExportText.chooseTitle, isPresented: choosing, titleVisibility: .visible, presenting: calendars
        ) { calendars in
            ForEach(calendars) { calendar in
                Button(calendar.title) {
                    Task { await model.add(to: calendar) }
                }
            }
            Button(PlanExportText.cancel, role: .cancel) { model.dismiss() }
        } message: { _ in
            Text(PlanExportText.chooseMessage)
        }
        .alert(alertTitle, isPresented: alerting) {
            if model.step == .denied {
                Button(PlanExportText.openSettings) {
                    model.dismiss()
                    if let settings = URL(string: UIApplication.openSettingsURLString) {
                        openURL(settings)
                    }
                }
                Button(PlanExportText.cancel, role: .cancel) { model.dismiss() }
            } else {
                Button(PlanExportText.okay, role: .cancel) { model.dismiss() }
            }
        } message: {
            Text(alertMessage)
        }
    }

    private var calendars: [PlanCalendarChoice]? {
        if case .choosing(let calendars) = model.step { return calendars }
        return nil
    }

    private var choosing: Binding<Bool> {
        Binding(get: { calendars != nil }, set: { shown in if !shown, calendars != nil { model.dismiss() } })
    }

    private var alerting: Binding<Bool> {
        Binding(
            get: {
                switch model.step {
                case .denied, .added, .failed: true
                case .idle, .working, .choosing: false
                }
            },
            set: { shown in if !shown { model.dismiss() } })
    }

    private var alertTitle: String {
        switch model.step {
        case .denied: PlanExportText.deniedTitle
        case .added: PlanExportText.addedTitle
        default: PlanExportText.failedTitle
        }
    }

    private var alertMessage: String {
        switch model.step {
        case .denied: PlanExportText.deniedMessage
        case .added(let count, let calendar): PlanExportText.added(count, calendar: calendar)
        case .failed(let message): message
        default: ""
        }
    }
}
