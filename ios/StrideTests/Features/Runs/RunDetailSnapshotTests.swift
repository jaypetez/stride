import Foundation
import GRDB
import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// A run's page with everything, and without each thing a run can lack (IOS-130): light, dark and at the largest
/// accessibility text size, on an iPhone and on a full-screen iPad. The route is the offline drawing: MapKit tiles never
/// load in tests (MAP-021). Baselines live in `__Snapshots__/` and are recorded on CI only (the `iOS` workflow's
/// `record-snapshots` input).
@MainActor
@Suite("Run page snapshots", .serialized, .appCheckInsStayEmpty)
struct RunDetailSnapshotTests {
    enum Sample: String, CaseIterable, Sendable {
        /// A run of the plan with a route, and with a moment picked in its charts.
        case planned, picked
        /// A race outside the plan.
        case unplanned
        case noRoute, noHeartRate, noLaps, totalsOnly
        /// Training is stopped.
        case stopped

        @MainActor
        func view() throws -> RunDetailContent {
            let planned = try RunsFixture.planned("snapshot-\(rawValue)")
            let (store, plan) = (planned.store, planned.plan)
            var run = planned.run
            switch self {
            case .planned, .picked: break
            case .unplanned:
                run = try RunsFixture.routedRun(in: store).id
                try RunsFixture.addDerivedRows(for: run, in: store)
                try store.write { db in
                    _ = try PlanProgressRecord.filter(Column("activity_id") == String(run)).deleteAll(db)
                }
            case .noRoute: try Self.edit(store, run, "DELETE FROM activity_route WHERE activity_id = ?")
            case .noHeartRate:
                try Self.edit(store, run, "UPDATE stream SET heart_rate = NULL WHERE activity_id = ?")
                try Self.edit(store, run, "UPDATE lap SET avg_hr = NULL WHERE activity_id = ?")
                try Self.edit(store, run, "UPDATE activity SET avg_hr = NULL, max_hr = NULL WHERE id = ?")
                try Self.edit(
                    store, run,
                    "UPDATE activity_metrics SET hr_zone_seconds = NULL, efficiency_factor = NULL, "
                        + "decoupling_pct = NULL WHERE activity_id = ?")
            case .noLaps: try Self.edit(store, run, "DELETE FROM lap WHERE activity_id = ?")
            case .totalsOnly:
                for table in ["lap", "stream", "activity_route", "activity_metrics"] {
                    try Self.edit(store, run, "DELETE FROM \(table) WHERE activity_id = ?")
                }
            case .stopped: try plan.checkIns.answer(.cardiac, store.mode, clock: plan.clock)
            }
            let context = RunsFixture.context(store, plan: plan)
            let model = try #require(try RunsLoader.detail(activityId: run, context: context))
            return RunDetailContent(model: model, picked: self == .picked ? model.page.moments.count / 3 : nil)
        }

        private static func edit(_ store: StrideStore, _ run: Int64, _ sql: String) throws {
            try store.write { db in try db.execute(sql: sql, arguments: [run]) }
        }
    }

    /// The faster session of run-detail-screen.json: most of its steps wait behind a button.
    private static func fasterSession() throws -> RunDetail.Execution {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()  // Runs
            .deletingLastPathComponent()  // Features
            .deletingLastPathComponent()  // StrideTests
            .deletingLastPathComponent()  // ios
            .deletingLastPathComponent()  // repo root
            .appendingPathComponent("contracts/science-golden/run-detail-screen.json")
        let root = try #require(try JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
        let cases = try #require(root["cases"] as? [[String: Any]])
        let faster = try #require(
            cases.first { $0["name"] as? String == "a faster session run step by step, with how it felt" })
        let output = try JSONSerialization.data(withJSONObject: try #require(faster["output"]))
        return try #require(try JSONDecoder().decode(RunDetail.self, from: output).execution)
    }

    private static func assertPage(
        _ page: some View, style: UIUserInterfaceStyle, text: DynamicTypeSize = .large, testName: String
    ) {
        let isPad = UIDevice.current.userInterfaceIdiom == .pad
        let width: CGFloat = isPad ? 1_024 : 390
        let view =
            page
            .frame(width: width)
            .background(FloodlitColors.background.color)
            .ignoresSafeArea()
            .environment(\.routeMapTiles, false)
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

    @Test("Each run on this device, light and dark", arguments: Sample.allCases)
    func run(sample: Sample) throws {
        try Self.assertPage(sample.view(), style: .light, testName: sample.rawValue)
        try Self.assertPage(sample.view(), style: .dark, testName: sample.rawValue)
    }

    @Test("Each run at the largest accessibility text size", arguments: Sample.allCases)
    func largestText(sample: Sample) throws {
        try Self.assertPage(
            sample.view(), style: .light, text: .accessibility5, testName: "\(sample.rawValue)-largestText")
    }

    @Test("A faster session's result, and the watch's laps")
    func resultAndLaps() throws {
        let planned = try RunsFixture.planned("snapshot-laps")
        let context = RunsFixture.context(planned.store, plan: planned.plan)
        let model = try #require(try RunsLoader.detail(activityId: planned.run, context: context))
        let result = try Self.fasterSession()
        let cards = VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
            RunResultCard(result: result)
            FloodlitCard(title: RunsText.splits, subtitle: RunsText.lapsFromWatch) {
                RunLapTable(laps: model.page.laps, unit: model.page.detail.splitUnit)
            }
        }
        .frame(maxWidth: 720)
        .padding(FloodlitSpacing.screen)
        Self.assertPage(cards, style: .light, testName: "result")
        Self.assertPage(cards, style: .dark, testName: "result")
        Self.assertPage(cards, style: .light, text: .accessibility5, testName: "result-largestText")
    }
}
