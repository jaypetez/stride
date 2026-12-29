import SnapshotTesting
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// Snapshots of the app shell (IOS-023): the tab bar on compact width (iPhone, and an iPad
/// window narrowed to a third of the screen) and the sidebar on regular width (iPad), light and
/// dark, and at the largest accessibility Dynamic Type size. The compact and regular snapshots
/// stand in for resizing a window: the shell follows the size class.
///
/// Baselines live in `__Snapshots__/` next to this file and are recorded on CI only (the `iOS`
/// workflow's `record-snapshots` input), never by hand.
@MainActor
@Suite("Navigation shell snapshots", .serialized, .appCheckInsStayEmpty)
struct NavigationShellSnapshotTests {
    /// Every snapshot renders at 2x, whatever the simulator's own screen scale.
    private static let displayScale: CGFloat = 2

    private static func assertShell(
        on config: ViewImageConfig,
        sizeClass: UserInterfaceSizeClass,
        style: UIUserInterfaceStyle,
        size: DynamicTypeSize = .large,
        selected: TopLevelDestination = .today,
        testName: String = #function
    ) {
        // Each configuration is compared on its own simulator only: the shell's text (most of
        // all at the accessibility sizes) renders slightly differently on the other host, and a
        // baseline is recorded once.
        if config.traits.userInterfaceIdiom != UIDevice.current.userInterfaceIdiom {
            return
        }
        let traits = UITraitCollection { traits in
            traits.userInterfaceStyle = style
            traits.preferredContentSizeCategory = UIContentSizeCategory(size)
            traits.displayScale = displayScale
            traits.horizontalSizeClass = UIUserInterfaceSizeClass(sizeClass)
        }
        let navigation = AppNavigation(state: NavigationState(selected: selected))
        let view = NavigationShell(navigation: navigation)
            .environment(\.horizontalSizeClass, sizeClass)
            .environment(\.colorScheme, style == .dark ? .dark : .light)
            .environment(\.dynamicTypeSize, size)
            // The Plan screen's form shows dates from the clock: pin it.
            .environment(\.planContext, .preview)
        assertSnapshot(
            of: UIHostingController(rootView: view),
            as: .image(on: config, precision: 0.99, perceptualPrecision: 0.98, traits: traits),
            testName: testName
        )
    }

    @Test("iPhone tabs, light")
    func iPhoneLight() {
        Self.assertShell(on: .iPhone13Pro, sizeClass: .compact, style: .light)
    }

    @Test("iPhone tabs, dark")
    func iPhoneDark() {
        Self.assertShell(on: .iPhone13Pro, sizeClass: .compact, style: .dark)
    }

    @Test("iPhone tabs, largest accessibility text size")
    func iPhoneAccessibility5() {
        Self.assertShell(on: .iPhone13Pro, sizeClass: .compact, style: .light, size: .accessibility5)
    }

    @Test("iPad sidebar, light")
    func iPadLight() {
        Self.assertShell(on: .iPadPro12_9(.landscape), sizeClass: .regular, style: .light)
    }

    @Test("iPad sidebar, dark, Plan selected")
    func iPadDark() {
        Self.assertShell(on: .iPadPro12_9(.landscape), sizeClass: .regular, style: .dark, selected: .plan)
    }

    @Test("iPad sidebar, largest accessibility text size")
    func iPadAccessibility5() {
        Self.assertShell(on: .iPadPro12_9(.landscape), sizeClass: .regular, style: .light, size: .accessibility5)
    }

    @Test("iPad window at a third of the screen falls back to tabs")
    func iPadCompactWindow() {
        Self.assertShell(on: .iPadPro12_9(.landscape(splitView: .oneThird)), sizeClass: .compact, style: .light)
    }
}
