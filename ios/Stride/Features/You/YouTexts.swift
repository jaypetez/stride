import SwiftUI

/// A setting's name inside a group.
struct YouHeading: View {
    let text: String

    var body: some View {
        Text(text)
            .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
            .foregroundStyle(FloodlitColors.text.color)
    }
}

/// A sentence inside a group.
struct YouBody: View {
    let text: String

    var body: some View {
        Text(text)
            .font(StrideFont.body(TypeScale.medium))
            .foregroundStyle(FloodlitColors.text.color)
    }
}

/// A quieter sentence that explains the setting above it (Android `Hint`).
struct YouHint: View {
    let text: String

    var body: some View {
        Text(text)
            .font(StrideFont.body(TypeScale.small))
            .foregroundStyle(FloodlitColors.textMuted.color)
    }
}

/// What the last action on the page did, next to its controls; nothing before the first one.
struct YouMessage: View {
    let text: String?

    var body: some View {
        if let text {
            YouHeading(text: text)
                .accessibilityIdentifier(YouID.message)
        }
    }
}
