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
/// happens, and routes `stride://` links into it.
struct AppRoot: View {
    @AppStorage(PreferenceKey.onboardingComplete) private var onboardingComplete = false
    @SceneStorage(SceneStorageKey.windowID) private var windowID = ""
    @State private var navigation = AppNavigation()
    @State private var hasRestored = false
    private let store = NavigationStore()

    var body: some View {
        Group {
            if onboardingComplete {
                NavigationShell(navigation: navigation)
            } else {
                OnboardingFlow { destination in
                    // Like Android: You → Connect Garmin, or Today in demo mode (IOS-040).
                    navigation.open(destination.target)
                    onboardingComplete = true
                }
            }
        }
        .onAppear(perform: restoreOnce)
        .onChange(of: navigation.state) { _, state in
            restoreOnce()
            store.save(state, window: windowID)
        }
        .onOpenURL { url in
            restoreOnce()
            navigation.open(url: url)
        }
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
