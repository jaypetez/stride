import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// Snapshots of the coach (IOS-051): the setup card, the coach with its facts and an answer, and the consent screen,
/// on iPhone and iPad, light and dark, and at the largest accessibility Dynamic Type size.
///
/// Baselines live in `__Snapshots__/` next to this file and are recorded on CI only (the `iOS` workflow's
/// `record-snapshots` input), never by hand.
@MainActor
@Suite("Coach snapshots", .serialized, .appCheckInsStayEmpty)
struct CoachSnapshotTests {
    private static let displayScale: CGFloat = 2

    private enum Screen {
        case setup
        case answered
        case consent
        case stopped
    }

    private static func makeModel(_ screen: Screen) throws -> CoachModel {
        let facts = try CoachFixtures.trendFacts()
        let bed = CoachTestbed(facts: [.trend: facts])
        let model = bed.model
        model.loading = false
        model.facts = facts
        switch screen {
        case .setup:
            model.caveatAccepted = true
        case .stopped:
            model.isEnabled = true
            model.hasConsent = true
            model.facts = nil
            model.safetyStop = CoachSafetyStop(messages: [PlanAdaptText.holdUnreadable], unreadable: true)
        case .answered, .consent:
            model.isEnabled = true
            model.hasConsent = true
            model.answer = try StrideEngine.shared.checkReplyNumbers(
                "Your fitness is 40.0 and your form is -12.5, so you are absorbing training. "
                    + "Keep most runs easy this week. You will run 3:05 for 10K.",
                factsJson: facts.json)
        }
        return model
    }

    private static func assertCoach(
        _ screen: Screen,
        on config: ViewImageConfig,
        style: UIUserInterfaceStyle,
        size: DynamicTypeSize = .large,
        testName: String = #function
    ) throws {
        // Each configuration is compared on its own simulator only, as the shell's snapshots.
        if config.traits.userInterfaceIdiom != UIDevice.current.userInterfaceIdiom {
            return
        }
        let traits = UITraitCollection { traits in
            traits.userInterfaceStyle = style
            traits.preferredContentSizeCategory = UIContentSizeCategory(size)
            traits.displayScale = displayScale
        }
        let model = try makeModel(screen)
        let content: AnyView
        if screen == .consent {
            content = AnyView(
                CoachConsentView(lines: model.facts?.lines ?? [], onAllow: {}, onDecline: {}))
        } else {
            content = AnyView(NavigationStack { CoachPreview(model: model) })
        }
        let scheme: ColorScheme = style == .dark ? .dark : .light
        let view = content.environment(\.colorScheme, scheme).environment(\.dynamicTypeSize, size)
        assertSnapshot(
            of: UIHostingController(rootView: view),
            as: .image(on: config, precision: 0.99, perceptualPrecision: 0.98, traits: traits),
            testName: testName
        )
    }

    @Test("Setup, iPhone light")
    func setupIPhoneLight() throws {
        try Self.assertCoach(.setup, on: .iPhone13Pro, style: .light)
    }

    @Test("Setup, iPad dark")
    func setupIPadDark() throws {
        try Self.assertCoach(.setup, on: .iPadPro12_9(.portrait), style: .dark)
    }

    @Test("Answer, iPhone light")
    func answeredIPhoneLight() throws {
        try Self.assertCoach(.answered, on: .iPhone13Pro, style: .light)
    }

    @Test("Answer, iPhone dark")
    func answeredIPhoneDark() throws {
        try Self.assertCoach(.answered, on: .iPhone13Pro, style: .dark)
    }

    @Test("Answer, iPhone, largest accessibility text size")
    func answeredIPhoneAccessibility5() throws {
        try Self.assertCoach(.answered, on: .iPhone13Pro, style: .light, size: .accessibility5)
    }

    @Test("Answer, iPad light")
    func answeredIPadLight() throws {
        try Self.assertCoach(.answered, on: .iPadPro12_9(.portrait), style: .light)
    }

    @Test("Answer, iPad dark")
    func answeredIPadDark() throws {
        try Self.assertCoach(.answered, on: .iPadPro12_9(.portrait), style: .dark)
    }

    @Test("Answer, iPad, largest accessibility text size")
    func answeredIPadAccessibility5() throws {
        try Self.assertCoach(.answered, on: .iPadPro12_9(.portrait), style: .light, size: .accessibility5)
    }

    @Test("Training stopped by a check-in, iPhone light")
    func stoppedIPhoneLight() throws {
        try Self.assertCoach(.stopped, on: .iPhone13Pro, style: .light)
    }

    @Test("Consent, iPhone light")
    func consentIPhoneLight() throws {
        try Self.assertCoach(.consent, on: .iPhone13Pro, style: .light)
    }

    @Test("Consent, iPhone dark")
    func consentIPhoneDark() throws {
        try Self.assertCoach(.consent, on: .iPhone13Pro, style: .dark)
    }

    @Test("Consent, iPhone, largest accessibility text size")
    func consentIPhoneAccessibility5() throws {
        try Self.assertCoach(.consent, on: .iPhone13Pro, style: .light, size: .accessibility5)
    }

    @Test("Consent, iPad light")
    func consentIPadLight() throws {
        try Self.assertCoach(.consent, on: .iPadPro12_9(.portrait), style: .light)
    }

    @Test("Consent, iPad dark")
    func consentIPadDark() throws {
        try Self.assertCoach(.consent, on: .iPadPro12_9(.portrait), style: .dark)
    }
}

/// The coach screen's content for a model already in the state to show (``CoachScreen`` loads on appear).
private struct CoachPreview: View {
    let model: CoachModel

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Spacing.step5) {
                if model.isEnabled {
                    CoachContent(model: model)
                } else {
                    CoachSetupCard(model: model)
                }
            }
            .padding(Spacing.step5)
        }
        .background(BrandColors.background.color.ignoresSafeArea())
        .navigationTitle("Coach")
        .navigationBarTitleDisplayMode(.inline)
    }
}
