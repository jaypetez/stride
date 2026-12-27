import Foundation

@testable import Stride

/// One row for each table a runner fills by hand (IOS-113), every optional column filled.
extension StoreSamples {
    static let fuelProduct = FuelProductRecord(
        id: "gel", name: "Gel", carbsG: 25.5, createdAt: "2026-12-01T08:00:00Z")

    static let fuelLog = FuelLogRecord(
        id: "log-1", date: "2026-12-02", durationMin: 95.5, plannedG: 90, takenG: 80.5, comfort: "good",
        note: "Easy to take", activityId: 100, sessionKey: "2026-12-02.0", sweatLossMlPerHour: 700)

    static let fuelSettings = FuelSettingsRecord(goalGPerHour: 62.5)

    static let raceChecklist = RaceChecklistRecord(
        raceDate: "2027-03-07", itemId: "own-1", text: "Pack a hat", daysBefore: 2, hidden: true,
        doneAt: "2026-12-02T08:00:00Z")

    static let selfReport = SelfReportRecord(
        date: "2026-12-02", energy: 2, soreness: 5, stress: 4, recordedAt: "2026-12-02T07:00:00Z")

    static let timeTrial = TimeTrialRecord(
        id: "trial-1", date: "2026-11-14", distanceM: 5_000, timeSec: 1_290.5, altitudeM: 120.5, tempC: 18.5,
        dewPointC: 9.5, createdAt: "2026-11-14T10:00:00Z")

    static let raceConditions = RaceConditionsRecord(
        activityId: 100, altitudeM: 250.5, tempC: 21.5, dewPointC: 12.5, setAt: "2026-12-02T12:00:00Z")

    static let runFeel = RunFeelRecord(
        activityId: 100, effort: 6, note: "Heavy legs", updatedAt: "2026-12-02T12:00:00Z")

    static let strengthPreferences = StrengthPreferencesRecord(
        sessionsPerWeek: 2, equipment: "gym", minutes: 20, avoidDays: "1,7", startedOn: "2026-11-01")

    static let strengthLog = StrengthLogRecord(
        id: 1, date: "2026-12-01", sessionId: "strength.build.gym.20.a", durationSec: 1_200, completed: true,
        feel: "hurt", loggedAt: "2026-12-01T18:00:00Z")

    static let strengthRecorded = StrengthRecordedRecord(recordId: "watch-1", date: "2026-12-01", durationSec: 1_210)

    static let racePlan = RacePlanRecord(
        raceDate: "2027-03-07", targetSec: 2_700.5, negativeSplit: true, mileSplits: false, startTime: "09:30",
        tempC: 4.5, dewPointC: 1.5, courseName: "River loop", course: "0.0,12.0 100.0,13.5", splitsReady: true,
        startedAt: "2027-03-07T09:30:00Z", outcome: "finished", recoveryWanted: true)

    static let shoe = ShoeRecord(
        id: "shoe-1", name: "Daily", startKm: 120.5, retireLimitKm: 700, forRaces: true,
        retiredAt: "2026-12-01T08:00:00Z", createdAt: "2026-10-01T08:00:00Z")

    static let shoeDefault = ShoeDefaultRecord(fromEpochSec: 1_764_000_000, shoeId: "shoe-1")

    static let runShoe = RunShoeRecord(activityId: 100, shoeId: "shoe-1")

    static let entered: [any StoreRecord] = [
        fuelProduct, fuelLog, fuelSettings, raceChecklist, selfReport, timeTrial, raceConditions, runFeel,
        strengthPreferences, strengthLog, strengthRecorded, racePlan, shoe, shoeDefault, runShoe,
    ]
}
