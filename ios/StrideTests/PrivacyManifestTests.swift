import Foundation
import Testing

@testable import Stride

/// Checks the privacy manifest shipped inside the built app (IOS-025). The
/// tests are hosted in the app, so `Bundle.main` is Stride.app. Which
/// required-reason APIs the binaries really use is checked by the ios
/// workflow's privacy report (scripts/ios-privacy-report.mjs --app).
@Suite("Privacy manifest")
struct PrivacyManifestTests {
    private static func loadManifest() throws -> [String: Any] {
        let url = try #require(Bundle.main.url(forResource: "PrivacyInfo", withExtension: "xcprivacy"))
        let data = try Data(contentsOf: url)
        let plist = try PropertyListSerialization.propertyList(from: data, format: nil)
        return try #require(plist as? [String: Any])
    }

    @Test("The app bundles a privacy manifest that declares no tracking")
    func noTracking() throws {
        let manifest = try Self.loadManifest()
        #expect(manifest["NSPrivacyTracking"] as? Bool == false)
        let domains = try #require(manifest["NSPrivacyTrackingDomains"] as? [String])
        #expect(domains.isEmpty)
    }

    @Test("Health and fitness data are declared for app functionality, unlinked and untracked")
    func collectedData() throws {
        let manifest = try Self.loadManifest()
        let types = try #require(manifest["NSPrivacyCollectedDataTypes"] as? [[String: Any]])
        let byType = Dictionary(
            uniqueKeysWithValues: types.compactMap { entry in
                (entry["NSPrivacyCollectedDataType"] as? String).map { ($0, entry) }
            }
        )
        for name in ["NSPrivacyCollectedDataTypeFitness", "NSPrivacyCollectedDataTypeHealth"] {
            let entry = try #require(byType[name], "\(name) is not declared")
            #expect(entry["NSPrivacyCollectedDataTypeLinked"] as? Bool == false)
            #expect(entry["NSPrivacyCollectedDataTypeTracking"] as? Bool == false)
            #expect(
                entry["NSPrivacyCollectedDataTypePurposes"] as? [String] == [
                    "NSPrivacyCollectedDataTypePurposeAppFunctionality"
                ]
            )
        }
    }

    @Test("Every accessed API category gives at least one reason; UserDefaults uses CA92.1")
    func accessedAPIs() throws {
        let manifest = try Self.loadManifest()
        let accessed = try #require(manifest["NSPrivacyAccessedAPITypes"] as? [[String: Any]])
        var reasons: [String: [String]] = [:]
        for entry in accessed {
            let category = try #require(entry["NSPrivacyAccessedAPIType"] as? String)
            let given = try #require(entry["NSPrivacyAccessedAPITypeReasons"] as? [String])
            #expect(!given.isEmpty, "\(category) has no reason")
            reasons[category] = given
        }
        #expect(reasons["NSPrivacyAccessedAPICategoryUserDefaults"] == ["CA92.1"])
    }
}
