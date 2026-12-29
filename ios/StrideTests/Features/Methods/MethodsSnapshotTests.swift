import SnapshotTesting
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// Snapshots of the methods page (IOS-048): the screen from the top on iPhone and iPad, light and dark, and at the
/// largest accessibility Dynamic Type size, plus the "Training paces" section (its worked-example table) whole. The
/// page is the bundled `docs/science/daniels.md`.
///
/// Baselines live in `__Snapshots__/` next to this file and are recorded on CI only (the `iOS` workflow's
/// `record-snapshots` input), never by hand.
@MainActor
@Suite("Methods snapshots", .serialized, .appCheckInsStayEmpty)
struct MethodsSnapshotTests {
    /// Every snapshot renders at 2x, whatever the simulator's own screen scale.
    private static let displayScale: CGFloat = 2

    private enum Device {
        case iPhone
        case iPad

        var config: ViewImageConfig {
            switch self {
            case .iPhone: .iPhone13Pro
            case .iPad: .iPadPro12_9(.portrait)
            }
        }

        var idiom: UIUserInterfaceIdiom {
            switch self {
            case .iPhone: .phone
            case .iPad: .pad
            }
        }

        var sizeClass: UserInterfaceSizeClass {
            switch self {
            case .iPhone: .compact
            case .iPad: .regular
            }
        }
    }

    private static func traits(
        _ device: Device, style: UIUserInterfaceStyle, size: DynamicTypeSize
    ) -> UITraitCollection {
        UITraitCollection { traits in
            traits.userInterfaceStyle = style
            traits.preferredContentSizeCategory = UIContentSizeCategory(size)
            traits.displayScale = displayScale
            traits.horizontalSizeClass = UIUserInterfaceSizeClass(device.sizeClass)
        }
    }

    /// Each configuration is compared on its own simulator only: text renders slightly differently on the other.
    private static func runsHere(_ device: Device) -> Bool {
        device.idiom == UIDevice.current.userInterfaceIdiom
    }

    private static func styled(
        _ view: some View, _ device: Device, style: UIUserInterfaceStyle, size: DynamicTypeSize
    ) -> some View {
        view
            .environment(\.horizontalSizeClass, device.sizeClass)
            .environment(\.colorScheme, style == .dark ? .dark : .light)
            .environment(\.dynamicTypeSize, size)
    }

    private static func document() throws -> MethodsDocument {
        try #require(MethodsPage.bundled())
    }

    /// The whole screen as the device shows it, from the top of the page.
    private static func assertScreen(
        on device: Device, style: UIUserInterfaceStyle, size: DynamicTypeSize = .large,
        testName: String = #function
    ) throws {
        guard runsHere(device) else { return }
        let page = try document()
        let view = styled(
            NavigationStack { MethodsScreenContent(document: page, anchor: nil) }, device, style: style, size: size)
        assertSnapshot(
            of: UIHostingController(rootView: view),
            as: .image(
                on: device.config, precision: 0.99, perceptualPrecision: 0.98,
                traits: traits(device, style: style, size: size)),
            testName: testName)
    }

    /// The blocks of one section, from its anchor to the next, at the device's width.
    private static func assertSection(
        _ anchor: MethodsAnchor, on device: Device, style: UIUserInterfaceStyle, testName: String = #function
    ) throws {
        guard runsHere(device) else { return }
        let page = try document()
        let start = try #require(page.anchors[anchor.id])
        let end = page.anchors.values.filter { $0 > start }.min() ?? page.blocks.count
        let section = VStack(alignment: .leading, spacing: Spacing.step4) {
            ForEach(start..<end, id: \.self) { index in
                MethodsBlockView(block: page.blocks[index])
            }
        }
        .padding(Spacing.step5)
        .frame(width: device.config.size?.width ?? 0)
        .background(BrandColors.background.color)
        assertSnapshot(
            of: styled(section, device, style: style, size: .large),
            as: .image(
                precision: 0.99, perceptualPrecision: 0.98, layout: .sizeThatFits,
                traits: traits(device, style: style, size: .large)),
            testName: testName)
    }

    // MARK: - Screen

    @Test("Methods, iPhone, light")
    func screenIPhoneLight() throws {
        try Self.assertScreen(on: .iPhone, style: .light)
    }

    @Test("Methods, iPhone, dark")
    func screenIPhoneDark() throws {
        try Self.assertScreen(on: .iPhone, style: .dark)
    }

    @Test("Methods, iPhone, largest accessibility text size")
    func screenIPhoneAccessibility5() throws {
        try Self.assertScreen(on: .iPhone, style: .light, size: .accessibility5)
    }

    @Test("Methods, iPad, light")
    func screenIPadLight() throws {
        try Self.assertScreen(on: .iPad, style: .light)
    }

    @Test("Methods, iPad, dark")
    func screenIPadDark() throws {
        try Self.assertScreen(on: .iPad, style: .dark)
    }

    @Test("Methods, iPad, largest accessibility text size")
    func screenIPadAccessibility5() throws {
        try Self.assertScreen(on: .iPad, style: .light, size: .accessibility5)
    }

    // MARK: - Sections

    @Test("Training paces section, iPhone, light")
    func pacesIPhoneLight() throws {
        try Self.assertSection(.paces, on: .iPhone, style: .light)
    }

    @Test("Training paces section, iPhone, dark")
    func pacesIPhoneDark() throws {
        try Self.assertSection(.paces, on: .iPhone, style: .dark)
    }

    @Test("Training paces section, iPad, light")
    func pacesIPadLight() throws {
        try Self.assertSection(.paces, on: .iPad, style: .light)
    }
}
