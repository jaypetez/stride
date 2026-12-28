import Foundation
import StrideEngine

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

    /// True when any PAR-Q answer was "yes". The first start itself shows the see-a-professional guidance, from the
    /// answers; nothing reads this flag after it.
    var parqFlagged: Bool { defaults.bool(forKey: Key.parqFlagged) }

    var disclaimerAccepted: Bool { defaults.bool(forKey: Key.disclaimerAccepted) }

    var onboardingComplete: Bool { defaults.bool(forKey: PreferenceKey.onboardingComplete) }

    /// Whether Stride may sync with Garmin on its own: once the first start is finished, or once its Connect button was
    /// tapped for Garmin. A key left in the Keychain by an earlier install is not enough.
    func maySync(drafts: OnboardingDraftStore) -> Bool {
        if onboardingComplete { return true }
        guard let draft = drafts.load() else { return false }
        return draft.source == .garmin && draft.askedForGarmin
    }

    /// Saves the profile and the screening, then marks onboarding done (Android `completeOnboarding`). The flag is
    /// written last: it swaps onboarding for the shell. The profile goes where every screen reads it
    /// (`SyncPreferences.profile`) and its units become the display units, as You → Edit profile saves them (#860).
    func complete(profileJSON: String, parqFlagged: Bool) {
        defaults.set(profileJSON, forKey: Key.profile)
        save(profileJSON: profileJSON)
        defaults.set(parqFlagged, forKey: Key.parqFlagged)
        defaults.set(true, forKey: Key.disclaimerAccepted)
        defaults.set(true, forKey: PreferenceKey.onboardingComplete)
    }

    /// Before #860, onboarding saved the profile only under `profile`, which no screen reads. Copies it to the app's
    /// profile and units once, at launch, unless the runner has saved a profile or units since.
    func moveLegacyProfile() {
        guard onboardingComplete, let json = profileJSON else { return }
        let preferences = SyncPreferences(defaults: defaults)
        guard !preferences.hasProfile else { return }
        save(profileJSON: json, units: defaults.object(forKey: UnitsSetting.storageKey) == nil)
    }

    /// Decodes the engine's stored profile into the app's profile and, unless told not to, its display units.
    func save(profileJSON: String, units: Bool = true) {
        guard let profile = try? JSONDecoder().decode(RunnerProfile.self, from: Data(profileJSON.utf8)) else {
            return
        }
        SyncPreferences(defaults: defaults).profile = profile
        if units {
            let setting = UnitsSetting(defaults: defaults)
            setting.units = profile.unitSystem == ProfileUnits.imperial.rawValue ? .imperial : .metric
        }
    }
}
