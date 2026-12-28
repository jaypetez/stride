import Foundation
internal import StrideEngineKt

// The "Change your plan" form (IOS-126): core:shared's `PlanEditForms`, which Android's page uses too. What it asks for
// is previewed and saved as every other change is (PlanEdit.swift).

/// What the form's fields hold; nil means "as in the plan". Dates are YYYY-MM-DD, weekdays 1 (Monday) to 7 (Sunday).
public struct PlanEditForm: Codable, Sendable, Equatable {
    public var timeOffFrom: String
    public var timeOffTo: String
    public var runDays: Int?
    public var longRunDay: Int?
    public var noRunDays: [Int]?
    public var raceDate: String?
    public var distance: RaceDistance?
    /// As typed, in the runner's units.
    public var customDistance: String?
    /// As typed; empty for no goal time.
    public var goalTime: String?
    public var tuneUpDate: String?
    public var tuneUpDistance: RaceDistance
    public var tuneUpName: String
}

/// "Change your plan" with a form over the plan: what every field shows and what it may be set to.
public struct PlanEditPage: Codable, Sendable, Equatable {
    /// The days a calendar offers; without a latest one there is no end.
    public struct Days: Codable, Sendable, Equatable {
        public let earliest: String
        public let latest: String?
    }

    /// A race already on the way to the plan's own.
    public struct TuneUp: Codable, Sendable, Equatable {
        public let date: String
        public let name: String?
        public let distanceM: Double
        public let distanceText: String
    }

    /// The plan has a race: its day, distance and goal time can change, and it can have a race on the way.
    public let hasRace: Bool
    /// The weeks whose runs can move.
    public let firstWeek: Int
    public let lastWeek: Int
    /// Days in the break, both ends included.
    public let timeOffDays: Int
    public let timeOffFrom: Days
    public let timeOffTo: Days
    public let runDays: Int
    public let minRunDays: Int
    public let maxRunDays: Int
    public let longRunDay: Int
    public let noRunDays: [Int]
    public let raceDate: String?
    public let raceDates: Days
    public let distance: RaceDistance
    public let customDistance: String
    public let goalTime: String
    public let tuneUps: [TuneUp]
    /// Nil when no day is left before the race.
    public let tuneUpDates: Days?
    /// Something was changed, so there is something to preview.
    public let daysChanged: Bool
    public let raceChanged: Bool
}

/// The parts of the page that are filled in and then previewed.
public enum PlanEditPart: String, Codable, Sendable, CaseIterable {
    case timeOff = "time_off"
    case days, race
    case tuneUp = "tune_up"
}

/// What a part of the form asks for: a change to preview, or what cannot be read. Neither: nothing was filled in.
public struct PlanEditAsk: Codable, Sendable, Equatable {
    public enum Problem: String, Codable, Sendable {
        case distance
        case goalTime = "goal_time"
    }

    public let request: PlanEditRequest?
    public let problem: Problem?
}

/// What a preview says about the runs that were moved: a rebuild does not keep them.
public enum MovedNote: String, Codable, Sendable {
    /// This move is lost when the plan is rebuilt later.
    case untilRebuild = "until_rebuild"
    /// This change rebuilds the plan, so the runs moved before go back.
    case goesBack = "goes_back"
}

extension StrideEngine {
    private static var planEditForm: PlanEditFormBridge { PlanEditFormBridge.shared }

    /// The form as it opens on `today`: nothing changed, a week off from tomorrow.
    public func planEditForm(today: String) throws -> PlanEditForm {
        try read(PlanEditForm.self, Self.planEditForm.emptyJson(today: today))
    }

    /// The form after an edit: a break never ends before it starts, nor lasts longer than the engine plans around.
    public func planEditTidied(_ form: PlanEditForm) throws -> PlanEditForm {
        let form = try Bridge.json(form)
        return try read(PlanEditForm.self, try Bridge.call { try Self.planEditForm.tidyJson(formJson: form) })
    }

    /// The form with its break starting on `date`, as long as before.
    public func planEditForm(_ form: PlanEditForm, startingOn date: String) throws -> PlanEditForm {
        let form = try Bridge.json(form)
        return try read(
            PlanEditForm.self, try Bridge.call { try Self.planEditForm.startingOnJson(formJson: form, date: date) })
    }

    /// What the page shows of `form` over `plan`, as the screens draw it.
    public func planEditPage(
        _ plan: TrainingPlan, form: PlanEditForm, today: String, units: Units
    ) throws -> PlanEditPage {
        let form = try Bridge.json(form)
        return try read(
            PlanEditPage.self,
            try Bridge.call {
                try Self.planEditForm.pageJson(
                    plan: plan.ref.value, formJson: form, today: today, imperial: units == .imperial)
            })
    }

    /// What `part` of `form` asks of the saved `plan`.
    public func planEditAsk(
        _ part: PlanEditPart, form: PlanEditForm, plan: TrainingPlan, units: Units
    ) throws -> PlanEditAsk {
        let form = try Bridge.json(form)
        return try read(
            PlanEditAsk.self,
            try Bridge.call {
                try Self.planEditForm.askJson(
                    part: part.rawValue, formJson: form, plan: plan.ref.value, imperial: units == .imperial)
            })
    }

    /// The change that puts the run of `from` on `to`: two days that both have a run change places.
    public func planMove(_ plan: TrainingPlan, from: String, to: String) throws -> PlanEditRequest {
        try read(PlanEditRequest.self, Self.planEditForm.moveJson(plan: plan.ref.value, from: from, to: to))
    }

    /// What a preview of `request` says about moved runs; `hasMoved` when some that are still to come were moved.
    public func movedNote(_ request: PlanEditRequest, canApply: Bool, hasMoved: Bool) throws -> MovedNote? {
        let request = try Bridge.json(request)
        return try Bridge.call {
            try Self.planEditForm.movedNote(requestJson: request, canApply: canApply, hasMoved: hasMoved)
        }.flatMap { MovedNote(rawValue: $0) }
    }

    /// The error never carries the text.
    private func read<T: Decodable>(_ type: T.Type, _ json: String) throws -> T {
        do {
            return try JSONDecoder().decode(T.self, from: Data(json.utf8))
        } catch {
            throw EngineError(message: "could not read the engine's plan form")
        }
    }
}
