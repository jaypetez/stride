import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// Race week and race day in every state they have (IOS-143): light, dark and at the largest accessibility text size, on
/// an iPhone and on a full-screen iPad. Race day looks the same in both themes. Baselines are recorded on CI only (the
/// `iOS` workflow's `record-snapshots` input).
@MainActor
@Suite("Race week snapshots", .serialized, .appCheckInsStayEmpty)
struct RaceWeekSnapshotTests {
    enum Sample: String, CaseIterable, Sendable {
        case week, early, holdBefore, notSaved
        case held, stopped, unreadable, over, noPlan, loading, error
        case beforeStart, noStart, running, clockStopped
        case signs

        @MainActor @ViewBuilder
        func view() throws -> some View {
            switch self {
            case .loading: RaceWeekPageContent(state: .loading)
            case .error: RaceWeekPageContent(state: .failed)
            case .beforeStart, .noStart, .running, .clockStopped: try raceDay()
            case .signs:
                let signs = try #require(try RaceWeekFixture.page("race day with a start").ahead).stopSigns
                VStack(alignment: .leading, spacing: FloodlitSpacing.large) { RaceSigns(signs: signs) }
            default:
                let page = try RaceWeekFixture.page(name) { ahead in
                    if self == .week { try RaceWeekFixture.withFuel(&ahead) }
                }
                RaceWeekPageContent(
                    state: .loaded(RaceWeekFixture.content(page, today: try stop())), saveFailed: self == .notSaved)
            }
        }

        private func stop() throws -> TodayPage? {
            switch self {
            case .stopped: try TodayFixture.page("a cardiac sign")
            case .unreadable: try TodayFixture.page("an answer that cannot be read")
            default: nil
            }
        }

        /// The page's case in race-pages.json.
        private var name: String {
            switch self {
            case .early: "weeks before the race"
            case .holdBefore: "a fever that ends before the race"
            case .held: "a fever that reaches the race"
            case .stopped: "a cardiac sign"
            case .unreadable: "an answer that cannot be read"
            case .over: "after a finish"
            case .noPlan: "no plan"
            default: "two days before, with the runner's own list"
            }
        }

        /// As `RaceDayView` draws it: black, and dark in both themes.
        @MainActor
        private func raceDay() throws -> some View {
            let page = try RaceWeekFixture.page("race day with a start") { ahead in
                try RaceWeekFixture.withFuel(&ahead)
                if self == .noStart { ahead["startTime"] = nil }
            }
            let fuel: [String: Any] = [
                "nextFuel": RaceWeekFixture.gel, "nextFuelInText": "33 min", "nextFuelAtText": "45 min",
            ]
            let clock =
                switch self {
                case .running: try RaceWeekFixture.clock("twelve minutes in", fuel)
                case .clockStopped: try RaceWeekFixture.clock("long after the finish")
                case .noStart: try RaceWeekFixture.clock("without a start time")
                default: try RaceWeekFixture.clock("an hour and a half before the start")
                }
            return RaceDayContent(ahead: try #require(page.ahead), clock: clock, keepsScreenOn: .constant(true))
                .padding(FloodlitSpacing.screen)
                .background(Color.black)
                .environment(\.colorScheme, .dark)
        }
    }

    private static func assertPage(
        _ sample: Sample, style: UIUserInterfaceStyle, text: DynamicTypeSize = .large, testName: String
    ) throws {
        let isPad = UIDevice.current.userInterfaceIdiom == .pad
        let width: CGFloat = isPad ? 1_024 : 390
        let view = try sample.view()
            .environment(\.horizontalSizeClass, isPad ? .regular : .compact)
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
            safeArea: .zero, size: CGSize(width: width, height: height + PageInStack.barHeight),
            traits: UITraitCollection(userInterfaceIdiom: isPad ? .pad : .phone))
        assertSnapshot(
            of: UIHostingController(rootView: view.inNavigationStack()),
            as: .image(on: config, precision: 0.99, perceptualPrecision: 0.98, traits: traits),
            named: "\(isPad ? "iPad" : "iPhone").\(style == .dark ? "dark" : "light")", testName: testName)
    }

    @Test("Each state on this device, light and dark", arguments: Sample.allCases)
    func state(sample: Sample) throws {
        try Self.assertPage(sample, style: .light, testName: sample.rawValue)
        try Self.assertPage(sample, style: .dark, testName: sample.rawValue)
    }

    @Test("The whole of race day in light mode: the bar is black, and its title and button can be read")
    func raceDayUnderItsBar() throws {
        let isPad = UIDevice.current.userInterfaceIdiom == .pad
        let state = RaceWeekState.loaded(RaceWeekFixture.content(try RaceWeekFixture.page("race day with a start")))
        let clock = try RaceWeekFixture.clock("twelve minutes in")
        let screen = NavigationStack { RaceWeekScreen(state: state, clock: clock) }
            .environment(\.colorScheme, .light)
            .environment(\.reduceMotionOverride, true)
        let traits = UITraitCollection { traits in
            traits.userInterfaceStyle = .light
            traits.displayScale = 2
        }
        assertSnapshot(
            of: UIHostingController(rootView: screen),
            as: .image(
                on: isPad ? .iPadPro12_9(.portrait) : .iPhone13Pro, precision: 0.99, perceptualPrecision: 0.98,
                traits: traits),
            named: "\(isPad ? "iPad" : "iPhone").light", testName: "raceDayUnderItsBar")
    }

    @Test("Each state at the largest accessibility text size", arguments: Sample.allCases)
    func largestText(sample: Sample) throws {
        try Self.assertPage(sample, style: .light, text: .accessibility5, testName: "\(sample.rawValue)-largestText")
    }
}
