import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// The session page in every state it has (IOS-122; Android's `SessionScreenshotTest` has the same ones): light, dark and
/// at the largest accessibility text size, on an iPhone and on a full-screen iPad. Baselines live in `__Snapshots__/`
/// and are recorded on CI only (the `iOS` workflow's `record-snapshots` input).
@MainActor
@Suite("Session snapshots", .serialized, .appCheckInsStayEmpty)
struct SessionSnapshotTests {
    enum Sample: String, CaseIterable, Sendable {
        case easy, long, interval, tempo, race
        case rest, done, skipped, missed, suggested
        case eased, pain, heldRace
        case stopped, unreadable
        case marked, loading, error, waiting

        @MainActor
        func view() throws -> SessionPageContent {
            SessionPageContent(
                date: TodayFixture.day, state: try state(),
                message: self == .marked ? SessionText.marked(.skipped) : nil)
        }

        private func state() throws -> SessionPageState {
            switch self {
            case .loading: .loading
            case .error: .failed
            case .easy: .loaded(try planned("easy"))
            case .long: .loaded(try planned("long"))
            case .tempo: .loaded(try planned("threshold"))
            case .race: .loaded(try planned("race"))
            case .stopped: .loaded(try stop("a cardiac sign"))
            case .unreadable: .loaded(try stop("an answer that cannot be read"))
            default: .loaded(SessionContent(page: try golden(), watch: watch))
            }
        }

        private var watch: SessionWatch? {
            self == .interval || self == .eased || self == .pain
                ? SessionWatch(planId: "plan", revision: 1, today: TodayFixture.day) : nil
        }

        private func planned(_ type: String) throws -> SessionContent {
            let fixture = try TodayFixture.demoAfterSync()
            defer { fixture.cleanUp() }
            return try SessionFixture.planned(type, in: fixture).content
        }

        private func stop(_ name: String) throws -> SessionContent {
            SessionContent(page: try SessionFixture.page(name), stop: try TodayFixture.page(name))
        }

        private func golden() throws -> SessionPage {
            switch self {
            case .rest: try SessionFixture.page("a rest day of the plan")
            case .suggested: try SessionFixture.page("no plan")
            case .eased: try SessionFixture.page("a hard day eased by the readings")
            case .pain: try SessionFixture.page("mild pain")
            case .heldRace: try SessionFixture.page("race day with a head cold")
            case .done: try SessionFixture.markedPage("completed")
            case .skipped, .marked: try SessionFixture.markedPage("skipped")
            case .missed: try SessionFixture.markedPage("missed")
            case .waiting: try SessionFixture.waiting()
            default: try SessionFixture.page("a normal day")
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

    @Test("Each state at the largest accessibility text size", arguments: Sample.allCases)
    func largestText(sample: Sample) throws {
        try Self.assertPage(sample, style: .light, text: .accessibility5, testName: "\(sample.rawValue)-largestText")
    }
}
