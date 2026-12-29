import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// Snapshots of the saved plan's pages (IOS-124, IOS-125, IOS-127): This week, Season and Paces in week 6, the days a
/// check-in holds, the stop, and the sheets, on iPhone and iPad, light and dark, and at the largest text.
///
/// Baselines live in `__Snapshots__/` next to this file and are recorded on CI only (the `iOS` workflow's
/// `record-snapshots` input), never by hand.
@MainActor
@Suite("Plan page snapshots", .serialized, .appCheckInsStayEmpty)
struct PlanPageSnapshotTests: PlanSnapshotting {
    /// The whole screen as the device shows it.
    private static func assertScreen(
        _ model: PlanModel, on device: PlanSnapshotDevice, style: UIUserInterfaceStyle,
        size: DynamicTypeSize = .large, testName: String = #function
    ) {
        let view = styled(NavigationStack { PlanScreenContent(model: model) }, device, style: style, size: size)
        assertSnapshot(
            of: UIHostingController(rootView: view),
            as: .image(
                on: device.config, precision: 0.99, perceptualPrecision: 0.98,
                traits: traits(device, style: style, size: size)),
            testName: testName)
    }

    /// The plan in week 6, on `segment`.
    private static func assertPage(
        _ segment: PlanSegment, on device: PlanSnapshotDevice, style: UIUserInterfaceStyle,
        size: DynamicTypeSize = .large, testName: String = #function
    ) throws {
        guard runsHere(device) else { return }
        let context = PlanFixture.context(try PlanFixture.storeWithPlan(), at: PlanFixture.midPlan)
        let model = PlanModel(snapshot: try PlanLoader.load(context: context), context: context)
        model.segment = segment
        assertScreen(model, on: device, style: style, size: size, testName: testName)
    }

    /// The demo season's plan after `symptom`.
    private static func assertHeld(
        _ symptom: CheckInSymptom, on device: PlanSnapshotDevice, style: UIUserInterfaceStyle,
        size: DynamicTypeSize = .large, testName: String = #function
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
        on device: PlanSnapshotDevice, style: UIUserInterfaceStyle,
        size: DynamicTypeSize = .large, testName: String = #function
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

    /// A page from top to bottom at the largest text size: the screen's own picture ends after the first card or two.
    @Test("Whole page, iPhone, largest accessibility text size", arguments: PlanSegment.allCases)
    func wholePageAccessibility5(segment: PlanSegment) throws {
        guard Self.runsHere(.iPhone) else { return }
        let context = PlanFixture.context(try PlanFixture.storeWithPlan(), at: PlanFixture.midPlan)
        let model = PlanModel(snapshot: try PlanLoader.load(context: context), context: context)
        model.segment = segment
        let saved = try #require(model.snapshot?.saved)
        let view = PlanPagesView(model: model, saved: saved, page: try #require(saved.page)) {}
        assertSnapshot(
            of: UIHostingController(rootView: Self.styled(view, .iPhone, style: .light, size: .accessibility5)),
            as: .image(
                // Higher than the pages, and under the 16,384 pixels a picture can have at 2x.
                on: ViewImageConfig(
                    safeArea: .zero, size: CGSize(width: 390, height: 7_000), traits: UITraitCollection()),
                precision: 0.99, perceptualPrecision: 0.98,
                traits: Self.traits(.iPhone, style: .light, size: .accessibility5)),
            named: segment.rawValue)
    }

    // MARK: - Paces

    /// The Paces view in the heat, with a time trial and what its change did.
    private static func assertHeat(
        on device: PlanSnapshotDevice, style: UIUserInterfaceStyle,
        size: DynamicTypeSize = .large, testName: String = #function
    ) throws {
        guard runsHere(device) else { return }
        let store = try PlanFixture.storeWithPlan()
        let trial = TimeTrial(id: "tt", date: "2027-01-16", distanceM: 5_000, timeSec: 1_180)
        try store.saveTimeTrial(TimeTrialRecord(trial, createdAt: "2027-01-16T10:00:00Z"))
        let context = PlanFixture.context(store, at: PlanFixture.midPlan)
        let model = PlanModel(snapshot: try PlanLoader.load(context: context), context: context)
        model.segment = .paces
        model.setHeat(true)
        model.pacing.notice = .saved
        guard let saved = model.snapshot?.saved else { return }
        // The page alone, so all of it is in the picture.
        let page = FloodlitPage { PlanPacesPageView(model: model, saved: saved) {} }
            .background(FloodlitColors.background.color)
        assertSnapshot(
            of: UIHostingController(rootView: styled(page, device, style: style, size: size)),
            as: .image(
                on: ViewImageConfig(
                    safeArea: .zero, size: CGSize(width: device.config.size?.width ?? 390, height: 1_900),
                    traits: UITraitCollection()),
                precision: 0.99, perceptualPrecision: 0.98, traits: traits(device, style: style, size: size)),
            testName: testName)
    }

    @Test("Paces in the heat with a time trial, iPhone, light")
    func heatIPhoneLight() throws {
        try Self.assertHeat(on: .iPhone, style: .light)
    }

    @Test("Paces in the heat with a time trial, iPhone, dark")
    func heatIPhoneDark() throws {
        try Self.assertHeat(on: .iPhone, style: .dark)
    }

    @Test("Paces in the heat with a time trial, iPad, light")
    func heatIPadLight() throws {
        try Self.assertHeat(on: .iPad, style: .light)
    }

    @Test("Paces in week 6, iPhone, largest accessibility text size")
    func pacesIPhoneAccessibility5() throws {
        try Self.assertPage(.paces, on: .iPhone, style: .light, size: .accessibility5)
    }

    /// The time-trial form with a time that is refused.
    private static func assertTrial(
        on device: PlanSnapshotDevice, style: UIUserInterfaceStyle,
        size: DynamicTypeSize = .large, testName: String = #function
    ) throws {
        guard runsHere(device) else { return }
        let context = PlanFixture.context(try PlanFixture.storeWithPlan(), at: PlanFixture.midPlan)
        let model = PlanModel(snapshot: try PlanLoader.load(context: context), context: context)
        model.openTrial()
        model.editTrial {
            $0.time = "fast"
            $0.tempC = 24
        }
        model.pacing.form?.error = "Enter your time as mm:ss or h:mm:ss."
        guard let form = model.pacing.form, let snapshot = model.snapshot else { return }
        let sheet = TimeTrialSheet(form: form, today: snapshot.today, units: snapshot.units, model: model)
        assertSnapshot(
            of: UIHostingController(rootView: styled(sheet, device, style: style, size: size)),
            as: .image(
                on: device.config, precision: 0.99, perceptualPrecision: 0.98,
                traits: traits(device, style: style, size: size)),
            testName: testName)
    }

    @Test("The time-trial form, iPhone, light")
    func trialIPhoneLight() throws {
        try Self.assertTrial(on: .iPhone, style: .light)
    }

    @Test("The time-trial form, iPhone, largest accessibility text size")
    func trialIPhoneAccessibility5() throws {
        try Self.assertTrial(on: .iPhone, style: .light, size: .accessibility5)
    }

    @Test("The time-trial form, iPad, dark")
    func trialIPadDark() throws {
        try Self.assertTrial(on: .iPad, style: .dark)
    }
}
