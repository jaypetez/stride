import Foundation
import Testing

@testable import Stride

/// Checks the app's Info.plist for what Apple requires (IOS-020): a launch
/// screen, every iPad orientation, multiple windows and the export-compliance
/// answer. The tests are hosted in the app, so `Bundle.main` is Stride.app.
@Suite("App configuration")
struct AppConfigurationTests {
    private var info: [String: Any] {
        Bundle.main.infoDictionary ?? [:]
    }

    @Test("The bundle is the Stride app")
    func bundleIdentifier() {
        #expect(Bundle.main.bundleIdentifier == "org.stride.app")
    }

    @Test("A launch screen is declared")
    func launchScreen() {
        #expect(info["UILaunchScreen"] is [String: Any])
    }

    @Test("iPad supports every orientation")
    func iPadOrientations() throws {
        let orientations = try #require(info["UISupportedInterfaceOrientations~ipad"] as? [String])
        let expected: Set<String> = [
            "UIInterfaceOrientationPortrait",
            "UIInterfaceOrientationPortraitUpsideDown",
            "UIInterfaceOrientationLandscapeLeft",
            "UIInterfaceOrientationLandscapeRight",
        ]
        #expect(Set(orientations) == expected)
    }

    @Test("The scene manifest allows multiple windows")
    func multipleScenes() throws {
        let manifest = try #require(info["UIApplicationSceneManifest"] as? [String: Any])
        #expect(manifest["UIApplicationSupportsMultipleScenes"] as? Bool == true)
    }

    @Test("Full screen is not required, so iPad scenes stay resizable")
    func resizableScenes() {
        #expect(info["UIRequiresFullScreen"] == nil)
    }

    @Test("The app declares no non-exempt encryption (HTTPS only)")
    func exportCompliance() {
        #expect(info["ITSAppUsesNonExemptEncryption"] as? Bool == false)
    }

    @Test("The placeholder screen keeps the identifier the UI tests use")
    func placeholderIdentifier() {
        #expect(RootViewID.placeholder == "root.placeholder")
    }
}
