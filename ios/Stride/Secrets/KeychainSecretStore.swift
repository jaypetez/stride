import Foundation
import Security

/// Keeps secrets in the iOS Keychain as generic passwords (ADR 0012, IOS-025).
///
/// Every item is `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`:
/// background sync can read the Garmin token while the device is locked after
/// the first unlock, and `ThisDeviceOnly` keeps the items out of iCloud
/// Keychain, backups and device-to-device transfer. Items are never
/// synchronizable. This is the iOS counterpart of Android's Tink + Keystore
/// `SecretStore` (`docs/security/masvs-l1.md`, MASVS-STORAGE-1/2).
final class KeychainSecretStore: SecretStore {
    /// The Keychain service every Stride secret is stored under.
    static let defaultService = "org.stride.app.secrets"

    /// Every Keychain item class; ``removeAll()`` empties each one.
    static var itemClasses: [CFString] {
        [
            kSecClassGenericPassword,
            kSecClassInternetPassword,
            kSecClassCertificate,
            kSecClassKey,
            kSecClassIdentity,
        ]
    }

    let service: String

    init(service: String = KeychainSecretStore.defaultService) {
        self.service = service
    }

    func secret(for key: SecretKey) throws -> Secret? {
        var query = itemQuery(key)
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        switch status {
        case errSecSuccess:
            guard let data = result as? Data, let text = String(data: data, encoding: .utf8) else {
                throw SecretStoreError.undecodable(key)
            }
            return Secret(text)
        case errSecItemNotFound:
            return nil
        default:
            throw SecretStoreError.keychain(operation: "read", status: status)
        }
    }

    func setSecret(_ secret: Secret, for key: SecretKey) throws {
        let data = Data(secret.reveal().utf8)
        // Update first, re-stating the accessibility so an older item is moved
        // to the current class too; add when there is nothing to update.
        let changes: [String: Any] = [
            kSecValueData as String: data,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
        ]
        let updated = SecItemUpdate(itemQuery(key) as CFDictionary, changes as CFDictionary)
        switch updated {
        case errSecSuccess:
            return
        case errSecItemNotFound:
            var item = itemQuery(key)
            item.merge(changes) { _, new in new }
            item[kSecAttrSynchronizable as String] = false
            let added = SecItemAdd(item as CFDictionary, nil)
            guard added == errSecSuccess else {
                throw SecretStoreError.keychain(operation: "add", status: added)
            }
        default:
            throw SecretStoreError.keychain(operation: "update", status: updated)
        }
    }

    func removeSecret(for key: SecretKey) throws {
        try Self.delete(itemQuery(key), operation: "delete")
    }

    /// Removes every Keychain item the app can reach, in every item class and
    /// under every service, not only the keys in ``SecretKey``: "delete all
    /// data" leaves nothing behind, including items an older version wrote.
    func removeAll() throws {
        for itemClass in Self.itemClasses {
            try Self.delete(
                [
                    kSecClass as String: itemClass,
                    kSecAttrSynchronizable as String: kSecAttrSynchronizableAny,
                ],
                operation: "delete all"
            )
        }
    }

    /// The stored item's attributes (never its data), for tests that check
    /// how an item is protected.
    func attributes(for key: SecretKey) throws -> [String: Any]? {
        var query = itemQuery(key)
        query[kSecReturnAttributes as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        switch status {
        case errSecSuccess:
            return result as? [String: Any]
        case errSecItemNotFound:
            return nil
        default:
            throw SecretStoreError.keychain(operation: "read attributes", status: status)
        }
    }

    private func itemQuery(_ key: SecretKey) -> [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key.rawValue,
        ]
    }

    private static func delete(_ query: [String: Any], operation: String) throws {
        let status = SecItemDelete(query as CFDictionary)
        guard status == errSecSuccess || status == errSecItemNotFound else {
            throw SecretStoreError.keychain(operation: operation, status: status)
        }
    }
}
