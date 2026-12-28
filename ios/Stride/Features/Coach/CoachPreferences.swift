import Foundation

/// The coach's two switches, kept in `UserDefaults` with the other plain preferences (the key itself is a secret and
/// lives in the Keychain, `SecretKey.anthropicAPIKey`).
///
/// - `isEnabled`: the user turned the coach on (Android `coachEnabled`). Off by default.
/// - `hasAIConsent`: the user allowed Stride to send the listed facts to Anthropic (App Review 5.1.2(i)). Asked
///   before the first request, shown in You, and withdrawn there or on the coach screen. Off by default. It is kept as
///   the version of the list the user agreed to (Android `coachConsentVersion`): when the list names something new, an
///   older consent no longer counts and the user is asked again before anything is sent (#1175).
final class CoachPreferences: @unchecked Sendable {
    // UserDefaults is thread-safe; the class only forwards to it.
    private let defaults: UserDefaults

    enum Key {
        static let enabled = "coachEnabled"
        /// The version of ``CoachText/sentKinds`` the user agreed to; 0 without consent.
        static let consentVersion = "coachConsentVersion"
        /// The yes or no kept before versions: it never named resting heart rate, HRV or sleep.
        static let unversionedConsent = "coachAIConsent"
    }

    /// Raise it whenever ``CoachText/sentKinds`` names something new. 2: resting heart rate, HRV and sleep.
    static let consentVersion = 2

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
    }

    var isEnabled: Bool {
        get { defaults.bool(forKey: Key.enabled) }
        set { defaults.set(newValue, forKey: Key.enabled) }
    }

    var hasAIConsent: Bool {
        get { defaults.integer(forKey: Key.consentVersion) >= Self.consentVersion }
        set {
            defaults.set(newValue ? Self.consentVersion : 0, forKey: Key.consentVersion)
            defaults.removeObject(forKey: Key.unversionedConsent)
        }
    }

    /// The user agreed to an older list: the consent screen says why it asks again.
    var hasOlderConsent: Bool {
        !hasAIConsent
            && (defaults.integer(forKey: Key.consentVersion) > 0 || defaults.bool(forKey: Key.unversionedConsent))
    }

    /// Turns the coach off, withdraws the permission and deletes the key. The coach is off first, so it stays off even
    /// if deleting the key fails (Android `Disable`).
    func turnOff(secrets: any SecretStore) throws {
        isEnabled = false
        hasAIConsent = false
        try secrets.removeSecret(for: .anthropicAPIKey)
    }
}
