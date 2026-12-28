import Foundation
import StrideEngine

/// The log of the plan's days (#1311, Android `PlanDays`): which past days a check-in held or tired readings eased, and how
/// the weeks before them went. The text is the engine's; Swift stores it and never reads it.
///
/// It shows which days were held, so it is kept as the answers are (ADR 0011): a file of its own next to theirs on this
/// phone, out of every backup, the export and the logs. The demo's is in memory only.
struct PlanDayLogs {
    static let fileName = "plan-days.json"

    /// Nil keeps the real log in memory too (tests and previews).
    let file: URL?
    private var real = PlanDayLog(stored: nil)
    private var demo = PlanDayLog(stored: nil)

    init(directory: URL?) {
        file = directory?.appending(component: Self.fileName, directoryHint: .notDirectory)
    }

    /// Throws when there is a file and it cannot be read now, so that nothing takes its place. Damaged text is the
    /// engine's to judge: it starts over.
    func read(_ mode: StoreMode) throws -> PlanDayLog {
        if mode == .demo { return demo }
        guard let file else { return real }
        do {
            // Bytes that are no text are damaged too, not a reason to fail for ever.
            // swiftlint:disable:next optional_data_string_conversion
            return PlanDayLog(stored: String(decoding: try Data(contentsOf: file), as: UTF8.self))
        } catch let error as CocoaError where error.code == .fileReadNoSuchFile || error.code == .fileNoSuchFile {
            return PlanDayLog(stored: nil)
        }
    }

    mutating func replace(_ next: PlanDayLog, _ mode: StoreMode) throws {
        if mode == .demo {
            demo = next
        } else if let file, let text = next.stored {
            try StoreFiles.write(text, to: file)
        } else {
            real = next
        }
    }

    mutating func endDemo() {
        demo = PlanDayLog(stored: nil)
    }

    mutating func removeAll() throws {
        if let file { try StoreFiles.removeFile(file) }
        real = PlanDayLog(stored: nil)
        demo = real
    }
}

/// The saved plan as the log's rules read it.
struct PlanDayInput: Sendable {
    /// Nil without a plan, and for one that cannot be read.
    let plan: TrainingPlan?
    let request: PlanAdaptRequest

    /// No plan and no rows: enough for the log's own days.
    static func bare(_ clock: StrideClock) -> PlanDayInput {
        PlanDayInput(
            plan: nil,
            request: PlanAdaptRequest(
                stateJson: nil, rows: PlanAdaptRows(), today: clock.today, now: clock.nowLocalISO,
                zone: clock.zone.identifier))
    }
}

extension StrideStore {
    func planDayInput(_ clock: StrideClock) throws -> PlanDayInput {
        guard let saved = try savedPlan(), let plan = try? TrainingPlan(json: saved.planJson) else {
            return .bare(clock)
        }
        var rows = PlanAdaptRows()
        rows.activities = try activitiesChronological().map(RecordedActivity.init)
        rows.entries = try planProgress(planId: plan.id).entries
        let request = PlanAdaptRequest(
            stateJson: saved.stateJson, rows: rows, today: clock.today, now: clock.nowLocalISO,
            zone: clock.zone.identifier)
        return PlanDayInput(plan: plan, request: request)
    }
}

/// The log changes under the same lock as the answers, so that a day noted under an answer never comes back after the
/// runner deleted it.
extension CheckInStore {
    /// The log; an empty one while it cannot be read.
    func days(_ mode: StoreMode) -> PlanDayLog {
        state.withLock { (try? $0.days.read(mode)) ?? PlanDayLog(stored: nil) }
    }

    /// The answers and the log together, for a page about the past.
    func past(_ mode: StoreMode, clock: StrideClock) -> PlanPast {
        state.withLock { kept in
            PlanPast(
                kept: read(mode, kept), log: (try? kept.days.read(mode)) ?? PlanDayLog(stored: nil), today: clock.today)
        }
    }

    /// Notes what today asks, as `change` works it out under the answers `kept`. When an answer or the log changed
    /// meanwhile nothing is noted: today is then worked out again.
    func noteDay(_ mode: StoreMode, under kept: KeptCheckIns, _ change: (PlanDayLog) -> PlanDayLog) {
        guard let before = try? state.withLock({ try $0.days.read(mode) }) else { return }
        let next = change(before)
        guard next != before else { return }
        state.withLock { now in
            guard read(mode, now) == kept, (try? now.days.read(mode)) == before else { return }
            try? now.days.replace(next, mode)
        }
    }

    /// Changes the log. Best effort: a plan or a sync never waits for it.
    func changeDays(_ mode: StoreMode, _ change: (PlanDayLog) throws -> PlanDayLog) {
        state.withLock { kept in
            guard let before = try? kept.days.read(mode), let next = try? change(before), next != before else { return }
            try? kept.days.replace(next, mode)
        }
    }

    /// Keeps the past days `before` held, which the next answer (or the stop for a note on a run) does not: before that
    /// takes its place, and before the answers are deleted and their weeks settled. Best effort, and right too when the
    /// change cannot be saved.
    func keepHeldDays(of before: KeptCheckIns, _ mode: StoreMode, _ clock: StrideClock, _ kept: inout Kept) {
        guard let log = try? kept.days.read(mode),
            let next = try? engine.planDaysHeld(log, kept: before, today: clock.today), next != log
        else { return }
        try? kept.days.replace(next, mode)
    }

    /// Keeps how the past days of the saved plan went: before another plan takes its place or it is deleted. The first
    /// plan starts the log.
    func keepPastDays(_ store: StrideStore, clock: StrideClock) {
        guard let input = try? store.planDayInput(clock) else { return }
        changeDays(store.mode) { log in
            guard let plan = input.plan else {
                return try engine.planDaysForgotten(log, plan: nil, request: input.request)
            }
            return try engine.planDaysLeaving(log, plan: plan, request: input.request)
        }
    }

    /// Forgets the real log's days that are too old to keep. `input` reads the real database, only when there are any.
    func forgetOldPlanDays(clock: StrideClock, input: () throws -> PlanDayInput) throws {
        let bare = PlanDayInput.bare(clock)
        let log = days(.real)
        guard log.stored != nil,
            try engine.planDaysForgotten(log, plan: nil, request: bare.request) != log
        else { return }
        let saved = try input()
        try state.withLock { try forgetDays(.real, saved, clock: clock, all: false, &$0) }
    }

    /// Without `input`'s plan when it cannot be worked out: the days go all the same.
    func forgetDays(
        _ mode: StoreMode, _ input: PlanDayInput, clock: StrideClock, all: Bool, _ kept: inout Kept
    ) throws {
        let before = try kept.days.read(mode)
        guard before.stored != nil else { return }
        let next =
            try (try? engine.planDaysForgotten(before, plan: input.plan, request: input.request, all: all))
            ?? engine.planDaysForgotten(before, plan: nil, request: PlanDayInput.bare(clock).request, all: all)
        if next != before { try kept.days.replace(next, mode) }
    }
}
