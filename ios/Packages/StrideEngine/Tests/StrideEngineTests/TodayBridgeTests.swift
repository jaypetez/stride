import Foundation
import StrideEngine
import Testing

/// The Today facade (IOS-041): the request crosses as the engine's JSON and the screen comes back as text. The full
/// demo-season parity with Android (today-screen.json) is the app's `TodayParityTests`, which loads the rows from the
/// database as the screen does.
@Suite("Today bridge")
struct TodayBridgeTests {
    private let engine = StrideEngine.shared

    @Test("No runs and no form is the empty state")
    func emptyState() throws {
        let session = try engine.todaySession(
            TodayInputs(today: "2026-12-10", now: "2026-12-10T12:00:00Z", zone: "UTC"), plan: nil)
        #expect(session.streamIds.isEmpty)
        let report = try session.report(imperial: false)
        #expect(report.isEmpty)
        #expect(report.form.tsb == nil)
        #expect(report.readiness == nil)
        #expect(report.nextWorkout == nil)
        #expect(report.lastRun == nil)
        #expect(report.wellness == nil)
        #expect(!report.hasPlan)
        #expect(report.plan == nil)
        #expect(report.week.distance == TodayWeekLine(current: "0.0", previous: "0.0", change: "0.0"))
        #expect(report.week.runs == TodayWeekLine(current: "0", previous: "0", change: "0"))
    }

    @Test("Form, the week, the last run and wellness come back formatted")
    func formattedCards() throws {
        var inputs = TodayInputs(today: "2026-12-10", now: "2026-12-10T12:00:00Z", zone: "UTC")
        inputs.activities = [
            RecordedActivity(
                id: 1, name: "Easy run", sport: "RUN", startEpochSec: 1_796_896_800, timeZone: "UTC",
                durationSec: 3_060, movingTimeSec: 3_000, distanceM: 10_234, elevationGainM: nil, avgHr: 140,
                maxHr: 160, avgSpeedMps: 10_234.0 / 3_000.0, maxSpeedMps: nil, avgCadenceSpm: nil, calories: nil,
                source: "GARMIN", hasStreams: false, isRaceFlagged: false)
        ]
        inputs.loads = [TodayActivityLoad(activityId: 1, load: 61.6)]
        inputs.dailyLoads = [
            TodayDailyLoad(date: "2026-12-10", load: 61.6, ctl: 40.4, atl: 52.6, tsb: -12.2, acwr: nil)
        ]
        inputs.wellness = [
            TodayWellnessRow(
                date: "2026-12-09", restingHr: nil, hrvLastNightMs: nil, hrvWeeklyAvgMs: nil, hrvStatus: nil,
                sleepSec: nil, sleepScore: nil, stressAvg: 30, bodyBatteryHigh: nil, bodyBatteryLow: nil, steps: nil,
                weightKg: nil, source: "GARMIN"),
            TodayWellnessRow(
                date: "2026-12-10", restingHr: 48, hrvLastNightMs: nil, hrvWeeklyAvgMs: nil, hrvStatus: nil,
                sleepSec: 27_000, sleepScore: 81, stressAvg: nil, bodyBatteryHigh: nil, bodyBatteryLow: 12, steps: nil,
                weightKg: nil, source: "GARMIN"),
        ]
        let report = try engine.todaySession(inputs, plan: nil).report(imperial: false)
        #expect(!report.isEmpty)
        #expect(report.form.tsb == "−12")
        #expect(report.form.band == "PRODUCTIVE")
        #expect(report.form.ctl == "40")
        #expect(report.form.atl == "53")
        let run = try #require(report.lastRun)
        #expect(run.distance == "10.23 km")
        #expect(run.time == "50:00")
        #expect(run.pace == "4:53 /km")
        #expect(run.load == "62")
        #expect(report.week.distance == TodayWeekLine(current: "10.2", previous: "0.0", change: "+10.2"))
        #expect(report.week.runs == TodayWeekLine(current: "1", previous: "0", change: "+1"))
        #expect(report.nextWorkout != nil)
        let items = try #require(report.wellness).items
        #expect(items.map(\.kind) == ["restingHr", "sleep", "bodyBattery"])
        #expect(items[2] == TodayWellnessItem(kind: "bodyBattery", value: "–", caption: "12"))

        let miles = try engine.todaySession(inputs, plan: nil).report(imperial: true)
        #expect(miles.week.distanceUnit == "mi")
        #expect(miles.lastRun?.distance == "6.36 mi")
    }
}
