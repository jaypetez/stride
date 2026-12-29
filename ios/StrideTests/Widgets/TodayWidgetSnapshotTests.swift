import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit
import WidgetKit

@testable import Stride

/// Snapshots of the Today widget (IOS-092) on the synced demo day: small and medium on the Home Screen, light and
/// dark, rectangular and inline on the Lock Screen, and the rest day, paused and out-of-date states. Each family is
/// drawn at its size on an iPhone 13 Pro, on the widget's background.
///
/// Baselines live in `__Snapshots__/` next to this file and are recorded on CI only (the `iOS` workflow's
/// `record-snapshots` input), never by hand.
@MainActor
@Suite("Today widget snapshots", .serialized, .appCheckInsStayEmpty)
struct TodayWidgetSnapshotTests {
    /// Every snapshot renders at 2x, whatever the simulator's own screen scale.
    private static let displayScale: CGFloat = 2

    /// The demo day's snapshot, computed once.
    private static let demo = Result { try TodayWidgetFixture.demoSnapshot() }

    /// The family's size on an iPhone 13 Pro, in points.
    private static func size(_ family: WidgetFamily) -> CGSize {
        switch family {
        case .systemMedium: CGSize(width: 338, height: 158)
        case .accessoryRectangular: CGSize(width: 158, height: 72)
        case .accessoryInline: CGSize(width: 234, height: 26)
        default: CGSize(width: 158, height: 158)
        }
    }

    private static func assertWidget(
        _ snapshot: TodaySnapshot?, family: WidgetFamily, style: UIUserInterfaceStyle = .light,
        isCurrent: Bool = true, testName: String = #function
    ) {
        // The snapshots are compared on the iPhone simulator only: text renders slightly differently on the iPad.
        if UIDevice.current.userInterfaceIdiom != .phone {
            return
        }
        let size = size(family)
        let lockScreen = family == .accessoryRectangular || family == .accessoryInline
        let view = TodayWidgetView(snapshot: snapshot, family: family, isCurrent: isCurrent)
            .padding(lockScreen ? 0 : Spacing.step5)
            .frame(width: size.width, height: size.height)
            .background(lockScreen ? Color.black : BrandColors.surface.color)
            .foregroundStyle(lockScreen ? Color.white : BrandColors.text.color)
            .environment(\.colorScheme, lockScreen || style == .dark ? .dark : .light)
        let traits = UITraitCollection { traits in
            traits.userInterfaceStyle = lockScreen ? .dark : style
            traits.displayScale = displayScale
        }
        assertSnapshot(
            of: view,
            as: .image(
                precision: 0.99, perceptualPrecision: 0.98, layout: .fixed(width: size.width, height: size.height),
                traits: traits),
            testName: testName
        )
    }

    @Test("Small, light")
    func smallLight() throws {
        Self.assertWidget(try Self.demo.get(), family: .systemSmall)
    }

    @Test("Small, dark")
    func smallDark() throws {
        Self.assertWidget(try Self.demo.get(), family: .systemSmall, style: .dark)
    }

    @Test("Medium, light")
    func mediumLight() throws {
        Self.assertWidget(try Self.demo.get(), family: .systemMedium)
    }

    @Test("Medium, dark")
    func mediumDark() throws {
        Self.assertWidget(try Self.demo.get(), family: .systemMedium, style: .dark)
    }

    @Test("Lock Screen, rectangular")
    func rectangular() throws {
        Self.assertWidget(try Self.demo.get(), family: .accessoryRectangular)
    }

    @Test("Lock Screen, inline")
    func inline() throws {
        Self.assertWidget(try Self.demo.get(), family: .accessoryInline)
    }

    @Test("A rest day, small")
    func restSmall() throws {
        Self.assertWidget(try TodayWidgetFixture.snapshot(kind: .rest), family: .systemSmall)
    }

    @Test("Coaching paused, medium")
    func haltedMedium() throws {
        let note = "Chest pain is a red flag: stop training and see a doctor before you run again."
        Self.assertWidget(try TodayWidgetFixture.snapshot(kind: .halted, note: note), family: .systemMedium)
    }

    @Test("Yesterday's snapshot, small")
    func staleSmall() throws {
        Self.assertWidget(try Self.demo.get(), family: .systemSmall, isCurrent: false)
    }
}
