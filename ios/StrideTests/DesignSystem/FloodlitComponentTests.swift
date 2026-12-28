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
    static func size(of view: some View, width: CGFloat, text: DynamicTypeSize = .large) -> CGSize {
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

    /// How many points of its height a view gives up when it is offered only half of it.
    static func lostHeight(of view: some View, width: CGFloat) -> CGFloat {
        size(of: LostHeight { view }, width: width).height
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
            let lost = Self.lostHeight(of: component, width: 240)
            #expect(lost < 0.5, "\(name) gives up \(lost) points")
        }
    }

    @Test("Tiles side by side are equally high, and a tile on its own is as high as its texts")
    func tilesShareTheirRowsHeight() {
        let tiles: [(String, AnyView)] = [
            ("stat", AnyView(FloodlitStatTile(label: "Pace", value: "5:19", unit: "/km"))),
            ("action", AnyView(ActionTile("Ask coach", icon: .brand(.lightning)) {})),
        ]
        for (name, tile) in tiles {
            let alone = Self.size(of: tile, width: 160).height
            #expect(alone < 200, "\(name) alone: \(alone)")
            let controller = UIHostingController(rootView: tile.environment(\.fillsRowHeight, true).ignoresSafeArea())
            let inRow = controller.sizeThatFits(in: CGSize(width: 160, height: 400)).height
            #expect(abs(inRow - 400) < 0.5, "\(name) in a row: \(inRow)")
        }
        let pair = SideBySide {
            FloodlitStatTile(label: "Pace", value: "5:19", unit: "/km")
            FloodlitStatTile(label: "Pace", value: "5:19", unit: "/km", caption: "Best")
        }
        let tallest = Self.size(of: FloodlitStatTile(label: "Pace", value: "5:19", caption: "Best"), width: 160).height
        #expect(abs(Self.size(of: pair, width: 332).height - tallest) < 0.5)
    }

    @Test("A pace in a sentence never breaks after its slash")
    func pacesStayWhole() {
        #expect(UnitText.unbroken("16 km at 4:58 /km") == "16 km at 4:58\u{00A0}/\u{FEFF}km")
        #expect(UnitText.unbroken("7:59/mi, then rest") == "7:59/\u{FEFF}mi, then rest")
        #expect(UnitText.unbroken("Run and/or walk") == "Run and/or walk")
        // There is room for the line up to the slash, but not for "km": the whole pace goes to the second line.
        let font = StrideFont.body(TypeScale.small)
        let slash = Self.size(of: Text(verbatim: "An easy run at 4:58 /").font(font), width: 300)
        let wrapped = Self.size(of: UnitText("An easy run at 4:58 /km").font(font), width: slash.width + 2)
        #expect(wrapped.width < slash.width - 10, "\(wrapped) of \(slash)")
        #expect(wrapped.height > slash.height * 1.5, "\(wrapped) of \(slash)")
    }

    @Test("An avatar shows two initials, or a question mark without a name")
    func initials() {
        #expect(Avatar.initials(of: "Sam Rivers") == "SR")
        #expect(Avatar.initials(of: "  éva  van der Berg ") == "ÉV")
        #expect(Avatar.initials(of: "sam") == "S")
        #expect(Avatar.initials(of: " ") == "?")
    }

    @Test("An avatar grows with the text")
    func avatarGrows() {
        let small = Self.size(of: Avatar(name: "Sam Rivers", size: 64), width: 340)
        let large = Self.size(of: Avatar(name: "Sam Rivers", size: 64), width: 340, text: .accessibility5)
        #expect(small.width == 64)
        #expect(large.width > small.width * 1.5)
        #expect(large.height == large.width)
    }

    /// The snapshots allow for more pixels than two letters have, so they would not miss them.
    @Test("An avatar draws its letters, at every text size", arguments: [DynamicTypeSize.large, .accessibility5])
    func avatarDrawsItsLetters(text: DynamicTypeSize) throws {
        func picture(_ name: String) throws -> Data {
            let avatar = Avatar(name: name, size: 64).environment(\.dynamicTypeSize, text)
            return try #require(ImageRenderer(content: avatar).uiImage?.pngData())
        }
        #expect(try picture("Sam Rivers") == picture("Sam Rivers"))
        #expect(try picture("Sam Rivers") != picture("Ida Lund"))
    }

    @Test("Initials too wide for their circle shrink into it, others keep their size")
    func initialsFit() {
        #expect(Avatar.shrink(lettersOf: 31, in: 64) == 1)
        #expect(Avatar.shrink(lettersOf: 56, in: 64) == 1)
        #expect(Avatar.shrink(lettersOf: 112, in: 64) == 0.5)
        #expect(Avatar.shrink(lettersOf: 0, in: 64) == 1)
    }

    @Test("The samples show every hero tone and button the design has")
    func samplesAreComplete() {
        #expect(HeroTone.allCases.count == 4)
        #expect(StrideButtonKind.allCases.count == 5)
        #expect(!FloodlitShowcaseScreen.isRequested, "a normal launch never shows the samples")
    }
}
