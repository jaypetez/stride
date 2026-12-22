import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The Today widget's test data (IOS-092): the demo season after a sync with sync-recompute.json's plan saved
/// (``TodayFixture/demoAfterSync()``), its snapshot as the app writes it, and scratch files for the app group.
enum TodayWidgetFixture {
    /// The engine's snapshot for the synced demo day, in `units`.
    static func demoWidget(imperial: Bool = false) throws -> TodayWidget {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        return try TodayLoader(
            store: fixture.store, preferences: fixture.preferences, clock: fixture.clock, imperial: imperial
        ).widget()
    }

    /// `widget` written as the app writes it and read back as the widget reads it.
    static func snapshot(_ widget: TodayWidget) throws -> TodaySnapshot {
        try #require(TodaySnapshot.decode(try JSONEncoder().encode(widget)))
    }

    /// The synced demo day's snapshot, as the widget reads it.
    static func demoSnapshot() throws -> TodaySnapshot {
        try snapshot(try demoWidget())
    }

    /// A snapshot of another `kind` with the demo day's week.
    static func snapshot(kind: TodaySnapshot.Kind, note: String? = nil) throws -> TodaySnapshot {
        let demo = try demoSnapshot()
        return TodaySnapshot(
            date: demo.date, kind: kind, sessions: [], planned: [], note: note, week: demo.week, answer: "")
    }

    /// A scratch directory standing in for the app group's container.
    static func scratchFile() throws -> TodaySnapshotFile {
        let directory = FileManager.default.temporaryDirectory.appending(
            component: "TodayWidget-\(UUID().uuidString)", directoryHint: .isDirectory)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        return TodaySnapshotFile(directory: directory)
    }

    static func remove(_ file: TodaySnapshotFile) {
        try? FileManager.default.removeItem(at: file.url.deletingLastPathComponent())
    }
}

/// Counts WidgetKit reloads instead of asking WidgetKit.
final class ReloadCounter: @unchecked Sendable {
    private let lock = NSLock()
    private var reloads = 0

    var count: Int { lock.withLock { reloads } }

    func reload() {
        lock.withLock { reloads += 1 }
    }
}
