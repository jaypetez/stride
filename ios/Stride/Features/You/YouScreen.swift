import StrideEngine
import SwiftUI
import UniformTypeIdentifiers

/// Accessibility identifiers shared with the tests: Android's test tags (`docs/design/revamp/TESTTAGS.md`) where it has
/// one.
enum YouID {
    static let content = "you.screen"
    static let message = "you.message"
    static let profile = "you.profile"
    static let attention = "you.attention"
    static let goal = "you.goal"
    static let goalOpen = "you.goal.open"
    static let goalChange = "you.goal.change"
    static let connections = "you.connections"
    static let coach = "you.coach"
    static let appearance = "you.appearance"
    static let notifications = "you.notifications"
    static let data = "you.data"
    static let methods = "you.methods"
    static let about = "you.about"
    static let garmin = "you.garmin"
    static let health = "you.health"
    static let healthSwitch = "you.appleHealth"
    static let sync = "you.sync"
    static let demo = "you.demo"
    static let morningReport = "you.morningReport"
    static let morningReportTime = "you.morningReportTime"
    static let notificationSettings = "you.notifications.phone"
    static let coachConsent = "you.coachConsent"
    static let coachWithdraw = "you.coachWithdraw"
    static let turnOffCoach = "you.turnOffCoach"
    static let export = "you.export"
    static let delete = "you.delete"
    static let dataExitDemo = "you.data.exitDemo"
    static let deleteConfirm = "you.delete.confirm"
    static let deleteCancel = "you.delete.cancel"
    static let licences = "you.licences"

    static func units(_ units: Units) -> String { "you.units.\(units.rawValue)" }
    static func theme(_ theme: ThemeChoice) -> String { "you.theme.\(theme.rawValue)" }
    static func routeTrim(_ metres: Int) -> String { "you.routeTrim.\(metres)" }
    static func syncWindow(_ days: Int) -> String { "you.syncWindow.\(days)" }
}

/// The You tab (IOS-134, Android `YouScreen`): a short first page that leads to a page for each group of settings. In a
/// wide iPad window the first page stays on the left and the chosen page shows beside it; elsewhere it is pushed.
struct YouScreen: View {
    @State private var selected = Route.connections
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    var body: some View {
        YouLoader { data in
            GeometryReader { proxy in
                if WideLayout.splits(horizontalSizeClass, width: proxy.size.width) {
                    YouSplit(data: data, width: proxy.size.width, selected: $selected)
                        // What an action said belongs to its own page.
                        .onChange(of: selected) { data.actions.clearMessage() }
                } else {
                    YouHub(data: data)
                }
            }
        }
        .navigationTitle(YouText.title)
        .navigationBarTitleDisplayMode(.inline)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(Route.settings.screenID)
    }
}

/// The first page and, beside it, the page picked on it.
struct YouSplit: View {
    let data: YouPageData
    let width: CGFloat
    @Binding var selected: Route

    /// The first page's share of the width, never narrower than Runs' list.
    private static let hubShare: CGFloat = 0.4

    var body: some View {
        HStack(spacing: 0) {
            YouHub(data: data, selected: selected) { selected = $0 }
                .frame(width: max(WideLayout.listWidth, width * Self.hubShare))
            Divider()
            YouPageContent(route: selected, data: data, showsTitle: true)
                // Each page starts at its top.
                .id(selected)
                .frame(maxWidth: .infinity)
        }
    }
}

/// One of You's pages on its own: pushed from the first page or opened by a link.
struct YouPageScreen: View {
    let route: Route

    var body: some View {
        YouLoader { YouPageContent(route: route, data: $0) }
            .navigationTitle(route.title)
            .navigationBarTitleDisplayMode(.inline)
    }
}

/// The page for `route`, under its own heading when no navigation bar names it.
struct YouPageContent: View {
    let route: Route
    let data: YouPageData
    var showsTitle = false

    var body: some View {
        FloodlitPage {
            if showsTitle {
                Text(route.title)
                    .font(StrideFont.body(TypeScale.xLarge, weight: .semiBold))
                    .foregroundStyle(FloodlitColors.text.color)
                    .accessibilityAddTraits(.isHeader)
            }
            switch route {
            case .connections: YouConnections(data: data)
            case .connectHealth: YouAppleHealth(data: data)
            case .appearance: YouAppearance(data: data)
            case .notifications: YouNotifications(data: data)
            case .dataPrivacy: YouDataPrivacy(data: data)
            case .about: YouAbout(data: data)
            default: EmptyView()
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(route.screenID)
    }
}

/// What a page shows and what its controls do; snapshots build it from a fixed state.
struct YouPageData {
    let state: YouState
    var actions = YouActions()
    var busy = false
    var message: String?
    var sync: YouSyncInfo?
    var locale: Locale = .autoupdatingCurrent
    var zone: TimeZone = .autoupdatingCurrent
}

/// Reads the settings for a page, keeps them fresh while it is on screen, and shows its dialogs.
struct YouLoader<Content: View>: View {
    @ViewBuilder let content: (YouPageData) -> Content

    @Environment(\.youServices) private var services
    @Environment(SyncController.self) private var sync: SyncController?
    @State private var model: YouModel?

    var body: some View {
        Group {
            if let model, let state = model.state {
                content(
                    YouPageData(
                        state: state, actions: YouActions(model: model, sync: sync), busy: model.busy,
                        message: model.message, sync: sync.map { YouSyncInfo(controller: $0) })
                )
                .modifier(YouDialogs(model: model))
            } else {
                LoadingState()
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .background(FloodlitColors.background.color.ignoresSafeArea())
        .task {
            let model = model ?? YouModel(services: services)
            self.model = model
            await model.load()
        }
        // Also when notifications were allowed or refused in Settings meanwhile.
        .reloadsOnDataChange { await model?.refresh() }
    }
}

/// Asking before everything is deleted, and saving the export.
private struct YouDialogs: ViewModifier {
    @Bindable var model: YouModel

    func body(content: Content) -> some View {
        content
            // An alert, not a confirmation dialog: on iOS 26 that is a popover with no Cancel button, so the only
            // way out is a tap outside it. The alert always shows its Cancel.
            .alert(YouText.deleteTitle, isPresented: $model.confirmDelete) {
                Button(YouText.deleteConfirm, role: .destructive) {
                    Task { await model.deleteEverything() }
                }
                .accessibilityIdentifier(YouID.deleteConfirm)
                Button(YouText.cancel, role: .cancel) {}
                    .accessibilityIdentifier(YouID.deleteCancel)
            } message: {
                Text(YouText.deleteText)
            }
            .fileExporter(
                isPresented: $model.exporting, document: model.exportDocument, contentType: .json,
                defaultFilename: YouDataExporter.fileName(day: model.services.clock.today)
            ) {
                model.exportFinished($0)
            }
    }
}

/// The live sync: its progress and the last success.
struct YouSyncInfo {
    let progress: SyncProgress
    let lastSync: Date?

    @MainActor
    init(controller: SyncController) {
        self.init(
            progress: controller.progress,
            lastSync: controller.lastSyncEpochSec.map { Date(timeIntervalSince1970: TimeInterval($0)) })
    }

    init(progress: SyncProgress, lastSync: Date?) {
        self.progress = progress
        self.lastSync = lastSync
    }
}

/// What the pages' controls do; previews and snapshots leave them empty.
struct YouActions {
    var setUnits: (Units) -> Void = { _ in }
    var setTheme: (ThemeChoice) -> Void = { _ in }
    var setRouteTrim: (Int) -> Void = { _ in }
    var setSyncWindow: (Int) -> Void = { _ in }
    var syncNow: () -> Void = {}
    var setHealth: (Bool) -> Void = { _ in }
    var setMorningReport: (Bool) -> Void = { _ in }
    var setMorningReportTime: (Int) -> Void = { _ in }
    var openNotificationSettings: () -> Void = {}
    var enterDemo: () -> Void = {}
    var exitDemo: () -> Void = {}
    var turnOffCoach: () -> Void = {}
    var export: () -> Void = {}
    var delete: () -> Void = {}
    var clearMessage: () -> Void = {}

    init() {}

    @MainActor
    init(model: YouModel, sync: SyncController?) {
        setUnits = { model.setUnits($0) }
        setTheme = { model.setTheme($0) }
        setRouteTrim = { model.setRouteTrim($0) }
        setSyncWindow = { model.setSyncWindow($0, sync: sync) }
        syncNow = { Task { await model.syncNow(sync: sync) } }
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
        clearMessage = { model.clearMessage() }
    }
}
