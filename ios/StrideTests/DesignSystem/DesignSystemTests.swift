import Foundation
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// The Night track design system (IOS-022): the asset catalog holds every
/// token from `assets/brand/tokens.json` with the right value in both
/// appearances, with and without Increase Contrast (IOS-061), every
/// text/background pair reaches WCAG AA (AAA with Increase Contrast), and the
/// fonts, icons and launch screen are bundled.
@MainActor
@Suite("Design system")
struct DesignSystemTests {
    private static let appearances: [UIUserInterfaceStyle] = [.light, .dark]
    private static let contrasts: [UIAccessibilityContrast] = [.normal, .high]
    private static let allTokens = BrandColors.all + ChartColors.all

    /// The sRGB channels (0...255) of an asset-catalog colour in an appearance,
    /// with Increase Contrast off (`.normal`) or on (`.high`).
    private static func channels(
        _ token: ColorToken, _ style: UIUserInterfaceStyle, _ contrast: UIAccessibilityContrast = .normal
    ) throws -> [Int] {
        let traits = UITraitCollection { traits in
            traits.userInterfaceStyle = style
            traits.accessibilityContrast = contrast
        }
        // The catalog colour is dynamic: resolve it, or getRed reads the current appearance.
        let named = try #require(UIColor(named: token.assetName, in: .main, compatibleWith: traits))
        let color = named.resolvedColor(with: traits)
        var red: CGFloat = 0
        var green: CGFloat = 0
        var blue: CGFloat = 0
        var alpha: CGFloat = 0
        #expect(color.getRed(&red, green: &green, blue: &blue, alpha: &alpha))
        return [red, green, blue].map { Int(($0 * 255).rounded()) }
    }

    private static func channels(hex: UInt32) -> [Int] {
        [Int((hex >> 16) & 0xFF), Int((hex >> 8) & 0xFF), Int(hex & 0xFF)]
    }

    /// WCAG 2.x relative luminance of sRGB channels (0...255).
    private static func luminance(_ rgb: [Int]) -> Double {
        let linear = rgb.map { channel -> Double in
            let value = Double(channel) / 255
            // engine-guard: allow WCAG relative luminance in a design-token test, not training maths
            return value <= 0.04045 ? value / 12.92 : pow((value + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * linear[0] + 0.7152 * linear[1] + 0.0722 * linear[2]
    }

    /// WCAG 2.x contrast ratio, 1...21.
    private static func contrast(_ first: [Int], _ second: [Int]) -> Double {
        let lighter = max(luminance(first), luminance(second))
        let darker = min(luminance(first), luminance(second))
        return (lighter + 0.05) / (darker + 0.05)
    }

    @Test("The contrast helper matches the WCAG reference values")
    func contrastHelper() {
        #expect(abs(Self.contrast([0, 0, 0], [255, 255, 255]) - 21) < 0.001)
        #expect(Self.contrast(Self.channels(hex: 0x767676), [255, 255, 255]) >= 4.5)
        #expect(Self.contrast(Self.channels(hex: 0x777777), [255, 255, 255]) < 4.5)
    }

    @Test("Every colour token is in the asset catalog with its light, dark and High Contrast values")
    func assetCatalogMatchesTokens() throws {
        for token in Self.allTokens {
            let light = try Self.channels(token, .light)
            let dark = try Self.channels(token, .dark)
            let highContrastLight = try Self.channels(token, .light, .high)
            let highContrastDark = try Self.channels(token, .dark, .high)
            #expect(light == Self.channels(hex: token.light), "\(token.assetName) light")
            #expect(dark == Self.channels(hex: token.dark), "\(token.assetName) dark")
            #expect(highContrastLight == Self.channels(hex: token.highContrastLight), "\(token.assetName) light, high")
            #expect(highContrastDark == Self.channels(hex: token.highContrastDark), "\(token.assetName) dark, high")
        }
    }

    @Test("Every pair reaches WCAG AA, and AAA with Increase Contrast, in both appearances")
    func contrastPairs() throws {
        #expect(ContrastPairs.bodyText.count >= 17)
        #expect(ContrastPairs.largeTextAndIcons.count >= 6)
        #expect(ContrastPairs.highContrastNonText.count >= 4)
        #expect(ContrastPairs.chartMarks.count == (ChartColors.all.count - 1) * 2)
        for style in Self.appearances {
            for contrast in Self.contrasts {
                for pair in ContrastPairs.all {
                    let foreground = try Self.channels(pair.foreground, style, contrast)
                    let background = try Self.channels(pair.background, style, contrast)
                    let ratio = Self.contrast(foreground, background)
                    let minimum = contrast == .high ? pair.highContrastMinimum : pair.minimum
                    let name = "\(pair.foreground.assetName)/\(pair.background.assetName)"
                    let label = "\(style == .dark ? "dark" : "light")\(contrast == .high ? ", high" : "")"
                    #expect(ratio >= minimum, "\(label) \(name): \(ratio)")
                }
            }
        }
    }

    @Test("SwiftUI picks the High Contrast colour by itself when Increase Contrast is on")
    func swiftUIFollowsIncreaseContrast() {
        for scheme in [ColorScheme.light, .dark] {
            var environment = EnvironmentValues()
            environment.colorScheme = scheme
            environment._colorSchemeContrast = .increased
            for token in [BrandColors.textMuted, BrandColors.border, ChartColors.axis] {
                let resolved = token.color.resolve(in: environment)
                let channels = [resolved.red, resolved.green, resolved.blue].map { Int(($0 * 255).rounded()) }
                let expected = scheme == .dark ? token.highContrastDark : token.highContrastLight
                #expect(channels == Self.channels(hex: expected), "\(token.assetName) \(scheme)")
            }
        }
    }

    @Test("The contrast check is live: cyan on the light page fails AA")
    func contrastCheckIsLive() throws {
        let accent = try Self.channels(BrandColors.accent, .light)
        let page = try Self.channels(BrandColors.background, .light)
        #expect(Self.contrast(accent, page) < 3)
    }

    @Test("Strava orange is never a brand colour")
    func noStravaOrange() {
        let stravaOrange: UInt32 = 0xFC5200
        for token in Self.allTokens {
            #expect(token.light != stravaOrange && token.dark != stravaOrange, "\(token.assetName)")
        }
    }

    @Test("Zone badges map each zone to its chart colour and fall back to the axis")
    func zoneBadgeColours() {
        for (index, zone) in ChartColors.zones.enumerated() {
            #expect(ZoneBadge.colorToken(forZoneIndex: index) == zone)
        }
        #expect(ChartColors.zones.count == 5)
        #expect(ZoneBadge.colorToken(forZoneIndex: nil) == ChartColors.axis)
        #expect(ZoneBadge.colorToken(forZoneIndex: ChartColors.zones.count) == ChartColors.axis)
    }

    @Test("Route pace bands map the engine band ids to the pace-ladder zone colours (MAP-002)")
    func routeBandColours() {
        #expect(Set(ChartColors.routeBands.keys) == ["slow", "E", "M", "T", "I", "R"])
        for (index, band) in ["E", "M", "T", "I", "R"].enumerated() {
            // Same colour values as the pace-ladder zone; the asset names differ by design.
            let token = ChartColors.routeBands[band]
            #expect(token?.light == ChartColors.zones[index].light, "\(band) light")
            #expect(token?.dark == ChartColors.zones[index].dark, "\(band) dark")
        }
        let slow = ChartColors.routeBandSlow
        #expect(!ChartColors.zones.contains { $0.light == slow.light && $0.dark == slow.dark })
    }

    @Test("Inter and Barlow Condensed are registered")
    func fontsAreRegistered() {
        for name in FontNames.all {
            #expect(UIFont(name: name, size: TypeScale.medium.size) != nil, "\(name)")
        }
    }

    @Test("Every Phosphor icon is a template image in the asset catalog")
    func iconsAreTemplates() throws {
        for icon in StrideIcon.allCases {
            let image = try #require(UIImage(named: icon.rawValue), "\(icon.rawValue)")
            #expect(image.renderingMode == .alwaysTemplate, "\(icon.rawValue)")
        }
    }

    @Test("Every Fluent Emoji art is a full-colour image in the asset catalog")
    func artIsInColour() throws {
        for art in StrideArt.allCases {
            let image = try #require(UIImage(named: art.rawValue), "\(art.rawValue)")
            #expect(image.renderingMode != .alwaysTemplate, "\(art.rawValue)")
        }
    }

    @Test("The launch screen uses the brand background and mark")
    func launchScreen() throws {
        let url = try #require(Bundle.main.url(forResource: "Info", withExtension: "plist"))
        let plist = try PropertyListSerialization.propertyList(from: Data(contentsOf: url), format: nil)
        let info = try #require(plist as? [String: Any])
        let launch = try #require(info["UILaunchScreen"] as? [String: Any])
        #expect(launch["UIColorName"] as? String == "LaunchBackground")
        #expect(launch["UIImageName"] as? String == "LaunchMark")
        #expect(UIColor(named: "LaunchBackground") != nil)
        #expect(UIImage(named: "LaunchMark") != nil)
    }
}
