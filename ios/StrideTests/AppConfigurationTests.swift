import Foundation
import Testing
import UniformTypeIdentifiers

@testable import Stride

/// Checks the app's Info.plist for what Apple requires (IOS-020): a launch
/// screen, every iPad orientation, multiple windows and the export-compliance
/// answer. The tests are hosted in the app, so `Bundle.main` is Stride.app.
///
/// They read the built Info.plist file itself, not `Bundle.infoDictionary`:
/// the latter resolves device-specific keys, so on an iPhone it hides the
/// `~ipad` orientations.
@Suite("App configuration")
struct AppConfigurationTests {
    private static func loadInfo() throws -> [String: Any] {
        let url = try #require(Bundle.main.url(forResource: "Info", withExtension: "plist"))
        let data = try Data(contentsOf: url)
        let plist = try PropertyListSerialization.propertyList(from: data, format: nil)
        return try #require(plist as? [String: Any])
    }

    @Test("The bundle is the Stride app")
    func bundleIdentifier() {
        #expect(Bundle.main.bundleIdentifier == "org.stride.app")
    }

    @Test("A launch screen is declared")
    func launchScreen() throws {
        let info = try Self.loadInfo()
        #expect(info["UILaunchScreen"] is [String: Any])
    }

    @Test("iPad supports every orientation")
    func iPadOrientations() throws {
        let info = try Self.loadInfo()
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
        let info = try Self.loadInfo()
        let manifest = try #require(info["UIApplicationSceneManifest"] as? [String: Any])
        #expect(manifest["UIApplicationSupportsMultipleScenes"] as? Bool == true)
    }

    @Test("Full screen is not required, so iPad scenes stay resizable")
    func resizableScenes() throws {
        let info = try Self.loadInfo()
        #expect(info["UIRequiresFullScreen"] == nil)
    }

    @Test("The app declares no non-exempt encryption (HTTPS only)")
    func exportCompliance() throws {
        let info = try Self.loadInfo()
        #expect(info["ITSAppUsesNonExemptEncryption"] as? Bool == false)
    }

    private final class BundleToken {}

    /// ios/version.json, copied into the test bundle by project.yml (IOS-081).
    private struct VersionFile: Decodable {
        var versionName: String
        var build: Int
    }

    @Test("The app reports the version from ios/version.json")
    func versionFromVersionFile() throws {
        let url = try #require(Bundle(for: BundleToken.self).url(forResource: "version", withExtension: "json"))
        let version = try JSONDecoder().decode(VersionFile.self, from: Data(contentsOf: url))
        let info = try Self.loadInfo()
        #expect(info["CFBundleShortVersionString"] as? String == version.versionName)
        #expect(info["CFBundleVersion"] as? String == String(version.build))
    }

    @Test("The stride:// URL scheme is registered for deep links")
    func deepLinkScheme() throws {
        let info = try Self.loadInfo()
        let types = try #require(info["CFBundleURLTypes"] as? [[String: Any]])
        let schemes = types.flatMap { $0["CFBundleURLSchemes"] as? [String] ?? [] }
        #expect(schemes == [DeepLink.scheme])
    }

    @Test("Apple Health is only read, with a usage string that says what (IOS-090)")
    func healthUsageString() throws {
        let info = try Self.loadInfo()
        let usage = try #require(info["NSHealthShareUsageDescription"] as? String)
        #expect(usage.contains("running workouts") && usage.contains("resting heart rate"))
        #expect(info["NSHealthUpdateUsageDescription"] == nil, "Stride never writes to Apple Health")
    }

    @Test("Stride opens .fit files, so it is in the share sheet and \"Open in\" for them (IOS-034)")
    func fitDocumentType() throws {
        let info = try Self.loadInfo()
        let documents = try #require(info["CFBundleDocumentTypes"] as? [[String: Any]])
        let fit = try #require(
            documents.first { ($0["LSItemContentTypes"] as? [String])?.contains("com.garmin.fit") == true })
        #expect(fit["CFBundleTypeRole"] as? String == "Viewer")
        // Shared files are copied into the app's Inbox, imported and deleted.
        #expect(info["LSSupportsOpeningDocumentsInPlace"] as? Bool == false)
        let declared = try #require(info["UTImportedTypeDeclarations"] as? [[String: Any]])
        let declaration = try #require(declared.first { $0["UTTypeIdentifier"] as? String == "com.garmin.fit" })
        let tags = try #require(declaration["UTTypeTagSpecification"] as? [String: Any])
        #expect(tags["public.filename-extension"] as? [String] == ["fit"])
        #expect(ImportTypes.fit.identifier == "com.garmin.fit")
        #expect(ImportTypes.fit.preferredFilenameExtension == "fit")
    }
}
