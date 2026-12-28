import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// Today in every state it has (IOS-120; Android's `TodayScreenshotTest` has the same ones): light, dark and at the
/// largest accessibility text size, as wide as an iPhone and as a full-screen iPad, where the hero and the week sit
/// beside the rest.
///
/// Baselines live in `__Snapshots__/` next to this file and are recorded on CI only (the `iOS` workflow's
/// `record-snapshots` input), never by hand. Each device compares its own.
@MainActor
@Suite("Today snapshots", .serialized)
struct TodaySnapshotTests {
    /// One state of the page.
    enum Sample: String, CaseIterable, Sendable {
        case session, ranToday, changed, pain, rest, easy, race, raceHeld, ruledOut, done, skipped, waiting
        case suggested, nextRun, missingReadings
        case halted, haltedByPain, checkInUnreadable, planUnreadable, notWorkedOut
        case syncing, syncFailed, problem, loading, error, empty, emptyHalted

        @MainActor
        func view(isWide: Bool) throws -> TodayContent {
            var actions = TodayActions()
            actions.onSyncNow = {}
            return TodayContent(
                state: try state(), sync: progress, problem: self == .problem ? PlanAdaptText.markFailed : nil,
                actions: actions, isWide: isWide)
        }

        private var progress: SyncProgress {
            switch self {
            case .syncing: .running(.importing, done: 12, total: 40)
            case .syncFailed: .failed(.offline)
            default: .idle
            }
        }

        private func state() throws -> TodayState {
            switch self {
            case .loading: .loading
            case .error: .failed
            default: .loaded(try page())
            }
        }

        /// The days of today-day.json as they are, with the check-in each has.
        private var golden: Golden? {
            switch self {
            case .changed: Golden("a hard day eased by the readings")
            case .pain: Golden("mild pain")
            case .rest: Golden("a rest day of the plan")
            case .easy: Golden("a head cold", .aboveNeck)
            case .race: Golden("race day")
            case .raceHeld: Golden("race day with a head cold", .aboveNeck)
            case .ruledOut: Golden("a fever", .systemic)
            default: nil
            }
        }

        private var stop: Golden? {
            switch self {
            case .halted: Golden("a cardiac sign", .cardiac)
            case .haltedByPain: Golden("a warning sign in a pain note")
            case .checkInUnreadable: Golden("an answer that cannot be read", unreadable: true)
            case .notWorkedOut: Golden("a plan state that cannot be read")
            case .emptyHalted: Golden("no plan, with a cardiac sign", .cardiac)
            default: nil
            }
        }

        private func page() throws -> TodayPage {
            if let golden = golden ?? stop {
                return try TodayFixture.page(golden.name, symptom: golden.symptom, unreadable: golden.unreadable)
            }
            return try madeUp()
        }

        private func madeUp() throws -> TodayPage {
            switch self {
            case .ranToday: try TodayFixture.ranToday()
            case .done: try TodayFixture.session("DONE", ["done": true, "runId": 9_000_000_116])
            case .skipped: try TodayFixture.session("SKIPPED", ["skipped": true])
            case .waiting: try TodayFixture.session("WAITING", [:])
            case .planUnreadable: try TodayFixture.unreadablePlan()
            case .empty: TodayFixture.firstStart()
            case .suggested: try TodayFixture.page("no plan")
            case .nextRun:
                try TodayFixture.page("no plan") { try TodayFixture.edit(&$0, "beside") { $0["ranToday"] = true } }
            case .missingReadings:
                try TodayFixture.page("a normal day") { try TodayFixture.edit(&$0, "beside") { $0["body"] = nil } }
            default: try TodayFixture.page("a normal day")
            }
        }
    }

    private struct Golden {
        let name: String
        let symptom: CheckInSymptom?
        let unreadable: Bool

        init(_ name: String, _ symptom: CheckInSymptom? = nil, unreadable: Bool = false) {
            self.name = name
            self.symptom = symptom
            self.unreadable = unreadable
        }
    }

    private struct Look {
        let name: String
        let style: UIUserInterfaceStyle
        var text: DynamicTypeSize = .large
    }

    /// Every snapshot renders at 2x, whatever the simulator's own screen scale.
    private static let displayScale: CGFloat = 2

    private static func assertPage(
        _ sample: Sample, style: UIUserInterfaceStyle, text: DynamicTypeSize = .large, testName: String
    ) throws {
        let isPad = UIDevice.current.userInterfaceIdiom == .pad
        let width: CGFloat = isPad ? 1_024 : 390
        let view = try sample.view(isWide: isPad && !text.isAccessibilitySize)
            .padding(FloodlitSpacing.screen)
            .frame(width: width)
            .background(FloodlitColors.background.color)
            .ignoresSafeArea()
            .environment(\.dynamicTypeSize, text)
            .environment(\.reduceMotionOverride, true)
            .environment(\.colorScheme, style == .dark ? .dark : .light)
        let height = UIHostingController(rootView: view)
            .sizeThatFits(in: CGSize(width: width, height: .greatestFiniteMagnitude)).height.rounded(.up)
        let traits = UITraitCollection { traits in
            traits.userInterfaceIdiom = isPad ? .pad : .phone
            traits.userInterfaceStyle = style
            traits.preferredContentSizeCategory = UIContentSizeCategory(text)
            traits.displayScale = displayScale
        }
        let config = ViewImageConfig(
            safeArea: .zero, size: CGSize(width: width, height: height),
            traits: UITraitCollection(userInterfaceIdiom: isPad ? .pad : .phone))
        assertSnapshot(
            of: UIHostingController(rootView: view),
            as: .image(on: config, precision: 0.99, perceptualPrecision: 0.98, traits: traits),
            named: "\(isPad ? "iPad" : "iPhone").\(style == .dark ? "dark" : "light")", testName: testName)
    }

    @Test("Each state on this device, light and dark", arguments: Sample.allCases)
    func state(sample: Sample) throws {
        try Self.assertPage(sample, style: .light, testName: sample.rawValue)
        try Self.assertPage(sample, style: .dark, testName: sample.rawValue)
    }

    @Test("Each state at the largest accessibility text size", arguments: Sample.allCases)
    func largestText(sample: Sample) throws {
        try Self.assertPage(sample, style: .light, text: .accessibility5, testName: "\(sample.rawValue)-largestText")
    }

    @Test("The Adjust sheet, light, dark and at the largest text")
    func adjust() {
        let isPad = UIDevice.current.userInterfaceIdiom == .pad
        let looks = [
            Look(name: "light", style: .light), Look(name: "dark", style: .dark),
            Look(name: "largestText", style: .light, text: .accessibility5),
        ]
        for look in looks {
            let view = TodayAdjustSheet(
                session: BuiltPage.session(date: TodayFixture.day, index: 0), onChoose: { _ in }, onClose: {}
            )
            .environment(\.dynamicTypeSize, look.text)
            .environment(\.reduceMotionOverride, true)
            .environment(\.colorScheme, look.style == .dark ? .dark : .light)
            let traits = UITraitCollection { traits in
                traits.userInterfaceIdiom = isPad ? .pad : .phone
                traits.userInterfaceStyle = look.style
                traits.preferredContentSizeCategory = UIContentSizeCategory(look.text)
                traits.displayScale = Self.displayScale
            }
            let config = ViewImageConfig(
                safeArea: .zero, size: CGSize(width: isPad ? 580 : 390, height: 560),
                traits: UITraitCollection(userInterfaceIdiom: isPad ? .pad : .phone))
            assertSnapshot(
                of: UIHostingController(rootView: view),
                as: .image(on: config, precision: 0.99, perceptualPrecision: 0.98, traits: traits),
                named: "\(isPad ? "iPad" : "iPhone").\(look.name)", testName: "adjust")
        }
    }
}
