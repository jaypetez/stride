import Foundation
import StrideEngine
import Testing

/// The goal race on You (IOS-134) through the facade. The rules are core:shared's `RaceCountdowns` and `KeptCheckIn`,
/// tested there; these check that they are put together so that a stop or a hold on race day leaves the race and
/// its date: no days to go, no goal time and no plan week.
@Suite struct GoalRaceBridgeTests {
    let engine = StrideEngine.shared
    let today = "2026-12-10"
    let raceDay = "2027-01-31"

    /// sync-recompute.json's plan: a half marathon on 31 January, goal 1:45:00.
    private func plan() throws -> TrainingPlan {
        let sync = try #require(try Golden.cases("sync-recompute.json").first)
        return try TrainingPlan(json: try sync.json("plan"))
    }

    private func race(_ checkIn: String?, on day: String? = nil) throws -> GoalRace {
        try #require(
            try engine.goalRace(plan: try plan(), profile: nil, checkIn: checkIn, today: day ?? today, units: .metric))
    }

    private var ownRace: RunnerProfile {
        var profile = RunnerProfile()
        profile.raceGoal = ProfileRaceGoal(distanceM: 15_000, date: "2027-05-16", targetTimeSec: 4_500)
        return profile
    }

    @Test func thePlansRaceCounts() throws {
        let race = try race(nil)
        #expect(race.raceDate == raceDay && race.daysToGo == 52 && race.fromPlan)
        #expect(race.distance == "half" && race.goalTimeText == "1:45:00")
        #expect(race.weekNumber == 5 && race.weekCount == 12)
    }

    /// Only the race and its date are left, and nothing says why.
    private func expectOnlyTheDate(_ race: GoalRace) {
        #expect(
            race == GoalRace(raceDate: raceDay, daysToGo: nil, name: race.name, distance: "half", fromPlan: true))
    }

    @Test func aStopLeavesOnlyTheDateUntilCleared() throws {
        let cardiac = try engine.checkInAnswered(nil, symptom: .cardiac, today: today)
        expectOnlyTheDate(try race(cardiac))
        // The next day and weeks later, whatever milder answer came after it.
        expectOnlyTheDate(try race(cardiac, on: "2026-12-11"))
        let later = try engine.checkInAnswered(cardiac, symptom: .none, today: "2027-01-10")
        expectOnlyTheDate(try race(later, on: "2027-01-10"))
        // An answer nobody can read is a stop too.
        expectOnlyTheDate(try race("", on: "2026-12-11"))
        expectOnlyTheDate(try race("{\"symptom\":\"?\"}"))
    }

    @Test func aHoldDoesSoOnlyWhenItCoversRaceDay() throws {
        let early = try engine.checkInAnswered(nil, symptom: .systemic, today: today)
        let counting = try race(early)
        #expect(counting.goalTimeText == "1:45:00" && counting.daysToGo == 52)
        let eve = "2027-01-30"
        let late = try engine.checkInAnswered(nil, symptom: .systemic, today: eve)
        expectOnlyTheDate(try race(late, on: eve))
    }

    @Test func theProfilesRaceCountsWithoutAPlanOrOnceItsRaceIsOver() throws {
        let own = try #require(
            try engine.goalRace(plan: nil, profile: ownRace, checkIn: nil, today: today, units: .metric))
        #expect(own.raceDate == "2027-05-16" && !own.fromPlan && own.weekNumber == nil)
        #expect(own.distance == "custom" && own.customDistanceText == "15.0 km" && own.goalTimeText == "1:15:00")
        let after = try engine.goalRace(
            plan: try plan(), profile: ownRace, checkIn: nil, today: "2027-02-01", units: .imperial)
        #expect(after?.raceDate == "2027-05-16" && after?.customDistanceText == "9.3 mi")
        #expect(try engine.goalRace(plan: nil, profile: nil, checkIn: nil, today: today, units: .metric) == nil)
        #expect(
            try engine.goalRace(plan: nil, profile: RunnerProfile(), checkIn: nil, today: today, units: .metric) == nil)
    }
}
