import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The morning report (IOS-105): when the refreshes are asked for (the next occurrence of the chosen time, across
/// midnight and daylight-saving changes, and 30-minute retries for 3 hours) and the once-a-day check.
@Suite("Morning report schedule")
struct MorningReportScheduleTests {
    // MARK: - Request dates

    @Test("The next refresh is the next occurrence of the chosen time: today's while ahead, else tomorrow's")
    func nextOccurrence() throws {
        let zone = MorningFixture.london
        #expect(
            MorningReportSchedule.nextOccurrence(
                after: try MorningFixture.instant("2026-12-10T05:00:00Z"), minute: MorningFixture.morning, zone: zone)
                == (try MorningFixture.instant("2026-12-10T06:30:00Z")))
        #expect(
            MorningReportSchedule.nextOccurrence(
                after: try MorningFixture.instant("2026-12-10T06:30:00Z"), minute: MorningFixture.morning, zone: zone)
                == (try MorningFixture.instant("2026-12-11T06:30:00Z")))
        // Summer time: 06:30 in London is 05:30 UTC.
        #expect(
            MorningReportSchedule.nextOccurrence(
                after: try MorningFixture.instant("2026-07-01T12:00:00Z"), minute: MorningFixture.morning, zone: zone)
                == (try MorningFixture.instant("2026-07-02T05:30:00Z")))
    }

    @Test("Across midnight: a late evening time and a time just after midnight")
    func acrossMidnight() throws {
        // 23:30, asked at 23:45: tomorrow's.
        #expect(
            MorningReportSchedule.nextOccurrence(
                after: try MorningFixture.instant("2026-12-10T23:45:00Z"), minute: 23 * 60 + 30, zone: .gmt)
                == (try MorningFixture.instant("2026-12-11T23:30:00Z")))
        // 00:15, asked at 23:50: 25 minutes later, on the next date.
        #expect(
            MorningReportSchedule.nextOccurrence(
                after: try MorningFixture.instant("2026-12-31T23:50:00Z"), minute: 15, zone: .gmt)
                == (try MorningFixture.instant("2027-01-01T00:15:00Z")))
        // In New York (UTC-5) 06:30 on 10 December is 11:30 UTC: asked at 04:00 UTC (23:00 on the 9th) it is that one.
        #expect(
            MorningReportSchedule.nextOccurrence(
                after: try MorningFixture.instant("2026-12-10T04:00:00Z"), minute: MorningFixture.morning,
                zone: MorningFixture.newYork)
                == (try MorningFixture.instant("2026-12-10T11:30:00Z")))
    }

    @Test("Daylight saving: the chosen time stays the wall-clock time, and a skipped time moves to after the jump")
    func daylightSaving() throws {
        let zone = MorningFixture.newYork
        // Clocks go forward at 02:00 on 14 March 2027: 06:30 is EDT (UTC-4) that morning, 23 hours after the last.
        let before = try MorningFixture.instant("2027-03-13T11:30:00Z")
        let spring = MorningReportSchedule.nextOccurrence(after: before, minute: MorningFixture.morning, zone: zone)
        #expect(spring == (try MorningFixture.instant("2027-03-14T10:30:00Z")))
        #expect(spring.timeIntervalSince(before) == 23 * 60 * 60)
        // Clocks go back at 02:00 on 7 November 2027: 06:30 is EST (UTC-5), 25 hours after the last.
        let autumnBefore = try MorningFixture.instant("2027-11-06T10:30:00Z")
        let autumn = MorningReportSchedule.nextOccurrence(
            after: autumnBefore, minute: MorningFixture.morning, zone: zone)
        #expect(autumn == (try MorningFixture.instant("2027-11-07T11:30:00Z")))
        #expect(autumn.timeIntervalSince(autumnBefore) == 25 * 60 * 60)
        // 02:30 does not exist on 14 March 2027: the next time that does, on that day.
        let skipped = MorningReportSchedule.nextOccurrence(
            after: try MorningFixture.instant("2027-03-13T12:00:00Z"), minute: 2 * 60 + 30, zone: zone)
        #expect(skipped >= (try MorningFixture.instant("2027-03-14T07:00:00Z")))
        #expect(skipped < (try MorningFixture.instant("2027-03-14T08:00:00Z")))
    }

    @Test("Waiting retries 30 minutes later inside the 3-hour window, then goes to the next morning")
    func retryWindow() throws {
        func begin(_ iso: String, waiting: Bool, minute: Int? = MorningFixture.morning) throws -> Date {
            MorningReportSchedule.earliestBegin(
                now: try MorningFixture.instant(iso), minute: minute, zone: .gmt, waiting: waiting)
        }
        #expect(
            try begin("2026-12-10T06:40:00Z", waiting: true) == (try MorningFixture.instant("2026-12-10T07:10:00Z")))
        // The last retry that still falls in the window (it ends at 09:30).
        #expect(
            try begin("2026-12-10T09:00:00Z", waiting: true) == (try MorningFixture.instant("2026-12-10T09:30:00Z")))
        // Past it: tomorrow morning.
        #expect(
            try begin("2026-12-10T09:10:00Z", waiting: true) == (try MorningFixture.instant("2026-12-11T06:30:00Z")))
        #expect(
            try begin("2026-12-10T10:00:00Z", waiting: true) == (try MorningFixture.instant("2026-12-11T06:30:00Z")))
        // Notified (or denied): tomorrow morning.
        #expect(
            try begin("2026-12-10T06:40:00Z", waiting: false) == (try MorningFixture.instant("2026-12-11T06:30:00Z")))
        // Before the window: this morning.
        #expect(
            try begin("2026-12-10T05:00:00Z", waiting: true) == (try MorningFixture.instant("2026-12-10T06:30:00Z")))
        // Off: the normal daily sync, a day later.
        #expect(
            try begin("2026-12-10T06:40:00Z", waiting: true, minute: nil)
                == (try MorningFixture.instant("2026-12-11T06:40:00Z")))
        // A window that started before midnight runs on past it.
        let late = 23 * 60
        #expect(
            try begin("2026-12-11T00:30:00Z", waiting: true, minute: late)
                == (try MorningFixture.instant("2026-12-11T01:00:00Z")))
    }

    // MARK: - The check

    @Test("Before sleep arrives the check waits; once it is in, one notification with the engine's text")
    func onceADay() async throws {
        let store = MorningFixture.Defaults()
        defer { store.remove() }
        store.setting.isOn = true
        let notifier = FakeMorningNotifier()
        let reports = FakeMorningReports(MorningFixture.report(sleep: false))
        let reporter = try MorningFixture.reporter(
            store.setting, at: "2026-12-10T07:00:00Z", notifier: notifier, reports: reports)

        #expect(reporter.isDue)
        #expect(await reporter.check() == .waiting)
        #expect(notifier.posts.isEmpty)
        #expect(reporter.earliestBegin(after: .waiting) == (try MorningFixture.instant("2026-12-10T07:30:00Z")))

        reports.set(MorningFixture.report(sleep: true))
        #expect(await reporter.check() == .notified)
        let posted = FakeMorningNotifier.Post(title: "Readiness 82 · High", body: "7h 12m sleep. Today: Easy run.")
        #expect(notifier.posts == [posted])
        #expect(store.setting.notifiedDay == "2026-12-10")
        #expect(reporter.earliestBegin(after: .notified) == (try MorningFixture.instant("2026-12-11T06:30:00Z")))

        // A later refresh, the launch or the foreground that same morning: no second notification.
        #expect(!reporter.isDue)
        #expect(await reporter.check() == .alreadyNotified)
        let later = try MorningFixture.reporter(
            store.setting, at: "2026-12-10T08:00:00Z", notifier: notifier, reports: reports)
        #expect(await later.check() == .alreadyNotified)
        #expect(notifier.posts.count == 1)
        #expect(later.earliestBegin() == (try MorningFixture.instant("2026-12-11T06:30:00Z")))

        // The next morning is a new day.
        reports.set(MorningFixture.report(day: "2026-12-11", sleep: true))
        let tomorrow = try MorningFixture.reporter(
            store.setting, at: "2026-12-11T06:45:00Z", notifier: notifier, reports: reports)
        #expect(await tomorrow.check() == .notified)
        #expect(notifier.posts.count == 2)
    }

    @Test("Only one of two checks at once posts for the day")
    func concurrentChecks() async throws {
        let store = MorningFixture.Defaults()
        defer { store.remove() }
        store.setting.isOn = true
        let notifier = FakeMorningNotifier()
        let reporter = try MorningFixture.reporter(store.setting, at: "2026-12-10T07:00:00Z", notifier: notifier)
        async let first = reporter.check()
        async let second = reporter.check()
        let results = await [first, second]
        #expect(results.filter { $0 == .notified }.count == 1)
        #expect(notifier.posts.count == 1)
    }

    @Test("A refresh iOS runs hours late still posts that day's report, once, and the next is tomorrow's")
    func lateRefresh() async throws {
        let store = MorningFixture.Defaults()
        defer { store.remove() }
        store.setting.isOn = true
        let notifier = FakeMorningNotifier()
        let reports = FakeMorningReports(MorningFixture.report(sleep: false))
        // Past 09:30, when the 30-minute retries end.
        let late = try MorningFixture.reporter(
            store.setting, at: "2026-12-10T14:00:00Z", notifier: notifier, reports: reports)
        #expect(!late.isDue)
        #expect(await late.check() == .waiting)
        #expect(late.earliestBegin(after: .waiting) == (try MorningFixture.instant("2026-12-11T06:30:00Z")))

        reports.set(MorningFixture.report(sleep: true))
        let evening = try MorningFixture.reporter(
            store.setting, at: "2026-12-10T23:59:00Z", notifier: notifier, reports: reports)
        #expect(await evening.check() == .notified)
        #expect(await evening.check() == .alreadyNotified)
        #expect(notifier.posts.count == 1)
        #expect(evening.earliestBegin(after: .notified) == (try MorningFixture.instant("2026-12-11T06:30:00Z")))

        // Past midnight it is a new day, whose time has not come.
        let night = try MorningFixture.reporter(
            store.setting, at: "2026-12-11T00:10:00Z", notifier: notifier, reports: reports)
        #expect(await night.check() == .tooEarly)
    }

    @Test("No notification while off, before the chosen time, or when permission is denied")
    func noNotification() async throws {
        let store = MorningFixture.Defaults()
        defer { store.remove() }
        let notifier = FakeMorningNotifier()
        let reports = FakeMorningReports(MorningFixture.report(sleep: true))

        let off = try MorningFixture.reporter(
            store.setting, at: "2026-12-10T07:00:00Z", notifier: notifier, reports: reports)
        #expect(await off.check() == .off)
        #expect(!off.isDue)

        store.setting.isOn = true
        let early = try MorningFixture.reporter(
            store.setting, at: "2026-12-10T06:00:00Z", notifier: notifier, reports: reports)
        #expect(await early.check() == .tooEarly)

        let denied = FakeMorningNotifier(authorized: false)
        let refused = try MorningFixture.reporter(
            store.setting, at: "2026-12-10T07:00:00Z", notifier: denied, reports: reports)
        #expect(await refused.check() == .denied)
        #expect(refused.earliestBegin(after: .denied) == (try MorningFixture.instant("2026-12-11T06:30:00Z")))

        #expect(notifier.posts.isEmpty && denied.posts.isEmpty)
        #expect(reports.readCount == 0, "nothing reads the report when it could not be posted")
        #expect(store.setting.notifiedDay == nil)
    }

    @Test("A notification the system refuses leaves the day unnotified, to try again")
    func failedPost() async throws {
        let store = MorningFixture.Defaults()
        defer { store.remove() }
        store.setting.isOn = true
        let notifier = FakeMorningNotifier()
        notifier.failsToPost = true
        let reporter = try MorningFixture.reporter(store.setting, at: "2026-12-10T07:00:00Z", notifier: notifier)
        #expect(await reporter.check() == .waiting)
        #expect(store.setting.notifiedDay == nil)
    }

    @Test("The setting defaults to off at 06:30 and keeps a valid time")
    func settingDefaults() {
        let store = MorningFixture.Defaults()
        defer { store.remove() }
        let setting = store.setting
        #expect(!setting.isOn)
        #expect(setting.minuteOfDay == 6 * 60 + 30)
        #expect(setting.chosenMinute == nil)
        setting.minuteOfDay = 7 * 60
        #expect(setting.minuteOfDay == 420)
        setting.minuteOfDay = 24 * 60
        #expect(setting.minuteOfDay == MorningReportSetting.defaultMinuteOfDay)
        #expect(setting.claim("2026-12-10"))
        #expect(!setting.claim("2026-12-10"))
    }
}
