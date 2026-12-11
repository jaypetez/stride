import Synchronization

/// A ``SecretStore`` in memory, for tests and SwiftUI previews. Nothing it
/// holds outlives the process.
final class InMemorySecretStore: SecretStore {
    private let items: Mutex<[SecretKey: Secret]>

    init(_ initial: [SecretKey: Secret] = [:]) {
        items = Mutex(initial)
    }

    func secret(for key: SecretKey) -> Secret? {
        items.withLock { $0[key] }
    }

    func setSecret(_ secret: Secret, for key: SecretKey) {
        items.withLock { $0[key] = secret }
    }

    func removeSecret(for key: SecretKey) {
        items.withLock { _ = $0.removeValue(forKey: key) }
    }

    func removeAll() {
        items.withLock { $0.removeAll() }
    }
}
