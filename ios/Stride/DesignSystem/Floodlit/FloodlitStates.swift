import SwiftUI

/// A placeholder that breathes softly while something loads; with Reduce Motion on it stays still. It is as wide as
/// it can be, or the `fraction` of that.
struct SkeletonBlock: View {
    let height: CGFloat
    var fraction: CGFloat = 1
    var cornerRadius: CGFloat = FloodlitRadius.medium

    @Environment(\.strideMotion) private var motion
    @State private var isDimmed = false

    /// The breathing, over and over; nil with Reduce Motion on.
    static func pulse(_ motion: StrideMotion) -> Animation? {
        motion.timed(0.9)?.repeatForever(autoreverses: true)
    }

    var body: some View {
        FractionShape(fraction: fraction, cornerRadius: cornerRadius)
            .fill(FloodlitColors.track.color)
            .frame(height: height)
            // Only the opacity breathes. An endless animation on the whole block also catches the page's first change of
            // width, and the bars then keep growing and shrinking.
            .animation(Self.pulse(motion)) { $0.opacity(isDimmed && !motion.isReduced ? 0.45 : 1) }
            .onAppear { isDimmed = true }
            .accessibilityHidden(true)
    }
}

/// A rounded bar over the leading part of its frame.
private struct FractionShape: Shape {
    let fraction: CGFloat
    let cornerRadius: CGFloat

    func path(in rect: CGRect) -> Path {
        let bar = CGRect(x: rect.minX, y: rect.minY, width: rect.width * fraction, height: rect.height)
        return Path(roundedRect: bar, cornerRadius: min(cornerRadius, bar.height / 2, bar.width / 2))
    }
}

/// A card that is loading: a title and `lines` of text.
struct SkeletonCard: View {
    var lines = 2

    var body: some View {
        VStack(spacing: FloodlitSpacing.medium) {
            SkeletonBlock(height: 18, fraction: 0.4)
            ForEach(0..<lines, id: \.self) { line in
                SkeletonBlock(height: 14, fraction: line.isMultiple(of: 2) ? 0.9 : 0.65)
            }
        }
        .padding(Spacing.step6)
        .background(FloodlitColors.surface.color, in: RoundedRectangle(cornerRadius: FloodlitRadius.xLarge))
        .accessibilityHidden(true)
    }
}

/// A page that is loading, for inside a `FloodlitPage`: a hero, a row of figures and some cards. VoiceOver reads it
/// once, as `label` ("Loading" when nil). For a page with another shape, combine `SkeletonBlock`s and
/// `SkeletonCard`s.
struct SkeletonScreen: View {
    var label: String?
    var cards = 2
    var heroHeight: CGFloat = 240

    var body: some View {
        VStack(spacing: FloodlitSpacing.large) {
            SkeletonBlock(height: heroHeight, cornerRadius: FloodlitRadius.xxLarge)
            HStack(spacing: FloodlitSpacing.medium) {
                ForEach(0..<3, id: \.self) { _ in
                    SkeletonBlock(height: 56, cornerRadius: FloodlitRadius.large)
                }
            }
            ForEach(0..<cards, id: \.self) { _ in
                SkeletonCard()
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(label ?? FloodlitText.loading)
    }
}

/// Nothing to show yet, and the way to change that: `icon` on an empty track, what is missing, and an optional button.
struct EmptyState: View {
    let title: String
    let message: String
    var icon: StrideGlyph = .brand(.personSimpleRun)
    var actionLabel: String?
    var action: () -> Void = {}

    var body: some View {
        MessageState(title: title, message: message, actionLabel: actionLabel, action: action) {
            TrackGraphic(icon: icon)
        }
    }
}

/// Something went wrong: what, and a button to try again when `onRetry` is set.
struct ErrorState: View {
    let message: String
    /// Nil: "Something went wrong".
    var title: String?
    /// Nil: "Try again".
    var retryLabel: String?
    var onRetry: (() -> Void)?

    var body: some View {
        MessageState(
            title: title ?? FloodlitText.errorTitle, message: message,
            actionLabel: onRetry == nil ? nil : retryLabel ?? FloodlitText.tryAgain, action: onRetry ?? {}
        ) {
            GlyphImage(.system("icloud.slash"), size: 48)
                .foregroundStyle(StrideTone.critical.markColor.color)
        }
    }
}

/// A spinner in the middle, with an optional line under it. For a whole page, a `SkeletonScreen` is calmer.
struct LoadingState: View {
    var label: String?

    var body: some View {
        VStack(spacing: FloodlitSpacing.medium) {
            ProgressView()
                .controlSize(.large)
                .tint(FloodlitColors.action.color)
                .accessibilityHidden(true)
            if let label {
                Text(label)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(FloodlitColors.textMuted.color)
                    .multilineTextAlignment(.center)
            }
        }
        .padding(FloodlitSpacing.xxLarge)
        .frame(maxWidth: .infinity)
        .ownHeight()
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(label ?? FloodlitText.loading)
        .accessibilityAddTraits(.isStaticText)
    }
}

/// A picture, a title, a sentence and an optional button, centred.
private struct MessageState<Picture: View>: View {
    let title: String
    let message: String
    let actionLabel: String?
    let action: () -> Void
    @ViewBuilder let picture: () -> Picture

    var body: some View {
        VStack(spacing: FloodlitSpacing.medium) {
            picture()
            Text(title)
                .font(StrideFont.body(TypeScale.xLarge, weight: .semiBold))
                .foregroundStyle(FloodlitColors.text.color)
                .accessibilityAddTraits(.isHeader)
            Text(message)
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(FloodlitColors.textMuted.color)
            if let actionLabel {
                StrideButton(actionLabel, kind: .tonal, action: action)
            }
        }
        .multilineTextAlignment(.center)
        .padding(.horizontal, FloodlitSpacing.xLarge)
        .padding(.vertical, FloodlitSpacing.xxLarge)
        .frame(maxWidth: .infinity)
        .ownHeight()
    }
}

/// An empty running track around `icon`: three lanes, the inner one lit in the logo's gradient.
private struct TrackGraphic: View {
    let icon: StrideGlyph

    @ScaledMetric(relativeTo: .largeTitle) private var textScale: CGFloat = 1

    /// The track grows with the text and so with the icon in it, but stays narrower than a phone.
    private var scale: CGFloat { min(textScale, 1.5) }

    var body: some View {
        ZStack {
            Capsule(style: .circular)
                .strokeBorder(FloodlitColors.track.color, lineWidth: 3)
            Capsule(style: .circular)
                .strokeBorder(FloodlitColors.track.color, lineWidth: 3)
                .padding(11 * scale)
            Capsule(style: .circular)
                .strokeBorder(
                    LinearGradient(
                        colors: [ChartColors.fitness.color, ChartColors.form.color], startPoint: .topLeading,
                        endPoint: .bottomTrailing),
                    lineWidth: 3
                )
                .padding(22 * scale)
            GlyphImage(icon, size: 28)
                .foregroundStyle(FloodlitColors.text.color)
        }
        .frame(width: 176 * scale, height: 96 * scale)
        .accessibilityHidden(true)
    }
}
