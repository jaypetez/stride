import Foundation
import GRDB
import StrideEngine
import Testing

@testable import Stride

/// A sync cancelled during the FIT downloads leaves runs on summary-level metrics; the next sync recomputes them (#929).
@MainActor
@Suite("Sync recompute")
struct SyncRecomputeTests {
    @Test("Runs whose FIT a cancelled sync saved are recomputed with their streams by the next sync (#929)")
    func cancelledFitDownloadsAreRecomputed() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        await harness.client.holdFit(after: 1)
        let task = Task { await harness.syncer.sync() }
        await harness.client.waitUntilHeld()
        task.cancel()
        await harness.client.release()
        #expect(await task.value == .cancelled)
        let saved = try harness.store.read { db in
            try ActivityRecord.filter(Column("has_streams") == true).fetchAll(db).map(\.id)
        }
        #expect(!saved.isEmpty)
        #expect(harness.preferences.streamsPendingRecompute == Set(saved))

        guard case .success = await harness.syncer.sync() else {
            Issue.record("the second sync succeeds")
            return
        }
        #expect(harness.preferences.streamsPendingRecompute.isEmpty)
        let metrics = { (store: StrideStore) in
            try store.read { db in
                try ActivityMetricsRecord.fetchAll(db, keys: saved).sorted { $0.activityId < $1.activityId }
            }
        }
        let afterSync = try metrics(harness.store)
        // A full rebuild computes every run with its streams: the second sync must already match it.
        try MetricsRecomputer(store: harness.store, preferences: harness.preferences, clock: harness.clock)
            .recompute(changed: nil, from: nil)
        let rebuilt = try metrics(harness.store)
        #expect(afterSync.count == saved.count)
        #expect(afterSync == rebuilt)
    }
}
