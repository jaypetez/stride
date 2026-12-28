import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// The race page in every state it has (IOS-141): light, dark and at the largest accessibility text size, on an iPhone
/// and on a full-screen iPad. Baselines live in `__Snapshots__/` and are recorded on CI only (the `iOS` workflow's
/// `record-snapshots` input).
@MainActor
@Suite("Race snapshots", .serialized)
struct RaceSnapshotTests {
    enum Sample: String, CaseIterable, Sendable {
        case ahead, miles, noPrediction, tooFast
        case raceWeek, raceDay, holdBefore
        case held, stopped, unreadable
        case over, finished, notFinished, stoppedAfter
        case noRace, noPlan, loading, error

        @MainActor
        func view() throws -> RacePageContent { RacePageContent(state: try state()) }

        private func state() throws -> RacePageState {
            switch self {
            case .loading: .loading
            case .error: .failed
            case .tooFast: .loaded(try tooFast())
            case .noRace:
                .loaded(
                    RaceContent(
                        page: try JSONDecoder().decode(
                            RacePage.self, from: Data(#"{"kind": "none", "hasPlan": true, "messages": []}"#.utf8))))
            case .noPrediction: .loaded(RaceContent(page: try withoutPrediction()))
            case .stopped, .unreadable, .stoppedAfter:
                .loaded(
                    RaceContent(
                        page: try RaceFixture.page(name),
                        today: try TodayFixture.page(
                            self == .unreadable ? "an answer that cannot be read" : "a cardiac sign")))
            default: .loaded(RaceContent(page: try RaceFixture.page(name)))
            }
        }

        /// The page's case in race-hub.json.
        private var name: String {
            switch self {
            case .miles: "weeks before the race, in miles, with fuel logged"
            case .raceWeek: "race week with the splits saved and a warm forecast"
            case .raceDay: "race day"
            case .holdBefore: "a fever that ends before the race"
            case .held: "a fever that reaches the race"
            case .stopped: "a cardiac sign"
            case .unreadable: "an answer that cannot be read"
            case .over: "after the race, not asked yet"
            case .finished: "after a finish"
            case .notFinished: "a race that was not finished"
            case .stoppedAfter: "after a finish, with a cardiac sign"
            case .noPlan: "no plan"
            default: "weeks before the race"
            }
        }

        /// Too few runs to say anything: the engine then sends no prediction and rates no goal.
        private func withoutPrediction() throws -> RacePage {
            try RaceFixture.page(name) { cockpit in
                cockpit["prediction"] = nil
                guard var goal = cockpit["goal"] as? [String: Any] else { return }
                for key in ["rating", "gapSec", "gapText"] { goal[key] = nil }
                goal["ratingText"] = "Not rated yet"
                goal["summary"] = "There is not enough to go on yet to rate your goal."
                cockpit["goal"] = goal
            }
        }

        private func tooFast() throws -> RaceContent {
            let fixture = try TodayFixture.demoAfterSync()
            defer { fixture.cleanUp() }
            try RaceFixture.savePlan(fixture, goalTimeSec: 3_600)
            return try RaceFixture.content(fixture)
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
