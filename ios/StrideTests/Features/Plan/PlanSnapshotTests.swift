import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// Snapshots of Plan (IOS-046): the builder form and the saved plan (header, season strip, caps, ladder and the
/// lanes), on iPhone and iPad, light and dark, and at the largest accessibility Dynamic Type size. The plan is the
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

    /// The lanes and splits in week 6: strip, caps, ladder and this week's days, at the device's width.
    private static func assertLanes(
        on device: Device, style: UIUserInterfaceStyle, size: DynamicTypeSize = .large, testName: String = #function
    ) throws {
        guard runsHere(device) else { return }
        let context = PlanFixture.context(try PlanFixture.storeWithPlan(), at: PlanFixture.midPlan)
        let plan = try #require(try PlanLoader.load(context: context).saved).view
        let week = try #require(plan.currentWeekIndex.map { plan.weeks[$0] })
        let lanes = VStack(alignment: .leading, spacing: Spacing.step4) {
            SeasonStripCard(view: plan)
            if let caps = plan.caps {
                CapsCard(caps: caps)
            }
            if let ladder = plan.ladder {
                PaceLadderCard(ladder: ladder)
            }
            PlanWeekSection(week: week, view: plan)
        }
        .padding(Spacing.step5)
        .frame(width: device.config.size?.width ?? 0)
        .background(BrandColors.background.color)
        assertSnapshot(
            of: styled(lanes, device, style: style, size: size),
            as: .image(
                precision: 0.99, perceptualPrecision: 0.98, layout: .sizeThatFits,
                traits: traits(device, style: style, size: size)),
            testName: testName)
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

    // MARK: - Lanes and splits

    @Test("Lanes in week 6, iPhone, light")
    func lanesIPhoneLight() throws {
        try Self.assertLanes(on: .iPhone, style: .light)
    }

    @Test("Lanes in week 6, iPhone, dark")
    func lanesIPhoneDark() throws {
        try Self.assertLanes(on: .iPhone, style: .dark)
    }

    @Test("Lanes in week 6, iPad, light")
    func lanesIPadLight() throws {
        try Self.assertLanes(on: .iPad, style: .light)
    }

    @Test("Lanes in week 6, iPad, dark")
    func lanesIPadDark() throws {
        try Self.assertLanes(on: .iPad, style: .dark)
    }

    // MARK: - States

    @Test("A screen that could not be read shows its message")
    func failed() throws {
        guard Self.runsHere(.iPhone) else { return }
        let view = PlanMessage(title: PlanText.loadErrorTitle, message: PlanText.loadErrorMessage) {}
        assertSnapshot(
            of: NavigationStack { view },
            as: .image(
                precision: 0.99, perceptualPrecision: 0.98, layout: .device(config: .iPhone13Pro),
                traits: Self.traits(.iPhone, style: .light, size: .large)),
            named: "failed")
    }
}
