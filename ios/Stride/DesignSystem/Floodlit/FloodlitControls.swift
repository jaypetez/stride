import SwiftUI

/// One choice of a few (Overview, Runs, Records) as equal segments: the selected one is filled, bold and announced as
/// selected. At the accessibility text sizes the segments go under each other. A tap on the selected one does nothing.
/// It takes the same `SwitchSegment`s as the older `SegmentedSwitch` and gives its own haptic.
struct FloodlitSwitch<Value: Hashable>: View {
    let segments: [SwitchSegment<Value>]
    let selected: Value
    /// What VoiceOver calls the whole switch, e.g. "Time range".
    let groupLabel: String
    let onSelect: (Value) -> Void

    @Environment(\.strideMotion) private var motion
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var picks = 0

    var body: some View {
        SideBySide(spacing: FloodlitSpacing.xSmall) {
            ForEach(segments, id: \.value) { segment in
                button(segment)
            }
        }
        .padding(FloodlitSpacing.xSmall)
        .ownHeight()
        .background(FloodlitColors.control.color, in: RoundedRectangle(cornerRadius: FloodlitRadius.large))
        .strideHaptic(.tick, trigger: picks)
        .accessibilityElement(children: .contain)
        .accessibilityLabel(groupLabel)
    }

    private func button(_ segment: SwitchSegment<Value>) -> some View {
        let isSelected = segment.value == selected
        return Button {
            guard !isSelected else { return }
            picks += 1
            onSelect(segment.value)
        } label: {
            Text(segment.label)
                .font(StrideFont.body(TypeScale.small, weight: isSelected ? .semiBold : .regular))
                .lineLimit(dynamicTypeSize.isAccessibilitySize ? nil : 1)
                .minimumScaleFactor(0.7)
                .foregroundStyle((isSelected ? FloodlitColors.onAccentContainer : FloodlitColors.textMuted).color)
                .padding(.horizontal, FloodlitSpacing.xSmall)
                .frame(maxWidth: .infinity, minHeight: Spacing.step10)
                .background(
                    isSelected ? FloodlitColors.accentContainer.color : .clear,
                    in: RoundedRectangle(cornerRadius: FloodlitRadius.medium)
                )
                .contentShape(Rectangle())
                .hoverEffect(.highlight)
        }
        .buttonStyle(.plain)
        .animation(motion.effects, value: isSelected)
        .accessibilityLabel(segment.spoken)
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
        .accessibilityIdentifier(segment.id)
    }
}

/// Answers to pick as chips that wrap onto more lines: one of them, or any number. A picked chip is filled and has a
/// check mark. `onTap` gets the tapped value and decides what is picked then. Gives its own haptic.
struct ChoiceChips<Value: Hashable>: View {
    private let choices: [SwitchSegment<Value>]
    private let selected: Set<Value>
    private let groupLabel: String
    private let onTap: (Value) -> Void

    @Environment(\.strideMotion) private var motion
    @State private var taps = 0

    /// Any number of answers. `groupLabel` is the question, for VoiceOver.
    init(
        _ choices: [SwitchSegment<Value>], selected: Set<Value>, groupLabel: String, onTap: @escaping (Value) -> Void
    ) {
        self.choices = choices
        self.selected = selected
        self.groupLabel = groupLabel
        self.onTap = onTap
    }

    /// One answer, or none yet.
    init(_ choices: [SwitchSegment<Value>], selected: Value?, groupLabel: String, onTap: @escaping (Value) -> Void) {
        self.init(choices, selected: Set([selected].compactMap { $0 }), groupLabel: groupLabel, onTap: onTap)
    }

    var body: some View {
        FlowRows(spacing: FloodlitSpacing.small) {
            ForEach(choices, id: \.value) { choice in
                chip(choice)
            }
        }
        .strideHaptic(.tick, trigger: taps)
        .accessibilityElement(children: .contain)
        .accessibilityLabel(groupLabel)
    }

    private func chip(_ choice: SwitchSegment<Value>) -> some View {
        let isSelected = selected.contains(choice.value)
        return Button {
            taps += 1
            onTap(choice.value)
        } label: {
            HStack(spacing: FloodlitSpacing.small) {
                if isSelected {
                    GlyphImage(.system("checkmark"), size: 14)
                }
                Text(choice.label)
                    .font(StrideFont.body(TypeScale.medium, weight: isSelected ? .semiBold : .regular))
                    .multilineTextAlignment(.leading)
            }
            .foregroundStyle((isSelected ? FloodlitColors.onAccentContainer : FloodlitColors.text).color)
            .padding(.horizontal, FloodlitSpacing.large)
            .padding(.vertical, FloodlitSpacing.small)
            .frame(minWidth: Spacing.step10, minHeight: Spacing.step10)
            .background(
                (isSelected ? FloodlitColors.accentContainer : FloodlitColors.control).color,
                in: RoundedRectangle(cornerRadius: FloodlitRadius.xLarge, style: .circular)
            )
            .contentShape(Rectangle())
            .hoverEffect(.highlight)
        }
        .buttonStyle(.plain)
        .animation(motion.effects, value: isSelected)
        .accessibilityLabel(choice.spoken)
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
        .accessibilityIdentifier(choice.id)
    }
}

/// A tile to press: an icon, a title and an optional line under it. Put two in a `SideBySide`, or one alone.
struct ActionTile: View {
    private let title: String
    private let subtitle: String?
    private let icon: StrideGlyph
    private let action: () -> Void

    @Environment(\.isEnabled) private var isEnabled

    init(_ title: String, subtitle: String? = nil, icon: StrideGlyph, action: @escaping () -> Void) {
        self.title = title
        self.subtitle = subtitle
        self.icon = icon
        self.action = action
    }

    var body: some View {
        Button(action: action) {
            VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
                GlyphImage(icon)
                    .foregroundStyle((isEnabled ? FloodlitColors.action : FloodlitColors.textMuted).color)
                VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                    Text(title)
                        .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                        .foregroundStyle((isEnabled ? FloodlitColors.text : FloodlitColors.textMuted).color)
                    if let subtitle {
                        UnitText(subtitle)
                            .font(StrideFont.body(TypeScale.small))
                            .foregroundStyle(FloodlitColors.textMuted.color)
                    }
                }
                .multilineTextAlignment(.leading)
            }
            .padding(FloodlitSpacing.large)
            .frame(maxWidth: .infinity, alignment: .leading)
            .ownHeight()
            .rowHeight()
            .background(FloodlitColors.control.color, in: RoundedRectangle(cornerRadius: FloodlitRadius.large))
        }
        .buttonStyle(.floodlitPress)
    }
}

/// A thing to tick off: a check that fills lime, the text and an optional `supporting` line. With `onToggle` the whole
/// row is a button with a haptic; without it the row only shows its state. VoiceOver says "Done" or "Not done".
struct ChecklistRow: View {
    private let text: String
    private let supporting: String?
    private let isChecked: Bool
    private let onToggle: ((Bool) -> Void)?

    @Environment(\.isEnabled) private var isEnabled
    @Environment(\.strideMotion) private var motion
    @State private var taps = 0

    init(_ text: String, supporting: String? = nil, isChecked: Bool, onToggle: ((Bool) -> Void)? = nil) {
        self.text = text
        self.supporting = supporting
        self.isChecked = isChecked
        self.onToggle = onToggle
    }

    var body: some View {
        if let onToggle {
            Button {
                taps += 1
                onToggle(!isChecked)
            } label: {
                row
            }
            .buttonStyle(.floodlitPress)
            .strideHaptic(.toggle(isOn: isChecked), trigger: taps)
            .accessibilityValue(state)
        } else {
            row
                .accessibilityElement(children: .combine)
                .accessibilityValue(state)
        }
    }

    private var state: String { isChecked ? FloodlitText.done : FloodlitText.notDone }

    private var row: some View {
        HStack(spacing: FloodlitSpacing.medium) {
            CheckMark(isChecked: isChecked)
                .animation(motion.effects, value: isChecked)
            VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                Text(text)
                    .font(StrideFont.body(TypeScale.medium))
                    .foregroundStyle((isEnabled ? FloodlitColors.text : FloodlitColors.textMuted).color)
                if let supporting {
                    UnitText(supporting)
                        .font(StrideFont.body(TypeScale.small))
                        .foregroundStyle(FloodlitColors.textMuted.color)
                }
            }
            .multilineTextAlignment(.leading)
        }
        .padding(.vertical, FloodlitSpacing.small)
        .frame(maxWidth: .infinity, minHeight: Spacing.step10, alignment: .leading)
        .ownHeight()
    }
}

/// The round check of a `ChecklistRow`: an empty ring, or lime with a check mark.
private struct CheckMark: View {
    let isChecked: Bool

    var body: some View {
        GlyphImage(.system("checkmark"), size: 12)
            .foregroundStyle(FloodlitColors.onAchievement.color)
            .opacity(isChecked ? 1 : 0)
            .padding(6)
            .background(FloodlitColors.achievement.color.opacity(isChecked ? 1 : 0), in: Circle())
            .overlay {
                Circle()
                    .strokeBorder(FloodlitColors.outline.color, lineWidth: 2)
                    .opacity(isChecked ? 0 : 1)
            }
    }
}
