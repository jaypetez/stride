import Foundation

/// You → Data and privacy → Delete all data (IOS-050, Android `DataEraser.wipeEverything`): holding the sync lock so no
/// sync can write rows back, deletes both databases first, then cancels background sync and the morning report's
/// notification, and removes the workouts sent to the Apple Watch, the Today widget's snapshot, the check-in answers,
/// what a first start has kept, every Keychain item, the temporary files and every preference. With the preferences
/// gone the app is back on onboarding.
///
/// Nothing is touched while a demo is on (``YouError/demoOn``: the runs and keys behind it are the runner's own) or a
/// sync runs (``YouError/syncRunning``, #924). When the databases cannot be deleted it throws ``YouError/notDeleted``
/// and nothing else is touched, also when they could not be opened at launch (#1284). From the first deleted file on
/// there is no way back: every step is tried, and what is still there is deleted at the next launch
/// (``finishAtLaunch(services:)``), as after an app that was closed half way.
enum YouDataEraser {
    static func wipeEverything(services: YouServices) async throws {
        let marker = try wipeThisDevice(services)
        // Last, without the lock: the watch may take its time, and nothing on this device waits for it.
        let isWatchClean = await WatchWipe.run(
            services.watch, wasSent: marker.step?.wasSent ?? false,
            memory: WatchSendMemory(defaults: services.defaults))
        guard marker.step == .watch else { return }
        try? marker.clear()
        if !isWatchClean { services.report(WipeLeftovers(watch: true)) }
    }

    /// Everything but the watch. The marker it returns says what is still to do.
    private static func wipeThisDevice(_ services: YouServices) throws -> WipeMarker {
        guard !services.isInDemo else { throw YouError.demoOn }
        guard services.lock.tryAcquire() else { throw YouError.syncRunning }
        defer { services.lock.release() }
        // Again: a demo may have started meanwhile.
        guard !services.isInDemo else { throw YouError.demoOn }
        // Read before the preferences go: they remember it.
        let wasSent = WatchSendMemory(defaults: services.defaults).sentKey != nil
        let marker: WipeMarker
        let databases: StoreWipe
        do {
            let directory = try services.databaseDirectory()
            marker = WipeMarker(directory: directory)
            databases = try wipeDatabases(services, in: directory, marker: marker, wasSent: wasSent)
        } catch {
            throw YouError.notDeleted
        }
        let isGone = removeTheRest(services) && databases != .unfinished
        // Before the preferences go and onboarding would come up: without a database it can do nothing.
        if !isGone {
            services.report(WipeLeftovers(restart: .unfinished))
        } else if databases == .closed {
            services.report(WipeLeftovers(restart: .deleted))
        }
        removePreferences(services)
        if isGone, !leavesOnlyTheWatch(marker, wasSent: wasSent) {
            services.report(WipeLeftovers(restart: .unfinished))
        }
        return marker
    }

    /// Finishes a wipe that did not get to its end. Call it at launch before the database is opened or anything syncs:
    /// with the Garmin key still there, a sync would bring the runs back. False when something is still there; then
    /// the app must not open its database.
    static func finishAtLaunch(services: YouServices) -> Bool {
        guard let directory = try? services.databaseDirectory() else { return true }
        let marker = WipeMarker(directory: directory)
        guard marker.isSet else { return true }
        // Before the first unlock after a restart neither the marker nor the preferences can be read: these would seem
        // to be gone, and come back.
        guard let step = marker.step else {
            services.report(WipeLeftovers(restart: .unfinished))
            return false
        }
        if step != .watch {
            let areDatabasesGone = (try? StoreFiles.removeAll(in: directory)) != nil
            let isRestGone = removeTheRest(services)
            removePreferences(services)
            guard areDatabasesGone, isRestGone, leavesOnlyTheWatch(marker, wasSent: step.wasSent) else {
                services.report(WipeLeftovers(restart: .unfinished))
                return false
            }
        }
        // The launch does not wait for the watch.
        let watch = services.watch
        let report = services.report
        Task.detached {
            let isClean = await WatchWipe.run(watch, wasSent: step.wasSent)
            // Not the marker of another wipe begun meanwhile.
            if marker.step == .watch { try? marker.clear() }
            if !isClean { report(WipeLeftovers(watch: true)) }
        }
        return true
    }

    /// This device is done. A launch from here on must not touch what a new runner enters, so the marker goes, or says
    /// that only the watch is left. False when it could not be changed.
    private static func leavesOnlyTheWatch(_ marker: WipeMarker, wasSent: Bool) -> Bool {
        (try? wasSent ? marker.set(.watch) : marker.clear()) != nil
    }

    /// The marker is set before the first file goes, and taken back when none could. Without an open database its
    /// files are still there: delete them themselves.
    private static func wipeDatabases(
        _ services: YouServices, in directory: URL, marker: WipeMarker, wasSent: Bool
    ) throws -> StoreWipe {
        try StoreFiles.requireDeletable(in: directory)
        try marker.set(wasSent ? .everythingAndWatch : .everything)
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
        // The kept check-ins are a file of their own (IOS-121); what they held in a plan went with its database.
        let isCheckInGone = (try? services.checkIns.removeAll()) != nil
        // So is what a first start that was cut off has kept, health answers among it (IOS-135).
        let isDraftGone = (try? services.drafts.remove()) != nil
        let areSecretsGone = (try? services.secrets.removeAll()) != nil
        removeTemporaryFiles(in: services.temporaryDirectory)
        return isCheckInGone && isDraftGone && areSecretsGone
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

/// What a wipe that is not finished still has to do.
enum WipeStep: String, Sendable {
    case everything
    /// Workouts were sent to the Apple Watch too.
    case everythingAndWatch
    /// This device is done; only the workouts on the watch are left.
    case watch

    var wasSent: Bool { self != .everything }
}

/// A file next to the databases that says a wipe has begun, and what is left of it. It is not a preference: those are
/// deleted by the wipe.
struct WipeMarker {
    static let fileName = "wipe-unfinished"

    let directory: URL

    private var file: URL { directory.appending(component: Self.fileName, directoryHint: .notDirectory) }

    var isSet: Bool { FileManager.default.fileExists(atPath: file.path(percentEncoded: false)) }

    /// What is left to do; nil without a marker, and while it cannot be read (before the first unlock after a restart).
    /// Words it does not know mean everything.
    var step: WipeStep? {
        guard let data = try? Data(contentsOf: file) else { return nil }
        return String(bytes: data, encoding: .utf8).flatMap(WipeStep.init(rawValue:)) ?? .everything
    }

    func set(_ step: WipeStep) throws {
        try StoreFiles.prepareDirectory(directory)
        try Data(step.rawValue.utf8).write(
            to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        try StoreFiles.protect(file)
    }

    func clear() throws {
        guard isSet else { return }
        try FileManager.default.removeItem(at: file)
    }
}
