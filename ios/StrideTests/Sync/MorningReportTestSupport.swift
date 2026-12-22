import Foundation
import StrideEngine
import Testing

@testable import Stride

/// Records what the morning report asks of the notification centre instead of calling `UNUserNotificationCenter`.
final class FakeMorningNotifier: MorningNotifying, @unchecked Sendable {
    struct Post: Equatable {
        let title: String
        let body: String
    }

    private let lock = NSLock()
    private var allowed: Bool
    private var posted: [Post] = []
    private var cancelled = 0
    private var requested = 0
    /// Whether a permission request is granted.
    let grants: Bool
    /// Posting throws, as when the system refuses the request.
    var failsToPost = false

    init(authorized: Bool = true, grants: Bool = true) {
        allowed = authorized
        self.grants = grants
    }

    var posts: [Post] { lock.withLock { posted } }
    var cancelCount: Int { lock.withLock { cancelled } }
    var requestCount: Int { lock.withLock { requested } }

    func requestAuthorization() async -> Bool {
        lock.withLock {
            requested += 1
            allowed = grants
            return grants
        }
    }

    /// Notifications allowed or refused in Settings.
    func setAuthorized(_ isAllowed: Bool) {
        lock.withLock { allowed = isAllowed }
    }

    func isAuthorized() async -> Bool { lock.withLock { allowed } }

    func post(title: String, body: String) async throws {
        if failsToPost { throw URLError(.cannotConnectToHost) }
        lock.withLock { posted.append(Post(title: title, body: body)) }
    }

    func cancel() {
        lock.withLock { cancelled += 1 }
    }
}

/// Hands back a fixed morning report, or fails, and counts the reads.
final class FakeMorningReports: MorningReportReading, @unchecked Sendable {
    private let lock = NSLock()
    private var report: MorningReport?
    private var reads = 0
    private var ranOnRead: (@Sendable () -> Void)?

    init(_ report: MorningReport?) {
        self.report = report
    }

    var readCount: Int { lock.withLock { reads } }

    /// Runs `action` at every read, as something happening in the middle of a check.
    func onRead(_ action: @escaping @Sendable () -> Void) {
        lock.withLock { ranOnRead = action }
    }

    func set(_ report: MorningReport?) {
        lock.withLock { self.report = report }
    }

    func morningReport() throws -> MorningReport {
        try lock.withLock {
            reads += 1
            ranOnRead?()
            guard let report else { throw URLError(.fileDoesNotExist) }
            return report
        }
    }
}

/// The morning report tests' shared fixtures: instants, a report, a `UserDefaults` suite and a reporter on a pinned
/// clock.
enum MorningFixture {
    static let london = TimeZone(identifier: "Europe/London") ?? .gmt
    static let newYork = TimeZone(identifier: "America/New_York") ?? .gmt
    /// 06:30.
    static let morning = MorningReportSetting.defaultMinuteOfDay

    static func instant(_ iso: String) throws -> Date {
        try #require(ISO8601DateFormatter().date(from: iso))
    }

    static func report(day: String = "2026-12-10", sleep: Bool) -> MorningReport {
        MorningReport(
            date: day, sleepArrived: sleep, title: "Readiness 82 · High", body: "7h 12m sleep. Today: Easy run.")
    }

    /// A `UserDefaults` suite for one test, removed by `remove`.
    struct Defaults {
        let name = "MorningReportTests-\(UUID().uuidString)"
        var defaults: UserDefaults { UserDefaults(suiteName: name) ?? .standard }
        var setting: MorningReportSetting { MorningReportSetting(defaults: defaults) }

        func remove() {
            UserDefaults(suiteName: name)?.removePersistentDomain(forName: name)
        }
    }

    static func reporter(
        _ setting: MorningReportSetting, at iso: String, zone: TimeZone = .gmt,
        notifier: FakeMorningNotifier = FakeMorningNotifier(),
        reports: FakeMorningReports = FakeMorningReports(MorningFixture.report(sleep: true))
    ) throws -> MorningReporter {
        MorningReporter(
            setting: setting, notifier: notifier, reports: reports,
            clock: .pinned(at: try instant(iso), zone: zone))
    }
}
