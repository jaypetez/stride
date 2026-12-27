import StrideEngine
import SwiftUI

/// You → Units and appearance (Android `AppearanceScreen`): kilometres or miles, and how the app looks. Android's colours
/// from the wallpaper have no twin on iOS.
struct YouAppearance: View {
    let data: YouPageData

    var body: some View {
        SectionHeader(YouText.units)
        FloodlitSwitch(
            segments: [Units.metric, .imperial].map {
                SwitchSegment(value: $0, label: YouText.unitsLabel($0), id: YouID.units($0))
            }, selected: data.state.units, groupLabel: YouText.units, onSelect: data.actions.setUnits)
        YouHint(text: YouText.unitsHint)
        SectionHeader(YouText.theme)
        FloodlitSwitch(
            segments: ThemeChoice.allCases.map {
                SwitchSegment(value: $0, label: YouText.themeLabel($0), id: YouID.theme($0))
            }, selected: data.state.theme, groupLabel: YouText.theme, onSelect: data.actions.setTheme)
    }
}
