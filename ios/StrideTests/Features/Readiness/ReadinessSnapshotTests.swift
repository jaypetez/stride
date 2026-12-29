import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// The readiness page and "How did it feel?" in every state they have (IOS-123): light, dark and
/// at the largest accessibility text size, on an iPhone and on a full-screen iPad, each as high as it is. Baselines live in `__Snapshots__/` and are recorded on CI only (the `iOS` workflow's `record-snapshots`
/// input).
@MainActor
@Suite("Readiness snapshots", .serialized, .appCheckInsStayEmpty)
struct ReadinessSnapshotTests {
    enum Sample: String, CaseIterable, Sendable {
        case ready, eased, answered, notSaved, waiting, learning
        case fever, pain
        case stopped, unreadable
        case loading, error
        case runFeelEmpty, runFeelAnswered, runFeelForm, runFeelFormAnswered
        case runNoteStopped, runNoteOlder, runNoteNotSaved
        case stopNotSaved, painNotSaved, painFormNotSaved

        @MainActor @ViewBuilder
        func view() throws -> some View {
            switch self {
            case .runFeelEmpty: RunFeelSummary(feel: nil)
            case .runFeelAnswered: RunFeelSummary(feel: try Self.runFeel())
            case .runFeelForm: RunFeelForm(feel: nil, draft: .constant(RunFeelDraft())) { _, _ in }
            case .runFeelFormAnswered:
                RunFeelForm(
                    feel: try Self.runFeel(),
                    draft: .constant(RunFeelDraft(effort: 7, note: "Windy on the way back.")), failed: true
                ) { _, _ in }
            case .runNoteStopped: NoticeSample(notice: .stopped)
            case .runNoteOlder: NoticeSample(notice: .older)
            case .runNoteNotSaved: NoticeSample(notice: .stopped, stopUnsaved: true)
            case .stopNotSaved, .painNotSaved: try notSavedCards()
            case .painFormNotSaved: PainFormSample()
            default:
                ReadinessContent(
                    state: try state(), problem: self == .notSaved ? CheckInText.notChanged : nil,
                    feelFailed: self == .notSaved)
            }
        }

        /// The cards of Today and the plan, for an answer the phone could not save.
        @MainActor
        private func notSavedCards() throws -> CheckInCards {
            let isPain = self == .painNotSaved
            let page = try TodayFixture.page(isPain ? "severe pain" : "a cardiac sign")
            return CheckInCards(
                checkIn: page.report.checkIn,
                actions: CheckInHoldActions(unsaved: UnsavedAnswers(illness: !isPain, pain: isPain)))
        }

        private static func runFeel() throws -> RunFeelView {
            try StrideEngine.shared.runFeelView(
                RunFeel(activityId: 1, effort: 7, note: "Windy on the way back.", updatedAt: "2026-12-10T08:00:00Z"))
        }

        private func state() throws -> TodayState {
            switch self {
            case .loading: return .loading
            case .error: return .failed
            case .answered, .notSaved:
                var page = try TodayFixture.page("a hard day eased by the readings, and the runner feels great")
                page.feel = page.report.readiness?.selfReport
                return .loaded(page)
            default: return .loaded(try TodayFixture.page(day))
            }
        }

        private var day: String {
            switch self {
            case .eased: "a hard day eased by the readings"
            case .waiting: "a rest day of the plan"
            case .learning: "race day"
            case .fever: "a fever"
            case .pain: "severe pain"
            case .stopped: "a cardiac sign"
            case .unreadable: "an answer that cannot be read"
            default: "a normal day"
            }
        }
    }

    /// The pain form after an answer that counts but was not saved, and that no advice could be worked out for.
    private struct PainFormSample: View {
        @AccessibilityFocusState private var focus: CheckInCard?

        var body: some View {
            let state = PlanCheckInState(
                open: true, topic: .pain, form: PainForm(severity: .mild, area: .knee),
                pain: PainCheckInState(failed: true))
            VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
                PainTopic(
                    state: state,
                    actions: CheckInSheetActions(hold: CheckInHoldActions(unsaved: UnsavedAnswers(pain: true))),
                    focus: $focus)
            }
        }
    }

    private struct NoticeSample: View {
        let notice: RunNoteNotice
        let stopUnsaved: Bool
        @AccessibilityFocusState private var focus: CheckInCard?

        init(notice: RunNoteNotice, stopUnsaved: Bool = false) {
            self.notice = notice
            self.stopUnsaved = stopUnsaved
        }

        var body: some View {
            RunNoteNoticeCard(notice: notice, stopUnsaved: stopUnsaved, focus: $focus, onAction: {})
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
        #expect(height > 60, "\(sample.rawValue) draws nothing")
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
