import Foundation
import StrideEngine
import SwiftUI

/// The "Hide start and finish" privacy trim (MAP-003): metres hidden at each end of every route map and thumbnail.
///
/// The choices, their wording and the trim itself come from the engine (`StrideEngine.routeTrimOptions`,
/// `trimRoute`), the same on web and Android. Off is the default while route data never leaves the device. It
/// changes only what maps draw, never stored routes or distance totals. The map screens (MAP-021, MAP-022) read
/// ``metres`` and the You screen (IOS-050) shows ``RouteTrimPicker``.
struct RouteTrimSetting {
    static let storageKey = "route_trim_m"

    var defaults: UserDefaults = .standard

    /// The setting's title.
    static var title: String { StrideEngine.shared.routeTrimSettingLabel }

    /// The choices in order, with their labels.
    static var choices: [RouteTrimOption] { StrideEngine.shared.routeTrimOptions }

    /// The stored trim in metres; anything but one of ``choices`` reads as Off.
    var metres: Int {
        get { StrideEngine.shared.routeTrimSetting(defaults.integer(forKey: Self.storageKey)) }
        nonmutating set { defaults.set(StrideEngine.shared.routeTrimSetting(newValue), forKey: Self.storageKey) }
    }
}

/// Accessibility identifiers shared with the tests.
enum RouteTrimID {
    static let picker = "settings.routeTrim"
}

/// The setting as a picker of the engine's four choices.
struct RouteTrimPicker: View {
    @AppStorage(RouteTrimSetting.storageKey) private var metres = 0

    var body: some View {
        Picker(RouteTrimSetting.title, selection: $metres) {
            ForEach(RouteTrimSetting.choices) { option in
                Text(option.label).tag(option.metres)
            }
        }
        .accessibilityIdentifier(RouteTrimID.picker)
    }
}

#Preview {
    Form { RouteTrimPicker() }
}
