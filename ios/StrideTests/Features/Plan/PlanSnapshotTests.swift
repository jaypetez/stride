import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// Snapshots of Plan (IOS-046, IOS-124): the builder form and the saved plan, on iPhone and iPad, light and dark, and at
/// the largest text. The plan is the engine's 10K plan from the shared demo season on a pinned day.
///
/// Baselines live in `__Snapshots__/` next to this file and are recorded on CI only (the `iOS` workflow's
/// `record-snapshots` input), never by hand.
@MainActor
@Suite("Plan snapshots", .serialized)
struct PlanSnapshotTests: PlanSnapshotting {
    /// The whole screen as the device shows it.
    private static func assertScreen(
        _ model: PlanModel, on device: PlanSnapshotDevice, style: UIUserInterfaceStyle, size: DynamicTypeSize = .large,
        testName: String = #function
    ) {
        let view = styled(NavigationStack { PlanScreenContent(model: model) }, device, style: style, size: size)
        assertSnapshot(
            of: UIHostingController(rootView: view),
            as: .image(
                on: device.config, precision: 0.99, perceptualPrecision: 0.98,
                traits: traits(device, style: style, size: size)),
            testName: testName)
    }

    private static func formModel() throws -> PlanModel {
        let context = PlanFixture.context(try PlanFixture.store())
        return PlanModel(snapshot: try PlanLoader.load(context: context), context: context)
    }

    private static func planModel() throws -> PlanModel {
        let context = PlanFixture.context(try PlanFixture.storeWithPlan())
        return PlanModel(snapshot: try PlanLoader.load(context: context), context: context)
    }

    // MARK: - Form

    @Test("Form, iPhone, light")
    func formIPhoneLight() throws {
        guard Self.runsHere(.iPhone) else { return }
        Self.assertScreen(try Self.formModel(), on: .iPhone, style: .light)
    }

    @Test("Form, iPhone, dark")
    func formIPhoneDark() throws {
        guard Self.runsHere(.iPhone) else { return }
        Self.assertScreen(try Self.formModel(), on: .iPhone, style: .dark)
    }

    @Test("Form, iPhone, largest accessibility text size")
    func formIPhoneAccessibility5() throws {
        guard Self.runsHere(.iPhone) else { return }
        Self.assertScreen(try Self.formModel(), on: .iPhone, style: .light, size: .accessibility5)
    }

    @Test("Form, iPad, light")
    func formIPadLight() throws {
        guard Self.runsHere(.iPad) else { return }
        Self.assertScreen(try Self.formModel(), on: .iPad, style: .light)
    }

    @Test("Form, iPad, dark")
    func formIPadDark() throws {
        guard Self.runsHere(.iPad) else { return }
        Self.assertScreen(try Self.formModel(), on: .iPad, style: .dark)
    }

    @Test("Form, iPad, largest accessibility text size")
    func formIPadAccessibility5() throws {
        guard Self.runsHere(.iPad) else { return }
        Self.assertScreen(try Self.formModel(), on: .iPad, style: .light, size: .accessibility5)
    }

    @Test("Build form with the demo season's seed, iPhone")
    func buildFormIPhone() throws {
        guard Self.runsHere(.iPhone) else { return }
        let model = try Self.formModel()
        model.setKind(.build)
        Self.assertScreen(model, on: .iPhone, style: .light)
    }

    // MARK: - Plan

    @Test("Plan, iPhone, light")
    func planIPhoneLight() throws {
        guard Self.runsHere(.iPhone) else { return }
        Self.assertScreen(try Self.planModel(), on: .iPhone, style: .light)
    }

    @Test("Plan, iPhone, dark")
    func planIPhoneDark() throws {
        guard Self.runsHere(.iPhone) else { return }
        Self.assertScreen(try Self.planModel(), on: .iPhone, style: .dark)
    }

    @Test("Plan, iPhone, largest accessibility text size")
    func planIPhoneAccessibility5() throws {
        guard Self.runsHere(.iPhone) else { return }
        Self.assertScreen(try Self.planModel(), on: .iPhone, style: .light, size: .accessibility5)
    }

    @Test("Plan, iPad, light")
    func planIPadLight() throws {
        guard Self.runsHere(.iPad) else { return }
        Self.assertScreen(try Self.planModel(), on: .iPad, style: .light)
    }

    @Test("Plan, iPad, dark")
    func planIPadDark() throws {
        guard Self.runsHere(.iPad) else { return }
        Self.assertScreen(try Self.planModel(), on: .iPad, style: .dark)
    }

    @Test("Plan, iPad, largest accessibility text size")
    func planIPadAccessibility5() throws {
        guard Self.runsHere(.iPad) else { return }
        Self.assertScreen(try Self.planModel(), on: .iPad, style: .light, size: .accessibility5)
    }

    // MARK: - States

    @Test("The form after a delete offers the plan back")
    func formAfterDelete() throws {
        guard Self.runsHere(.iPhone) else { return }
        let store = try PlanFixture.storeWithPlan()
        try store.deletePlanForUndo()
        let context = PlanFixture.context(store)
        let model = PlanModel(snapshot: try PlanLoader.load(context: context), context: context)
        Self.assertScreen(model, on: .iPhone, style: .light)
    }

    @Test("A screen that could not be read shows its message")
    func failed() async throws {
        guard Self.runsHere(.iPhone) else { return }
        let store = try PlanFixture.store()
        try store.savePlan(id: "broken", json: "{}", keepingPrevious: false)
        let model = PlanModel(context: PlanFixture.context(store))
        await model.load()
        Self.assertScreen(model, on: .iPhone, style: .light)
    }
}
