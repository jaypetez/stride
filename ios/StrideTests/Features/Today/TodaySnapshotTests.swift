import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// Snapshots of Today (IOS-041) for the demo season: the screen on iPhone and iPad, light and dark and at the largest
/// accessibility Dynamic Type size, every card at full height, and the deferred-plan, empty and error states
/// (Android's `TodayScreenshotTest`).
///
/// Baselines live in `__Snapshots__/` next to this file and are recorded on CI only (the `iOS` workflow's
/// `record-snapshots` input), never by hand.
@MainActor
@Suite("Today snapshots", .serialized)
struct TodaySnapshotTests {
    /// Every snapshot renders at 2x, whatever the simulator's own screen scale.
    private static let displayScale: CGFloat = 2
    private static let phoneWidth: CGFloat = 390
    private static let padWidth: CGFloat = 820

    /// The demo season's report, computed once.
    private static let demo = Result { try TodayFixture.demoReport() }

    /// The sync card as a fresh install shows it (no relative time, so the image is stable).
    private static let sync = TodaySyncCard(progress: .idle, lastSync: nil)

    private static func traits(_ style: UIUserInterfaceStyle, _ size: DynamicTypeSize) -> UITraitCollection {
        UITraitCollection { traits in
            traits.userInterfaceStyle = style
            traits.preferredContentSizeCategory = UIContentSizeCategory(size)
            traits.displayScale = displayScale
        }
    }

    /// The screen in its navigation bar on a device, compared on that device's simulator only.
    private static func assertScreen(
        on config: ViewImageConfig, style: UIUserInterfaceStyle, size: DynamicTypeSize = .large,
        testName: String = #function
    ) throws {
        if config.traits.userInterfaceIdiom != UIDevice.current.userInterfaceIdiom {
            return
        }
        let report = try demo.get()
        let view = NavigationStack { TodayScreen(state: .loaded(report), sync: sync) }
            .environment(\.colorScheme, style == .dark ? .dark : .light)
            .environment(\.dynamicTypeSize, size)
        assertSnapshot(
            of: UIHostingController(rootView: view),
            as: .image(on: config, precision: 0.99, perceptualPrecision: 0.98, traits: traits(style, size)),
            testName: testName
        )
    }

    /// The whole content at a device's width and its full height, compared on that idiom's simulator only.
    private static func assertContent(
        _ state: TodayState, idiom: UIUserInterfaceIdiom, style: UIUserInterfaceStyle,
        size: DynamicTypeSize = .large, testName: String = #function
    ) {
        if idiom != UIDevice.current.userInterfaceIdiom {
            return
        }
        let view = TodayContentSnapshot(state: state, sync: sync)
            .frame(width: idiom == .pad ? padWidth : phoneWidth)
            .environment(\.colorScheme, style == .dark ? .dark : .light)
            .environment(\.dynamicTypeSize, size)
        assertSnapshot(
            of: view,
            as: .image(precision: 0.99, perceptualPrecision: 0.98, layout: .sizeThatFits, traits: traits(style, size)),
            testName: testName
        )
    }

    @Test("iPhone, light")
    func iPhoneLight() throws {
        try Self.assertScreen(on: .iPhone13Pro, style: .light)
    }

    @Test("iPhone, dark")
    func iPhoneDark() throws {
        try Self.assertScreen(on: .iPhone13Pro, style: .dark)
    }

    @Test("iPhone, largest accessibility text size")
    func iPhoneAccessibility5() throws {
        try Self.assertScreen(on: .iPhone13Pro, style: .light, size: .accessibility5)
    }

    @Test("iPad, light")
    func iPadLight() throws {
        try Self.assertScreen(on: .iPadPro12_9(.portrait), style: .light)
    }

    @Test("iPad, dark")
    func iPadDark() throws {
        try Self.assertScreen(on: .iPadPro12_9(.portrait), style: .dark)
    }

    @Test("iPad, largest accessibility text size")
    func iPadAccessibility5() throws {
        try Self.assertScreen(on: .iPadPro12_9(.portrait), style: .dark, size: .accessibility5)
    }

    @Test("Every card, iPhone, light")
    func fullIPhoneLight() throws {
        Self.assertContent(.loaded(try Self.demo.get()), idiom: .phone, style: .light)
    }

    @Test("Every card, iPhone, dark")
    func fullIPhoneDark() throws {
        Self.assertContent(.loaded(try Self.demo.get()), idiom: .phone, style: .dark)
    }

    @Test("Every card, iPhone, largest accessibility text size")
    func fullIPhoneAccessibility5() throws {
        Self.assertContent(.loaded(try Self.demo.get()), idiom: .phone, style: .light, size: .accessibility5)
    }

    @Test("Every card, iPad, light")
    func fullIPadLight() throws {
        Self.assertContent(.loaded(try Self.demo.get()), idiom: .pad, style: .light)
    }

    /// The demo report after `symptom` was answered that day.
    private static func held(_ symptom: CheckInSymptom) throws -> TodayState {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let checkIns = CheckInStore()
        try checkIns.answer(symptom, fixture.store.mode, clock: fixture.clock)
        return .loaded(
            try TodayLoader(
                store: fixture.store, preferences: fixture.preferences, clock: fixture.clock, checkIns: checkIns
            ).load())
    }

    @Test("Training paused by a check-in, iPhone, light")
    func stoppedIPhoneLight() throws {
        Self.assertContent(try Self.held(.cardiac), idiom: .phone, style: .light)
    }

    @Test("Training paused by a check-in, iPhone, dark, largest accessibility text size")
    func stoppedIPhoneAccessibility5() throws {
        Self.assertContent(try Self.held(.cardiac), idiom: .phone, style: .dark, size: .accessibility5)
    }

    @Test("A fever's rest days, iPad, light")
    func feverIPadLight() throws {
        Self.assertContent(try Self.held(.systemic), idiom: .pad, style: .light)
    }

    @Test("Race day with a fever, iPhone, light")
    func heldRaceIPhoneLight() throws {
        Self.assertContent(.loaded(try TodayFixture.heldRaceReport()), idiom: .phone, style: .light)
    }

    @Test("A session moved by low readiness, iPhone, light")
    func deferredIPhoneLight() throws {
        Self.assertContent(.loaded(try TodayFixture.deferredReport()), idiom: .phone, style: .light)
    }

    @Test("A session moved by low readiness, iPad, dark")
    func deferredIPadDark() throws {
        Self.assertContent(.loaded(try TodayFixture.deferredReport()), idiom: .pad, style: .dark)
    }

    @Test("No runs yet, iPhone, light")
    func emptyIPhoneLight() throws {
        let clock = StrideClock.pinned(at: SyncHarnessClock.now, zone: .gmt)
        Self.assertContent(.loaded(try TodayLoader.empty(clock: clock)), idiom: .phone, style: .light)
    }

    @Test("The data could not be read, iPad, dark")
    func failedIPadDark() {
        Self.assertContent(.failed, idiom: .pad, style: .dark)
    }
}

/// Today's content without the scroll view, so a snapshot holds every card at full height.
private struct TodayContentSnapshot: View {
    let state: TodayState
    let sync: TodaySyncCard

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step5) {
            SyncStatusBanner(progress: sync.progress, lastSync: sync.lastSync)
            TodayStateContent(state: state, onSyncNow: {})
        }
        .padding(Spacing.step5)
        .background(BrandColors.background.color)
    }
}
