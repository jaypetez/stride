import SwiftUI
import Testing
import UIKit

@testable import Stride

/// The theme choice (IOS-134): the window has it from its first frame, a sheet over it too, a change applies at once,
/// and "As phone" follows the phone again.
@MainActor
@Suite("Theme", .serialized)
struct WindowThemeTests {
    /// A window of the app with the theme of a preferences suite of its own.
    private struct Harness {
        let name = "WindowThemeTests-\(UUID().uuidString)"
        let defaults: UserDefaults
        let window: UIWindow

        @MainActor
        init(_ theme: ThemeChoice?, launch: ColorScheme? = nil) throws {
            defaults = try #require(UserDefaults(suiteName: name))
            if let theme { ThemeSetting(defaults: defaults).theme = theme }
            let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
            window = UIWindow(windowScene: scene)
            let page = Text("Page").modifier(WindowTheme(defaults: defaults, launch: launch))
            window.rootViewController = UIHostingController(rootView: page)
            window.isHidden = false
            window.layoutIfNeeded()
        }

        @MainActor
        func remove() {
            window.isHidden = true
            defaults.removePersistentDomain(forName: name)
        }
    }

    /// SwiftUI passes a changed preference on in a later run-loop turn: wait for it, at most five seconds.
    private static func waitUntil(_ condition: () -> Bool) async throws {
        for _ in 0..<100 where !condition() {
            try await Task.sleep(for: .milliseconds(50))
        }
    }

    @Test("The choice is stored, and anything unknown is as the phone")
    func stored() throws {
        let name = "WindowThemeTests-\(UUID().uuidString)"
        let defaults = try #require(UserDefaults(suiteName: name))
        defer { defaults.removePersistentDomain(forName: name) }
        #expect(ThemeSetting(defaults: defaults).theme == .system)
        ThemeSetting(defaults: defaults).theme = .dark
        #expect(ThemeSetting(defaults: defaults).theme == .dark)
        defaults.set("sepia", forKey: ThemeSetting.storageKey)
        #expect(ThemeSetting(defaults: defaults).theme == .system)
    }

    @Test("A window starts in the stored theme, and changes at once")
    func windowFollows() async throws {
        let harness = try Harness(.dark)
        defer { harness.remove() }
        let window = harness.window
        try await Self.waitUntil { window.overrideUserInterfaceStyle == .dark }
        #expect(window.overrideUserInterfaceStyle == .dark)

        ThemeSetting(defaults: harness.defaults).theme = .light
        try await Self.waitUntil { window.overrideUserInterfaceStyle == .light }
        #expect(window.overrideUserInterfaceStyle == .light)

        // "Delete all data" removes the key.
        harness.defaults.removeObject(forKey: ThemeSetting.storageKey)
        try await Self.waitUntil { window.overrideUserInterfaceStyle == .unspecified }
        #expect(window.overrideUserInterfaceStyle == .unspecified)
    }

    @Test("A sheet over the page has the theme too")
    func sheetFollows() async throws {
        for theme in [ThemeChoice.dark, .light] {
            let harness = try Harness(theme)
            defer { harness.remove() }
            let sheet = UIHostingController(rootView: Text("Sheet"))
            harness.window.rootViewController?.present(sheet, animated: false)
            try await Self.waitUntil { sheet.traitCollection.userInterfaceStyle == theme.style }
            #expect(sheet.traitCollection.userInterfaceStyle == theme.style, "\(theme)")
        }
    }

    @Test("What a UI test asks for wins over the choice")
    func launchArgumentWins() {
        #expect(WindowTheme.style(.light, launch: .dark) == .dark)
        #expect(WindowTheme.style(.dark, launch: .light) == .light)
        #expect(WindowTheme.style(.dark, launch: nil) == .dark)
        #expect(WindowTheme.style(.system, launch: nil) == .unspecified)
    }
}
