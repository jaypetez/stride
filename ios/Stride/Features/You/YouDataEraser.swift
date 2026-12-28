import Foundation

/// You → Data and privacy → Delete all data (IOS-050, Android `DataEraser.wipeEverything`): holding the sync lock so no
/// sync can write rows back, deletes both databases first, then cancels background sync and the morning report's
/// notification, and removes the workouts sent to the Apple Watch, the Today widget's snapshot, the check-in answer,
/// every Keychain item, the temporary files and every preference. With the preferences gone the app is back on
/// onboarding.
///
/// Nothing is touched while a demo is on (``YouError/demoOn``: the runs and keys behind it are the runner's own) or a
/// sync runs (``YouError/syncRunning``, #924). When the databases cannot be deleted it throws ``YouError/notDeleted``
/// and nothing else is touched, also when they could not be opened at launch (#1284). From the first deleted file on
/// there is no way back: every step is tried, and what is still there is deleted at the next launch
/// (``finishAtLaunch(services:)``), as after an app that was closed half way.
enum YouDataEraser {
    static func wipeEverything(services: YouServices) async throws {
        guard !services.isInDemo else { throw YouError.demoOn }
        guard services.lock.tryAcquire() else { throw YouError.syncRunning }
        defer { services.lock.release() }
        // Again: a demo may have started meanwhile.
        guard !services.isInDemo else { throw YouError.demoOn }
        let marker: WipeMarker
        let databases: StoreWipe
        do {
            let directory = try services.databaseDirectory()
            marker = WipeMarker(directory: directory)
            databases = try wipeDatabases(services, in: directory, marker: marker)
        } catch {
            throw YouError.notDeleted
        }
        let isRestGone = removeTheRest(services)
        let isGone = databases != .unfinished && isRestGone
        var left = WipeLeftovers(watch: !(await removeWatchWorkouts(services)))
        if !isGone {
            left.restart = .unfinished
        } else if databases == .closed {
            left.restart = .deleted
        }
        // Before the preferences go and onboarding would come up: without a database it can do nothing.
        if left != WipeLeftovers() { services.report(left) }
        removePreferences(services)
        guard isGone else { return }
        do {
            try marker.clear()
        } catch {
            left.restart = .unfinished
            services.report(left)
        }
    }

    /// Finishes a wipe that did not get to its end. Call it at launch before the database is opened or anything syncs:
    /// with the Garmin key still there, a sync would bring the runs back. False when something is still there; then
    /// the app must not open its database.
    static func finishAtLaunch(services: YouServices) -> Bool {
        guard let directory = try? services.databaseDirectory() else { return true }
        let marker = WipeMarker(directory: directory)
        guard marker.isSet else { return true }
        let areDatabasesGone = (try? StoreFiles.removeAll(in: directory)) != nil
        let isRestGone = removeTheRest(services)
        // Waits for nothing: the launch goes on meanwhile.
        let watch = services.watch
        let wasSent = WatchSendMemory(defaults: services.defaults).sentKey != nil
        let report = services.report
        removePreferences(services)
        guard areDatabasesGone, isRestGone, (try? marker.clear()) != nil else {
            report(WipeLeftovers(restart: .unfinished))
            return false
        }
        Task.detached {
            if !(await WatchWipe.run(watch, wasSent: wasSent)) { report(WipeLeftovers(watch: true)) }
        }
        return true
    }

    /// The marker is set before the first file goes, and taken back when none could. Without an open database its
    /// files are still there: delete them themselves.
    private static func wipeDatabases(
        _ services: YouServices, in directory: URL, marker: WipeMarker
    ) throws -> StoreWipe {
        try StoreFiles.requireDeletable(in: directory)
        try marker.set()
        guard let holder = services.holder else {
            return (try? StoreFiles.removeAll(in: directory)) == nil ? .unfinished : .closed
        }
        do {
            return try holder.wipe()
        } catch {
            try? marker.clear()
            throw error
        }
    }

    /// Everything but the databases, the watch and the preferences. One that fails does not keep the others.
    private static func removeTheRest(_ services: YouServices) -> Bool {
        services.scheduler.cancelAll()
        // The morning report's notification goes too (IOS-105); its setting goes with the preferences.
        services.notifier.cancel()
        // The Today widget's copy of today's plan goes too (IOS-092).
        services.clearWidget()
        URLCache.shared.removeAllCachedResponses()
        // The kept check-in answer is a file of its own (#1134).
        let isCheckInGone = (try? services.checkIns.removeAll()) != nil
        let areSecretsGone = (try? services.secrets.removeAll()) != nil
        removeTemporaryFiles(in: services.temporaryDirectory)
        return isCheckInGone && areSecretsGone
    }

    /// The workouts on the watch are read before the preferences, which remember that some were sent.
    private static func removeWatchWorkouts(_ services: YouServices) async -> Bool {
        let memory = WatchSendMemory(defaults: services.defaults)
        let wasSent = memory.sentKey != nil
        // Forgotten first, so an open plan does not send them again.
        memory.sentKey = nil
        return await WatchWipe.run(services.watch, wasSent: wasSent)
    }

    /// What the app wrote to share, the plan's calendar file among it. One that will not go does not hold up the rest,
    /// or a next launch: iOS empties this directory too.
    private static func removeTemporaryFiles(in directory: URL) {
        let files = FileManager.default
        for url in (try? files.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)) ?? [] {
            try? files.removeItem(at: url)
        }
    }

    /// Key by key, so views reading a key with @AppStorage (onboarding, units, the theme) see it change at once.
    private static func removePreferences(_ services: YouServices) {
        guard let domain = services.defaultsDomain, let stored = services.defaults.persistentDomain(forName: domain)
        else { return }
        for key in stored.keys {
            services.defaults.removeObject(forKey: key)
        }
    }
}

/// What "Delete all data" has to tell the runner afterwards; empty when all went well.
struct WipeLeftovers: Equatable, Sendable {
    /// Stride must be closed and opened again.
    var restart: RestartReason?
    /// Workouts Stride sent may still be on the Apple Watch.
    var watch = false
}

/// An empty file next to the databases that says a wipe has begun and is not finished. It is not a preference: those
/// are deleted by the wipe.
struct WipeMarker {
    static let fileName = "wipe-unfinished"

    let directory: URL

    private var file: URL { directory.appending(component: Self.fileName, directoryHint: .notDirectory) }

    var isSet: Bool { FileManager.default.fileExists(atPath: file.path(percentEncoded: false)) }

    func set() throws {
        try StoreFiles.prepareDirectory(directory)
        try Data().write(to: file, options: .completeFileProtectionUntilFirstUserAuthentication)
        try StoreFiles.protect(file)
    }

    func clear() throws {
        guard isSet else { return }
        try FileManager.default.removeItem(at: file)
    }
}
