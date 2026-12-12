import Foundation

/// What onboarding saves, in `UserDefaults` with the other plain preferences (Android keeps the same values in
/// `UserPreferences`): the profile in Android's stored JSON, whether a PAR-Q answer was "yes", the accepted
/// disclaimer, and the onboarding flag `AppRoot` watches. Tests pass their own suite.
final class OnboardingStore: @unchecked Sendable {
    // UserDefaults is thread-safe; the class only forwards to it.
    private let defaults: UserDefaults

    enum Key {
        static let profile = "profile"
        static let parqFlagged = "parqFlagged"
        static let disclaimerAccepted = "disclaimerAccepted"
    }

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
    }

    /// The saved profile (the engine's stored format), if onboarding has finished.
    var profileJSON: String? { defaults.string(forKey: Key.profile) }

    /// True when any PAR-Q answer was "yes": the app shows see-a-professional guidance.
    var parqFlagged: Bool { defaults.bool(forKey: Key.parqFlagged) }

    var disclaimerAccepted: Bool { defaults.bool(forKey: Key.disclaimerAccepted) }

    var onboardingComplete: Bool { defaults.bool(forKey: PreferenceKey.onboardingComplete) }

    /// Saves the profile and the screening, then marks onboarding done (Android `completeOnboarding`). The flag is
    /// written last: it swaps onboarding for the shell.
    func complete(profileJSON: String, parqFlagged: Bool) {
        defaults.set(profileJSON, forKey: Key.profile)
        defaults.set(parqFlagged, forKey: Key.parqFlagged)
        defaults.set(true, forKey: Key.disclaimerAccepted)
        defaults.set(true, forKey: PreferenceKey.onboardingComplete)
    }
}
