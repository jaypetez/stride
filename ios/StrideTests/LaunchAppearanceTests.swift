import SwiftUI
import Testing

@testable import Stride

/// `-StrideAppearance` (IOS-061): the UI tests' dark mode, without touching the simulator's appearance.
struct LaunchAppearanceTests {
    @Test("Dark and light are read from the launch arguments")
    func readsTheAppearance() {
        #expect(LaunchAppearance.colorScheme(arguments: ["Stride", "-StrideAppearance", "dark"]) == .dark)
        #expect(LaunchAppearance.colorScheme(arguments: ["-StrideDemo", "-StrideAppearance", "light"]) == .light)
    }

    @Test("Without the argument, or with an unknown or missing value, the app follows the system")
    func followsTheSystemOtherwise() {
        #expect(LaunchAppearance.colorScheme(arguments: ["Stride", "-StrideDemo"]) == nil)
        #expect(LaunchAppearance.colorScheme(arguments: ["-StrideAppearance", "sepia"]) == nil)
        #expect(LaunchAppearance.colorScheme(arguments: ["-StrideAppearance"]) == nil)
    }
}
