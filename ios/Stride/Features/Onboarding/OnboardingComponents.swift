import StrideEngine
import SwiftUI

/// Accessibility identifiers shared with the UI tests and Maestro: Android's test tags
/// (`docs/design/revamp/TESTTAGS.md`).
enum OnboardingID {
    static let next = "onboarding.next"
    static let accept = "onboarding.accept"
    static let addHeartRates = "onboarding.heartRates"
    static let connect = "onboarding.connect"
    static let retry = "onboarding.retry"
    static let progress = "onboarding.import"
    static let plan = "onboarding.plan"
    static let today = "onboarding.today"
    static let demo = "onboarding.demo"
    static let failure = "onboarding.failure"

    static func step(_ step: OnboardingStep) -> String { "onboarding.step.\(step.rawValue)" }
    static func parq(_ index: Int, yes: Bool) -> String { "onboarding.parq.\(yes ? "yes" : "no").\(index)" }

    static func source(_ source: OnboardingSource) -> String {
        switch source {
        case .garmin: "onboarding.source.garmin"
        case .appleHealth: "onboarding.source.apple_health"
        case .files: "onboarding.source.files"
        case .demo: "onboarding.source.demo"
        case .later: "onboarding.source.none"
        }
    }
}

/// A step's title and what it is for; the title is a VoiceOver header.
struct OnboardingTitle: View {
    let title: String
    var subtitle: String?

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
            Text(title)
                .font(StrideFont.body(TypeScale.xLarge, weight: .semiBold))
                .foregroundStyle(FloodlitColors.text.color)
                .accessibilityAddTraits(.isHeader)
            if let subtitle {
                OnboardingWords(text: subtitle, isMuted: true)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .ownHeight()
    }
}

/// Body text on the page.
struct OnboardingWords: View {
    let text: String
    var isMuted = false

    var body: some View {
        Text(text)
            .font(StrideFont.body(TypeScale.medium))
            .foregroundStyle((isMuted ? FloodlitColors.textMuted : FloodlitColors.text).color)
    }
}

/// How far along the first start is, as leaning blocks. The navigation bar says the same in words, so VoiceOver skips
/// it.
struct OnboardingLane: View {
    let step: OnboardingStep

    var body: some View {
        HStack(spacing: FloodlitSpacing.xSmall) {
            ForEach(OnboardingStep.allCases.dropFirst(), id: \.self) { other in
                LeanShape()
                    .fill((other.number > step.number ? FloodlitColors.track : FloodlitColors.achievement).color)
                    .frame(height: 8)
            }
        }
        .accessibilityHidden(true)
    }
}

/// One source to pick: what it brings and, just as plainly, what it doesn't. A picked one has a border and a check
/// mark, and is announced as selected.
struct OnboardingSourceCard: View {
    let source: OnboardingSource
    let isSelected: Bool
    let onPick: () -> Void

    var body: some View {
        Button(action: onPick) {
            HStack(alignment: .top, spacing: FloodlitSpacing.medium) {
                SideBySide(spacing: FloodlitSpacing.large) {
                    IconTile(icon: icon)
                    words
                }
                GlyphImage(.system(isSelected ? "checkmark.circle.fill" : "circle"))
                    .foregroundStyle((isSelected ? FloodlitColors.action : FloodlitColors.outline).color)
            }
            .padding(FloodlitSpacing.large)
            .frame(maxWidth: .infinity, alignment: .leading)
            .ownHeight()
            .background(FloodlitColors.surface.color, in: RoundedRectangle(cornerRadius: FloodlitRadius.xLarge))
            .overlay {
                RoundedRectangle(cornerRadius: FloodlitRadius.xLarge)
                    .strokeBorder(FloodlitColors.action.color, lineWidth: 2)
                    .opacity(isSelected ? 1 : 0)
            }
        }
        .buttonStyle(.floodlitPress)
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
        .accessibilityIdentifier(OnboardingID.source(source))
    }

    private var words: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.xSmall) {
            Text(OnboardingText.title(source))
                .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
            Text(OnboardingText.gives(source))
                .font(StrideFont.body(TypeScale.small))
            Text(OnboardingText.lacks(source))
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(FloodlitColors.textMuted.color)
        }
        .foregroundStyle(FloodlitColors.text.color)
        .multilineTextAlignment(.leading)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var icon: StrideGlyph {
        switch source {
        case .garmin: .brand(.watch)
        case .appleHealth: .brand(.heartbeat)
        case .files: .system("doc")
        case .demo: .system("flask")
        case .later: .brand(.hourglassMedium)
        }
    }
}

/// Any yes: see a professional first. Shown under the questions and again on the last step.
struct OnboardingGuidance: View {
    let screening: ReadinessScreening

    var body: some View {
        if !screening.cleared {
            NoticeCard(
                title: OnboardingText.flagTitle, text: OnboardingText.guidance,
                icon: .system("exclamationmark.triangle"), tone: .critical)
            Text(OnboardingText.flagged(screening.healthFlags.joined(separator: ", ")))
                .font(StrideFont.body(TypeScale.medium))
                .foregroundStyle(StrideTone.critical.textColor.color)
        }
    }
}

/// "Continue", in the page and not pinned under it: at the largest text sizes a pinned bar has no room to grow.
struct OnboardingNext: View {
    let step: OnboardingStep
    let model: OnboardingModel

    var body: some View {
        StrideButton(OnboardingText.next) { model.next(from: step) }
            .disabled(!model.canContinue(step))
            .accessibilityIdentifier(OnboardingID.next)
    }
}
