import Foundation
import Security
import Testing

@testable import Stride

/// The Keychain store on the simulator (IOS-025). The tests are hosted in the
/// app, so they use the app's own Keychain. They run one at a time because
/// ``KeychainSecretStore/removeAll()`` empties every item the app can reach.
@Suite("Keychain secret store", .serialized)
struct KeychainSecretStoreTests {
    private let store = KeychainSecretStore()

    private static func secret(_ value: String) throws -> Secret {
        try #require(Secret(value))
    }

    init() throws {
        try store.removeAll()
    }

    @Test("Every secret round-trips through the Keychain")
    func roundTrip() throws {
        for key in SecretKey.allCases {
            #expect(try store.secret(for: key) == nil)
            try store.setSecret(Self.secret("value-\(key.rawValue)-\u{00E9}\u{1F3C3}"), for: key)
        }
        for key in SecretKey.allCases {
            #expect(try store.secret(for: key)?.reveal() == "value-\(key.rawValue)-\u{00E9}\u{1F3C3}")
        }
    }

    @Test("Setting a secret again replaces it")
    func replace() throws {
        try store.setSecret(Self.secret("gpk-first"), for: .garminAPIKey)
        try store.setSecret(Self.secret("gpk-second"), for: .garminAPIKey)
        #expect(try store.secret(for: .garminAPIKey)?.reveal() == "gpk-second")
    }

    @Test("Removing one secret leaves the others")
    func removeOne() throws {
        try store.setSecret(Self.secret("gpk"), for: .garminAPIKey)
        try store.setSecret(Self.secret("sk-ant"), for: .anthropicAPIKey)
        try store.removeSecret(for: .garminAPIKey)
        try store.removeSecret(for: .garminAPIKey)
        #expect(try store.secret(for: .garminAPIKey) == nil)
        #expect(try store.secret(for: .anthropicAPIKey)?.reveal() == "sk-ant")
    }

    @Test("Items are readable after first unlock, on this device only, never synchronised")
    func accessibility() throws {
        try store.setSecret(Self.secret("token"), for: .garminAccessToken)
        let attributes = try #require(try store.attributes(for: .garminAccessToken))
        let accessible = try #require(attributes[kSecAttrAccessible as String] as? String)
        #expect(accessible == kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly as String)
        let synchronizable = attributes[kSecAttrSynchronizable as String] as? Bool ?? false
        #expect(!synchronizable)
        #expect(attributes[kSecAttrService as String] as? String == KeychainSecretStore.defaultService)
        #expect(attributes[kSecAttrAccount as String] as? String == SecretKey.garminAccessToken.rawValue)
    }

    @Test("Deleting all data removes every Keychain item, not only Stride's keys")
    func removeAllWipesEverything() throws {
        for key in SecretKey.allCases {
            try store.setSecret(Self.secret("v"), for: key)
        }
        // Items an older version or another service name might have left.
        let other = KeychainSecretStore(service: "org.stride.app.legacy")
        try other.setSecret(Self.secret("legacy"), for: .garminAPIKey)
        let internetPassword: [String: Any] = [
            kSecClass as String: kSecClassInternetPassword,
            kSecAttrServer as String: "apis.garmin.com",
            kSecAttrAccount as String: "stride",
            kSecValueData as String: Data("pw".utf8),
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
        ]
        #expect(SecItemAdd(internetPassword as CFDictionary, nil) == errSecSuccess)

        try store.removeAll()

        for key in SecretKey.allCases {
            #expect(try store.secret(for: key) == nil)
        }
        #expect(try other.secret(for: .garminAPIKey) == nil)
        for itemClass in KeychainSecretStore.itemClasses {
            let query: [String: Any] = [
                kSecClass as String: itemClass,
                kSecAttrSynchronizable as String: kSecAttrSynchronizableAny,
                kSecMatchLimit as String: kSecMatchLimitAll,
                kSecReturnAttributes as String: true,
            ]
            #expect(SecItemCopyMatching(query as CFDictionary, nil) == errSecItemNotFound)
        }
    }

    @Test("Deleting all data when nothing is stored succeeds")
    func removeAllWhenEmpty() throws {
        try store.removeAll()
        try store.removeAll()
    }
}

@Suite("In-memory secret store")
struct InMemorySecretStoreTests {
    @Test("It round-trips, replaces, removes and wipes like the Keychain store")
    func behaviour() throws {
        let store = InMemorySecretStore()
        let first = try #require(Secret("one"))
        let second = try #require(Secret("two"))
        #expect(store.secret(for: .anthropicAPIKey) == nil)
        store.setSecret(first, for: .anthropicAPIKey)
        store.setSecret(second, for: .anthropicAPIKey)
        store.setSecret(first, for: .garminAPIKey)
        #expect(store.secret(for: .anthropicAPIKey) == second)
        store.removeSecret(for: .anthropicAPIKey)
        #expect(store.secret(for: .anthropicAPIKey) == nil)
        #expect(store.secret(for: .garminAPIKey) == first)
        store.removeAll()
        for key in SecretKey.allCases {
            #expect(store.secret(for: key) == nil)
        }
    }

    @Test("It can be used through the protocol")
    func protocolWitness() throws {
        let token = try #require(Secret("t"))
        let store: any SecretStore = InMemorySecretStore([.garminAccessToken: token])
        #expect(try store.secret(for: .garminAccessToken)?.reveal() == "t")
        try store.removeAll()
        #expect(try store.secret(for: .garminAccessToken) == nil)
    }
}

@Suite("Secret redaction")
struct SecretRedactionTests {
    private static let value = "gpk-ABCDEF123456"

    @Test("No description of a secret contains its value")
    func descriptions() throws {
        let secret = try #require(Secret(Self.value))
        var dumped = ""
        dump(secret, to: &dumped)
        let renderings = [
            secret.description,
            secret.debugDescription,
            "\(secret)",
            String(describing: secret),
            String(reflecting: secret),
            String(describing: Optional(secret)),
            String(describing: [SecretKey.garminAPIKey: secret]),
            dumped,
        ]
        for text in renderings {
            #expect(!text.contains(Self.value), "leaked in: \(text)")
            #expect(!text.contains("ABCDEF"), "leaked in: \(text)")
        }
        #expect(Mirror(reflecting: secret).children.isEmpty)
        #expect(secret.reveal() == Self.value)
    }

    @Test("Values are trimmed and a blank value is not a secret")
    func trimming() throws {
        #expect(Secret("  \(Self.value)\n")?.reveal() == Self.value)
        #expect(Secret("") == nil)
        #expect(Secret(" \n\t ") == nil)
    }

    @Test("Store errors name the operation and key, never a value")
    func errorDescriptions() {
        let keychain = SecretStoreError.keychain(operation: "add", status: errSecDuplicateItem)
        #expect(keychain.description == "Keychain add failed with OSStatus \(errSecDuplicateItem)")
        let undecodable = SecretStoreError.undecodable(.anthropicAPIKey)
        #expect(undecodable.description == "The stored anthropic_api_key is not UTF-8 text")
    }

    @Test("Secret names match Android's SecretStore keys")
    func keyNames() {
        #expect(
            SecretKey.allCases.map(\.rawValue) == [
                "garmin_api_key",
                "garmin_api_key_expiry",
                "garmin_access_token",
                "garmin_access_token_expiry",
                "anthropic_api_key",
            ]
        )
    }
}
