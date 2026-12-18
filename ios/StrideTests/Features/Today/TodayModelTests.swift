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

    /// A clock's instant that a test moves forward; shared with the clock's `@Sendable` closure.
    private final class Instant: Sendable {
        private let state: Mutex<Date>

        init(_ start: Date) {
            state = Mutex(start)
        }

        var now: Date { state.withLock { $0 } }

        func advance(by seconds: TimeInterval) {
            state.withLock { $0 += seconds }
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

    @Test("Back in the foreground on a later day, a reload builds the report for that day (#923)")
    func reloadOnALaterDay() async throws {
        let instant = Instant(SyncHarnessClock.now)
        let clock = StrideClock(zone: .gmt) { instant.now }
        let model = TodayModel { try TodayLoader.empty(clock: clock) }
        await model.load()
        guard case .loaded(let evening) = model.state else {
            Issue.record("the first load should show a report")
            return
        }
        // The app is suspended overnight; Today reloads when it comes back to the foreground.
        instant.advance(by: 86_400)
        #expect(ReloadOnDataChange.reloads(from: .background, to: .active))
        #expect(ReloadOnDataChange.reloads(from: .inactive, to: .active))
        #expect(!ReloadOnDataChange.reloads(from: .active, to: .inactive))
        #expect(!ReloadOnDataChange.reloads(from: .inactive, to: .background))
        await model.load()
        guard case .loaded(let morning) = model.state else {
            Issue.record("the reload should show a report")
            return
        }
        #expect(morning.today != evening.today)
        #expect(morning.today == "2026-12-11")
    }

    @Test("Days and times are the phone's presentation of the engine's dates")
    func dates() {
        let locale = Locale(identifier: "en_GB")
        #expect(TodayDates.weekday("2026-12-12", locale: locale) == "Saturday")
        #expect(TodayDates.day("not a day", locale: locale) == "not a day")
        #expect(TodayDates.dayTime(epochSec: 1_796_904_000, zone: "UTC", locale: locale).hasSuffix("12:00"))
    }
}
