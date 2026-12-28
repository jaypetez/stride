import SwiftUI
import Testing
import UIKit

@testable import Stride

/// The Floodlit colours (IOS-110), the twin of Android's `ContrastTest`: the asset catalog holds every token, and each
/// pair the components draw reaches WCAG AA in both themes, more with Increase Contrast.
@MainActor
@Suite("Floodlit tokens")
struct FloodlitTokenTests {
    private struct Appearance {
        let style: UIUserInterfaceStyle
        let contrast: UIAccessibilityContrast

        var name: String {
            "\(style == .dark ? "dark" : "light")\(contrast == .high ? ", high contrast" : "")"
        }
    }

    private static let appearances = [
        Appearance(style: .light, contrast: .normal), Appearance(style: .dark, contrast: .normal),
        Appearance(style: .light, contrast: .high), Appearance(style: .dark, contrast: .high),
    ]

    /// What text is drawn on: the page, cards and rows, and tiles.
    private static let surfaces = [
        FloodlitColors.background, FloodlitColors.surface, FloodlitColors.surfaceRaised,
    ]

    /// Checks one pair in every appearance; `high` is the minimum with Increase Contrast.
    private static func check(
        _ foreground: ColorToken, on background: ColorToken, atLeast minimum: Double, high: Double
    ) throws {
        for appearance in appearances {
            let front = try DesignSystemTests.channels(foreground, appearance.style, appearance.contrast)
            let back = try DesignSystemTests.channels(background, appearance.style, appearance.contrast)
            let ratio = DesignSystemTests.contrast(front, back)
            let needed = appearance.contrast == .high ? high : minimum
            let pair = "\(foreground.assetName) on \(background.assetName)"
            #expect(ratio >= needed, "\(appearance.name) \(pair): \(ratio)")
        }
    }

    @Test("Every Floodlit colour is in the asset catalog with its four values")
    func assetCatalogMatchesTokens() throws {
        #expect(Set(FloodlitColors.all.map(\.assetName)).count == FloodlitColors.all.count)
        for token in FloodlitColors.all {
            let light = try DesignSystemTests.channels(token, .light)
            let dark = try DesignSystemTests.channels(token, .dark)
            let moreLight = try DesignSystemTests.channels(token, .light, .high)
            let moreDark = try DesignSystemTests.channels(token, .dark, .high)
            #expect(light == DesignSystemTests.channels(hex: token.light), "\(token.assetName) light")
            #expect(dark == DesignSystemTests.channels(hex: token.dark), "\(token.assetName) dark")
            #expect(moreLight == DesignSystemTests.channels(hex: token.highContrastLight), "\(token.assetName) light+")
            #expect(moreDark == DesignSystemTests.channels(hex: token.highContrastDark), "\(token.assetName) dark+")
        }
    }

    @Test("Text, links and status words read on the page, on cards and on tiles")
    func textOnSurfaces() throws {
        for surface in Self.surfaces {
            try Self.check(FloodlitColors.text, on: surface, atLeast: 4.5, high: 7)
            try Self.check(FloodlitColors.textMuted, on: surface, atLeast: 4.5, high: 7)
            try Self.check(FloodlitColors.action, on: surface, atLeast: 4.5, high: 7)
            for tone in StrideTone.allCases {
                // The neutral word is the chart axis's slate, which stays at AA on a light tile.
                try Self.check(tone.textColor, on: surface, atLeast: 4.5, high: 6)
                try Self.check(tone.markColor, on: surface, atLeast: 3, high: 4)
            }
        }
        try Self.check(FloodlitColors.outline, on: FloodlitColors.background, atLeast: 3, high: 4.5)
        try Self.check(FloodlitColors.outline, on: FloodlitColors.surface, atLeast: 3, high: 4.5)
    }

    @Test("Text reads on buttons, controls, selections and the today row")
    func textOnControls() throws {
        try Self.check(FloodlitColors.onAction, on: FloodlitColors.action, atLeast: 4.5, high: 7)
        try Self.check(FloodlitColors.onAchievement, on: FloodlitColors.achievement, atLeast: 4.5, high: 7)
        try Self.check(FloodlitColors.onAccentContainer, on: FloodlitColors.accentContainer, atLeast: 4.5, high: 7)
        // Muted on the track is a disabled button: it turns grey and can still be read.
        for fill in [FloodlitColors.track, FloodlitColors.control, FloodlitColors.todayContainer] {
            try Self.check(FloodlitColors.text, on: fill, atLeast: 4.5, high: 7)
            try Self.check(FloodlitColors.textMuted, on: fill, atLeast: 4.5, high: 6.5)
        }
        try Self.check(FloodlitColors.action, on: FloodlitColors.control, atLeast: 3, high: 4.5)
    }

    @Test("Each surface can be told from the one it sits on, without a line")
    func surfacesStandOut() throws {
        let steps = [
            (FloodlitColors.surface, FloodlitColors.background), (FloodlitColors.surfaceRaised, FloodlitColors.surface),
            (FloodlitColors.control, FloodlitColors.background), (FloodlitColors.control, FloodlitColors.surface),
            (FloodlitColors.track, FloodlitColors.surface),
        ]
        for (top, under) in steps {
            try Self.check(top, on: under, atLeast: 1.09, high: 1.09)
        }
        #expect(FloodlitStatTile.fill(isInsideCard: false, colorScheme: .light) == FloodlitColors.surface)
        for (isInsideCard, scheme) in [(true, ColorScheme.light), (true, .dark), (false, .dark)] {
            let fill = FloodlitStatTile.fill(isInsideCard: isInsideCard, colorScheme: scheme)
            #expect(fill == FloodlitColors.surfaceRaised)
        }
    }

    @Test("Text reads along every hero gradient, in every appearance", arguments: HeroTone.allCases)
    func heroGradients(tone: HeroTone) throws {
        for appearance in Self.appearances {
            func resolved(_ token: ColorToken) throws -> [Int] {
                try DesignSystemTests.channels(token, appearance.style, appearance.contrast)
            }
            let start = try resolved(tone.start)
            let end = try resolved(tone.end)
            let white = try resolved(FloodlitColors.onHero)
            let muted = try resolved(FloodlitColors.onHeroMuted)
            let accent = try resolved(tone.accent)
            for step in 0...10 {
                let fill = zip(start, end).map { first, last in first + (last - first) * step / 10 }
                // The big numbers are read outdoors: AAA. The quiet lines are AA, the tag and button stand out at 3:1.
                #expect(DesignSystemTests.contrast(white, fill) >= 7, "\(tone) \(step), \(appearance.name): white")
                #expect(DesignSystemTests.contrast(muted, fill) >= 4.5, "\(tone) \(step), \(appearance.name): muted")
                #expect(DesignSystemTests.contrast(accent, fill) >= 3, "\(tone) \(step), \(appearance.name): accent")
            }
            let ink = try resolved(FloodlitColors.onAchievement)
            #expect(DesignSystemTests.contrast(ink, accent) >= 7, "\(tone), \(appearance.name): text on the accent")
        }
    }

    @Test("The figures of a StatRow read on every hero, whatever their tone", arguments: HeroTone.allCases)
    func statsOnHeroes(hero: HeroTone) throws {
        let quiet = StatRow.quietInk(isOnHero: true)
        for corner in [hero.start, hero.end] {
            for tone in [nil] + StrideTone.allCases.map(Optional.some) {
                try Self.check(StatRow.ink(tone: tone, isOnHero: true), on: corner, atLeast: 7, high: 7)
            }
            try Self.check(quiet, on: corner, atLeast: 4.5, high: 7)
        }
        #expect(StatRow.ink(tone: nil, isOnHero: false) == FloodlitColors.text)
        #expect(StatRow.ink(tone: .critical, isOnHero: false) == StrideTone.critical.textColor)
        #expect(StatRow.quietInk(isOnHero: false) == FloodlitColors.textMuted)
    }

    @Test("A chart's lines and bars stand out on the page and on cards")
    func chartMarks() throws {
        for mark in ChartColors.all where mark != ChartColors.grid {
            try Self.check(mark, on: FloodlitColors.background, atLeast: 3, high: 4)
            try Self.check(mark, on: FloodlitColors.surface, atLeast: 3, high: 4)
        }
        // The words of the bubble over a picked moment.
        try Self.check(FloodlitColors.text, on: FloodlitColors.track, atLeast: 4.5, high: 7)
    }

    @Test("Only the hero that says go is lime, and lime is never what you press on a page")
    func limeMeansGo() {
        let lime = FloodlitColors.achievement.light
        #expect(HeroTone.allCases.filter { $0.accent.light == lime } == [.go])
        #expect(FloodlitColors.action.light != lime && FloodlitColors.action.dark != lime)
    }
}
