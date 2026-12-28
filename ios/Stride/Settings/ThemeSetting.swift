import SwiftUI
import UIKit

/// How the app looks (IOS-134, Android `ThemeChoice`): as the phone, always light or always dark.
enum ThemeChoice: String, CaseIterable, Sendable {
    case system
    case light
    case dark

    /// What the app's windows are set to; `unspecified` follows the phone.
    var style: UIUserInterfaceStyle {
        switch self {
        case .system: .unspecified
        case .light: .light
        case .dark: .dark
        }
    }
}

/// The stored theme (You → Units and appearance). ``WindowTheme`` applies it.
struct ThemeSetting {
    static let storageKey = "theme"

    var defaults: UserDefaults = .standard

    /// The stored choice; as the phone until the runner picks one, and for anything unknown.
    var theme: ThemeChoice {
        get { ThemeChoice(rawValue: defaults.string(forKey: Self.storageKey) ?? "") ?? .system }
        nonmutating set { defaults.set(newValue.rawValue, forKey: Self.storageKey) }
    }
}
