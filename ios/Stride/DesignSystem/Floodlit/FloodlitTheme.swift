import SwiftUI

/// What a status means. The colour is only the second cue: always show the word too.
enum StrideTone: CaseIterable, Sendable {
    case positive
    case neutral
    case caution
    case critical
    case accent

    /// For a dot, a bar or an icon: at least 3:1 on every surface.
    var markColor: ColorToken {
        switch self {
        case .positive: ChartColors.formBandOptimal
        case .neutral: ChartColors.formBandNeutral
        case .caution: BrandColors.warnText
        case .critical: ChartColors.formBandOverreaching
        case .accent: ChartColors.fitness
        }
    }

    /// For words: at least 4.5:1 on every surface.
    var textColor: ColorToken {
        switch self {
        case .positive: BrandColors.accent2Text
        case .neutral: ChartColors.axis
        case .caution: BrandColors.warnText
        case .critical: BrandColors.dangerText
        case .accent: BrandColors.accentText
        }
    }
}

/// A hero's mood: train as planned, take care, stop, or a calm day (rest, nothing planned). It must agree with the
/// hero's words. Lime means "go", so only `go` has a lime tag and button.
enum HeroTone: CaseIterable, Sendable {
    case go
    case caution
    case stop
    case calm

    /// The gradient's top leading corner.
    var start: ColorToken {
        switch self {
        case .go: FloodlitColors.heroGoStart
        case .caution: FloodlitColors.heroCautionStart
        case .stop: FloodlitColors.heroStopStart
        case .calm: FloodlitColors.heroCalmStart
        }
    }

    /// The gradient's bottom trailing corner.
    var end: ColorToken {
        switch self {
        case .go: FloodlitColors.heroGoEnd
        case .caution: FloodlitColors.heroCautionEnd
        case .stop: FloodlitColors.heroStopEnd
        case .calm: FloodlitColors.heroCalmEnd
        }
    }

    /// The fill of the tag and the main button, under `FloodlitColors.onAchievement` text.
    var accent: ColorToken {
        switch self {
        case .go: FloodlitColors.heroGoAccent
        case .caution: FloodlitColors.heroCautionAccent
        case .stop: FloodlitColors.heroStopAccent
        case .calm: FloodlitColors.heroCalmAccent
        }
    }
}

private struct HeroToneKey: EnvironmentKey {
    static let defaultValue: HeroTone? = nil
}

private struct ReduceMotionOverrideKey: EnvironmentKey {
    static let defaultValue: Bool? = nil
}

extension EnvironmentValues {
    /// The tone of the hero around a view, nil outside one. `StrideHero` sets it; its button and number read it.
    var heroTone: HeroTone? {
        get { self[HeroToneKey.self] }
        set { self[HeroToneKey.self] = newValue }
    }

    /// Whether a view sits in a `FloodlitCard` instead of on the page. The card sets it; `FloodlitStatTile` reads it.
    @Entry var isInsideCard = false

    /// Whether tiles grow to the height of the tallest one beside them. `SideBySide` sets it for a row; anywhere else a
    /// tile is as high as its own texts.
    @Entry var fillsRowHeight = false

    /// Stands in for the system's Reduce Motion setting in tests and previews; nil follows the setting.
    var reduceMotionOverride: Bool? {
        get { self[ReduceMotionOverrideKey.self] }
        set { self[ReduceMotionOverrideKey.self] = newValue }
    }

    /// Stride's animations, which already know Reduce Motion: `@Environment(\.strideMotion) private var motion`.
    var strideMotion: StrideMotion {
        StrideMotion(isReduced: reduceMotionOverride ?? accessibilityReduceMotion)
    }
}

/// Stride's animations. With Reduce Motion on each is nil, so the change is a plain cut and a view needs no check of
/// its own:
///
///     .animation(motion.spatial, value: isOpen)
struct StrideMotion: Equatable, Sendable {
    let isReduced: Bool

    /// Position and size: a small overshoot.
    var spatial: Animation? { spring(MotionTokens.spatial) }

    /// Small, quick moves: a chip, a digit, a check mark.
    var spatialFast: Animation? { spring(MotionTokens.spatialFast) }

    /// Colour and opacity: never overshoots.
    var effects: Animation? { spring(MotionTokens.effects) }

    /// A timed move, e.g. a route that draws itself in `MotionTokens.routeDraw` seconds.
    func timed(_ seconds: Double = MotionTokens.standard) -> Animation? {
        isReduced ? nil : .easeInOut(duration: seconds)
    }

    private func spring(_ spring: MotionSpring) -> Animation? {
        isReduced ? nil : .spring(response: spring.response, dampingFraction: spring.dampingFraction)
    }
}

/// Stride's touch vocabulary. The system's own haptics setting turns all of it off.
enum StrideHaptic: Hashable, Sendable {
    /// Picking a segment or a chip, a stepper's step, the next day of a chart.
    case tick
    /// Something got done: a session marked, a check-in saved, a new record.
    case confirm
    /// Something was refused, e.g. a move the guardrails block.
    case reject
    /// A long press opened a menu or picked an item up.
    case longPress
    /// Something was switched on or off.
    case toggle(isOn: Bool)

    var feedback: SensoryFeedback {
        switch self {
        case .tick: .selection
        case .confirm: .success
        case .reject: .error
        case .longPress: .impact(weight: .medium)
        case .toggle(let isOn): .impact(weight: .light, intensity: isOn ? 1 : 0.6)
        }
    }
}

extension View {
    /// Plays `haptic` each time `trigger` changes. The switches, chips and checks of the design system already do this.
    func strideHaptic(_ haptic: StrideHaptic, trigger: some Equatable) -> some View {
        sensoryFeedback(haptic.feedback, trigger: trigger)
    }
}

extension View {
    /// As high as the content needs, however little room there is: inside a fixed height SwiftUI would otherwise shrink
    /// or cut a component's texts before anything else.
    func ownHeight() -> some View {
        fixedSize(horizontal: false, vertical: true)
    }

    /// On a narrow screen the largest text sizes end a little earlier around a long word ("Congratulations"): it would
    /// not fit on a line and be cut in the middle. Goes on everything that is read together, never on one text or row:
    /// a warning must not be smaller than the others, nor a title smaller than the text under it.
    func wholeWords(of texts: [String]) -> some View {
        modifier(WholeWords(texts: texts))
    }

    /// As high as the tallest tile beside it in a `SideBySide`. Goes between a tile's `ownHeight()` and its background.
    func rowHeight() -> some View {
        modifier(RowHeight())
    }
}

private struct WholeWords: ViewModifier {
    @Environment(\.horizontalSizeClass) private var sizeClass
    let texts: [String]

    func body(content: Content) -> some View {
        let isCapped = sizeClass == .compact && hasLongWord
        content.dynamicTypeSize(...(isCapped ? DynamicTypeSize.accessibility3 : .accessibility5))
    }

    private var hasLongWord: Bool {
        texts.contains { $0.split(separator: " ").contains { $0.count(where: \.isLetter) > 10 } }
    }
}

private struct RowHeight: ViewModifier {
    @Environment(\.fillsRowHeight) private var fillsRowHeight

    func body(content: Content) -> some View {
        content.frame(maxHeight: fillsRowHeight ? .infinity : nil, alignment: .topLeading)
    }
}

/// Text of a sentence that may hold a pace: "4:58 /km" stays on one line. A line may otherwise end after the slash.
/// VoiceOver reads `text` as it came from the engine.
struct UnitText: View {
    private let text: String

    init(_ text: String) {
        self.text = text
    }

    var body: some View {
        Text(Self.unbroken(text))
            .accessibilityLabel(text)
    }

    /// `text` with a no-break space before "/km" and "/mi", and a zero-width one after the slash (U+FEFF: unlike
    /// U+2060, the brand's body font has it).
    static func unbroken(_ text: String) -> String {
        ["/km", "/mi"].reduce(text) { line, unit in
            line.replacingOccurrences(of: " \(unit)", with: "\u{00A0}\(unit)")
                .replacingOccurrences(of: unit, with: "/\u{FEFF}\(unit.dropFirst())")
        }
    }
}

/// An icon of a component: one of the brand's own, or a system symbol for what the brand has none for.
enum StrideGlyph: Hashable, Sendable {
    case brand(StrideIcon)
    case system(String)
}

/// A `StrideGlyph` in the foreground colour, growing gently with Dynamic Type. Hidden from VoiceOver: the words beside
/// it say the same.
struct GlyphImage: View {
    private let glyph: StrideGlyph
    @ScaledMetric private var size: CGFloat

    init(_ glyph: StrideGlyph, size: CGFloat = 24) {
        self.glyph = glyph
        _size = ScaledMetric(wrappedValue: size, relativeTo: .largeTitle)
    }

    var body: some View {
        image
            .resizable()
            .scaledToFit()
            .frame(width: size, height: size)
            .accessibilityHidden(true)
    }

    private var image: Image {
        switch glyph {
        case .brand(let icon): icon.image
        case .system(let name): Image(systemName: name)
        }
    }
}

/// The components' own few words (Android's `ds_*` strings), in `Floodlit.xcstrings`.
enum FloodlitText {
    static var loading: String { String(localized: "Loading", table: "Floodlit") }
    static var errorTitle: String { String(localized: "Something went wrong", table: "Floodlit") }
    static var tryAgain: String { String(localized: "Try again", table: "Floodlit") }
    static var done: String { String(localized: "Done", table: "Floodlit") }
    static var notDone: String { String(localized: "Not done", table: "Floodlit") }
}

/// The charts' own few words, most of them only for VoiceOver's audio graph.
extension FloodlitText {
    static var noData: String { String(localized: "Nothing to show yet", table: "Floodlit") }
    static var noValue: String { String(localized: "No reading", table: "Floodlit") }
    static var session: String { String(localized: "Session", table: "Floodlit") }
    static var step: String { String(localized: "Step", table: "Floodlit") }
    static var effort: String { String(localized: "Effort", table: "Floodlit") }
    static var season: String { String(localized: "Season", table: "Floodlit") }
    static var week: String { String(localized: "Week", table: "Floodlit") }
    static var volume: String { String(localized: "Volume", table: "Floodlit") }
    static var planned: String { String(localized: "Planned", table: "Floodlit") }
    static var splits: String { String(localized: "Splits", table: "Floodlit") }
    static var split: String { String(localized: "Split", table: "Floodlit") }
    static var time: String { String(localized: "Time", table: "Floodlit") }
    static var today: String { String(localized: "Today", table: "Floodlit") }
    static var moment: String { String(localized: "Moment", table: "Floodlit") }
    static var belowRange: String { String(localized: "Below the usual range", table: "Floodlit") }
    static var inRange: String { String(localized: "In the usual range", table: "Floodlit") }
    static var aboveRange: String { String(localized: "Above the usual range", table: "Floodlit") }

    /// `share` (0 to 1) as "40 percent".
    static func percent(_ share: Double) -> String {
        guard share.isFinite else { return "" }
        return String(localized: "\(Int((share * 100).rounded())) percent", table: "Floodlit")
    }
}

/// Children next to each other; under each other at the accessibility text sizes, so that nothing is squeezed. For
/// equal columns give each child `.frame(maxWidth: .infinity, alignment: .leading)`. Tiles in one row are equally high.
struct SideBySide<Content: View>: View {
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private let alignment: VerticalAlignment
    private let spacing: CGFloat
    private let content: Content

    init(
        alignment: VerticalAlignment = .top, spacing: CGFloat = FloodlitSpacing.medium,
        @ViewBuilder content: () -> Content
    ) {
        self.alignment = alignment
        self.spacing = spacing
        self.content = content()
    }

    private var layout: AnyLayout {
        dynamicTypeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: spacing))
            : AnyLayout(HStackLayout(alignment: alignment, spacing: spacing))
    }

    var body: some View {
        layout { content }
            .environment(\.fillsRowHeight, !dynamicTypeSize.isAccessibilitySize)
            .ownHeight()
    }
}
