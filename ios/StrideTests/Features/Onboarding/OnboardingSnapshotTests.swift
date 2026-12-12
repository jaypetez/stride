import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// Snapshots of onboarding (IOS-040): every step on iPhone and iPad, light and dark, and the largest accessibility
/// Dynamic Type size, on a pinned clock.
///
/// Baselines live in `__Snapshots__/` next to this file and are recorded on CI only (the `iOS` workflow's
/// `record-snapshots` input), never by hand.
@MainActor
@Suite("Onboarding snapshots", .serialized)
struct OnboardingSnapshotTests {
    private static let displayScale: CGFloat = 2

    /// A model on the pinned day, walked to `step` with a valid profile (or none, for the errors).
    private static func model(
        at step: OnboardingStep, validProfile: Bool = true, parqYes: Bool = false
    ) throws -> OnboardingModel {
        let suiteName = "OnboardingSnapshotTests"
        let defaults = try #require(UserDefaults(suiteName: suiteName))
        defaults.removePersistentDomain(forName: suiteName)
        let instant = try #require(ISO8601DateFormatter().date(from: "2026-12-10T12:00:00Z"))
        let services = OnboardingServices(
            store: OnboardingStore(defaults: defaults), clock: .pinned(at: instant, zone: .gmt)
        ) {}
        let model = OnboardingModel(services: services)
        if validProfile {
            var entry = ProfileEntry()
            entry.name = "Ada"
            entry.birthYear = "1990"
            entry.sex = .female
            entry.maxHr = "190"
            entry.raceDistance = "half"
            entry.raceDate = "2027-03-14"
            model.profile = entry
        }
        for _ in OnboardingStep.allCases where model.step != step {
            if model.step == .parq {
                for index in model.questions.indices {
                    model.answer(index, yes: parqYes && index == 1)
                }
            }
            if model.step == .disclaimer {
                model.disclaimerAccepted = true
            }
            model.next()
        }
        return model
    }

    private static func assertStep(
        _ model: OnboardingModel,
        on config: ViewImageConfig,
        style: UIUserInterfaceStyle,
        size: DynamicTypeSize = .large,
        testName: String = #function
    ) {
        // Each configuration is compared on its own simulator only, as the shell's snapshots are.
        if config.traits.userInterfaceIdiom != UIDevice.current.userInterfaceIdiom {
            return
        }
        let traits = UITraitCollection { traits in
            traits.userInterfaceStyle = style
            traits.preferredContentSizeCategory = UIContentSizeCategory(size)
            traits.displayScale = displayScale
        }
        let view = OnboardingView(model: model) { _ in }
            .environment(\.colorScheme, style == .dark ? .dark : .light)
            .environment(\.dynamicTypeSize, size)
        assertSnapshot(
            of: UIHostingController(rootView: view),
            as: .image(on: config, precision: 0.99, perceptualPrecision: 0.98, traits: traits),
            testName: testName
        )
    }

    @Test("iPhone welcome, light")
    func iPhoneWelcomeLight() throws {
        Self.assertStep(try Self.model(at: .welcome), on: .iPhone13Pro, style: .light)
    }

    @Test("iPhone profile with errors, dark")
    func iPhoneProfileErrorsDark() throws {
        let model = try Self.model(at: .profile, validProfile: false)
        model.next()
        Self.assertStep(model, on: .iPhone13Pro, style: .dark)
    }

    @Test("iPhone PAR-Q with a yes, light")
    func iPhoneParqFlaggedLight() throws {
        let model = try Self.model(at: .finish, parqYes: true)
        // Back from the finish step, so the PAR-Q answers (and the flag) are on screen.
        for _ in OnboardingStep.allCases where model.step != .parq {
            model.back()
        }
        Self.assertStep(model, on: .iPhone13Pro, style: .light)
    }

    @Test("iPhone disclaimer, largest accessibility text size")
    func iPhoneDisclaimerAccessibility5() throws {
        Self.assertStep(
            try Self.model(at: .disclaimer), on: .iPhone13Pro, style: .light, size: .accessibility5)
    }

    @Test("iPhone finish, dark")
    func iPhoneFinishDark() throws {
        Self.assertStep(try Self.model(at: .finish), on: .iPhone13Pro, style: .dark)
    }

    @Test("iPad profile, light")
    func iPadProfileLight() throws {
        Self.assertStep(try Self.model(at: .profile), on: .iPadPro12_9(.landscape), style: .light)
    }

    @Test("iPad PAR-Q, dark")
    func iPadParqDark() throws {
        Self.assertStep(try Self.model(at: .parq), on: .iPadPro12_9(.landscape), style: .dark)
    }

    @Test("iPad welcome, largest accessibility text size")
    func iPadWelcomeAccessibility5() throws {
        Self.assertStep(
            try Self.model(at: .welcome), on: .iPadPro12_9(.landscape), style: .light, size: .accessibility5)
    }

    @Test("iPad finish, light")
    func iPadFinishLight() throws {
        Self.assertStep(try Self.model(at: .finish), on: .iPadPro12_9(.landscape), style: .light)
    }
}
