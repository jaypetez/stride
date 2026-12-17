import Foundation

/// Whether the AI coach is on (Android `UserPreferences.coachEnabled`). Off until the user adds an Anthropic key in
/// the coach (its own issue); You (IOS-050) turns it off again and removes the key. A plain preference: the key
/// itself lives in the Keychain.
struct CoachSetting {
    static let storageKey = "coachEnabled"

    var defaults: UserDefaults = .standard

    var isOn: Bool {
        get { defaults.bool(forKey: Self.storageKey) }
        nonmutating set { defaults.set(newValue, forKey: Self.storageKey) }
    }
}
