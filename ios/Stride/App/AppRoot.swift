import SwiftUI

/// Keys of the plain preferences in `UserDefaults` (never secrets: those go in the Keychain).
enum PreferenceKey {
    /// Set when onboarding finishes; cleared by "Delete all data" (IOS-050).
    static let onboardingComplete = "onboardingComplete"
}

/// Keys of the per-window state SwiftUI saves for each scene.
enum SceneStorageKey {
    /// The window's ID, which keys its navigation in `NavigationStore`.
    static let windowID = "windowID"
}

/// The root of one window (IOS-023): onboarding on its own flow until it is done, then the
/// navigation shell. It owns the window's navigation, restores it from `NavigationStore` on
/// launch (keyed by the window ID in the scene's storage), saves every change back as it
/// happens, routes `stride://` links and tapped notifications' links (IOS-105) into it, and
/// imports the FIT files shared to Stride (IOS-034).
struct AppRoot: View {
    @AppStorage(PreferenceKey.onboardingComplete) private var onboardingComplete = false
    @SceneStorage(SceneStorageKey.windowID) private var windowID = ""
    /// This window's phase, not the app's.
    @Environment(\.scenePhase) private var scenePhase
    @Environment(SyncController.self) private var sync: SyncController?
    @State private var navigation = AppNavigation()
    @State private var hasRestored = false
    /// FIT files picked in Runs, shared to Stride or opened in it (IOS-034).
    @State private var imports = ImportCenter()
    /// Links from tapped notifications (IOS-105): the morning report opens Today.
    @State private var notificationLinks = NotificationLinks.shared
    /// What "Delete all data" left to say; with a reason, nothing works until the next launch.
    @State private var restart = RestartNotice.shared
    private let store = NavigationStore()

    var body: some View {
        Group {
            if FloodlitShowcaseScreen.isRequested {
                FloodlitShowcaseScreen()
            } else if let reason = restart.reason {
                YouRestartScreen(reason: reason)
            } else if onboardingComplete {
                NavigationShell(navigation: navigation)
                    // The keyboard commands act on the focused window's navigation (IOS-060).
                    .focusedSceneValue(\.navigation, navigation)
            } else {
                OnboardingFlow { destination in
                    // Plan, to create one, or Today (IOS-135).
                    navigation.open(destination.target)
                    onboardingComplete = true
                }
            }
        }
        .alert(YouText.watchLeftTitle, isPresented: $restart.showsWatch) {
            Button(YouText.okay, role: .cancel) {}
        } message: {
            Text(YouText.watchLeft)
        }
        .onAppear(perform: restoreOnce)
        // "Delete all data" ends here: no window keeps a note that was typed before.
        .onChange(of: onboardingComplete) { _, isComplete in
            if !isComplete {
                navigation.runFeel.forgetAll()
                navigation.raceWeek.close()
            }
        }
        .onChange(of: navigation.state) { _, state in
            restoreOnce()
            store.save(state, window: windowID)
        }
        // "Delete all data" leads back to onboarding: the next runner starts on Today, not on the page it was tapped on.
        .onChange(of: onboardingComplete) { _, isComplete in
            if isComplete {
                // As at a launch, which did nothing before this: a key that is there syncs at once.
                Task { await sync?.appLaunched() }
            } else {
                navigation.restore(NavigationState())
            }
            // The widget suggests a run only once the first start is finished (IOS-135).
            Task { await TodayWidgetPublisher.refresh() }
        }
        // The Today widget's snapshot (IOS-092): at launch, after a sync or an import, back in front and on a new day.
        .task { await TodayWidgetPublisher.refresh() }
        .reloadsOnDataChange { await TodayWidgetPublisher.refresh() }
        .modifier(ImportHost(center: imports, navigation: importedInto))
        .onOpenURL { url in
            restoreOnce()
            // A file shared to Stride or opened in it is imported; anything else is a stride:// link.
            if url.isFileURL {
                Task { await imports.importFiles([url], into: importedInto) }
            } else {
                navigation.open(url: url)
            }
        }
        // A tap may arrive before its window is in front, or after.
        .onChange(of: notificationLinks.pending, initial: true) { openNotificationLink(in: scenePhase) }
        .onChange(of: scenePhase) { _, phase in openNotificationLink(in: phase) }
    }

    /// Where imported runs open. The first start shows them itself and stays where it is.
    private var importedInto: AppNavigation? { onboardingComplete ? navigation : nil }

    /// Opens a tapped notification's link here when this window is in front.
    private func openNotificationLink(in phase: ScenePhase) {
        guard let url = notificationLinks.take(isActive: phase == .active) else { return }
        restoreOnce()
        navigation.open(url: url)
    }

    /// Restores the saved navigation once per window, before anything else changes it.
    private func restoreOnce() {
        guard !hasRestored else { return }
        hasRestored = true
        if windowID.isEmpty {
            windowID = UUID().uuidString
        }
        if let state = store.load(window: windowID) {
            navigation.restore(state)
        }
    }
}
