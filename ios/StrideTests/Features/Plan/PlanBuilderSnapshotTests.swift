import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// Snapshots of the whole plan builder (IOS-128), down to "Build my plan": what the plan would be, a refused switch, the
/// days a check-in keeps light, and the advice after a yes to a health question.
///
/// Baselines live in `__Snapshots__/` next to this file and are recorded on CI only (the `iOS` workflow's
/// `record-snapshots` input), never by hand.
@MainActor
@Suite("Plan builder snapshots", .serialized, .appCheckInsStayEmpty)
struct PlanBuilderSnapshotTests: PlanSnapshotting {
    /// The form on a device tall enough for all of it.
    private static func assertForm(
        on device: PlanSnapshotDevice, style: UIUserInterfaceStyle, height: CGFloat, size: DynamicTypeSize = .large,
        context: PlanContext? = nil, testName: String = #function, _ change: (PlanModel) -> Void = { _ in }
    ) throws {
        guard runsHere(device) else { return }
        let model = try PlanFixture.formModel(context, change)
        let view = styled(NavigationStack { PlanScreenContent(model: model) }, device, style: style, size: size)
        let width = device.config.size?.width ?? 390
        assertSnapshot(
            of: UIHostingController(rootView: view),
            as: .image(
                on: ViewImageConfig(safeArea: .zero, size: CGSize(width: width, height: height), traits: .init()),
                precision: 0.99, perceptualPrecision: 0.98, traits: traits(device, style: style, size: size)),
            testName: testName)
    }

    private static func race(_ model: PlanModel) {
        model.edit(\.raceDate, "2027-03-07")
        model.edit(\.goalTime, "50:00")
    }

    @Test("A race with a goal time, iPhone, light")
    func raceIPhoneLight() throws {
        try Self.assertForm(on: .iPhone, style: .light, height: 2_400, Self.race)
    }

    @Test("A race with a goal time, iPhone, dark")
    func raceIPhoneDark() throws {
        try Self.assertForm(on: .iPhone, style: .dark, height: 2_400, Self.race)
    }

    @Test("A race with a goal time, iPhone, largest accessibility text size")
    func raceIPhoneAccessibility5() throws {
        try Self.assertForm(on: .iPhone, style: .light, height: 8_000, size: .accessibility5, Self.race)
    }

    @Test("A race with a goal time, iPad, light")
    func raceIPadLight() throws {
        try Self.assertForm(on: .iPad, style: .light, height: 2_200, Self.race)
    }

    @Test("A race with a goal time, iPad, dark")
    func raceIPadDark() throws {
        try Self.assertForm(on: .iPad, style: .dark, height: 2_200, Self.race)
    }

    @Test("A marathon whose longer long runs do not fit, iPhone")
    func marathonIPhone() throws {
        try Self.assertForm(on: .iPhone, style: .light, height: 2_800) { model in
            model.setDistance(.marathon)
            model.edit(\.raceDate, "2027-05-30")
        }
    }

    @Test("Days kept light after a yes to a health question, iPhone")
    func lightDaysIPhone() throws {
        var context = PlanFixture.context(try PlanFixture.store())
        context.asksForDoctor = { true }
        let store = try #require(context.store())
        try context.checkIns.answer(
            PainReport(area: .knee, severity: .moderate, changesStride: true), in: store, clock: context.clock)
        try Self.assertForm(on: .iPhone, style: .dark, height: 3_200, context: context, Self.race)
    }
}
