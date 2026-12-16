import Foundation
import StrideEngine
import Synchronization
import Testing

@testable import Stride

/// Today's state (IOS-041; Android `TodayViewModelTest`): loading until the report arrives, the error state when the
/// data cannot be read, and "Try again" reads it again.
@MainActor
@Suite("Today model")
struct TodayModelTests {
    private struct ReadFailed: Error {}

    /// Whether the fake source fails; shared with its `@Sendable` closure.
    private final class Failing: Sendable {
        private let state = Mutex(true)

        var isOn: Bool { state.withLock { $0 } }

        func turnOff() {
            state.withLock { $0 = false }
        }
    }

    @MainActor
    private static func emptyReport() throws -> TodayReport {
        try TodayLoader.empty(clock: StrideClock.pinned(at: SyncHarnessClock.now, zone: .gmt))
    }

    @Test("Starts loading, then shows the report")
    func loads() async throws {
        let report = try Self.emptyReport()
        let model = TodayModel { report }
        #expect(model.state == .loading)
        await model.load()
        #expect(model.state == .loaded(report))
    }

    @Test("A read error shows the error state, and Try again reads again")
    func retries() async throws {
        let report = try Self.emptyReport()
        let failing = Failing()
        let model = TodayModel {
            if failing.isOn { throw ReadFailed() }
            return report
        }
        await model.load()
        #expect(model.state == .failed)
        failing.turnOff()
        await model.retry()
        #expect(model.state == .loaded(report))
    }

    @Test("Days and times are the phone's presentation of the engine's dates")
    func dates() {
        let locale = Locale(identifier: "en_GB")
        #expect(TodayDates.weekday("2026-12-12", locale: locale) == "Saturday")
        #expect(TodayDates.day("not a day", locale: locale) == "not a day")
        #expect(TodayDates.dayTime(epochSec: 1_796_904_000, zone: "UTC", locale: locale).hasSuffix("12:00"))
    }
}
