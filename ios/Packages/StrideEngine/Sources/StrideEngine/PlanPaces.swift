import Foundation
internal import StrideEngineKt

// Plan → Paces (IOS-127): the paces and their fitness score, the weather that slows them, and time trials. All of it is
// core:shared's (`PlanPacing`, `HeatSteps`, `HeatViews`, `TimeTrialForms`), which Android's page reads too.

// MARK: - Paces

/// The weather a run is expected in, °C.
public struct ExpectedConditions: Codable, Sendable, Equatable {
    public let tempC: Double
    public let dewPointC: Double

    public init(tempC: Double, dewPointC: Double) {
        self.tempC = tempC
        self.dewPointC = dewPointC
    }
}

/// What the weather does to running pace.
public struct HeatView: Codable, Sendable, Equatable {
    public enum Status: String, Codable, Sendable {
        /// Good conditions: the paces stay as they are.
        case ok
        case slower
        /// Over the table: run by effort, no pace.
        case tooHot = "too_hot"
    }

    public let status: Status
    public let statusText: String
    public let conditionsText: String
    public let slowdownPct: Double?
    public let slowdownText: String?
    public let note: String
}

/// One training pace and where its lane sits between the slowest and the fastest, 0 to 1.
public struct PlanPace: Codable, Sendable, Equatable {
    /// "E", "M", "T", "I" or "R".
    public let zone: String
    public let zoneIndex: Int
    /// "5:43–5:04", slowest first.
    public let range: String
    /// "2:17–2:02 /400 m".
    public let per400: String
    public let from: Double
    public let to: Double
    /// The range allowed for the heat, never a faster one; nil without weather, when too hot, or when it changes nothing.
    public let inHeat: String?
}

/// The weather the paces are allowed for, and which way it can still be moved.
public struct PaceWeather: Codable, Sendable, Equatable {
    public let conditions: ExpectedConditions
    public let tempText: String
    public let dewPointText: String
    public let canCool: Bool
    public let canWarm: Bool
    public let canDry: Bool
    public let canDampen: Bool
    public let heat: HeatView
}

/// The five paces at one fitness score.
public struct PlanPaces: Codable, Sendable, Equatable {
    /// The score, for ``StrideEngine/planPaces(vdot:units:weather:)``.
    public let vdot: Double
    public let vdotText: String
    /// "/km" or "/mi".
    public let unit: String
    public let rows: [PlanPace]
    /// Nil while no weather is entered.
    public let weather: PaceWeather?
}

/// The runner's fitness score today and what it was measured by.
public struct FitnessScore: Codable, Sendable, Equatable {
    public let vdotText: String
    public let source: VdotSource
    /// The day of the race or time trial; nil for the profile's score and one estimated from training.
    public let date: String?
    /// "5 km" and "21:50", of a race or a time trial.
    public let distanceText: String?
    public let timeText: String?
}

// MARK: - Time trials

/// A solo run over a known distance, as it is stored.
public struct TimeTrial: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    /// YYYY-MM-DD.
    public let date: String
    public let distanceM: Double
    public let timeSec: Double
    public let altitudeM: Double?
    public let tempC: Double?
    public let dewPointC: Double?

    public init(
        id: String, date: String, distanceM: Double, timeSec: Double, altitudeM: Double? = nil, tempC: Double? = nil,
        dewPointC: Double? = nil
    ) {
        self.id = id
        self.date = date
        self.distanceM = distanceM
        self.timeSec = timeSec
        self.altitudeM = altitudeM
        self.tempC = tempC
        self.dewPointC = dewPointC
    }
}

/// What a race was run in.
public struct RaceConditions: Codable, Sendable, Equatable {
    public let altitudeM: Double?
    public let tempC: Double?
    public let dewPointC: Double?

    public init(altitudeM: Double?, tempC: Double?, dewPointC: Double?) {
        self.altitudeM = altitudeM
        self.tempC = tempC
        self.dewPointC = dewPointC
    }
}

/// What the runner typed in that their fitness score is worked out from.
public struct VdotUserInputs: Codable, Sendable, Equatable {
    public var timeTrials: [TimeTrial]
    /// By activity id.
    public var raceConditions: [String: RaceConditions]

    public init(timeTrials: [TimeTrial] = [], raceConditions: [String: RaceConditions] = [:]) {
        self.timeTrials = timeTrials
        self.raceConditions = raceConditions
    }
}

/// The time-trial form as typed.
public struct TimeTrialDraft: Codable, Sendable, Equatable {
    /// YYYY-MM-DD.
    public var date: String
    /// One of ``StrideEngine/timeTrialDistances()``; nil for a typed distance.
    public var distanceM: Double?
    public var customDistance: String
    public var time: String
    /// The temperature it was run in, whole °C; nil when the runner did not say.
    public var tempC: Int?
    /// The logged trial this form changes; nil while adding one.
    public let editing: TimeTrial?

    private enum CodingKeys: String, CodingKey {
        case date, distanceM, customDistance, time, tempC, editing
    }

    /// `distanceM` is written also when it is nil: left out, the engine would read its usual distance.
    public func encode(to encoder: any Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(date, forKey: .date)
        try c.encode(distanceM, forKey: .distanceM)
        try c.encode(customDistance, forKey: .customDistance)
        try c.encode(time, forKey: .time)
        try c.encodeIfPresent(tempC, forKey: .tempC)
        try c.encodeIfPresent(editing, forKey: .editing)
    }
}

/// A checked form: the trial to store, or why there is none.
public struct TimeTrialCheck: Codable, Sendable, Equatable {
    public enum Problem: String, Codable, Sendable {
        /// The distance cannot be read.
        case distance
        /// The time cannot be read.
        case time
        /// The engine's own reason, in ``TimeTrialCheck/message``.
        case rule
    }

    public let trial: TimeTrial?
    public let problem: Problem?
    public let message: String?
}

/// A logged time trial as text.
public struct TimeTrialText: Codable, Sendable, Equatable {
    public let distance: String
    public let time: String
}

/// A usual distance: "5 km", "12.5" track laps.
public struct TimeTrialDistance: Codable, Sendable, Equatable {
    public let distanceM: Double
    public let text: String
    public let laps: String
}

/// The temperatures the time-trial form offers, whole °C.
public struct TimeTrialTemperatures: Sendable, Equatable {
    public let start: Int
    public let range: ClosedRange<Int>
}

// MARK: - Calls

extension EngineDay {
    /// The Plan tab's Paces view; nil without a plan that has paces and while training is stopped.
    public func planPaces() -> PlanPaces? {
        PacesBridge.shared.planPacesJson(day: ref.value).flatMap { try? StrideEngine.decode(PlanPaces.self, $0) }
    }

    /// The runner's fitness score today; nil when nothing is known and while training is stopped.
    public func fitnessScore() -> FitnessScore? {
        PacesBridge.shared.fitnessSourceJson(day: ref.value).flatMap { try? StrideEngine.decode(FitnessScore.self, $0) }
    }
}

extension StrideEngine {
    fileprivate static func decode<T: Decodable>(_ type: T.Type, _ json: String) throws -> T {
        try JSONDecoder().decode(type, from: Data(json.utf8))
    }

    /// The paces at `vdot`, each allowed for `weather`. Heat only ever slows one.
    public func planPaces(vdot: Double, units: Units, weather: ExpectedConditions? = nil) throws -> PlanPaces {
        let conditions = try weather.map(Bridge.json)
        let json = try Bridge.call {
            try PacesBridge.shared.pacesJson(vdot: vdot, imperial: units == .imperial, conditionsJson: conditions)
        }
        return try Self.decode(PlanPaces.self, json)
    }

    /// The weather a runner starts from: a warm summer day.
    public func startConditions() throws -> ExpectedConditions {
        try Self.decode(ExpectedConditions.self, PacesBridge.shared.startConditionsJson())
    }

    /// `weather` with the temperature and the dew point moved by whole degrees, within the limits.
    public func moved(_ weather: ExpectedConditions, warmer: Int = 0, damper: Int = 0) throws -> ExpectedConditions {
        let conditions = try Bridge.json(weather)
        let json = try Bridge.call {
            try PacesBridge.shared.movedConditionsJson(
                conditionsJson: conditions, warmer: Int32(warmer), damper: Int32(damper))
        }
        return try Self.decode(ExpectedConditions.self, json)
    }

    /// The usual time-trial distances.
    public func timeTrialDistances() throws -> [TimeTrialDistance] {
        try Self.decode([TimeTrialDistance].self, PacesBridge.shared.trialDistancesJson())
    }

    public func timeTrialTemperatures() -> TimeTrialTemperatures {
        let degrees = PacesBridge.shared.trialTemperatures().map(\.intValue)
        guard degrees.count == 3, degrees[1] <= degrees[2] else { return TimeTrialTemperatures(start: 0, range: 0...0) }
        return TimeTrialTemperatures(start: degrees[0], range: degrees[1]...degrees[2])
    }

    /// "24 °C" or "75 °F".
    public func temperatureText(celsius: Int, units: Units) -> String {
        PacesBridge.shared.temperatureText(celsius: Double(celsius), imperial: units == .imperial)
    }

    /// The form for a new trial, or filled in from `trial`.
    public func timeTrialDraft(_ trial: TimeTrial? = nil, today: String, units: Units) throws -> TimeTrialDraft {
        let stored = try trial.map(Bridge.json)
        let json = try Bridge.call {
            try PacesBridge.shared.trialDraftJson(trialJson: stored, today: today, imperial: units == .imperial)
        }
        return try Self.decode(TimeTrialDraft.self, json)
    }

    /// The trial `draft` describes, or why it cannot be saved.
    public func check(_ draft: TimeTrialDraft, today: String, units: Units) throws -> TimeTrialCheck {
        let form = try Bridge.json(draft)
        let json = try Bridge.call {
            try PacesBridge.shared.checkTrialJson(draftJson: form, today: today, imperial: units == .imperial)
        }
        return try Self.decode(TimeTrialCheck.self, json)
    }

    public func text(of trial: TimeTrial, units: Units) throws -> TimeTrialText {
        let stored = try Bridge.json(trial)
        let json = try Bridge.call {
            try PacesBridge.shared.trialTextJson(trialJson: stored, imperial: units == .imperial)
        }
        return try Self.decode(TimeTrialText.self, json)
    }

    /// The engine's heat table at one temperature and dew point, as JSON: how much slower, or too hot.
    func heatAdjustmentJSON(tempC: Double, dewPointC: Double) throws -> String {
        try Bridge.call { try PacesBridge.shared.heatAdjustmentJson(tempC: tempC, dewPointC: dewPointC) }
    }

    /// One pace in the heat, as JSON.
    func heatPaceJSON(secPerKm: Double, tempC: Double, dewPointC: Double) throws -> String {
        try Bridge.call {
            try PacesBridge.shared.heatPaceJson(secPerKm: secPerKm, tempC: tempC, dewPointC: dewPointC)
        }
    }

    /// Why a trial that is changed into one already stored is refused.
    public var timeTrialAlreadyStored: String { PacesBridge.shared.alreadyStored() }

    /// The score a new plan is built at when a time trial in `rows` sets it; nil builds from recent training.
    public func planVdot(_ rows: PlanAdaptRows, today: String, zone: String) throws -> GivenVdot? {
        let stored = try Bridge.json(rows)
        let json = try Bridge.call {
            try PacesBridge.shared.planVdotJson(rowsJson: stored, today: today, zone: zone)
        }
        return try json.map { try Self.decode(GivenVdot.self, $0) }
    }
}
