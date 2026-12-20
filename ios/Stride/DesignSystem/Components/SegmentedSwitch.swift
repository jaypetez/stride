import SwiftUI

/// One segment of a `SegmentedSwitch`: its value, the words shown, the words VoiceOver reads and its accessibility
/// identifier.
struct SwitchSegment<Value: Hashable> {
    let value: Value
    let label: String
    let spoken: String
    let id: String

    init(value: Value, label: String, spoken: String? = nil, id: String) {
        self.value = value
        self.label = label
        self.spoken = spoken ?? label
        self.id = id
    }
}

/// The segmented switch (docs/design/progress.md §4), one component for the Progress switch (Overview / Runs /
/// Records) and the metric pages' range switch: equal segments in a track, the selected one filled, bold and announced
/// as selected, never shown by colour alone. The system segmented picker can't take the brand tokens, so each segment
/// is a button; the group is a container with `groupLabel` as its label.
struct SegmentedSwitch<Value: Hashable>: View {
    let segments: [SwitchSegment<Value>]
    let selected: Value
    let groupLabel: String
    let onSelect: (Value) -> Void

    var body: some View {
        HStack(spacing: Spacing.step1) {
            ForEach(segments, id: \.value) { segment in
                button(segment)
            }
        }
        .padding(Spacing.step1)
        .background(BrandColors.surface.color, in: RoundedRectangle(cornerRadius: Radius.medium))
        .overlay {
            RoundedRectangle(cornerRadius: Radius.medium)
                .strokeBorder(BrandColors.border.color, lineWidth: 1)
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel(groupLabel)
    }

    private func button(_ segment: SwitchSegment<Value>) -> some View {
        let isSelected = segment.value == selected
        return Button {
            onSelect(segment.value)
        } label: {
            Text(segment.label)
                .font(StrideFont.body(TypeScale.small, weight: isSelected ? .semiBold : .regular))
                .foregroundStyle((isSelected ? BrandColors.text : BrandColors.textMuted).color)
                .frame(maxWidth: .infinity, minHeight: Spacing.step10)
                .background(
                    isSelected ? BrandColors.surfaceRaised.color : Color.clear,
                    in: RoundedRectangle(cornerRadius: Radius.small)
                )
                .contentShape(Rectangle())
                // A pointer over a segment lifts it (IOS-060).
                .hoverEffect(.highlight)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(segment.spoken)
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
        .accessibilityIdentifier(segment.id)
    }
}
