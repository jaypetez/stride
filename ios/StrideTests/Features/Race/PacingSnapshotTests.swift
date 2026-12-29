import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// The pacing page in every state (IOS-142): light, dark and at the largest accessibility text size, on an iPhone
/// and on a full-screen iPad, and the pace band alone, as it is shared. Baselines are recorded on CI only (the `iOS`
/// workflow's `record-snapshots` input).
@MainActor
@Suite("Race pacing snapshots", .serialized, .appCheckInsStayEmpty)
struct PacingSnapshotTests {
    enum Sample: String, CaseIterable, Sendable {
        case plain, hilly, warm, tooHot, impossible, refusedCourse, notSaved, holdBefore
        case held, stopped, unreadable, over, noPlan, loading, error
        case bandAlone

        @MainActor @ViewBuilder
        func view() throws -> some View {
            switch self {
            case .loading: PacingPageContent(state: .loading)
            case .error: PacingPageContent(state: .failed)
            case .bandAlone: PaceBandView(band: try #require(try PacingFixture.ahead(PacingFixture.hilly).band))
            default:
                PacingPageContent(
                    state: .loaded(PacingContent(page: try PacingFixture.page(name), today: try stop())),
                    saveFailed: self == .notSaved,
                    courseProblem: self == .refusedCourse ? "The file could not be read." : nil)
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
            case .hilly, .refusedCourse: PacingFixture.hilly
            case .warm: "a time of the runner's own, warm"
            case .tooHot: "too hot to pace"
            case .impossible: "a time that cannot be run"
            case .holdBefore: "a fever that ends before the race"
            case .held: "a fever that reaches the race"
            case .stopped: "a cardiac sign"
            case .unreadable: "an answer that cannot be read"
            case .over: "after a finish"
            case .noPlan: "no plan"
            default: "weeks before the race"
            }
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
