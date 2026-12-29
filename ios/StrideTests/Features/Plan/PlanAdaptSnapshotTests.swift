import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// Snapshots of the adaptive plan (IOS-047): the plan after "Re-plan now" and a mark, with the plan-changes banner
/// opening this week and each session's status, on iPhone and iPad, light and dark, and at the largest accessibility
/// Dynamic Type size; and the illness check-in with its result and with the safety stop.
///
/// Baselines live in `__Snapshots__/` next to this file and are recorded on CI only (the `iOS` workflow's
/// `record-snapshots` input), never by hand.
@MainActor
@Suite("Adaptive plan snapshots", .serialized, .appCheckInsStayEmpty)
struct PlanAdaptSnapshotTests {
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
            // The bars grow in: without this a picture shows them half way.
            .environment(\.reduceMotionOverride, true)
    }

    /// The plan on the adaptive plan's day after "Re-plan now" and a skipped session.
    private static func adaptedModel() async throws -> PlanModel {
        let (_, context) = try PlanFixture.adaptStore("snapshot")
        let model = PlanModel(context: context)
        await model.load()
        await model.replanNow()
        let view = try #require(model.snapshot?.saved).view
        let week = try #require(view.currentWeekIndex.map { view.weeks[$0] })
        let key = week.days.flatMap(\.sessions).compactMap(\.progressKey).first
        if let key {
            await model.mark(key, action: .skipped)
        }
        return model
    }

    private static func assertScreen(
        on device: Device, style: UIUserInterfaceStyle, size: DynamicTypeSize = .large, testName: String = #function
    ) async throws {
        guard runsHere(device) else { return }
        let model = try await adaptedModel()
        let view = styled(NavigationStack { PlanScreenContent(model: model) }, device, style: style, size: size)
        assertSnapshot(
            of: UIHostingController(rootView: view),
            as: .image(
                on: device.config, precision: 0.99, perceptualPrecision: 0.98,
                traits: traits(device, style: style, size: size)),
            testName: testName)
    }

    private static func assertCheckIn(
        _ symptom: CheckInSymptom, style: UIUserInterfaceStyle, size: DynamicTypeSize = .large,
        testName: String = #function
    ) async throws {
        guard runsHere(.iPhone) else { return }
        let (_, context) = try PlanFixture.adaptStore("check-in")
        let model = PlanModel(context: context)
        await model.load()
        model.setCheckInOpen(true)
        await model.runCheckIn(symptom)
        let sheet = CheckInSheet(state: model.checkIn)
        assertSnapshot(
            of: UIHostingController(rootView: styled(sheet, .iPhone, style: style, size: size)),
            as: .image(
                on: Device.iPhone.config, precision: 0.99, perceptualPrecision: 0.98,
                traits: traits(.iPhone, style: style, size: size)),
            testName: testName)
    }

    /// The pain topic as `act` leaves it.
    private static func assertPain(
        style: UIUserInterfaceStyle, size: DynamicTypeSize = .large, testName: String = #function,
        act: (PlanModel) async -> Void
    ) async throws {
        guard runsHere(.iPhone) else { return }
        let (_, context) = try PlanFixture.adaptStore("check-in-pain")
        let model = PlanModel(context: context)
        await model.load()
        model.setCheckInOpen(true, topic: .pain)
        await act(model)
        assertSnapshot(
            of: UIHostingController(
                rootView: styled(CheckInSheet(state: model.checkIn), .iPhone, style: style, size: size)),
            as: .image(
                on: Device.iPhone.config, precision: 0.99, perceptualPrecision: 0.98,
                traits: traits(.iPhone, style: style, size: size)),
            testName: testName)
    }

    @Test("Pain check-in, the form, light")
    func painFormLight() async throws {
        try await Self.assertPain(style: .light) {
            $0.checkIn.form = PainForm(severity: .moderate, area: .knee, duration: .days)
        }
    }

    @Test("Pain check-in, the advice, dark")
    func painAdviceDark() async throws {
        try await Self.assertPain(style: .dark) {
            $0.checkIn.form = PainForm(severity: .severe, area: .knee)
            await $0.runPain()
        }
    }

    @Test("Pain check-in, the question about a warning sign, light")
    func painQuestionLight() async throws {
        try await Self.assertPain(style: .light) {
            $0.checkIn.form = PainForm(severity: .mild, area: .knee, note: "I fainted on Tuesday")
            await $0.runPain()
        }
    }

    @Test("Pain check-in, the question at the largest text size")
    func painQuestionLargestText() async throws {
        try await Self.assertPain(style: .dark, size: .accessibility5) {
            $0.checkIn.form = PainForm(severity: .mild, area: .knee, note: "I fainted on Tuesday")
            await $0.runPain()
        }
    }

    @Test("Energy check-in, light")
    func energyLight() async throws {
        try await Self.assertPain(style: .light) {
            $0.checkIn.topic = .energy
            await $0.saveFeel(energy: 4, soreness: 2, stress: 3)
        }
    }

    // MARK: - The adapted plan

    @Test("Adapted plan, iPhone, light")
    func adaptedIPhoneLight() async throws {
        try await Self.assertScreen(on: .iPhone, style: .light)
    }

    @Test("Adapted plan, iPhone, dark")
    func adaptedIPhoneDark() async throws {
        try await Self.assertScreen(on: .iPhone, style: .dark)
    }

    @Test("Adapted plan, iPhone, largest accessibility text size")
    func adaptedIPhoneAccessibility5() async throws {
        try await Self.assertScreen(on: .iPhone, style: .light, size: .accessibility5)
    }

    @Test("Adapted plan, iPad, light")
    func adaptedIPadLight() async throws {
        try await Self.assertScreen(on: .iPad, style: .light)
    }

    @Test("Adapted plan, iPad, dark")
    func adaptedIPadDark() async throws {
        try await Self.assertScreen(on: .iPad, style: .dark)
    }

    @Test("Adapted plan, iPad, largest accessibility text size")
    func adaptedIPadAccessibility5() async throws {
        try await Self.assertScreen(on: .iPad, style: .light, size: .accessibility5)
    }

    // MARK: - Check-in

    @Test("Check-in with a head cold, iPhone, light")
    func checkInHeadColdLight() async throws {
        try await Self.assertCheckIn(.aboveNeck, style: .light)
    }

    @Test("Check-in with a head cold, iPhone, dark")
    func checkInHeadColdDark() async throws {
        try await Self.assertCheckIn(.aboveNeck, style: .dark)
    }

    @Test("Check-in stopped by a red flag, iPhone, largest accessibility text size")
    func checkInStopAccessibility5() async throws {
        try await Self.assertCheckIn(.cardiac, style: .light, size: .accessibility5)
    }
}
