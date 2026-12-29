import Foundation

/// What the Today widget shows (IOS-092): the engine's `TodayWidget` exactly as the app wrote it to the app group, read
/// back without the engine. The widget never opens the database, and every string and number here is engine text
/// (ADR 0012); the widget only lays it out. Compiled into the app (which writes it) and the widget (which reads it).
struct TodaySnapshot: Codable, Equatable, Sendable {
    /// One session: the plan screen's title, totals, step text and pace ranges.
    struct Session: Codable, Equatable, Sendable {
        let title: String
        let detailsText: String?
        let stepsText: String?
        /// "E 6:03–5:23 · I 4:16 /km".
        let paceText: String?
        let paces: [Pace]
    }

    /// A pace range in one Daniels zone.
    struct Pace: Codable, Equatable, Sendable {
        let letter: String
        let zoneIndex: Int
        let label: String
    }

    /// The plan week's completed distance against its planned distance, else this week's distance.
    struct Week: Codable, Equatable, Sendable {
        let weekNumber: Int?
        let doneText: String
        let plannedText: String?
        /// 0 to 1, for the progress bar.
        let fraction: Double?
    }

    /// What today holds.
    enum Kind: String, Codable, Sendable {
        case session, done, rest, halted, suggested, empty
        /// The app could not read its database, and no check-in stops training: nothing is known about today.
        case unread
    }

    /// The local day it is for (YYYY-MM-DD).
    let date: String
    let kind: Kind
    let sessions: [Session]
    /// The planned titles when the adaptation rules changed today.
    let planned: [String]
    /// A message under the widget's title; nil: the widget's own words. Nil when halted too, so no symptom is named
    /// outside the app (#1130).
    let note: String?
    let week: Week
    /// The Siri answer.
    let answer: String

    /// The snapshot as JSON (the app's file), or nil when it cannot be read.
    static func decode(_ data: Data) -> TodaySnapshot? {
        try? JSONDecoder().decode(TodaySnapshot.self, from: data)
    }
}

/// The snapshot's file in the app group's container, which the app and the widget share.
struct TodaySnapshotFile: Sendable {
    /// The app group both targets' entitlements name.
    static let appGroup = "group.org.stride.app"
    static let fileName = "today-widget-2.json"
    /// The first version's file. Its day was worked out by the older rules, which can name another session than the
    /// app does, so it is never read, only removed.
    static let oldFileName = "today-widget.json"

    let url: URL

    init(directory: URL) {
        url = directory.appendingPathComponent(Self.fileName)
    }

    private func removeOld() {
        try? FileManager.default.removeItem(
            at: url.deletingLastPathComponent().appendingPathComponent(Self.oldFileName))
    }

    /// The file in the app group, or nil when the container is not available (an unsigned build).
    static func appGroupFile() -> TodaySnapshotFile? {
        FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: appGroup).map {
            TodaySnapshotFile(directory: $0)
        }
    }

    /// The file's bytes, or nil when there is none yet.
    func data() -> Data? {
        try? Data(contentsOf: url)
    }

    /// The snapshot, or nil when there is none yet or it cannot be read.
    func read() -> TodaySnapshot? {
        data().flatMap(TodaySnapshot.decode)
    }

    /// Replaces the file in one step, so the widget never reads half of it.
    func write(_ data: Data) throws {
        try data.write(to: url, options: .atomic)
        removeOld()
    }

    /// Removes the file (nothing to show, e.g. after "Delete all data").
    func remove() {
        try? FileManager.default.removeItem(at: url)
        removeOld()
    }
}

/// Calendar days for the widget's timeline: whether a snapshot is still today's, and when the next day starts.
enum TodaySnapshotDay {
    /// `date` as YYYY-MM-DD in `zone`.
    static func key(of date: Date, in zone: TimeZone = .autoupdatingCurrent) -> String {
        let formatter = DateFormatter()
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = zone
        formatter.dateFormat = "yyyy-MM-dd"
        return formatter.string(from: date)
    }

    /// The start of the day after `date` in `zone`, when the widget asks for a new timeline.
    static func nextDay(after date: Date, in zone: TimeZone = .autoupdatingCurrent) -> Date {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = zone
        let start = calendar.startOfDay(for: date)
        return calendar.date(byAdding: .day, value: 1, to: start) ?? date.addingTimeInterval(86_400)
    }
}
