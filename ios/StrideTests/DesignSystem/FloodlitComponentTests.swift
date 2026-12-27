import SwiftUI
import Testing
import UIKit

@testable import Stride

/// How the Floodlit components behave (IOS-110): nothing moves with Reduce Motion on, everything you press is at least
/// 44 points high at every text size, and numbers grow with the text without leaving the screen.
@MainActor
@Suite("Floodlit components")
struct FloodlitComponentTests {
    @Test("With Reduce Motion every spring and timed move is a plain cut")
    func reducedMotion() {
        func animations(_ motion: StrideMotion) -> [Animation?] {
            [
                motion.spatial, motion.spatialFast, motion.effects, motion.timed(),
                motion.timed(MotionTokens.routeDraw), SkeletonBlock.pulse(motion),
                HeroNumber.roll(animatesChanges: true, motion: motion),
            ]
        }
        #expect(animations(StrideMotion(isReduced: true)).allSatisfy { $0 == nil })
        #expect(animations(StrideMotion(isReduced: false)).allSatisfy { $0 != nil })
        #expect(HeroNumber.roll(animatesChanges: false, motion: StrideMotion(isReduced: false)) == nil)
    }

    @Test("Motion follows the system's setting unless a test overrides it")
    func motionEnvironment() {
        var environment = EnvironmentValues()
        #expect(environment.strideMotion.isReduced == environment.accessibilityReduceMotion)
        environment.reduceMotionOverride = true
        #expect(environment.strideMotion.isReduced)
        environment.reduceMotionOverride = false
        #expect(!environment.strideMotion.isReduced)
    }

    @Test("The springs are the tokens' springs")
    func springs() {
        let motion = StrideMotion(isReduced: false)
        #expect(motion.spatial == Animation.spring(response: 0.3223, dampingFraction: 0.8))
        #expect(motion.timed() == Animation.easeInOut(duration: 0.3))
    }

    @Test("Each haptic is the system's own for its meaning")
    func haptics() {
        #expect(StrideHaptic.tick.feedback == .selection)
        #expect(StrideHaptic.confirm.feedback == .success)
        #expect(StrideHaptic.reject.feedback == .error)
        #expect(StrideHaptic.toggle(isOn: true).feedback != StrideHaptic.toggle(isOn: false).feedback)
    }

    /// The size a view takes when it is offered `width` and as much height as it likes.
    private static func size(of view: some View, width: CGFloat, text: DynamicTypeSize = .large) -> CGSize {
        let controller = UIHostingController(rootView: view.environment(\.dynamicTypeSize, text).ignoresSafeArea())
        return controller.sizeThatFits(in: CGSize(width: width, height: 10_000))
    }

    @Test(
        "Everything you press is at least 44 points high and wide",
        arguments: [DynamicTypeSize.xSmall, .accessibility5])
    func hitTargets(text: DynamicTypeSize) {
        let segments = [
            SwitchSegment(value: 1, label: "4W", id: "four"), SwitchSegment(value: 2, label: "1Y", id: "year"),
        ]
        let controls: [(String, AnyView)] = [
            ("primary", AnyView(StrideButton("OK") {})),
            ("tonal", AnyView(StrideButton("OK", kind: .tonal) {})),
            ("text", AnyView(StrideButton("OK", kind: .text) {})),
            ("loading", AnyView(StrideButton("OK", isLoading: true) {})),
            ("hero", AnyView(HeroButton("OK") {})),
            ("quiet hero", AnyView(HeroButton("OK", isQuiet: true) {})),
            ("switch", AnyView(FloodlitSwitch(segments: segments, selected: 1, groupLabel: "Range") { _ in })),
            ("chip", AnyView(ChoiceChips([segments[0]], selected: nil, groupLabel: "Range") { _ in })),
            ("tile", AnyView(ActionTile("Go", icon: .brand(.watch)) {})),
            ("check", AnyView(ChecklistRow("Go", isChecked: false) { _ in })),
            ("link", AnyView(LinkRow("Go") {})),
        ]
        for (name, control) in controls {
            let size = Self.size(of: control, width: 320, text: text)
            #expect(size.height >= 44, "\(name): \(size)")
            #expect(size.width >= 44, "\(name): \(size)")
        }
    }

    @Test("A hero number grows with the text and never gets wider than its room")
    func heroNumberFits() {
        let small = Self.size(of: HeroNumber(value: "26", unit: "km"), width: 340)
        let large = Self.size(of: HeroNumber(value: "26", unit: "km"), width: 340, text: .accessibility5)
        #expect(large.height > small.height * 1.3)
        for text in [DynamicTypeSize.large, .accessibility5] {
            let long = Self.size(of: HeroNumber(value: "13:28:41 to 14:02:15"), width: 280, text: text)
            #expect(long.width <= 280.5, "\(text): \(long)")
        }
        // The height is the digits', not the font's whole line of 1.2 times its size.
        #expect(small.height < NumeralScale.hero.size)
        #expect(small.height > NumeralScale.hero.size * 0.7)
    }

    /// As high as the height its content gives up when it is offered only half of what it needs.
    private struct LostHeight: Layout {
        func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
            guard let content = subviews.first else { return .zero }
            let natural = content.sizeThatFits(ProposedViewSize(width: proposal.width, height: nil))
            let half = ProposedViewSize(width: proposal.width, height: natural.height / 2)
            return CGSize(width: natural.width, height: natural.height - content.sizeThatFits(half).height)
        }

        func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
            subviews.first?.place(at: bounds.origin, proposal: ProposedViewSize(width: bounds.width, height: nil))
        }
    }

    @Test("A component keeps its height when it is offered less, so no text shrinks or is cut")
    func componentsKeepTheirHeight() {
        let components: [(String, AnyView)] = [
            ("hero", AnyView(StrideHero(tag: "Today", title: "Long run", number: HeroNumber(value: "26")))),
            ("tag", AnyView(LeanTag(text: "Today"))),
            ("card", AnyView(FloodlitCard(title: "Last run") { StatRow([StatItem(label: "Form", value: "+6")]) })),
            ("tile", AnyView(FloodlitStatTile(label: "Form", value: "+6"))),
            ("button", AnyView(StrideButton("A label that takes more than one line here") {})),
            ("notice", AnyView(NoticeCard(title: "Paused", text: "Answer again later.", icon: .system("link")))),
            ("empty", AnyView(EmptyState(title: "No runs yet", message: "Connect Garmin to see your training."))),
        ]
        for (name, component) in components {
            let lost = Self.size(of: LostHeight { component }, width: 240).height
            #expect(lost < 0.5, "\(name) gives up \(lost) points")
        }
    }

    @Test("The samples show every hero tone and button the design has")
    func samplesAreComplete() {
        #expect(HeroTone.allCases.count == 4)
        #expect(StrideButtonKind.allCases.count == 5)
        #expect(!FloodlitShowcaseScreen.isRequested, "a normal launch never shows the samples")
    }
}
