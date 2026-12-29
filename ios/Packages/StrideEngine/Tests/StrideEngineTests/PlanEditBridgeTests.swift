import Foundation
import StrideEngine
import Testing

/// The runner's own changes to the plan and the weeks on plan (IOS-115), through the facade. The goldens are the ones
/// Android and the engine replay; the check-in rules around an edit are core:shared's `HeldEdits`, which Android calls.
@Suite struct PlanEditBridgeTests {
    let engine = StrideEngine.shared
    let today = "2027-01-13"
    let none = KeptCheckIns(stored: nil)
    /// Fits the plan of the fixture.
    let move = PlanEditRequest.move(from: "2027-01-17", to: "2027-01-16")

    private typealias Fixture = CheckInAnswersBridgeTests.Fixture

    private func preview(
        _ edit: PlanEditRequest, _ fixture: Fixture, kept: KeptCheckIns, today: String? = nil
    ) throws -> PlanEditDraft? {
        try engine.planEditPreview(
            edit, plan: fixture.plan, kept: kept, request: fixture.request(today ?? self.today), units: .metric)
    }

    private func saved(_ fixture: Fixture) -> KeptPlan {
        KeptPlan(plan: fixture.plan, stateJson: fixture.stateJson)
    }

    private func confirmed(
        _ draft: PlanEditDraft, _ plan: KeptPlan?, kept: KeptCheckIns, today: String? = nil,
        rows: PlanAdaptRows? = nil
    ) throws -> PlanEditSave {
        var request = try Fixture().request(today ?? self.today)
        request.stateJson = plan?.stateJson
        if let rows { request.rows = rows }
        return try engine.planEditConfirmed(draft, saved: plan?.plan, kept: kept, request: request)
    }

    // MARK: - Goldens

    @Test func planModelsEditsMatch() throws {
        let fixture = try Fixture()
        let checked = try Golden.replay(
            "plan-models.json",
            [
                "edit": { c in
                    let request = try c.decode(PlanEditRequest.self, "request")
                    #expect(Golden.diff(try #require(c.input["request"]), try Golden.tree(request)).isEmpty)
                    let day = try #require(c.string("today"))
                    let draft = try #require(try preview(request, fixture, kept: none, today: day))
                    return try Golden.tree(draft.preview)
                }
            ], only: ["edit"])
        #expect(checked == 6)
    }

    /// Days cut to stay close to what was run say so (#1323). The case has a plan and rows of its own.
    @Test func aHeldBackDaySaysWhy() throws {
        let checked = try Golden.replay(
            "plan-models.json",
            [
                "editOfItsOwnPlan": { c in
                    let day = try #require(c.string("today"))
                    let request = PlanAdaptRequest(
                        stateJson: c.string("stateJson"), rows: try c.decode(PlanAdaptRows.self, "rows"), today: day,
                        now: "\(day)T12:00:00Z", zone: "UTC")
                    let draft = try #require(
                        try engine.planEditPreview(
                            try c.decode(PlanEditRequest.self, "request"), plan: TrainingPlan(json: try c.json("plan")),
                            kept: none, request: request, units: .metric))
                    let said = draft.preview.changes.filter { $0.saysWhy == true }
                    #expect(!said.isEmpty && said.allSatisfy { !$0.reason.isEmpty })
                    return try Golden.tree(draft.preview)
                }
            ], only: ["editOfItsOwnPlan"])
        #expect(checked == 1)
    }

    @Test func planEditGoldenMatches() throws {
        let fixture = fixtureOutput
        let checked = try Golden.replay(
            "plan-edit.json",
            [
                "editPlan": fixture, "painCheckIn": fixture, "holdOn": fixture, "shortenInMiles": fixture,
            ])
        #expect(checked > 60)
    }

    @Test func planEditRacesGoldenMatches() throws {
        let fixture = fixtureOutput
        let checked = try Golden.replay(
            "plan-edit-races.json",
            ["editPlan": fixture, "repairPlan": fixture, "replanNow": fixture, "replay": fixture])
        #expect(checked > 80)
    }

    /// The engine's output with its plan as the goldens list it.
    private func fixtureOutput(_ c: GoldenCase) throws -> Any {
        let out = try Golden.parse(try EngineFixtures.planEditOutput(c.fn, try Golden.text(c.input)))
        guard c.fn != "holdOn", var tree = out as? [String: Any] else { return out }
        if ["replanNow", "replay"].contains(c.fn) { return planView(tree) }
        tree["plan"] = (tree["plan"] as? [String: Any]).map { plan -> [String: Any] in
            var view = planView(plan)
            if c.fn == "repairPlan" {
                for key in ["goal", "tuneUps", "holds", "raceBuiltFor"] { view[key] = nil }
            }
            return view
        }
        return tree
    }

    /// scripts/science-golden.mts's projection of a plan.
    private func planView(_ plan: [String: Any]) -> [String: Any] {
        var view: [String: Any] = [:]
        for key in [
            "revision", "replannedFrom", "replanReason", "methodology", "kind", "startDate", "endDate", "summary",
            "goal", "tuneUps", "holds", "raceBuiltFor",
        ] {
            view[key] = plan[key]
        }
        view["weeks"] = (plan["weeks"] as? [[String: Any]] ?? []).map { week -> [String: Any] in
            var row: [String: Any] = [:]
            for key in ["weekNumber", "phase", "danielsPhase", "targetDistanceKm", "targetTss", "extraLongRun"] {
                row[key] = week[key]
            }
            row["sessions"] = (week["days"] as? [[String: Any]] ?? []).flatMap { day in
                (day["sessions"] as? [[String: Any]] ?? []).map { s -> [Any] in
                    let day: Any = day["day"] ?? NSNull()
                    return [day]
                        + ["type", "libraryId", "targetDistanceM", "targetDurationSec", "targetTss"].map {
                            s[$0] ?? NSNull()
                        }
                }
            }
            return row
        }
        return view
    }

    /// The case as an app holds it: the log's text, the saved plan with its breaks, and the stored rows.
    private func weeksInput(_ c: GoldenCase) throws -> (log: PlanDayLog, plan: TrainingPlan?, request: PlanAdaptRequest)
    {
        let input = try #require(c.input["input"] as? [String: Any])
        // Without a day the golden knows every day; the log always has its first one.
        var log: [String: Any] = ["since": input["easingKnownFrom"] as? String ?? "2000-01-01"]
        log["days"] = input["earlier"]
        log["excused"] = input["excusedDates"]
        log["weeks"] = input["settled"]
        log["syncedOn"] = input["syncedOn"] as? String
        let breaks = (input["breaks"] as? [[String: String]] ?? []).map {
            "gap:\($0["firstDay"] ?? ""):\($0["lastDay"] ?? "")"
        }
        let state = try Golden.text(["adaptation": ["applied": breaks]])
        let asOf = try #require(input["asOf"] as? String)
        var rows = PlanAdaptRows()
        if let progress = input["progress"] as? [String: Any], let id = progress["planId"] as? String {
            rows.entries = (progress["entries"] as? [[String: Any]] ?? []).map { e in
                ProgressRow(
                    planId: id, sessionKey: e["key"] as? String ?? "", date: e["date"] as? String ?? "",
                    sessionIndex: e["index"] as? Int ?? 0, status: e["status"] as? String ?? "", activityId: nil,
                    actualDistanceM: nil, actualDurationSec: nil, actualPaceSecPerKm: nil, matchedAt: nil,
                    overridden: false)
            }
        }
        rows.activities = try (input["runDates"] as? [String] ?? []).enumerated().map { try run(Int64($0), on: $1) }
        let plan = try (input["plan"] as? [String: Any]).map { try TrainingPlan(json: try Golden.text($0)) }
        let request = PlanAdaptRequest(
            stateJson: state, rows: rows, today: asOf, now: "\(asOf)T12:00:00Z", zone: "UTC")
        return (PlanDayLog(stored: try Golden.text(log)), plan, request)
    }

    private func run(_ id: Int64, on date: String) throws -> RecordedActivity {
        let start = try Date("\(date)T08:00:00Z", strategy: .iso8601)
        return RecordedActivity(
            id: id, name: "Run", sport: "RUN", startEpochSec: Int64(start.timeIntervalSince1970), timeZone: nil,
            durationSec: 1_800, movingTimeSec: nil, distanceM: 5_000, elevationGainM: nil, avgHr: nil, maxHr: nil,
            avgSpeedMps: nil, maxSpeedMps: nil, avgCadenceSpm: nil, calories: nil, source: "GARMIN", hasStreams: false,
            isRaceFlagged: false)
    }

    @Test func weeksOnPlanGoldenMatches() throws {
        let checked = try Golden.replay(
            "weeks-on-plan.json",
            [
                "weeksOnPlan": { c in
                    let (log, plan, request) = try weeksInput(c)
                    return try engine.weeksOnPlan(log, plan: plan, request: request).map { try Golden.tree($0) }
                        ?? NSNull()
                },
                "planDayRecords": { c in
                    let (log, plan, request) = try weeksInput(c)
                    let next = try engine.planDaysLeaving(log, plan: try #require(plan), request: request)
                    return try #require(try tree(next)["days"])
                },
                "mergePlanDays": fixtureOutput,
            ])
        #expect(checked > 40)
    }

    // MARK: - The check-ins come first

    /// After a warning sign, a cardiac sign or an answer that cannot be read there is no edit at all: not the next day, not
    /// after a restart, not with another plan, until what ends the stop.
    @Test func noEditWhileTrainingIsStopped() throws {
        let fixture = try Fixture()
        let draft = try #require(try preview(move, fixture, kept: none))
        let warning = PainReport(
            area: .hip, severity: .mild, changesStride: false, since: nil, note: "severe pain at night")
        let cardiac = try engine.illnessAnswered(none, symptom: .cardiac, today: today, at: 0)
        let pain = try engine.painAnswered(none, report: warning, today: today, plans: []).kept
        let other = try #require(try preview(.skip(date: "2027-01-14"), fixture, kept: none))
        guard case .save(let otherPlan) = try confirmed(other, saved(fixture), kept: none) else {
            Issue.record("the other plan was not made")
            return
        }
        for kept in [cardiac, pain, .unreadable, KeptCheckIns(stored: "{")] {
            #expect(engine.checkInSummary(kept, today: today).stopped)
            for day in [today, "2027-01-14", "2027-02-10"] {
                let restarted = KeptCheckIns(stored: kept.stored)
                #expect(try preview(move, fixture, kept: restarted, today: day) == nil)
                var request = fixture.request(day)
                request.stateJson = otherPlan.stateJson
                #expect(
                    try engine.planEditPreview(
                        move, plan: otherPlan.plan, kept: restarted, request: request, units: .metric) == nil)
                // One made before the answer is not saved either.
                guard case .nothingToSave = try confirmed(draft, saved(fixture), kept: restarted, today: day) else {
                    Issue.record("a stop let an old preview through on \(day)")
                    continue
                }
            }
        }
        // Neither of these can be deleted.
        #expect(try engine.illnessDeleted(cardiac, today: "2027-01-14", plans: []).kept == cardiac)
        let damaged = KeptCheckIns.unreadable
        let deleted = try engine.illnessDeleted(damaged, today: today, plans: []).kept
        #expect(try preview(move, fixture, kept: deleted) == nil)
        #expect(try preview(move, fixture, kept: try engine.painDeleted(damaged, plans: []).kept) == nil)
        // What ends a stop: a clinician's clearance, and for pain a new answer or deleting it.
        #expect(try preview(move, fixture, kept: try engine.clearedByClinician(cardiac, today: today)) != nil)
        #expect(try preview(move, fixture, kept: try engine.painDeleted(pain, plans: []).kept) != nil)
    }

    /// A run or a longer race on a held day is refused, and every other edit says nothing of why days are held.
    @Test func noRunGoesOntoAHeldDay() throws {
        let fixture = try Fixture()
        let fever = try engine.illnessAnswered(none, symptom: .systemic, today: today, at: 0)
        let until = try #require(engine.checkInSummary(fever, today: today).until)
        let hurt = PainReport(area: .knee, severity: .moderate, changesStride: false)
        let pain = try engine.painAnswered(none, report: hurt, today: today, plans: []).kept
        for (kept, held) in [(fever, until), (pain, today)] {
            let edits: [PlanEditRequest] = [
                .move(from: "2027-02-07", to: held), .swap(first: held, second: "2027-02-07"),
                .addTuneUp(date: held, distanceM: 5_000, name: nil), .goal(.init(date: held)),
            ]
            for edit in edits {
                let draft = try #require(try preview(edit, fixture, kept: kept))
                #expect(draft.preview.status == .refused && !draft.preview.canApply && !draft.preview.message.isEmpty)
                #expect(draft.preview.changes.isEmpty && draft.preview.alternative == nil)
                guard case .nothingToSave = try confirmed(draft, saved(fixture), kept: kept) else {
                    Issue.record("a run went onto a held day: \(edit)")
                    continue
                }
            }
        }
    }

    /// A preview made before the plan or a check-in changed is not saved.
    @Test func aStalePreviewIsNotSaved() throws {
        let fixture = try Fixture()
        let draft = try #require(try preview(move, fixture, kept: none))
        guard case .save(let next) = try confirmed(draft, saved(fixture), kept: none) else {
            Issue.record("the change was not saved")
            return
        }
        #expect(next.plan.json != fixture.plan.json && next.plan.id == fixture.plan.id)

        let cold = try engine.illnessAnswered(none, symptom: .aboveNeck, today: today, at: 0)
        let changes: [(KeptPlan?, KeptCheckIns)] = [
            (next, none), (nil, none), (saved(fixture), cold),
            (KeptPlan(plan: fixture.plan, stateJson: next.stateJson), none),
        ]
        for (plan, kept) in changes {
            guard case .planChanged = try confirmed(draft, plan, kept: kept) else {
                Issue.record("a stale preview was not refused")
                continue
            }
        }
    }

    /// By the next day a day it moves is over, and after a run done since it can make two hard days in a row.
    @Test func aPreviewOfAnotherDayOrBeforeARunIsNotSaved() throws {
        let fixture = try Fixture()
        let draft = try #require(try preview(move, fixture, kept: none))
        guard case .planChanged = try confirmed(draft, saved(fixture), kept: none, today: "2027-01-14") else {
            Issue.record("yesterday's preview was saved")
            return
        }
        var rows = fixture.rows
        rows.entries.append(
            ProgressRow(
                planId: fixture.plan.id, sessionKey: "\(today).0", date: today, sessionIndex: 0, status: "completed",
                activityId: nil, actualDistanceM: nil, actualDurationSec: nil, actualPaceSecPerKm: nil, matchedAt: nil,
                overridden: false))
        guard case .planChanged = try confirmed(draft, saved(fixture), kept: none, rows: rows) else {
            Issue.record("a preview from before a run was saved")
            return
        }
    }

    /// What a change replaces stays in the plan's history: a second edit, pain rest, "Re-plan now" and the loop itself.
    @Test func aReplacedChangeStaysInTheHistory() throws {
        let fixture = try Fixture()
        let first = try #require(try preview(move, fixture, kept: none))
        guard case .save(let edited) = try confirmed(first, saved(fixture), kept: none) else {
            Issue.record("the first change was not saved")
            return
        }
        #expect(try history(edited.stateJson).isEmpty)
        let change = try #require(try lastChange(edited.stateJson))
        var request = fixture.request(today)
        request.stateJson = edited.stateJson

        let skip = PlanEditRequest.skip(date: "2027-01-19")
        let second = try #require(
            try engine.planEditPreview(skip, plan: edited.plan, kept: none, request: request, units: .metric))
        guard case .save(let twice) = try confirmed(second, edited, kept: none) else {
            Issue.record("the second change was not saved")
            return
        }
        #expect(try history(twice.stateJson) == [change])

        let sore = PainReport(area: .knee, severity: .moderate, changesStride: false)
        let kept = try engine.painAnswered(none, report: sore, today: today, plans: []).kept
        let eased = try engine.painPlan(edited.plan, kept: kept, request: request, report: sore, units: .metric)
        #expect(eased.plan != nil)
        #expect(try history(eased.stateJson) == [change])

        guard case .replanned(_, let state, _) = try engine.replanNow(edited.plan, request: request, reason: nil) else {
            Issue.record("the plan was not re-planned")
            return
        }
        #expect(try history(state) == [change])
    }

    /// The automatic re-plan after a break keeps the runner's earlier change too.
    @Test func theLoopKeepsTheReplacedChange() throws {
        let c = try #require(
            try Golden.cases("plan-adapt.json").first { $0.name == "re-plan now without a reason" })
        let plan = try TrainingPlan(json: try c.json("plan"))
        var request = try c.decode(PlanAdaptRequest.self, "request")
        let edit = "edit:2026-12-20:2"
        request.stateJson = """
            {"adaptation":{"lastChange":{"key":"\(edit)","kind":"manual","date":"2026-12-20","revision":2,"reasons":[]}}}
            """
        let decision = try engine.adaptPlan(plan, request: request)
        #expect(decision.plan != nil && decision.applied?.key != edit)
        #expect(try history(decision.stateJson) == [edit])
    }

    private func log(_ stateJson: String?) throws -> [String: Any] {
        let text = try #require(stateJson)
        let state = try #require(try Golden.parse(text) as? [String: Any])
        return state["adaptation"] as? [String: Any] ?? [:]
    }

    private func lastChange(_ stateJson: String?) throws -> String? {
        (try log(stateJson)["lastChange"] as? [String: Any])?["key"] as? String
    }

    /// The keys of the changes before the last one, newest first.
    private func history(_ stateJson: String?) throws -> [String] {
        (try log(stateJson)["history"] as? [[String: Any]] ?? []).compactMap { $0["key"] as? String }
    }

    /// Every plan to save passes the training limits, and a refusal says why.
    @Test func everyEditedPlanPassesTheLimitsOrSaysWhyNot() throws {
        let fixture = try Fixture()
        let cold = try engine.illnessAnswered(none, symptom: .aboveNeck, today: today, at: 0)
        var made = 0
        for kept in [none, cold] {
            for day in 14...31 {
                let date = "2027-01-\(day)"
                let edits: [PlanEditRequest] = [
                    .move(from: date, to: "2027-02-02"), .swap(first: date, second: "2027-02-03"),
                    .shorten(date: date, minutes: 25), .skip(date: date), .timeOff(from: date, to: "2027-02-02"),
                    .addTuneUp(date: date, distanceM: 5_000, name: nil), .days(.init(runDaysPerWeek: 4)),
                ]
                for edit in edits {
                    let draft = try #require(try preview(edit, fixture, kept: kept))
                    #expect(!draft.preview.message.isEmpty)
                    switch try confirmed(draft, saved(fixture), kept: kept) {
                    case .save(let next):
                        #expect(draft.preview.canApply)
                        #expect(try EngineFixtures.brokenLimits(plan: next.plan.json, stateJson: next.stateJson) == [])
                        made += 1
                    case .nothingToSave:
                        #expect(draft.preview.status == .refused && !draft.preview.canApply)
                    case .planChanged:
                        Issue.record("nothing changed since the preview of \(edit)")
                    }
                }
            }
        }
        #expect(made > 20)
    }

    // MARK: - Health answers stay on the phone

    /// A plan saved beside a check-in goes into exports, the calendar, the watch and the coach: it says nothing of one.
    @Test func aPlanSavedBesideACheckInNamesNone() throws {
        let fixture = try Fixture()
        let words = ["fever", "illness", "sick", "cold", "knee", "pain", "check-in", "getting well"]
        func named(_ text: String) -> [String] { words.filter { text.lowercased().contains($0) } }
        let cold = try engine.illnessAnswered(none, symptom: .aboveNeck, today: today, at: 0)
        let hurt = PainReport(area: .knee, severity: .moderate, changesStride: false)
        let both = try engine.painAnswered(cold, report: hurt, today: today, plans: []).kept
        let edits: [PlanEditRequest] = [
            .skip(date: "2027-02-02"), .addTuneUp(date: "2027-02-07", distanceM: 5_000, name: nil),
            .days(.init(runDaysPerWeek: 4)),
        ]
        var saves = 0
        for edit in edits {
            let draft = try #require(try preview(edit, fixture, kept: both))
            guard case .save(let next) = try confirmed(draft, saved(fixture), kept: both) else { continue }
            #expect(named(next.plan.json).isEmpty && named(next.stateJson ?? "").isEmpty)
            saves += 1
        }
        #expect(saves > 0)

        // No error quotes what it was given.
        var broken = fixture.request(today)
        broken.stateJson = #"{"adaptation":"Knee pain"}"#
        let calls: [() throws -> Void] = [
            {
                _ = try engine.planEditPreview(
                    move, plan: fixture.plan, kept: both, request: broken, units: .metric)
            },
            { _ = try engine.weeksOnPlan(PlanDayLog(stored: nil), plan: fixture.plan, request: broken) },
        ]
        for call in calls {
            let error = #expect(throws: EngineError.self) { try call() }
            #expect(error.map { named($0.message) } == [])
        }
    }

    // MARK: - The log

    private func tree(_ log: PlanDayLog) throws -> [String: Any] {
        let text = try #require(log.stored)
        return try #require(try Golden.parse(text) as? [String: Any])
    }

    private func excused(_ log: PlanDayLog) throws -> [String] {
        (try tree(log)["excused"] as? [String] ?? []).sorted()
    }

    @Test func theLogKeepsHeldDaysForEightWeeksAndNoReason() throws {
        let fixture = try Fixture()
        let fever = try engine.illnessAnswered(none, symptom: .systemic, today: today, at: 0)
        let log = try engine.planDayNoted(
            PlanDayLog(stored: nil), kept: fever, plan: fixture.plan, request: fixture.request(today))
        #expect(try excused(log) == [today])
        #expect(try tree(log)["since"] as? String == today)
        #expect(Set(try tree(log).keys).isSubset(of: ["days", "excused", "weeks", "syncedOn", "since"]))
        #expect(log.stored?.lowercased().contains("systemic") == false)

        let next = try engine.planDayNoted(log, kept: fever, plan: fixture.plan, request: fixture.request("2027-01-15"))
        #expect(try excused(next) == [today, "2027-01-14", "2027-01-15"])
        #expect(try excused(engine.planDayTakenBack(log, today: today)) == [])
        #expect(try tree(engine.planDaysSynced(log, today: "2027-01-14"))["syncedOn"] as? String == "2027-01-14")

        let late = try engine.planDaysForgotten(next, plan: fixture.plan, request: fixture.request("2027-04-01"))
        #expect(try excused(late) == [])
        // Deleting the answers takes the days of the weeks that are over.
        let monday = fixture.request("2027-01-18")
        #expect(try excused(engine.planDaysForgotten(next, plan: fixture.plan, request: monday)) == excused(next))
        #expect(try excused(engine.planDaysForgotten(next, plan: fixture.plan, request: monday, all: true)) == [])

        #expect(try engine.planDaysHeld(PlanDayLog(stored: nil), kept: none, today: today).stored == nil)
        let sore = try engine.painAnswered(
            none, report: PainReport(area: .knee, severity: .severe, changesStride: false), today: today, plans: [])
        let held = try engine.planDaysHeld(PlanDayLog(stored: nil), kept: sore.kept, today: "2027-01-16")
        #expect(try excused(held) == [today, "2027-01-14", "2027-01-15"])
        #expect(try engine.planDaysHeld(held, kept: sore.kept, today: "2027-01-16") == held)

        let damaged = PlanDayLog(stored: "{")
        #expect(try tree(engine.planDaysSynced(damaged, today: today))["since"] as? String == today)
        #expect(try engine.weeksOnPlan(damaged, plan: nil, request: fixture.request(today)) == nil)
    }
}
