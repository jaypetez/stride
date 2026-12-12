import Foundation
import StrideEngine

/// The display units (Android `UserPreferences.unitSystem`): kilometres or miles. Metric until the user picks
/// otherwise; the You screen (IOS-050) shows the picker. Only text changes with it: the engine formats every
/// distance and pace in these units, stored values stay SI.
struct UnitsSetting {
    static let storageKey = "unit_system"

    var defaults: UserDefaults = .standard

    /// The stored units; anything but "imperial" reads as metric.
    var units: Units {
        get { Units(rawValue: defaults.string(forKey: Self.storageKey) ?? "") ?? .metric }
        nonmutating set { defaults.set(newValue.rawValue, forKey: Self.storageKey) }
    }
}
