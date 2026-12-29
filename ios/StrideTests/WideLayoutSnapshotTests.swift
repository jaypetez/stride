import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// Snapshots of iPad's layouts (IOS-060) for Runs, Plan and Fitness at three window sizes, light and dark: full
/// screen (regular width: the Runs list-detail split, the Plan agenda beside the selected day, Fitness in three
/// columns), half Split View (regular width: the splits, Fitness in two columns) and a small Stage Manager window
/// (compact width: the iPhone layouts). Each screen is drawn at the window's size, as the shell's detail column
/// would hold it with the sidebar hidden.
///
/// Baselines live in `__Snapshots__/` next to this file and are recorded on CI only (the `iOS` workflow's
/// `record-snapshots` input), never by hand. They are compared on the iPad simulator only.
@MainActor
@Suite("Wide layout snapshots", .serialized, .appCheckInsStayEmpty)
struct WideLayoutSnapshotTests {
    /// Every snapshot renders at 2x, whatever the simulator's own screen scale.
    private static let displayScale: CGFloat = 2

    /// A window size: its width, its size class, and its height for a screen and for the long Fitness page.
    private enum Window {
        case fullScreen
        case halfSplitView
        case smallStageManager

        var width: CGFloat {
            switch self {
            case .fullScreen: 1_366
            case .halfSplitView: 678
            case .smallStageManager: 507
            }
        }

        var height: CGFloat {
            switch self {
            case .fullScreen, .halfSplitView: 1_024
            case .smallStageManager: 700
            }
        }

        /// Tall enough for every Fitness card.
        var fitnessHeight: CGFloat {
            switch self {
            case .fullScreen: 3_000
            case .halfSplitView: 4_000
            case .smallStageManager: 4_600
            }
        }

        var sizeClass: UserInterfaceSizeClass {
            self == .smallStageManager ? .compact : .regular
        }
    }

    private static func traits(_ window: Window, style: UIUserInterfaceStyle) -> UITraitCollection {
        UITraitCollection { traits in
            traits.userInterfaceIdiom = .pad
            traits.userInterfaceStyle = style
            traits.preferredContentSizeCategory = .large
            traits.displayScale = displayScale
            traits.horizontalSizeClass = UIUserInterfaceSizeClass(window.sizeClass)
        }
    }

    /// The screen in a navigation stack at the window's size, light and dark.
    private static func assertWindow(
        _ screen: some View, _ window: Window, height: CGFloat? = nil, testName: String = #function
    ) {
        guard UIDevice.current.userInterfaceIdiom == .pad else { return }
        let config = ViewImageConfig(
            safeArea: .zero, size: CGSize(width: window.width, height: height ?? window.height),
            traits: UITraitCollection(userInterfaceIdiom: .pad))
        for style in [UIUserInterfaceStyle.light, .dark] {
            let view = NavigationStack { screen }
                .environment(\.routeMapTiles, false)
                .environment(\.reduceMotionOverride, true)
                .environment(\.agendaOpensAtDay, false)
                .environment(\.horizontalSizeClass, window.sizeClass)
                .environment(\.colorScheme, style == .dark ? .dark : .light)
            assertSnapshot(
                of: UIHostingController(rootView: view),
                as: .image(
                    on: config, precision: 0.99, perceptualPrecision: 0.98, traits: traits(window, style: style)),
                named: style == .dark ? "dark" : "light",
                testName: testName)
        }
    }

    // MARK: - Screens

    private static func runs(mapOpen: Bool = false) throws -> some View {
        let store = try RunsFixture.store()
        let run = try RunsFixture.routedRun(in: store)
        try RunsFixture.addDerivedRows(for: run.id, in: store)
        let context = RunsFixture.context(store)
        let list = try RunsLoader.list(context: context)
        let detail = try #require(try RunsLoader.detail(activityId: run.id, context: context))
        let selection: Binding<Int64?> = .constant(run.id)
        return RunsLayout(
            load: .loaded(list), filter: .constant(RunsFilterModel.everything), selection: selection,
            detail: { _ in RunDetailView(load: .loaded(detail), embedded: true, mapOpen: mapOpen) })
    }

    /// The 10K plan in week 6, today selected.
    private static func plan() throws -> some View {
        let context = PlanFixture.context(try PlanFixture.storeWithPlan(), at: PlanFixture.midPlan)
        let model = PlanModel(snapshot: try PlanLoader.load(context: context), context: context)
        return PlanScreenContent(model: model)
    }

    private static func fitness() throws -> some View {
        FitnessScreen(model: try FitnessFixture.syncedModel(), review: try ReviewFixture.hub())
    }

    // MARK: - Runs

    @Test("Runs, full screen")
    func runsFullScreen() throws {
        Self.assertWindow(try Self.runs(), .fullScreen)
    }

    @Test("Runs, half Split View")
    func runsHalfSplitView() throws {
        Self.assertWindow(try Self.runs(), .halfSplitView)
    }

    @Test("Runs, small Stage Manager window")
    func runsSmallStageManager() throws {
        Self.assertWindow(try Self.runs(), .smallStageManager)
    }

    /// The detail's pane is wide enough for the stats and the open map (MAP-022) beside the list.
    @Test("Runs with the map open, full screen")
    func runsMapFullScreen() throws {
        Self.assertWindow(try Self.runs(mapOpen: true), .fullScreen)
    }

    // MARK: - Plan

    @Test("Plan, full screen")
    func planFullScreen() throws {
        Self.assertWindow(try Self.plan(), .fullScreen)
    }

    @Test("Plan, half Split View")
    func planHalfSplitView() throws {
        Self.assertWindow(try Self.plan(), .halfSplitView)
    }

    @Test("Plan, small Stage Manager window")
    func planSmallStageManager() throws {
        Self.assertWindow(try Self.plan(), .smallStageManager)
    }

    // MARK: - Fitness

    @Test("Fitness, full screen")
    func fitnessFullScreen() throws {
        Self.assertWindow(try Self.fitness(), .fullScreen, height: Window.fullScreen.fitnessHeight)
    }

    @Test("Fitness, half Split View")
    func fitnessHalfSplitView() throws {
        Self.assertWindow(try Self.fitness(), .halfSplitView, height: Window.halfSplitView.fitnessHeight)
    }

    @Test("Fitness, small Stage Manager window")
    func fitnessSmallStageManager() throws {
        Self.assertWindow(try Self.fitness(), .smallStageManager, height: Window.smallStageManager.fitnessHeight)
    }
}
