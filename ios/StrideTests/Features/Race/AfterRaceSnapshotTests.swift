import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// The race page after the race in every state (IOS-144): light, dark and at the largest accessibility text size, on an iPhone and on a full-screen iPad. Baselines live in `__Snapshots__/` and are recorded on CI only (the `iOS`
/// workflow's `record-snapshots` input).
@MainActor
@Suite("After the race snapshots", .serialized, .appCheckInsStayEmpty)
struct AfterRaceSnapshotTests {
    enum Sample: String, CaseIterable, Sendable {
        case ask, notSaved, finished, waitingForTheRun, fromTheRun, notFinished, notStarted
        case running, heldDay, longer, done, today, restToday, managed
        case stopped, stoppedNotAsked

        @MainActor
        func view() throws -> RacePageContent {
            let isStopped = self == .stopped || self == .stoppedNotAsked
            let after = try RaceFixture.after(name) { page in
                if self == .finished || self == .fromTheRun || self == .stopped { AfterRaceTests.withFinish(&page) }
                if self == .finished || self == .ask { page["raceName"] = "the City Half" }
                if self == .fromTheRun { page["correction"] = "not_finished" }
            }
            let content = RaceContent(
                page: try RaceFixture.page(isStopped ? "after a finish, with a cardiac sign" : "after a finish"),
                after: after, today: isStopped ? try TodayFixture.page("a cardiac sign") : nil)
            return RacePageContent(state: .loaded(content), saveFailed: self == .notSaved)
        }

        /// The case in after-race.json.
        private var name: String {
            switch self {
            case .ask, .notSaved: "after the race, not asked yet"
            case .finished, .waitingForTheRun, .fromTheRun: "after a finish"
            case .notFinished: "a race that was not finished"
            case .notStarted: "a race that was not started"
            case .running: "the first day for running"
            case .heldDay: "after a finish, with a fever"
            case .longer: "after a fever in the block"
            case .done: "the day after the block"
            case .today: "a race finished today"
            case .restToday: "a race finished today, with a fever"
            case .managed: "after a finish, without the gentle days"
            case .stopped: "after a finish, with a cardiac sign"
            case .stoppedNotAsked: "not asked yet, with a cardiac sign"
            }
        }
    }

    private static func assertPage(
        _ sample: Sample, style: UIUserInterfaceStyle, text: DynamicTypeSize = .large, testName: String
    ) throws {
        let isPad = UIDevice.current.userInterfaceIdiom == .pad
        let width: CGFloat = isPad ? 1_024 : 390
        let view = try sample.view()
            .frame(maxWidth: 720)
            .padding(FloodlitSpacing.screen)
            .frame(width: width)
            .background(FloodlitColors.background.color)
            .ignoresSafeArea()
            .environment(\.horizontalSizeClass, isPad ? .regular : .compact)
            .environment(\.dynamicTypeSize, text)
            .environment(\.reduceMotionOverride, true)
            .environment(\.colorScheme, style == .dark ? .dark : .light)
        let height = UIHostingController(rootView: view)
            .sizeThatFits(in: CGSize(width: width, height: .greatestFiniteMagnitude)).height.rounded(.up)
        let traits = UITraitCollection { traits in
            traits.userInterfaceIdiom = isPad ? .pad : .phone
            traits.userInterfaceStyle = style
            traits.preferredContentSizeCategory = UIContentSizeCategory(text)
            traits.displayScale = 2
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
}
