import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// "Change your plan", its preview sheet and the session page's choices (IOS-126; Android's `PlanScreenshotTest` has the
/// same ones): full height, light, dark and at the largest accessibility text size, on an iPhone and on a full-screen
/// iPad. Baselines live in `__Snapshots__/` and are recorded on CI only (the `iOS` workflow's `record-snapshots` input).
@MainActor
@Suite("Plan change snapshots", .serialized, .appCheckInsStayEmpty)
struct PlanEditSnapshotTests {
    enum Sample: String, CaseIterable, Sendable {
        case move, timeOff, days, race, unreadable, tuneUp, fitness
        case saved, undoRefused
        case paused, none, error, loading
        case ready, adjusted, refused, stale, saving
        case sessionMove, sessionShorten
    }

    /// The first preview of plan-models.json with `status`, which Android draws too.
    private static func preview(_ status: PlanEditPreview.Status) throws -> PlanEditPreview {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()  // Plan
            .deletingLastPathComponent()  // Features
            .deletingLastPathComponent()  // StrideTests
            .deletingLastPathComponent()  // ios
            .deletingLastPathComponent()  // repo root
            .appendingPathComponent("contracts/science-golden/plan-models.json")
        let root = try #require(try JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
        let cases = try #require(root["cases"] as? [[String: Any]])
        for edit in cases where edit["fn"] as? String == "edit" {
            let output = try JSONSerialization.data(withJSONObject: try #require(edit["output"]))
            let preview = try JSONDecoder().decode(PlanEditPreview.self, from: output)
            if preview.status == status { return preview }
        }
        throw NoPreview()
    }

    private struct NoPreview: Error {}

    @ViewBuilder private static func view(_ sample: Sample) throws -> some View {
        switch sample {
        case .ready: PlanPreviewContent(preview: try preview(.ready), movedNote: .untilRebuild)
        case .adjusted: PlanPreviewContent(preview: try preview(.adjusted), movedNote: .goesBack)
        case .refused: PlanPreviewContent(preview: try preview(.refused))
        case .stale: PlanPreviewContent(preview: try preview(.ready), isNew: true)
        case .saving: PlanPreviewContent(preview: try preview(.ready), isSaving: true)
        case .sessionMove: SessionEditChoices(kind: .move, model: try session())
        case .sessionShorten: SessionEditChoices(kind: .shorten, model: try session())
        default: PlanEditPageContent(model: try model(sample))
        }
    }

    /// The first easy run ahead in the demo plan.
    private static func session() throws -> SessionPage.Model {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let model = try #require(try SessionFixture.planned("easy", in: fixture).content.page.model)
        #expect(!model.moveDays.isEmpty && !model.shorterMinutes.isEmpty)
        return model
    }

    private static func model(_ sample: Sample) throws -> PlanEditModel {
        switch sample {
        case .loading: return PlanEditModel(state: .loading)
        case .error: return PlanEditModel(state: .failed)
        case .none: return PlanEditModel(state: .noPlan)
        case .paused:
            return PlanEditModel(state: .paused(try TodayFixture.page("a cardiac sign")))
        default: break
        }
        let notice: PlanChangeNotice? =
            switch sample {
            case .saved: .saved(title: try preview(.ready).title)
            case .undoRefused: .undoRefused
            default: nil
            }
        let change = PlanChangeModel(store: PlanChangeStore(context: .preview), shown: nil, notice: notice)
        let model = PlanEditModel(state: try content(sample), section: section(sample), change: change)
        #expect(model.page != nil && model.week != nil)
        fill(sample, in: model)
        return model
    }

    private static func content(_ sample: Sample) throws -> PlanEditState {
        let store = try PlanFixture.store()
        let made = PlanFixture.context(store)
        let request = sample == .fitness ? PlanFormRequest(kind: .build, weeks: 8) : PlanFixture.tenK
        _ = try PlanLoader.create(request, context: made)
        let context = PlanFixture.context(store, at: PlanFixture.midPlan)
        if sample == .tuneUp {
            let race = PlanEditRequest.addTuneUp(date: "2027-02-07", distanceM: 5_000, name: "Park 5K")
            let changes = PlanChangeStore(context: context)
            guard case .shown(let shown) = changes.preview({ _ in race }),
                case .saved = changes.save(shown.draft)
            else { throw NoPreview() }
        }
        return try PlanEditLoader.load(context: context)
    }

    private static func section(_ sample: Sample) -> PlanEditSection? {
        switch sample {
        case .move: .move
        case .timeOff: .timeOff
        case .days: .days
        case .race, .unreadable: .race
        case .tuneUp: .tuneUp
        default: nil
        }
    }

    private static func fill(_ sample: Sample, in model: PlanEditModel) {
        switch sample {
        case .days: model.edit { $0.noRunDays = [1, 5] }
        case .race:
            model.edit {
                $0.distance = .custom
                $0.customDistance = "15"
            }
        case .unreadable: model.edit { $0.goalTime = "soon" }
        case .tuneUp: model.edit { $0.tuneUpDate = "2027-01-31" }
        default: break
        }
    }

    private static func assertPage(
        _ sample: Sample, style: UIUserInterfaceStyle, text: DynamicTypeSize = .large, testName: String
    ) async throws {
        let isPad = UIDevice.current.userInterfaceIdiom == .pad
        let width: CGFloat = isPad ? 1_024 : 390
        let shown: AnyView
        if sample == .unreadable {
            let model = try model(sample)
            await model.preview(.race)
            #expect(model.problem == .goalTime)
            shown = AnyView(PlanEditPageContent(model: model))
        } else {
            shown = AnyView(try view(sample))
        }
        let view =
            shown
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
    func state(sample: Sample) async throws {
        try await Self.assertPage(sample, style: .light, testName: sample.rawValue)
        try await Self.assertPage(sample, style: .dark, testName: sample.rawValue)
    }

    @Test("Each state at the largest accessibility text size", arguments: Sample.allCases)
    func largestText(sample: Sample) async throws {
        try await Self.assertPage(
            sample, style: .light, text: .accessibility5, testName: "\(sample.rawValue)-largestText")
    }
}
