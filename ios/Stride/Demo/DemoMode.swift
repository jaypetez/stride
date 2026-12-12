import Foundation
import GRDB
import StrideEngine
import Synchronization

/// The demo-mode switch and the day its data was built for, kept in
/// `UserDefaults` with the other plain preferences (IOS-025; Android keeps
/// them in `UserPreferences`). Tests pass their own suite.
final class DemoPreferences: @unchecked Sendable {
    // UserDefaults is thread-safe; the class only forwards to it.
    private let defaults: UserDefaults

    private enum Key {
        static let isOn = "demoMode"
        static let seasonDay = "demoSeasonDay"
    }

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
    }

    /// Whether the app is in demo mode.
    var isOn: Bool {
        get { defaults.bool(forKey: Key.isOn) }
        set { defaults.set(newValue, forKey: Key.isOn) }
    }

    /// The `today` (`YYYY-MM-DD`) the demo database was filled for, if any.
    var seasonDay: String? {
        get { defaults.string(forKey: Key.seasonDay) }
        set { defaults.set(newValue, forKey: Key.seasonDay) }
    }
}

/// "Try the demo" (IOS-026, Android `DemoMode`, MVP-020): loads the shared
/// synthetic season into the separate demo database, so the whole app works
/// with no Garmin key (App Review 2.1(a)) and every snapshot sees the same
/// data. Leaving demo mode deletes the demo file and reopens the real one,
/// which is never touched.
///
/// The season comes from the shared Kotlin generator through
/// ``StrideEngine/demoSeason(today:seed:)``, so iOS stores exactly the rows
/// Android stores for the same day. Swift only copies them into the database.
/// The derived tables (metrics, daily load, best efforts, races) are filled by
/// the recompute pipeline over these rows, as for real data and as Android's
/// `DemoMode` does (IOS-032), so Fitness and Today have their series (IOS-044).
final class DemoMode: Sendable {
    private let holder: StoreHolder
    private let preferences: DemoPreferences
    private let clock: StrideClock
    private let engine: StrideEngine
    /// The runner's profile the recompute reads (demo data never rewrites it).
    private let syncPreferences: SyncPreferences
    /// Enter, exit and restore run one at a time.
    private let busy = Mutex(())

    init(
        holder: StoreHolder, preferences: DemoPreferences, clock: StrideClock, engine: StrideEngine = .shared,
        syncPreferences: SyncPreferences = SyncPreferences()
    ) {
        self.holder = holder
        self.preferences = preferences
        self.clock = clock
        self.engine = engine
        self.syncPreferences = syncPreferences
    }

    /// Whether the app is in demo mode.
    var isOn: Bool { preferences.isOn }

    /// Turns demo mode on: a fresh demo database filled with the season ending today.
    func enter() throws {
        try busy.withLock { _ in
            try rebuild()
            preferences.isOn = true
        }
    }

    /// Turns demo mode off: the real (possibly empty) database is open again
    /// and the demo file is deleted.
    func exit() throws {
        try busy.withLock { _ in
            try holder.discardDemo()
            preferences.isOn = false
            preferences.seasonDay = nil
        }
    }

    /// At launch: reopens the demo database if the app was left in demo mode,
    /// and rebuilds it when it was filled on an earlier day (or is missing), so
    /// the demo stays anchored to today instead of ageing (Android AUD-031).
    func restore() throws {
        try busy.withLock { _ in
            guard preferences.isOn else { return }
            try holder.switchTo(.demo)
            // No daily series means the last rebuild stopped before its recompute finished.
            let empty = try holder.current.read { db in
                try ActivityRecord.fetchCount(db) == 0 || DailyLoadRecord.fetchCount(db) == 0
            }
            if empty || preferences.seasonDay != clock.today {
                try rebuild()
            }
        }
    }

    /// What the app runs at launch: with `-StrideDemo` it makes sure demo mode
    /// is on (entering it if needed), otherwise it ``restore()``s.
    func start(with options: LaunchOptions) throws {
        if options.demo && !isOn {
            try enter()
        } else {
            try restore()
        }
    }

    private func rebuild() throws {
        let today = clock.today
        try holder.discardDemo()
        try holder.switchTo(.demo)
        try Self.load(into: holder.current, today: today, fallbackZone: clock.zone, engine: engine)
        try MetricsRecomputer(store: holder.current, preferences: syncPreferences, clock: clock, engine: engine)
            .recompute(changed: nil, from: nil)
        preferences.seasonDay = today
    }

    /// Writes the season ending on `today` into `store` in one transaction.
    /// `fallbackZone` dates an activity that carries no zone of its own.
    static func load(
        into store: StrideStore, today: String, fallbackZone: TimeZone, engine: StrideEngine = .shared
    ) throws {
        let season = try engine.demoSeason(today: today)
        try store.write { db in
            for demo in season.activities {
                try ActivityRecord(demo.activity, fallbackZone: fallbackZone).save(db)
                for lap in demo.laps {
                    try LapRecord(lap).save(db)
                }
                if let streams = demo.streams {
                    try StreamRecord(streams).save(db)
                }
                // The synthetic routes (MAP-004) need Room v5's route table, which the iOS store
                // gains with the map work; until then they are not stored.
            }
            for day in season.wellness {
                try DailyWellnessRecord(day).save(db)
            }
        }
    }
}
