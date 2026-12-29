import Foundation
import StrideEngine
import Testing

/// Today put together (IOS-116): today-day.json through the facade, every surface of it, and the days of today-answer.json,
/// the weeks and sessions of plan-models.json and readiness-v2.json. All are the engine's own, which Android's screens use.
@Suite struct DayBridgeTests {
    struct Fixture {
        let plan: TrainingPlan
        /// The same plan for a race without a goal time.
        let predictedPlan: TrainingPlan
        let stateJson: String
        let rows: PlanAdaptRows

        init() throws {
            let data = try Data(contentsOf: Golden.directory.appendingPathComponent("today-day.json"))
            let root = try #require(try JSONSerialization.jsonObject(with: data) as? [String: Any])
            let fixture = try #require(root["fixture"] as? [String: Any])
            plan = try TrainingPlan(json: try Golden.text(try #require(fixture["plan"])))
            predictedPlan = try TrainingPlan(json: try Golden.text(try #require(fixture["predictedPlan"])))
            stateJson = try #require(fixture["stateJson"] as? String)
            rows = try JSONDecoder().decode(
                PlanAdaptRows.self, from: Data(try Golden.text(try #require(fixture["rows"])).utf8))
        }

        func plan(of c: GoldenCase) -> TrainingPlan {
            c.input["predictedRace"] as? Bool == true ? predictedPlan : plan
        }

        func request(_ today: String) -> DayRequest {
            DayRequest(stateJson: stateJson, rows: rows, today: today, now: "\(today)T07:00:00Z", zone: "UTC")
        }
    }

    struct Step: Decodable {
        let today: String
        let `do`: String
        let symptom: String?
        let report: PainReport?
        let stored: String?
    }

    let engine = StrideEngine.shared
    let demoDay = "2026-12-10"
    /// The last day severe pain on `demoDay` rests.
    let lastRestDay = "2026-12-16"
    let none = KeptCheckIns(stored: nil)

    private func kept(_ steps: [Step]) throws -> KeptCheckIns {
        try steps.reduce(none) { was, step in
            switch step.do {
            case "illness":
                let name = try #require(step.symptom)
                let symptom = try #require(CheckInSymptom(rawValue: name.uppercased()))
                return try engine.illnessAnswered(was, symptom: symptom, today: step.today, at: 0)
            case "pain":
                let report = try #require(step.report)
                return try engine.painAnswered(was, report: report, today: step.today, plans: []).kept
            default:
                let stored: String = try #require(step.stored)
                return KeptCheckIns(stored: stored)
            }
        }
    }

    /// The day of `c`, from what was stored, as an app that was closed in between reads it.
    private func day(_ c: GoldenCase, _ fixture: Fixture) throws -> EngineDay {
        var request = fixture.request(try #require(c.string("today")))
        if let reading = c.input["reading"] {
            let row = try c.decode(TodayWellnessRow.self, "reading")
            request.rows.recovery = (request.rows.recovery ?? []).filter { $0.date != row.date } + [row]
            #expect(reading is [String: Any])
        }
        request.rows.entries += try c.decode([ProgressRow].self, "entries")
        request.rows.selfReports = try c.decode([SelfReport].self, "selfReports")
        request.rows.vdotInputs = VdotUserInputs(timeTrials: try c.decode([TimeTrial].self, "trials"))
        var state: [String: Any] = [:]
        state["adaptation"] = c.input["log"]
        state["safety"] = c.input["safety"]
        if !state.isEmpty { request.stateJson = try Golden.text(state) }
        if c.input["damagedState"] as? Bool == true { request.stateJson = "{" }
        let imperial = c.input["imperial"] as? Bool == true
        let kept = KeptCheckIns(stored: try self.kept(try c.decode([Step].self, "steps")).stored)
        let plan = c.input["plan"] as? Bool == true ? fixture.plan(of: c) : nil
        return engine.day(request, plan: plan, kept: kept, units: imperial ? .imperial : .metric)
    }

    /// The days `shown` has otherwise than the saved plan.
    private func changed(_ saved: TrainingPlan, _ shown: TrainingPlan?) -> Any {
        guard let shown else { return NSNull() }
        return zip(saved.weeks.flatMap(\.days), shown.weeks.flatMap(\.days))
            .filter { $0.sessions != $1.sessions }
            .flatMap { _, now in now.sessions.map { "\(now.date ?? "") \($0.title): \($0.rationale)" } }
    }

    private func tree<T: Encodable>(_ value: T?) throws -> Any {
        try value.map { try Golden.tree($0) } ?? NSNull()
    }

    /// The page with the weeks the file keeps: the open one and those a check-in reaches, each by its number.
    private func planPage(_ page: PlanPage?) throws -> Any {
        guard let page else { return NSNull() }
        let weeks = try page.weeks
            .filter { $0.week.weekNumber == page.openWeek || $0.showsHold || !$0.held.isEmpty }
            .map { week -> [String: Any] in
                var out = try #require(try Golden.tree(week) as? [String: Any])
                out["week"] = week.week.weekNumber
                return out
            }
        return [
            "weekCount": page.weeks.count, "openWeek": page.openWeek, "hero": try Golden.tree(page.hero),
            "raceName": page.raceName ?? NSNull(), "changes": try Golden.tree(page.changes), "weeks": weeks,
        ] as [String: Any]
    }

    /// The Season view, with its bars and parts only where the file keeps them.
    private func season(_ season: PlanSeason?, _ c: GoldenCase) throws -> Any {
        guard let season else { return NSNull() }
        var out = try #require(try Golden.tree(season) as? [String: Any])
        let isWhole = c.string("today") == demoDay && (c.input["steps"] as? [Any])?.isEmpty == true
        if !isWhole || c.input["log"] != nil {
            out["bars"] = nil
            out["parts"] = nil
        }
        return out
    }

    /// The Paces view, with its rows only where the file keeps them.
    private func paces(_ paces: PlanPaces?, _ c: GoldenCase) throws -> Any {
        guard let paces else { return NSNull() }
        var out = try #require(try Golden.tree(paces) as? [String: Any])
        #expect(paces.rows.count == 5)
        let kept = ((c.output as? [String: Any])?["planPaces"] as? [String: Any])?["rows"] as? [Any]
        if kept?.isEmpty == true { out["rows"] = [Any]() }
        return out
    }

    @Test func todayDayGoldenMatches() throws {
        let fixture = try Fixture()
        let checked = try Golden.replay(
            "today-day.json",
            [
                "day": { c in
                    let day = try day(c, fixture)
                    let today = try #require(c.string("today"))
                    let calendar = day.calendarFile(timeZone: "UTC", epochSec: 0)
                    #expect((calendar == nil) == (day.exportedPlan == nil))
                    return [
                        "report": try Golden.tree(day.report),
                        "session": try Golden.tree(day.session(date: today, index: 0)),
                        "plan": changed(fixture.plan(of: c), day.plan),
                        "planWeek": try tree(day.planWeek()),
                        "planPage": try planPage(day.planPage()),
                        "planSeason": try season(day.planSeason(), c),
                        "planPaces": try paces(day.planPaces(), c),
                        "fitnessSource": try tree(day.fitnessScore()),
                        "widget": try Golden.tree(try day.widget()),
                        "morningReport": try Golden.tree(try day.morningReport()),
                        "exportedPlan": changed(fixture.plan(of: c), day.exportedPlan),
                        "watchWeek": try Golden.tree(try day.watchWeek()),
                        "coachPlanFacts": try day.coachPlanFacts.map { try Golden.parse($0) } ?? NSNull(),
                        "coachReadiness": try day.coachReadiness.map { try Golden.parse($0) } ?? NSNull(),
                    ]
                }
            ])
        #expect(checked > 20)
    }

    private func answerTree(_ answer: TodayAnswer, _ week: TodayWeekProgress) throws -> [String: Any] {
        var out = try #require(try Golden.tree(answer) as? [String: Any])
        // The file leaves out what came after it, and has the change's kind in capitals.
        func session(_ view: Any) -> Any {
            var view = view as? [String: Any] ?? [:]
            view["raceAhead"] = nil
            return view
        }
        out["session"] = out["session"].map(session)
        out["others"] = (out["others"] as? [Any])?.map(session)
        if var change = out["change"] as? [String: Any] {
            change["kind"] = (change["kind"] as? String)?.uppercased()
            out["change"] = change
        }
        var weekTree = try #require(try Golden.tree(week) as? [String: Any])
        weekTree["days"] = week.days.map {
            "\($0.date) \($0.mark.rawValue)\($0.isToday ? " today" : "")\($0.isHard ? " hard" : "")"
        }
        out["week"] = weekTree
        return out
    }

    /// The demo season through the day itself, with the rows of the widget's test; the made-up days are the engine's fixtures.
    @Test func todayAnswerGoldenMatches() throws {
        let checked = try Golden.replay(
            "today-answer.json",
            [
                "todayAnswer": { c in
                    func output(_ units: Units) throws -> [String: Any] {
                        if c.string("today") == demoDay {
                            let report = try demoSeason(units).report
                            return try answerTree(report.answer, report.week)
                        }
                        let made = try EngineFixtures.todayAnswer(c.name, imperial: units == .imperial)
                        let decoder = JSONDecoder()
                        return try answerTree(
                            try decoder.decode(TodayAnswer.self, from: Data(made.answer.utf8)),
                            try decoder.decode(TodayWeekProgress.self, from: Data(made.week.utf8)))
                    }
                    return ["metric": try output(.metric), "imperial": try output(.imperial)]
                }
            ])
        #expect(checked == 15)
    }

    /// The whole demo season with its last run, as sync-recompute.json stores it.
    private func demoSeason(_ units: Units) throws -> EngineDay {
        let sync = try #require(try Golden.cases("sync-recompute.json").first)
        let output = try #require(sync.output as? [String: Any])
        let season = try engine.demoSeason(today: demoDay)
        let decoder = JSONDecoder()
        func rows<T: Decodable>(_ key: String) throws -> [T] {
            try decoder.decode([T].self, from: Data(try Golden.text(try #require(output[key])).utf8))
        }
        let fixture = try Fixture()
        var request = fixture.request(demoDay)
        request.now = "\(demoDay)T12:00:00Z"
        request.rows.activities = season.activities.map(\.activity)
        request.rows.entries = try rows("planProgress")
        request.rows.races = try rows("raceResults")
        request.rows.dailyLoads = try rows("dailyLoads")
        let metrics = try #require(output["activityMetrics"] as? [[String: Any]])
        request.rows.loads = try metrics.map { row in
            AdaptActivityLoad(
                activityId: try #require((row["activityId"] as? NSNumber)?.int64Value),
                load: try #require(row["load"] as? Double), method: try #require(row["loadMethod"] as? String))
        }
        let day = engine.day(request, plan: fixture.plan, kept: none, units: units)
        #expect(!day.streamIds.isEmpty)
        for streams in season.activities.compactMap(\.streams) where day.streamIds.contains(streams.activityId) {
            day.addStreams(SyncBridgeTests.float32(streams))
        }
        return day
    }

    @Test func weeksAndSessionsOfThePlanModelsMatch() throws {
        let fixture = try CheckInAnswersBridgeTests.Fixture()
        func day(_ c: GoldenCase) throws -> EngineDay {
            var rows = fixture.rows
            // Without these two lists a day is a stop: nil is "not read", empty is "nothing stored".
            rows.recovery = []
            rows.loads = []
            let today = try #require(c.string("today"))
            return engine.day(
                DayRequest(
                    stateJson: fixture.stateJson, rows: rows, today: today, now: "\(today)T12:00:00Z", zone: "UTC"),
                plan: fixture.plan, kept: none, units: c.input["imperial"] as? Bool == true ? .imperial : .metric)
        }
        let checked = try Golden.replay(
            "plan-models.json",
            [
                "week": { c in try tree(try day(c).planWeek((c.input["weekNumber"] as? NSNumber)?.intValue)) },
                "session": { c in try tree(try day(c).planSession(try #require(c.string("key")))) },
            ], only: ["week", "session"])
        #expect(checked > 5)
    }

    @Test func readinessV2GoldenMatches() throws {
        try Golden.replay(
            "readiness-v2.json",
            [
                "readinessV2": { c in try Golden.parse(try engine.readinessV2(inputJson: try Golden.text(c.input))) },
                "easeWorkout": { c in
                    try Golden.parse(
                        try engine.easedWorkout(
                            try c.json("suggestion"), readinessJson: try c.json("readiness"),
                            illness: try #require(c.string("illness"))))
                },
            ])
    }

    /// A stop is a stop on every surface, on a later day, after a restart, with another plan and without one.
    @Test func aStopOutlastsTheDayARestartAndThePlan() throws {
        let fixture = try Fixture()
        let heart = try engine.illnessAnswered(none, symptom: .cardiac, today: demoDay, at: 0)
        let great = SelfReport(date: "2027-01-05", energy: 5, soreness: 1, stress: 1)
        let other = try TrainingPlan(json: fixture.plan.json.replacingOccurrences(of: "coach-facts", with: "another"))
        for stored in [heart.stored, "not a check-in"] {
            for plan in [fixture.plan, other, nil] {
                for today in [demoDay, "2027-01-05"] {
                    var request = fixture.request(today)
                    request.rows.selfReports = [great]
                    let day = engine.day(request, plan: plan, kept: KeptCheckIns(stored: stored), units: .metric)
                    #expect(day.report.answer.kind == .halted && day.report.checkIn.stopped)
                    #expect(day.session(date: today, index: 0).kind == .halted)
                    #expect(day.planWeek() == nil && day.exportedPlan == nil && day.coachPlanFacts == nil)
                    #expect(day.calendarFile(timeZone: nil, epochSec: 0) == nil && day.coachReadiness == nil)
                    #expect(try day.watchWeek().isEmpty && day.widget().sessions.isEmpty)
                }
            }
        }
    }

    /// What stands beside the answer: nothing to train by or count down to while training is stopped.
    @Test func aStopHasNothingBesideIt() throws {
        let fixture = try Fixture()
        let request = fixture.request(demoDay)
        let shown = engine.day(request, plan: fixture.plan, kept: none, units: .metric).report.beside
        #expect(shown.hasPlan && !shown.isEmpty && shown.lastRun != nil && shown.race?.daysToGo == 52)
        let heart = try engine.illnessAnswered(none, symptom: .cardiac, today: demoDay, at: 0)
        let stopped = engine.day(request, plan: fixture.plan, kept: heart, units: .metric).report.beside
        #expect(!stopped.hasPlan && stopped.lastRun == nil && stopped.body == nil && stopped.race == nil)
        // Part of the lane is the normal band, with room on both sides.
        let band = ReadinessScreenModel.normalBand
        #expect(band.lowerBound > 0 && band.upperBound < 1)
    }

    /// The plan's own rules know a pain answer too, and a request without one is as before.
    @Test func thePlanFollowsAPainAnswer() throws {
        let fixture = try Fixture()
        let night = PainReport(
            area: .knee, severity: .mild, changesStride: false, since: nil, note: "severe pain at night")
        let stop = try engine.painAnswered(none, report: night, today: demoDay, plans: []).kept
        func request(_ kept: KeptCheckIns) -> PlanAdaptRequest {
            PlanAdaptRequest(
                stateJson: fixture.stateJson, rows: fixture.rows, today: demoDay, now: "\(demoDay)T07:00:00Z",
                zone: "UTC", kept: kept)
        }
        guard case .paused = try engine.replanNow(fixture.plan, request: request(stop), reason: nil) else {
            Issue.record("a warning sign stops the re-plan")
            return
        }
        let stopped = try engine.adaptPlan(fixture.plan, request: request(stop))
        #expect(stopped.plan == nil)
        let severe = PainReport(area: .knee, severity: .severe, changesStride: false)
        let sore = try engine.painAnswered(none, report: severe, today: demoDay, plans: []).kept
        switch try engine.replanNow(fixture.plan, request: request(sore), reason: nil) {
        case .replanned(let plan, let stateJson, _):
            // What is saved keeps the held days no longer than they were and without hard work. The answer itself rests
            // them on every screen, for as long as it counts (`aNewPlanEndsNoPainAnswer` in core:shared's DayGoldenTest).
            func held(_ plan: TrainingPlan?) -> [PlanDay] {
                (plan?.weeks ?? []).flatMap(\.days).filter { demoDay...lastRestDay ~= $0.date ?? "" }
            }
            func minutes(_ day: PlanDay) -> Double { day.sessions.reduce(0) { $0 + ($1.targetDurationSec ?? 0) } }
            let easy: Set = ["easy", "long", "recovery", "rest"]
            #expect(held(plan).count == 7 && held(fixture.plan).count == 7)
            #expect(held(plan).flatMap(\.sessions).allSatisfy { easy.contains($0.type) })
            for (now, was) in zip(held(plan), held(fixture.plan)) { #expect(minutes(now) <= minutes(was)) }

            var saved = fixture.request(demoDay)
            saved.stateJson = stateJson
            let day = engine.day(saved, plan: plan, kept: sore, units: .metric)
            for shown in [day.plan, day.exportedPlan] {
                #expect(held(shown).count == 7)
                #expect(held(shown).flatMap(\.sessions).allSatisfy { $0.type == "rest" })
            }
            #expect(day.report.answer.kind == .rest)
        default:
            Issue.record("a sore runner can re-plan the days they may still run")
        }
    }

    /// A request that cannot be read stops, and quotes nothing.
    @Test func whatCannotBeReadIsAStop() throws {
        let fixture = try Fixture()
        var request = fixture.request(demoDay)
        request.stateJson = #"{"adaptation":"Knee pain check-in"}"#
        let day = engine.day(request, plan: fixture.plan, kept: none, units: .metric)
        let report = day.report
        #expect(report.answer.kind == .halted && report.checkIn.planUnreadable && report.readiness == nil)
        #expect(report.answer.messages.count == 1 && !report.answer.messages[0].lowercased().contains("pain"))
        #expect(day.coachPlanFacts == nil && day.exportedPlan == nil && day.streamIds.isEmpty)
        let error = #expect(throws: EngineError.self) { try engine.readinessV2(inputJson: #"{"asOf":"sore"}"#) }
        #expect(error?.message == "readiness could not be worked out")
    }
}
