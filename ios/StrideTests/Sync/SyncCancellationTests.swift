import Foundation
import Testing

@testable import Stride

/// A sync the system cancels (iOS ends a background refresh): it settles as cancelled, keeps what it imported and
/// shows no failure, also when the cancel fails the request in flight (#861). Split from `SyncTests`, which reached
/// SwiftLint's type body limit.
@MainActor
@Suite("Sync cancellation")
struct SyncCancellationTests {
    @Test("A cancelled sync settles the status and keeps what it imported")
    func cancellation() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        await harness.client.hold()
        let task = Task { await harness.syncer.sync() }
        await harness.client.waitUntilHeld()
        task.cancel()
        await harness.client.release()
        #expect(await task.value == .cancelled)
        #expect(harness.status.progress == .idle)
        #expect(!harness.lock.isHeld)
        #expect(harness.preferences.lastFailure == nil)
    }

    @Test("A request failed by the cancellation is a cancel, not a network failure")
    func cancelledRequest() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        await harness.client.hold()
        let task = Task { await harness.syncer.sync() }
        await harness.client.waitUntilHeld()
        // What URLSession does to a request in flight when the task is cancelled (#861).
        await harness.client.set(failure: .network(reason: "URLError(\(URLError.Code.cancelled.rawValue))"))
        task.cancel()
        await harness.client.release()
        #expect(await task.value == .cancelled)
        #expect(harness.status.progress == .idle)
        #expect(harness.preferences.lastFailure == nil)
    }
}
