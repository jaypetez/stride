import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// Snapshots of Plan (IOS-046, IOS-124): the builder form, the saved plan's three pages, the days a check-in holds and
/// the stop, on iPhone and iPad, light and dark, and at the largest accessibility Dynamic Type size. The plan is the
/// engine's 10K plan from the shared demo season on a pinned day.
///
/// Baselines live in `__Snapshots__/` next to this file and are recorded on CI only (the `iOS` workflow's
/// `record-snapshots` input), never by hand.
@MainActor
@Suite("Plan snapshots", .serialized)
struct PlanSnapshotTests {
    /// Every snapshot renders at 2x, whatever the simulator's own screen scale.
    private static let displayScale: CGFloat = 2

    private enum Device {
        case iPhone
        case iPad

        var config: ViewImageConfig {
            switch self {
            case .iPhone: .iPhone13Pro
            case .iPad: .iPadPro12_9(.portrait)
            }
        }

        var idiom: UIUserInterfaceIdiom {
            switch self {
            case .iPhone: .phone
            case .iPad: .pad
            }
        }

        var sizeClass: UserInterfaceSizeClass {
            switch self {
            case .iPhone: .compact
            case .iPad: .regular
            }
        }
    }

    private static func traits(
        _ device: Device, style: UIUserInterfaceStyle, size: DynamicTypeSize
    ) -> UITraitCollection {
        UITraitCollection { traits in
            traits.userInterfaceStyle = style
            traits.preferredContentSizeCategory = UIContentSizeCategory(size)
            traits.displayScale = displayScale
            traits.horizontalSizeClass = UIUserInterfaceSizeClass(device.sizeClass)
        }
    }

    /// Each configuration is compared on its own simulator only: text renders slightly differently on the other.
    private static func runsHere(_ device: Device) -> Bool {
        device.idiom == UIDevice.current.userInterfaceIdiom
    }

    private static func styled(
        _ view: some View, _ device: Device, style: UIUserInterfaceStyle, size: DynamicTypeSize
    ) -> some View {
        view
            .environment(\.horizontalSizeClass, device.sizeClass)
            .environment(\.colorScheme, style == .dark ? .dark : .light)
            .environment(\.dynamicTypeSize, size)
    }

    /// The whole screen as the device shows it.
    private static func assertScreen(
        _ model: PlanModel, on device: Device, style: UIUserInterfaceStyle, size: DynamicTypeSize = .large,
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

    /// The plan in week 6, on `segment`.
    private static func assertPage(
        _ segment: PlanSegment, on device: Device, style: UIUserInterfaceStyle, size: DynamicTypeSize = .large,
        testName: String = #function
    ) throws {
        guard runsHere(device) else { return }
        let context = PlanFixture.context(try PlanFixture.storeWithPlan(), at: PlanFixture.midPlan)
        let model = PlanModel(snapshot: try PlanLoader.load(context: context), context: context)
        model.segment = segment
        assertScreen(model, on: device, style: style, size: size, testName: testName)
    }

    /// The demo season's plan after `symptom`.
    private static func assertHeld(
        _ symptom: CheckInSymptom, on device: Device, style: UIUserInterfaceStyle, size: DynamicTypeSize = .large,
        testName: String = #function
    ) throws {
        guard runsHere(device) else { return }
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let checkIns = CheckInStore()
        try checkIns.answer(symptom, fixture.store.mode, clock: fixture.clock)
        let context = SessionFixture.context(fixture, checkIns)
        let model = PlanModel(snapshot: try PlanLoader.load(context: context), context: context)
        assertScreen(model, on: device, style: style, size: size, testName: testName)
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

    // MARK: - Pages

    @Test("This week in week 6, iPhone, light")
    func weekIPhoneLight() throws {
        try Self.assertPage(.week, on: .iPhone, style: .light)
    }

    @Test("This week in week 6, iPhone, dark")
    func weekIPhoneDark() throws {
        try Self.assertPage(.week, on: .iPhone, style: .dark)
    }

    @Test("This week in week 6, iPad, light")
    func weekIPadLight() throws {
        try Self.assertPage(.week, on: .iPad, style: .light)
    }

    @Test("This week in week 6, iPad, dark")
    func weekIPadDark() throws {
        try Self.assertPage(.week, on: .iPad, style: .dark)
    }

    @Test("Season in week 6, iPhone, light")
    func seasonIPhoneLight() throws {
        try Self.assertPage(.season, on: .iPhone, style: .light)
    }

    @Test("Season in week 6, iPhone, dark")
    func seasonIPhoneDark() throws {
        try Self.assertPage(.season, on: .iPhone, style: .dark)
    }

    @Test("Season in week 6, iPad, light")
    func seasonIPadLight() throws {
        try Self.assertPage(.season, on: .iPad, style: .light)
    }

    @Test("Season in week 6, iPad, dark")
    func seasonIPadDark() throws {
        try Self.assertPage(.season, on: .iPad, style: .dark)
    }

    @Test("Paces in week 6, iPhone, light")
    func pacesIPhoneLight() throws {
        try Self.assertPage(.paces, on: .iPhone, style: .light)
    }

    @Test("Paces in week 6, iPhone, dark")
    func pacesIPhoneDark() throws {
        try Self.assertPage(.paces, on: .iPhone, style: .dark)
    }

    @Test("Paces in week 6, iPad, light")
    func pacesIPadLight() throws {
        try Self.assertPage(.paces, on: .iPad, style: .light)
    }

    @Test("Paces in week 6, iPad, dark")
    func pacesIPadDark() throws {
        try Self.assertPage(.paces, on: .iPad, style: .dark)
    }

    @Test("This week in week 6, iPhone, largest accessibility text size")
    func weekIPhoneAccessibility5() throws {
        try Self.assertPage(.week, on: .iPhone, style: .light, size: .accessibility5)
    }

    // MARK: - Check-ins

    @Test("Days a fever holds, iPhone, light")
    func feverIPhoneLight() throws {
        try Self.assertHeld(.systemic, on: .iPhone, style: .light)
    }

    @Test("Days a fever holds, iPad, dark")
    func feverIPadDark() throws {
        try Self.assertHeld(.systemic, on: .iPad, style: .dark)
    }

    @Test("A stop, iPhone, light")
    func stopIPhoneLight() throws {
        try Self.assertHeld(.cardiac, on: .iPhone, style: .light)
    }

    @Test("A stop, iPhone, largest accessibility text size")
    func stopIPhoneAccessibility5() throws {
        try Self.assertHeld(.cardiac, on: .iPhone, style: .dark, size: .accessibility5)
    }

    @Test("A stop, iPad, dark")
    func stopIPadDark() throws {
        try Self.assertHeld(.cardiac, on: .iPad, style: .dark)
    }

    /// The list of what was changed to keep a plan safe.
    private static func assertSafety(
        on device: Device, style: UIUserInterfaceStyle, size: DynamicTypeSize = .large, testName: String = #function
    ) throws {
        guard runsHere(device) else { return }
        let sheet = PlanSafetySheet(lines: try PlanSeasonTests.lines()) {}
        assertSnapshot(
            of: UIHostingController(rootView: styled(sheet, device, style: style, size: size)),
            as: .image(
                on: device.config, precision: 0.99, perceptualPrecision: 0.98,
                traits: traits(device, style: style, size: size)),
            testName: testName)
    }

    @Test("Changed to keep you safe, iPhone, light")
    func safetyIPhoneLight() throws {
        try Self.assertSafety(on: .iPhone, style: .light)
    }

    @Test("Changed to keep you safe, iPhone, largest accessibility text size")
    func safetyIPhoneAccessibility5() throws {
        try Self.assertSafety(on: .iPhone, style: .light, size: .accessibility5)
    }

    @Test("Changed to keep you safe, iPad, dark")
    func safetyIPadDark() throws {
        try Self.assertSafety(on: .iPad, style: .dark)
    }

    @Test("Season in week 6, iPhone, largest accessibility text size")
    func seasonIPhoneAccessibility5() throws {
        try Self.assertPage(.season, on: .iPhone, style: .light, size: .accessibility5)
    }

    @Test("The form after a delete offers the plan back")
    func formAfterDelete() throws {
        guard Self.runsHere(.iPhone) else { return }
        let store = try PlanFixture.storeWithPlan()
        try store.deletePlanForUndo()
        let context = PlanFixture.context(store)
        let model = PlanModel(snapshot: try PlanLoader.load(context: context), context: context)
        Self.assertScreen(model, on: .iPhone, style: .light)
    }

    // MARK: - States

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
