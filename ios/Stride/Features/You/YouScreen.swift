import StrideEngine
import SwiftUI
import UniformTypeIdentifiers

/// Accessibility identifiers shared with the tests.
enum YouID {
    static let content = "you.content"
    static let profile = "you.profile"
    static let message = "you.message"
    static let garmin = "you.garmin"
    static let appleHealth = "you.appleHealth"
    static let tryDemo = "you.tryDemo"
    static let exitDemo = "you.exitDemo"
    static let askCoach = "you.askCoach"
    static let turnOffCoach = "you.turnOffCoach"
    static let export = "you.export"
    static let delete = "you.delete"
    static let deleteConfirm = "you.deleteConfirm"
    static let deleteCancel = "you.deleteCancel"
    static let licences = "you.licences"
    static let methods = "you.methods"
    static let morningReport = "you.morningReport"
    static let morningReportTime = "you.morningReportTime"
    static let notificationSettings = "you.notificationSettings"

    static func units(_ units: Units) -> String { "you.units.\(units.rawValue)" }
    static func routeTrim(_ metres: Int) -> String { "you.routeTrim.\(metres)" }
    static func syncWindow(_ days: Int) -> String { "you.syncWindow.\(days)" }
}

/// You (IOS-050, Android `SettingsScreen`): the profile, units and the route privacy trim, Garmin and sync with the
/// morning report (IOS-105), demo mode, the AI coach, export and delete everything, and about with the methods page
/// (NAV-032) and the licences. Dynamic colour has no iOS equivalent and is left out.
struct YouScreen: View {
    @Environment(\.youServices) private var services
    @Environment(SyncController.self) private var sync: SyncController?
    @Environment(\.scenePhase) private var scenePhase
    @State private var model: YouModel?

    var body: some View {
        Group {
            if let model, let state = model.state {
                loaded(model, state: state)
            } else {
                ProgressView()
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background(BrandColors.background.color.ignoresSafeArea())
            }
        }
        .navigationTitle(YouText.title)
        .navigationBarTitleDisplayMode(.inline)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(Route.settings.screenID)
        .task {
            let model = model ?? YouModel(services: services)
            self.model = model
            await model.load()
        }
        // Notifications may have been allowed or refused in Settings meanwhile.
        .onChange(of: scenePhase) { old, phase in
            if ReloadOnDataChange.reloads(from: old, to: phase) {
                Task { await model?.refreshNotificationAccess() }
            }
        }
    }

    private func loaded(_ model: YouModel, state: YouState) -> some View {
        let actions = YouActions(model: model, sync: sync)
        let info = sync.map { YouSyncInfo(controller: $0) }
        let confirm = Bindable(model).confirmDelete
        let exporting = Bindable(model).exporting
        let file = YouDataExporter.fileName(day: services.clock.today)
        let document = model.exportDocument
        return YouContent(state: state, actions: actions, busy: model.busy, message: model.message, sync: info)
            // An alert, not a confirmation dialog: on iOS 26 that is a popover with no Cancel button, so the only
            // way out is a tap outside it. The alert always shows its Cancel.
            .alert(YouText.deleteTitle, isPresented: confirm) {
                Button(YouText.deleteConfirm, role: .destructive) {
                    Task { await model.deleteEverything() }
                }
                .accessibilityIdentifier(YouID.deleteConfirm)
                Button(YouText.cancel, role: .cancel) {}
                    .accessibilityIdentifier(YouID.deleteCancel)
            } message: {
                Text(YouText.deleteText)
            }
            .fileExporter(isPresented: exporting, document: document, contentType: .json, defaultFilename: file) {
                model.exportFinished($0)
            }
    }
}

/// The live sync for the Garmin card: progress, the last success and "Sync now".
struct YouSyncInfo {
    let progress: SyncProgress
    let lastSync: Date?
    let syncNow: () -> Void

    @MainActor
    init(controller: SyncController) {
        progress = controller.progress
        lastSync = controller.lastSyncEpochSec.map { Date(timeIntervalSince1970: TimeInterval($0)) }
        syncNow = { Task { await controller.syncNow() } }
    }

    init(progress: SyncProgress, lastSync: Date?) {
        self.progress = progress
        self.lastSync = lastSync
        syncNow = {}
    }
}

/// What the screen's controls do; previews and snapshots pass ``none``.
struct YouActions {
    var setUnits: (Units) -> Void = { _ in }
    var setRouteTrim: (Int) -> Void = { _ in }
    var setSyncWindow: (Int) -> Void = { _ in }
    var setHealth: (Bool) -> Void = { _ in }
    var setMorningReport: (Bool) -> Void = { _ in }
    var setMorningReportTime: (Int) -> Void = { _ in }
    var openNotificationSettings: () -> Void = {}
    var enterDemo: () -> Void = {}
    var exitDemo: () -> Void = {}
    var turnOffCoach: () -> Void = {}
    var export: () -> Void = {}
    var delete: () -> Void = {}

    static var none: YouActions { YouActions() }

    @MainActor
    init(model: YouModel, sync: SyncController?) {
        setUnits = { model.setUnits($0) }
        setRouteTrim = { model.setRouteTrim($0) }
        setSyncWindow = { model.setSyncWindow($0, sync: sync) }
        setHealth = { isOn in Task { await model.setHealth(isOn) } }
        setMorningReport = { isOn in Task { await model.setMorningReport(isOn) } }
        setMorningReportTime = { model.setMorningReportTime($0) }
        openNotificationSettings = {
            if let url = URL(string: UIApplication.openNotificationSettingsURLString) {
                UIApplication.shared.open(url)
            }
        }
        enterDemo = { Task { await model.enterDemo() } }
        exitDemo = { Task { await model.exitDemo() } }
        turnOffCoach = { Task { await model.turnOffCoach() } }
        export = { Task { await model.prepareExport() } }
        delete = { model.confirmDelete = true }
    }

    init() {}
}
