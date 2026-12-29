import SwiftUI

/// A compact date or time picker with its label, which goes above it at the accessibility text sizes: beside the picker
/// there is no room left for it then. Give the picker the same words as its own label; VoiceOver reads them.
struct DateRow<Label: View, Picker: View>: View {
    private let label: Label
    private let picker: Picker

    init(@ViewBuilder picker: () -> Picker, @ViewBuilder label: () -> Label) {
        self.picker = picker()
        self.label = label()
    }

    var body: some View {
        SideBySide(alignment: .center) {
            label
                .frame(maxWidth: .infinity, alignment: .leading)
                // The picker says the same words.
                .accessibilityHidden(true)
            picker
                .datePickerStyle(.compact)
                .labelsHidden()
        }
        .frame(minHeight: Spacing.step10)
    }
}
