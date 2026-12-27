import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The goal race on You (IOS-134): the plan's race, else the runner's own; and what is left of it while the runner's
/// last health answer stops or holds training. The rules are the shared engine's (`GoalRaceBridgeTests`).
@MainActor
@Suite("You: the goal race")
struct YouGoalTests {
    /// The harness on day `day` after 10 December 2026, as after a restart: only files and preferences are left.
    private static func services(_ harness: YouHarness, day: Int = 0) -> YouServices {
        var services = harness.services
        services.clock = .pinned(at: PlanFixture.now.addingTimeInterval(Double(day) * 86_400), zone: .gmt)
        services.checkIns = CheckInStore(directory: harness.directory)
        return services
    }

    /// A 10K plan with a goal time, racing on 7 March 2027.
    private static func addPlan(_ harness: YouHarness) throws {
        try harness.fillRealStore()
        _ = try PlanLoader.create(PlanFixture.tenK, context: PlanFixture.context(harness.holder.current))
    }

    /// The state without the two facts a stop takes away: everything else is the same, so You never tells.
    private static func withoutTimeAndWeek(_ state: YouState) -> YouState {
        var state = state
        state.goal = state.goal.map {
            GoalRace(
                raceDate: $0.raceDate, daysToGo: $0.daysToGo, name: $0.name, distance: $0.distance,
                customDistanceText: $0.customDistanceText, fromPlan: $0.fromPlan)
        }
        return state
    }

    @Test("The plan's race counts, with its goal time and week")
    func planRace() throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        try Self.addPlan(harness)
        let race = try #require(Self.services(harness).state().goal)
        #expect(race.raceDate == "2027-03-07" && race.daysToGo == 87 && race.fromPlan)
        #expect(race.goalTimeText == "45:00" && race.weekNumber == nil, "the plan starts on Monday")
        let later = try #require(Self.services(harness, day: 30).state().goal)
        #expect(later.weekNumber == 4 && later.weekCount != nil && later.daysToGo == 57)
        let locale = Locale(identifier: "en_GB")
        #expect(YouText.raceTitle(race) == "10K")
        #expect(YouText.raceDetail(race, locale: locale).contains("7 Mar 2027"))
        #expect(YouText.daysToGo(race.daysToGo) == "days to go" && YouText.daysToGo(1) == "day to go")
    }

    @Test(
        "While training is stopped only the days are left: the next day, after a restart, a new plan and an undo",
        arguments: [CheckInSymptom.cardiac, nil])
    func stopped(symptom: CheckInSymptom?) throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        try Self.addPlan(harness)
        let before = Self.services(harness).state()
        if let symptom {
            try Self.services(harness).checkIns.answer(symptom, .real, clock: harness.services.clock)
        } else {
            // An answer that cannot be read.
            let file = harness.directory.appending(component: CheckInStore.fileName)
            try Data("not an answer".utf8).write(to: file)
        }

        let stopped = Self.services(harness).state()
        #expect(stopped.goal?.daysToGo == 87)
        #expect(stopped.goal?.goalTimeText == nil && stopped.goal?.weekNumber == nil && stopped.goal?.weekCount == nil)
        #expect(stopped == Self.withoutTimeAndWeek(before), "nothing else on You changes")

        // The next day, a month later, and with a new plan.
        #expect(Self.services(harness, day: 1).state().goal?.daysToGo == 86)
        #expect(Self.services(harness, day: 1).state().goal?.goalTimeText == nil)
        #expect(Self.services(harness, day: 30).state().goal?.weekNumber == nil)
        let store = harness.holder.current
        let plan = try #require(try store.savedPlan())
        try store.savePlan(id: "another", json: plan.planJson, keepingPrevious: true)
        #expect(Self.services(harness, day: 1).state().goal?.goalTimeText == nil)
        #expect(try store.restorePreviousPlan() != nil)
        #expect(Self.services(harness, day: 1).state().goal?.goalTimeText == nil)

        // Neither can be deleted, nor answered away.
        let services = Self.services(harness, day: 1)
        try services.checkIns.delete(.real, clock: services.clock)
        #expect(Self.services(harness, day: 1).state().goal?.goalTimeText == nil)
    }

    @Test("A fever takes the goal time away only while it covers race day")
    func heldRaceDay() throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        try Self.addPlan(harness)
        let services = Self.services(harness)
        try services.checkIns.answer(.systemic, .real, clock: services.clock)
        #expect(Self.services(harness).state().goal?.goalTimeText == "45:00")
        let eve = Self.services(harness, day: 86)
        try eve.checkIns.answer(.systemic, .real, clock: eve.clock)
        let race = try #require(Self.services(harness, day: 86).state().goal)
        #expect(race.daysToGo == 1 && race.goalTimeText == nil && race.weekNumber == nil)
    }

    @Test("Without a plan the runner's own race counts, but never in the demo")
    func ownRace() throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        #expect(harness.services.state().goal == nil)
        var profile = RunnerProfile()
        let half = try #require(StrideEngine.shared.profileRaceDistances.first { $0.key == "half" })
        profile.raceGoal = ProfileRaceGoal(distanceM: half.metres, date: "2027-03-14")
        harness.services.syncPreferences.profile = profile
        let race = try #require(harness.services.state().goal)
        #expect(race.daysToGo == 94 && race.distance == "half" && !race.fromPlan)

        try DemoMode(
            holder: harness.holder, preferences: harness.services.demoPreferences, clock: harness.services.clock
        ).enter()
        #expect(harness.services.state().goal == nil)
    }

    @Test("The goal page saves the race alone, and asks for the profile first when there is none")
    func goalPage() throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        let empty = YouProfileModel(services: harness.services)
        empty.load()
        empty.selectRace("half")
        #expect(!empty.save() && empty.missesProfile)

        var profile = RunnerProfile()
        profile.name = "Ada"
        profile.birthYear = 1990
        profile.maxHr = 190
        harness.services.syncPreferences.profile = profile
        let model = YouProfileModel(services: harness.services)
        model.load()
        model.selectRace("half")
        model.form.raceDate = "2027-03-14"
        #expect(model.save() && !model.missesProfile)
        let saved = harness.services.syncPreferences.profile
        #expect(saved.raceGoal?.date == "2027-03-14" && saved.maxHr == 190 && saved.name == "Ada")
        #expect(harness.services.state().goal?.raceDate == "2027-03-14")
    }
}
