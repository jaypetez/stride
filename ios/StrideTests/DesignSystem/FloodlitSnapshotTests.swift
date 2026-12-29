import SnapshotTesting
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// Snapshots of every Floodlit component in its states (IOS-110): light, dark and at the largest accessibility text
/// size as wide as an iPhone, light and dark in an iPad's window, and a whole page on both.
///
/// Baselines live in `__Snapshots__/` next to this file and are recorded on CI only (the `iOS` workflow's
/// `record-snapshots` input), never by hand. The iPhone's are compared on the iPhone simulator and the iPad's on the
/// iPad: each draws text a little differently.
@MainActor
@Suite("Floodlit snapshots", .serialized, .appCheckInsStayEmpty)
struct FloodlitSnapshotTests {
    /// Every snapshot renders at 2x, whatever the simulator's own screen scale.
    private static let displayScale: CGFloat = 2
    private static let phoneWidth: CGFloat = 390
    /// An iPad's window in half Split View.
    private static let padWidth: CGFloat = 678

    /// How a picture is taken.
    private struct Look {
        let idiom: UIUserInterfaceIdiom
        let style: UIUserInterfaceStyle
        var text: DynamicTypeSize = .large
    }

    private static func assertPicture(
        _ content: some View, size: CGSize, look: Look, name: String, testName: String
    ) {
        let traits = UITraitCollection { traits in
            traits.userInterfaceIdiom = look.idiom
            traits.userInterfaceStyle = look.style
            traits.preferredContentSizeCategory = UIContentSizeCategory(look.text)
            traits.displayScale = displayScale
        }
        let config = ViewImageConfig(
            safeArea: .zero, size: size, traits: UITraitCollection(userInterfaceIdiom: look.idiom))
        let view = content.environment(\.colorScheme, look.style == .dark ? .dark : .light)
        assertSnapshot(
            of: UIHostingController(rootView: view),
            as: .image(on: config, precision: 0.99, perceptualPrecision: 0.98, traits: traits),
            named: name,
            testName: testName)
    }

    /// The sample on the page's background, as high as it needs to be. Nothing moves: the skeletons stand still.
    private static func assertSample(
        _ sample: FloodlitSample, width: CGFloat, look: Look, testName: String = #function
    ) {
        guard UIDevice.current.userInterfaceIdiom == look.idiom else { return }
        let view = FloodlitSampleView(sample: sample)
            .padding(FloodlitSpacing.screen)
            .background(FloodlitColors.background.color)
            .ignoresSafeArea()
            .environment(\.dynamicTypeSize, look.text)
            .environment(\.reduceMotionOverride, true)
        let fitting = UIHostingController(rootView: view)
            .sizeThatFits(in: CGSize(width: width, height: .greatestFiniteMagnitude))
        assertPicture(
            view, size: CGSize(width: width, height: fitting.height.rounded(.up)), look: look,
            name: "\(sample.rawValue).\(look.style == .dark ? "dark" : "light")", testName: testName)
    }

    @Test("iPhone, light and dark", arguments: FloodlitSample.allCases)
    func iPhone(sample: FloodlitSample) {
        Self.assertSample(sample, width: Self.phoneWidth, look: Look(idiom: .phone, style: .light))
        Self.assertSample(sample, width: Self.phoneWidth, look: Look(idiom: .phone, style: .dark))
    }

    @Test("iPhone, the largest accessibility text size, light and dark", arguments: FloodlitSample.allCases)
    func iPhoneLargestText(sample: FloodlitSample) {
        for style in [UIUserInterfaceStyle.light, .dark] {
            let look = Look(idiom: .phone, style: style, text: .accessibility5)
            Self.assertSample(sample, width: Self.phoneWidth, look: look)
        }
    }

    @Test("iPad, light and dark", arguments: FloodlitSample.allCases)
    func iPad(sample: FloodlitSample) {
        Self.assertSample(sample, width: Self.padWidth, look: Look(idiom: .pad, style: .light))
        Self.assertSample(sample, width: Self.padWidth, look: Look(idiom: .pad, style: .dark))
    }

    /// A page as a screen would build it: the column stops growing on a full-screen iPad.
    @Test("A whole page on this device, light and dark")
    func page() {
        let idiom = UIDevice.current.userInterfaceIdiom
        let size = idiom == .pad ? CGSize(width: 1_024, height: 1_000) : CGSize(width: Self.phoneWidth, height: 844)
        for style in [UIUserInterfaceStyle.light, .dark] {
            let view = FloodlitPage(subtitle: "Thursday 24 December, week 9 of 17") {
                FloodlitSampleView(sample: .hero)
                FloodlitSampleView(sample: .cards)
            }
            .ignoresSafeArea()
            .environment(\.reduceMotionOverride, true)
            Self.assertPicture(
                view, size: size, look: Look(idiom: idiom, style: style),
                name: "\(idiom == .pad ? "iPad" : "iPhone").\(style == .dark ? "dark" : "light")", testName: "page")
        }
    }
}
