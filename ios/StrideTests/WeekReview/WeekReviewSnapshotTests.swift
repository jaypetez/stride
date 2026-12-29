import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// Snapshots of the pages opened from Progress (IOS-133) for the synced demo season: the week review, its picture and
/// share sheet, running load and long-run durability, on iPhone and iPad, light and dark, at the largest text size,
/// stopped, empty and with something picked.
///
/// Baselines live in `__Snapshots__/` next to this file and are recorded on CI only (the `iOS` workflow's
/// `record-snapshots` input), never by hand.
@MainActor
@Suite("Week review snapshots", .serialized, .appCheckInsStayEmpty)
struct WeekReviewSnapshotTests {
    private static let displayScale: CGFloat = 2

    private static func config(_ idiom: UIUserInterfaceIdiom, _ width: CGFloat, _ height: CGFloat) -> ViewImageConfig {
        ViewImageConfig(
            safeArea: .zero, size: CGSize(width: width, height: height),
            traits: UITraitCollection(userInterfaceIdiom: idiom))
    }

    private static let phone = config(.phone, 390, 2_000)
    private static let phoneTall = config(.phone, 390, 7_000)
    private static let pad = config(.pad, 1_024, 2_000)

    private static func assertView(
        _ view: some View, on config: ViewImageConfig, style: UIUserInterfaceStyle, size: DynamicTypeSize = .large,
        testName: String = #function
    ) {
        // Each configuration is compared on its own simulator only: text renders slightly differently on the other.
        if config.traits.userInterfaceIdiom != UIDevice.current.userInterfaceIdiom {
            return
        }
        let traits = UITraitCollection { traits in
            traits.userInterfaceStyle = style
            traits.preferredContentSizeCategory = UIContentSizeCategory(size)
            traits.displayScale = displayScale
        }
        let root =
            view
            .environment(\.colorScheme, style == .dark ? .dark : .light)
            .environment(\.dynamicTypeSize, size)
            .environment(\.horizontalSizeClass, config.traits.userInterfaceIdiom == .pad ? .regular : .compact)
            .environment(\.reduceMotionOverride, true)
        assertSnapshot(
            of: UIHostingController(rootView: root),
            as: .image(on: config, precision: 0.99, perceptualPrecision: 0.98, traits: traits),
            testName: testName
        )
    }

    private static func week(
        _ monday: String? = ReviewFixture.lastWeek, checkIn: CheckInSymptom? = nil, imperial: Bool = false
    ) throws -> some View {
        let loader = try ReviewFixture.week(monday, imperial: imperial, checkIn: checkIn)
        return NavigationStack { WeekReviewScreen(loader: loader) }
    }

    @Test("A finished week, iPhone, light")
    func weekIPhoneLight() throws {
        Self.assertView(try Self.week(), on: Self.phone, style: .light)
    }

    @Test("A finished week, iPhone, dark")
    func weekIPhoneDark() throws {
        Self.assertView(try Self.week(), on: Self.phone, style: .dark)
    }

    @Test("A finished week, iPhone, largest accessibility text size, miles")
    func weekIPhoneAccessibility5() throws {
        Self.assertView(
            try Self.week(imperial: true), on: Self.phoneTall, style: .light, size: .accessibility5)
    }

    @Test("A finished week, iPad, dark")
    func weekIPadDark() throws {
        Self.assertView(try Self.week(), on: Self.pad, style: .dark)
    }

    @Test("The week in progress while a check-in stops training, iPhone, light")
    func weekIPhoneStopped() throws {
        Self.assertView(try Self.week(nil, checkIn: .cardiac), on: Self.phone, style: .light)
    }

    @Test("A week of an empty database, iPhone, dark")
    func weekIPhoneEmpty() {
        let loader = ReviewFixture.loaded(FitnessFixture.source(nil), WeekPage.of(nil))
        Self.assertView(
            NavigationStack { WeekReviewScreen(loader: loader) }, on: .iPhone13Pro, style: .dark)
    }

    @Test("The share sheet, iPhone, light")
    func shareSheetIPhoneLight() throws {
        let share = try #require(try ReviewFixture.week().page?.page.share)
        Self.assertView(WeekShareSheet(week: SharedWeek(share)), on: .iPhone13Pro, style: .light)
    }

    @Test("The share sheet, iPhone, largest accessibility text size: the picture stays the same")
    func shareSheetIPhoneAccessibility5() throws {
        let share = try #require(try ReviewFixture.week().page?.page.share)
        Self.assertView(
            WeekShareSheet(week: SharedWeek(share)), on: Self.phone, style: .dark, size: .accessibility5)
    }

    private static func load(range: MetricRange = .threeMonths, picked: Int? = nil) throws -> some View {
        let loader = try ReviewFixture.load()
        return NavigationStack {
            RunningLoadScreen(loader: loader, range: range, scrubber: ChartScrubber(index: picked))
        }
    }

    @Test("Running load, iPhone, light")
    func loadIPhoneLight() throws {
        Self.assertView(try Self.load(), on: Self.phone, style: .light)
    }

    @Test("Running load with a week picked, iPhone, dark")
    func loadIPhonePickedDark() throws {
        Self.assertView(try Self.load(picked: 3), on: Self.phone, style: .dark)
    }

    @Test("Running load, iPhone, largest accessibility text size")
    func loadIPhoneAccessibility5() throws {
        Self.assertView(
            try Self.load(range: .fourWeeks), on: Self.phoneTall, style: .light, size: .accessibility5)
    }

    @Test("Running load, iPad, light")
    func loadIPadLight() throws {
        Self.assertView(try Self.load(), on: Self.pad, style: .light)
    }

    @Test("Running load of an empty database, iPhone")
    func loadIPhoneEmpty() {
        let loader = ReviewFixture.loaded(FitnessFixture.source(nil)) { try RunningLoadPages($0) }
        Self.assertView(
            NavigationStack { RunningLoadScreen(loader: loader) }, on: .iPhone13Pro, style: .light)
    }

    private static func durability(picked: Int? = nil) throws -> some View {
        let loader = try ReviewFixture.durability()
        return NavigationStack { DurabilityScreen(loader: loader, scrubber: ChartScrubber(index: picked)) }
    }

    @Test("Long-run durability, iPhone, light")
    func durabilityIPhoneLight() throws {
        Self.assertView(try Self.durability(), on: Self.phone, style: .light)
    }

    @Test("Long-run durability with a run picked, iPhone, dark")
    func durabilityIPhonePickedDark() throws {
        Self.assertView(try Self.durability(picked: 0), on: Self.phone, style: .dark)
    }

    @Test("Long-run durability, iPhone, largest accessibility text size")
    func durabilityIPhoneAccessibility5() throws {
        Self.assertView(try Self.durability(), on: Self.phoneTall, style: .dark, size: .accessibility5)
    }

    @Test("Long-run durability, iPad, dark")
    func durabilityIPadDark() throws {
        Self.assertView(try Self.durability(), on: Self.pad, style: .dark)
    }

    @Test("Long-run durability of an empty database, iPhone")
    func durabilityIPhoneEmpty() {
        let loader = ReviewFixture.loaded(FitnessFixture.source(nil)) { try $0.durability() }
        Self.assertView(NavigationStack { DurabilityScreen(loader: loader) }, on: .iPhone13Pro, style: .light)
    }
}
