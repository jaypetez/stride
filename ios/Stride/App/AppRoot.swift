import SwiftUI

/// Keys of the plain preferences in `UserDefaults` (never secrets: those go in the Keychain).
enum PreferenceKey {
    /// Set when onboarding finishes; cleared by "Delete all data" (IOS-050).
    static let onboardingComplete = "onboardingComplete"
}

/// Keys of the per-window state SwiftUI saves for each scene.
enum SceneStorageKey {
    static let navigation = "navigation"
}

/// The root of one window (IOS-023): onboarding on its own flow until it is done, then the
/// navigation shell. It owns the window's navigation, restores it from the scene's storage on
/// launch, saves every change back, and routes `stride://` links into it.
struct AppRoot: View {
    @AppStorage(PreferenceKey.onboardingComplete) private var onboardingComplete = false
    @SceneStorage(SceneStorageKey.navigation) private var savedNavigation: Data?
    @State private var navigation = AppNavigation()
    @State private var hasRestored = false

    var body: some View {
        Group {
            if onboardingComplete {
                NavigationShell(navigation: navigation)
            } else {
                OnboardingFlow {
                    // Like Android, the shell opens on Today once onboarding hands over.
                    navigation.open(.home)
                    onboardingComplete = true
                }
            }
        }
        .onAppear(perform: restoreOnce)
        .onChange(of: navigation.state) { _, state in
            savedNavigation = state.encoded()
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
        if let state = NavigationState.decoded(from: savedNavigation) {
            navigation.restore(state)
        }
    }
}
