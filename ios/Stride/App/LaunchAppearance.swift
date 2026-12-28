import SwiftUI

/// UI tests only (IOS-061): `-StrideAppearance dark` (or `light`) shows the app in that appearance without changing
/// the simulator's, which would outlive the test and leak into the suites after it. Without it the app has the runner's
/// theme (`WindowTheme`).
enum LaunchAppearance {
    static let argument = "-StrideAppearance"

    /// The colour scheme the launch arguments ask for, or nil when they ask for none.
    static func colorScheme(arguments: [String]) -> ColorScheme? {
        guard let index = arguments.firstIndex(of: argument), arguments.indices.contains(index + 1) else {
            return nil
        }
        switch arguments[index + 1] {
        case "dark": return .dark
        case "light": return .light
        default: return nil
        }
    }

    /// The colour scheme this process was launched with.
    static let current = colorScheme(arguments: ProcessInfo.processInfo.arguments)
}
