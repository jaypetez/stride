import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The goal race on You (IOS-134): the plan's race, else the runner's own; and what is left of it while the runner's
/// last health answer stops or holds training. The rules are the shared engine's (`GoalRaceBridgeTests`).
@MainActor
@Suite("You: the goal race", .appCheckInsStayEmpty)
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

    /// The state with only the race and its date: everything else stays, and nothing tells why.
    private static func onlyTheDate(_ state: YouState) -> YouState {
        var state = state
        state.goal = state.goal.map {
            GoalRace(
                raceDate: $0.raceDate, daysToGo: nil, name: $0.name, distance: $0.distance,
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
        #expect(YouText.daysToGo(87) == "days to go" && YouText.daysToGo(1) == "day to go")
    }

    @Test(
        "While training is stopped only the race and its date are left, also after a restart, a new plan or an undo",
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
        #expect(stopped.goal?.raceDate == "2027-03-07" && stopped.goal?.daysToGo == nil)
        #expect(stopped.goal?.goalTimeText == nil && stopped.goal?.weekNumber == nil && stopped.goal?.weekCount == nil)
        #expect(stopped == Self.onlyTheDate(before), "nothing else on You changes")

        // The next day, a month later, and with a new plan.
        for day in [1, 30] {
            let goal = try #require(Self.services(harness, day: day).state().goal)
            #expect(goal.daysToGo == nil && goal.goalTimeText == nil && goal.weekNumber == nil, "day \(day)")
        }
        let store = harness.holder.current
        let plan = try #require(try store.savedPlan())
        try store.savePlan(id: "another", json: plan.planJson, keepingPrevious: true)
        #expect(Self.services(harness, day: 1).state().goal?.daysToGo == nil)
        #expect(try store.restorePreviousPlan() != nil)
        #expect(Self.services(harness, day: 1).state().goal?.daysToGo == nil)

        // Neither can be deleted, nor answered away.
        let services = Self.services(harness, day: 1)
        try services.checkIns.deleteAnswers(in: store, clock: services.clock)
        #expect(Self.services(harness, day: 1).state().goal?.daysToGo == nil)
    }

    @Test("A fever stops the countdown only while it covers race day")
    func heldRaceDay() throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        try Self.addPlan(harness)
        let services = Self.services(harness)
        try services.checkIns.answer(.systemic, .real, clock: services.clock)
        let counting = try #require(Self.services(harness).state().goal)
        #expect(counting.goalTimeText == "45:00" && counting.daysToGo == 87)
        let eve = Self.services(harness, day: 86)
        try eve.checkIns.answer(.systemic, .real, clock: eve.clock)
        let race = try #require(Self.services(harness, day: 86).state().goal)
        #expect(
            race.raceDate == "2027-03-07" && race.daysToGo == nil && race.goalTimeText == nil && race.weekNumber == nil)
    }

    @Test("Pain that stops training, or covers race day, leaves only the race and its date")
    func pain() throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        try Self.addPlan(harness)
        let store = harness.holder.current
        let before = Self.services(harness).state()
        func answer(_ severity: PainReport.Severity, note: String? = nil, day: Int = 0) throws {
            let services = Self.services(harness, day: day)
            let report = PainReport(area: .knee, severity: severity, changesStride: false, note: note)
            try services.checkIns.answer(report, in: store, clock: services.clock)
        }

        try answer(.severe, note: "severe pain")
        #expect(Self.services(harness).state() == Self.onlyTheDate(before))
        #expect(Self.services(harness, day: 30).state().goal?.daysToGo == nil, "until the next answer")
        try answer(.none, day: 30)
        #expect(Self.services(harness, day: 30).state().goal?.daysToGo == 57)

        try answer(.severe, day: 40)
        #expect(Self.services(harness, day: 40).state().goal?.daysToGo == 47, "it does not reach race day")
        try answer(.severe, day: 86)
        let race = try #require(Self.services(harness, day: 86).state().goal)
        #expect(race.raceDate == "2027-03-07" && race.daysToGo == nil && race.goalTimeText == nil)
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

    @Test("After race day the goal page starts without a race, and a new one has no day until it is picked")
    func pastRace() throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        let half = try #require(StrideEngine.shared.profileRaceDistances.first { $0.key == "half" })
        var profile = RunnerProfile()
        profile.name = "Ada"
        profile.birthYear = 1990
        for (date, isKept) in [("2026-12-09", false), (YouHarness.today, true)] {
            profile.raceGoal = ProfileRaceGoal(distanceM: half.metres, date: date)
            harness.services.syncPreferences.profile = profile
            let model = YouProfileModel(services: harness.services)
            model.load(forGoal: true)
            #expect(model.form.raceDistance == (isKept ? "half" : nil) && model.form.raceDate == (isKept ? date : nil))
            guard !isKept else { continue }
            model.selectRace("half")
            #expect(model.form.raceDate == nil, "no day until the runner picks one")
            #expect(!model.save() && model.error(.raceDate) == "Pick the race date" && !model.missesProfile)
            #expect(harness.services.syncPreferences.profile.raceGoal?.date == date, "nothing was saved")
            model.raceDay = model.today
            model.changed()
            #expect(model.error(.raceDate) == nil && model.save())
            #expect(harness.services.syncPreferences.profile.raceGoal?.date == YouHarness.today)
        }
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
