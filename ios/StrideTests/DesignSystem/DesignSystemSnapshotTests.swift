import SnapshotTesting
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// Snapshots of the design-system showcase on iPhone and iPad, light and dark,
/// at the largest accessibility Dynamic Type size (IOS-022), and with Bold Text
/// or Increase Contrast on (IOS-061).
///
/// Baselines live in `__Snapshots__/` next to this file. They are recorded on
/// CI only (the `iOS` workflow's `record-snapshots` input), never by hand: the
/// scale is pinned so the iPhone and the iPad simulator runs render the same
/// pixels for the same device configuration.
@MainActor
@Suite("Design system snapshots", .serialized, .appCheckInsStayEmpty)
struct DesignSystemSnapshotTests {
    /// Every snapshot renders at 2x, whatever the simulator's own screen scale.
    private static let displayScale: CGFloat = 2

    private static func assertShowcase(
        on config: ViewImageConfig,
        style: UIUserInterfaceStyle,
        size: DynamicTypeSize = .large,
        boldText: Bool = false,
        increaseContrast: Bool = false,
        testName: String = #function
    ) {
        // An iPhone configuration rendered in an iPad-hosted test run places text a little
        // differently, so iPhone snapshots are compared on the iPhone simulator only. iPad
        // configurations render the same on both hosts and are compared on both.
        if config.traits.userInterfaceIdiom == .phone && UIDevice.current.userInterfaceIdiom != .phone {
            return
        }
        let traits = UITraitCollection { traits in
            traits.userInterfaceStyle = style
            traits.preferredContentSizeCategory = UIContentSizeCategory(size)
            traits.displayScale = displayScale
            // The asset catalog's High Contrast variants follow this trait.
            traits.accessibilityContrast = increaseContrast ? .high : .normal
        }
        // The host simulator's own window safe area differs between iPhone and iPad; ignoring it
        // makes the image depend only on the device configuration.
        let view = DesignSystemShowcase()
            .ignoresSafeArea()
            .environment(\.colorScheme, style == .dark ? .dark : .light)
            .environment(\.dynamicTypeSize, size)
            .environment(\.legibilityWeight, boldText ? .bold : .regular)
            .environment(\._colorSchemeContrast, increaseContrast ? .increased : .standard)
        assertSnapshot(
            of: UIHostingController(rootView: view),
            as: .image(on: config, precision: 0.99, perceptualPrecision: 0.98, traits: traits),
            testName: testName
        )
    }

    @Test("iPhone, light")
    func iPhoneLight() {
        Self.assertShowcase(on: .iPhone13Pro, style: .light)
    }

    @Test("iPhone, dark")
    func iPhoneDark() {
        Self.assertShowcase(on: .iPhone13Pro, style: .dark)
    }

    @Test("iPad, light")
    func iPadLight() {
        Self.assertShowcase(on: .iPadPro12_9(.portrait), style: .light)
    }

    @Test("iPad, dark")
    func iPadDark() {
        Self.assertShowcase(on: .iPadPro12_9(.portrait), style: .dark)
    }

    @Test("iPhone, light, largest accessibility text size")
    func iPhoneLightAccessibility5() {
        Self.assertShowcase(on: .iPhone13Pro, style: .light, size: .accessibility5)
    }

    @Test("iPhone, dark, largest accessibility text size")
    func iPhoneDarkAccessibility5() {
        Self.assertShowcase(on: .iPhone13Pro, style: .dark, size: .accessibility5)
    }

    @Test("iPhone, light, Bold Text")
    func iPhoneLightBoldText() {
        Self.assertShowcase(on: .iPhone13Pro, style: .light, boldText: true)
    }

    @Test("iPad, dark, Bold Text")
    func iPadDarkBoldText() {
        Self.assertShowcase(on: .iPadPro12_9(.portrait), style: .dark, boldText: true)
    }

    @Test("iPhone, light, Increase Contrast")
    func iPhoneLightIncreaseContrast() {
        Self.assertShowcase(on: .iPhone13Pro, style: .light, increaseContrast: true)
    }

    @Test("iPhone, dark, Increase Contrast")
    func iPhoneDarkIncreaseContrast() {
        Self.assertShowcase(on: .iPhone13Pro, style: .dark, increaseContrast: true)
    }
}
