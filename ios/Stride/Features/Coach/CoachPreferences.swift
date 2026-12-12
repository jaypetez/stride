import Foundation

/// The coach's two switches, kept in `UserDefaults` with the other plain preferences (the key itself is a secret and
/// lives in the Keychain, `SecretKey.anthropicAPIKey`).
///
/// - `isEnabled`: the user turned the coach on (Android `coachEnabled`). Off by default.
/// - `hasAIConsent`: the user allowed Stride to send the listed facts to Anthropic (App Review 5.1.2(i)). Asked
///   before the first request, shown in You, and withdrawn there or on the coach screen. Off by default.
final class CoachPreferences: @unchecked Sendable {
    // UserDefaults is thread-safe; the class only forwards to it.
    private let defaults: UserDefaults

    enum Key {
        static let enabled = "coachEnabled"
        static let aiConsent = "coachAIConsent"
    }

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
    }

    var isEnabled: Bool {
        get { defaults.bool(forKey: Key.enabled) }
        set { defaults.set(newValue, forKey: Key.enabled) }
    }

    var hasAIConsent: Bool {
        get { defaults.bool(forKey: Key.aiConsent) }
        set { defaults.set(newValue, forKey: Key.aiConsent) }
    }
}
