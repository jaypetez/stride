import BackgroundTasks
import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The morning report (IOS-105) in the background refresh, at launch and in You (permission, cancel, reschedule), and
/// the engine's report read from the stored rows.
@MainActor
@Suite("Morning report")
struct MorningReportTests {
    // MARK: - Background refresh

    @Test("A background refresh syncs, checks, and asks again in 30 minutes until sleep is in, then tomorrow")
    func backgroundRefresh() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        let store = MorningFixture.Defaults()
        defer { store.remove() }
        store.setting.isOn = true
        store.setting.minuteOfDay = 11 * 60  // The harness's clock is at 12:00 UTC: inside the window.
        let notifier = FakeMorningNotifier()
        let reports = FakeMorningReports(MorningFixture.report(sleep: false))
        let scheduler = RecordingScheduler()
        let background = BackgroundSync(
            syncer: harness.syncer, scheduler: scheduler, clock: harness.clock,
            morning: MorningReporter(setting: store.setting, notifier: notifier, reports: reports, clock: harness.clock)
        )

        guard case .success = await background.handleAppRefresh() else {
            Issue.record("the background sync failed")
            return
        }
        let retry = try #require(scheduler.requests.last as? BGAppRefreshTaskRequest)
        #expect(retry.identifier == BackgroundSync.taskIdentifier)
        #expect(retry.earliestBeginDate == SyncHarness.now.addingTimeInterval(MorningReportSchedule.retryInterval))
        #expect(notifier.posts.isEmpty)

        reports.set(MorningFixture.report(sleep: true))
        _ = await background.handleAppRefresh()
        #expect(notifier.posts.count == 1)
        let tomorrow = try #require(scheduler.requests.last as? BGAppRefreshTaskRequest)
        #expect(tomorrow.earliestBeginDate == (try MorningFixture.instant("2026-12-11T11:00:00Z")))

        // The setting off: back to the daily sync.
        store.setting.isOn = false
        _ = await background.handleAppRefresh()
        let daily = try #require(scheduler.requests.last as? BGAppRefreshTaskRequest)
        #expect(daily.earliestBeginDate == SyncHarness.now.addingTimeInterval(BackgroundSync.interval))
        #expect(notifier.posts.count == 1)
    }

    @Test("The check holds the sync lock, so Delete all data cannot run in the middle of it")
    func checkHoldsLock() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        let store = MorningFixture.Defaults()
        defer { store.remove() }
        store.setting.isOn = true
        store.setting.minuteOfDay = 11 * 60
        let reports = FakeMorningReports(MorningFixture.report(sleep: true))
        let syncLock = harness.lock
        reports.onRead { #expect(syncLock.isHeld) }
        let scheduler = RecordingScheduler()
        let background = BackgroundSync(
            syncer: harness.syncer, scheduler: scheduler, clock: harness.clock,
            morning: MorningReporter(
                setting: store.setting, notifier: FakeMorningNotifier(), reports: reports, clock: harness.clock))
        _ = await background.syncAndCheck()
        #expect(reports.readCount == 1)
        #expect(!syncLock.isHeld)
        #expect(scheduler.requests.count == 1)

        // Everything deleted between the sync and the check: no refresh is asked for again.
        store.remove()
        _ = await background.syncAndCheck()
        #expect(reports.readCount == 1)
        #expect(scheduler.requests.count == 1)
    }

    @Test("The launch syncs and checks once")
    func launchCheck() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        let store = MorningFixture.Defaults()
        defer { store.remove() }
        store.setting.isOn = true
        store.setting.minuteOfDay = 11 * 60
        let notifier = FakeMorningNotifier()
        let morning = MorningReporter(
            setting: store.setting, notifier: notifier, reports: FakeMorningReports(MorningFixture.report(sleep: true)),
            clock: harness.clock)
        let controller = SyncController(
            status: harness.status, syncer: harness.syncer,
            background: BackgroundSync(
                syncer: harness.syncer, scheduler: RecordingScheduler(), clock: harness.clock, morning: morning),
            preferences: harness.preferences)
        _ = await controller.syncOnLaunch()
        await controller.checkMorningReportOnResume()
        _ = await controller.syncOnLaunch()
        #expect(notifier.posts.count == 1)
    }

    @Test("The report is the engine's, read from the stored rows through the Today session")
    func storeReader() throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        try harness.fillRealStore()
        let reader = StoreMorningReportReader(
            holder: harness.holder, preferences: harness.services.syncPreferences, units: harness.services.units,
            clock: harness.services.clock)
        let report = try reader.morningReport()
        #expect(report.date == YouHarness.today)
        #expect(!report.title.isEmpty && !report.body.isEmpty)
    }

    @Test("Demo mode: nothing is posted, the day stays open and the next morning is still asked for")
    func demoMode() async throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        try harness.holder.switchTo(.demo)
        let services = harness.services
        let setting = services.morningReport
        setting.isOn = true
        setting.minuteOfDay = 11 * 60  // The harness's clock is at 12:00 UTC: inside the window.
        let notifier = FakeMorningNotifier()
        let reader = StoreMorningReportReader(
            holder: harness.holder, preferences: services.syncPreferences, units: services.units,
            clock: services.clock)
        let reporter = MorningReporter(setting: setting, notifier: notifier, reports: reader, clock: services.clock)
        #expect(await reporter.check() == .demo)
        #expect(notifier.posts.isEmpty)
        #expect(setting.notifiedDay == nil)
        #expect(reporter.earliestBegin(after: .demo) == (try MorningFixture.instant("2026-12-11T11:00:00Z")))
    }

    // MARK: - The setting in You

    @Test("Turning it on asks for permission and asks for the next refresh at the chosen time")
    func youTurnsOn() async throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        var services = harness.services
        let notifier = FakeMorningNotifier(authorized: false, grants: true)
        services.notifier = notifier
        let scheduler = RecordingScheduler()
        services.scheduler = scheduler
        let model = YouModel(services: services)
        await model.load()
        #expect(model.state?.morningReportOn == false)
        #expect(model.state?.morningReportMinute == MorningReportSetting.defaultMinuteOfDay)

        await model.setMorningReport(true)
        #expect(notifier.requestCount == 1)
        #expect(model.state?.morningReportOn == true)
        #expect(model.state?.notificationsDenied == false)
        #expect(services.morningReport.isOn)
        // The harness's clock is at 12:00 UTC on 10 December: tomorrow at 06:30.
        let request = try #require(scheduler.requests.last as? BGAppRefreshTaskRequest)
        #expect(request.earliestBeginDate == (try MorningFixture.instant("2026-12-11T06:30:00Z")))

        model.setMorningReportTime(13 * 60)
        #expect(services.morningReport.minuteOfDay == 13 * 60)
        #expect(model.state?.morningReportMinute == 13 * 60)
        let moved = try #require(scheduler.requests.last as? BGAppRefreshTaskRequest)
        #expect(moved.earliestBeginDate == (try MorningFixture.instant("2026-12-10T13:00:00Z")))
    }

    @Test("Turning it off cancels the notification and goes back to the daily refresh")
    func youTurnsOff() async throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        var services = harness.services
        let notifier = FakeMorningNotifier()
        services.notifier = notifier
        let scheduler = RecordingScheduler()
        services.scheduler = scheduler
        services.morningReport.isOn = true
        let model = YouModel(services: services)
        await model.load()
        #expect(model.state?.morningReportOn == true)

        await model.setMorningReport(false)
        #expect(notifier.cancelCount == 1)
        #expect(!services.morningReport.isOn)
        #expect(model.state?.morningReportOn == false)
        let request = try #require(scheduler.requests.last as? BGAppRefreshTaskRequest)
        #expect(request.earliestBeginDate == services.clock.now.addingTimeInterval(BackgroundSync.interval))
    }

    @Test("Permission denied: the switch stays off and says why, and nothing is posted")
    func youDenied() async throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        var services = harness.services
        let notifier = FakeMorningNotifier(authorized: false, grants: false)
        services.notifier = notifier
        let model = YouModel(services: services)
        await model.load()

        await model.setMorningReport(true)
        #expect(model.state?.morningReportOn == false)
        #expect(model.state?.notificationsDenied == true)
        #expect(!services.morningReport.isOn)
        let reporter = MorningReporter(
            setting: services.morningReport, notifier: notifier,
            reports: FakeMorningReports(MorningFixture.report(sleep: true)), clock: services.clock)
        #expect(await reporter.check() == .off)
        #expect(notifier.posts.isEmpty)

        // Turned on earlier, then notifications turned off in Settings: You says so on its next load.
        services.morningReport.isOn = true
        await model.load()
        #expect(model.state?.notificationsDenied == true)
    }

    @Test("Back from Settings the card follows what notifications are now allowed to do")
    func youRefreshesAccess() async throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        var services = harness.services
        let notifier = FakeMorningNotifier(authorized: false, grants: false)
        services.notifier = notifier
        let model = YouModel(services: services)
        await model.load()

        // Just refused: the prompt closing brings the app back in front, and the explanation stays.
        await model.setMorningReport(true)
        await model.refreshNotificationAccess()
        #expect(model.state?.notificationsDenied == true)
        // Allowed in Settings: the explanation goes, and the switch is still the runner's to turn on.
        notifier.setAuthorized(true)
        await model.refreshNotificationAccess()
        #expect(model.state?.notificationsDenied == false)
        #expect(model.state?.morningReportOn == false)

        // On, then refused in Settings.
        services.morningReport.isOn = true
        await model.load()
        #expect(model.state?.notificationsDenied == false)
        notifier.setAuthorized(false)
        await model.refreshNotificationAccess()
        #expect(model.state?.notificationsDenied == true)
    }

    @Test("The time picker's date round-trips to minutes after midnight")
    func timePicker() {
        for minute in [0, 15, 6 * 60 + 30, 23 * 60 + 59] {
            #expect(YouMorningTime.minute(of: YouMorningTime.date(minute)) == minute)
        }
    }
}

/// A tapped notification's link and the window that opens it (IOS-105).
@MainActor
@Suite("Notification links")
struct NotificationLinksTests {
    @Test("A window in the background leaves the link for the one in front, which opens it once")
    func activeWindowTakesTheLink() throws {
        let links = NotificationLinks()
        let today = try #require(URL(string: SystemMorningNotifier.link))
        links.open(today)
        #expect(links.take(isActive: false) == nil)
        #expect(links.pending == today)
        #expect(links.take(isActive: true) == today)
        #expect(links.pending == nil)
        #expect(links.take(isActive: true) == nil)
    }
}
