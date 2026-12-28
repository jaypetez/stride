import Foundation

/// The app's clock: the current instant and the zone that turns it into a
/// calendar day (Android `StrideClock`). Tests, snapshots and Maestro flows pin
/// it with a launch argument so demo data is the same on every run.
struct StrideClock: Sendable {
    private let instant: @Sendable () -> Date
    /// The zone "today" is taken in.
    let zone: TimeZone

    init(zone: TimeZone, now: @escaping @Sendable () -> Date) {
        self.zone = zone
        instant = now
    }

    /// The phone's clock and zone.
    static var system: StrideClock {
        StrideClock(zone: .autoupdatingCurrent) { Date() }
    }

    /// A clock stopped at `instant`.
    static func pinned(at instant: Date, zone: TimeZone) -> StrideClock {
        StrideClock(zone: zone) { instant }
    }

    var now: Date { instant() }

    /// Today as `YYYY-MM-DD` in ``zone``.
    var today: String { StoreDates.day(of: now, in: zone) }
}

/// What the app reads from its launch arguments: the iOS twin of the other
/// surfaces' `STRIDE_NOW` (AGENTS.md, "Determinism").
///
/// - `-StrideNow <ISO 8601 instant>` pins the clock, e.g. `-StrideNow 2026-12-10T12:00:00Z`.
/// - `-StrideTimeZone <IANA id or offset>` sets its zone; a pinned clock
///   without one uses UTC, so the day does not depend on the simulator's zone.
/// - `-StrideDemo` starts the app in demo mode.
/// - `-StrideFreshStart` opens the first start at its first page, whatever an earlier launch left of it.
///
/// A value that does not parse is ignored rather than guessed at.
struct LaunchOptions: Sendable {
    static let nowArgument = "-StrideNow"
    static let timeZoneArgument = "-StrideTimeZone"
    static let demoArgument = "-StrideDemo"
    static let freshStartArgument = "-StrideFreshStart"

    /// The pinned instant, if any.
    let now: Date?
    /// The pinned zone, if any.
    let timeZone: TimeZone?
    /// Whether to start in demo mode.
    let demo: Bool
    /// Whether to drop the draft of a first start that was cut off.
    let freshStart: Bool

    init(arguments: [String] = ProcessInfo.processInfo.arguments) {
        func value(after flag: String) -> String? {
            guard let index = arguments.firstIndex(of: flag), arguments.indices.contains(index + 1) else {
                return nil
            }
            return arguments[index + 1]
        }
        now = value(after: Self.nowArgument).flatMap(Self.instant)
        timeZone = value(after: Self.timeZoneArgument).flatMap(StoreDates.zone)
        demo = arguments.contains(Self.demoArgument)
        freshStart = arguments.contains(Self.freshStartArgument)
    }

    /// The clock these options ask for: pinned when `-StrideNow` is set,
    /// otherwise the phone's.
    var clock: StrideClock {
        guard let now else { return .system }
        return .pinned(at: now, zone: timeZone ?? .gmt)
    }

    /// An ISO 8601 instant, with or without fractional seconds.
    private static func instant(_ text: String) -> Date? {
        let plain = ISO8601DateFormatter()
        let fractional = ISO8601DateFormatter()
        fractional.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return plain.date(from: text) ?? fractional.date(from: text)
    }
}

extension StrideClock {
    /// Now, in Unix seconds.
    var epochSec: Int64 { Int64(now.timeIntervalSince1970) }
}
