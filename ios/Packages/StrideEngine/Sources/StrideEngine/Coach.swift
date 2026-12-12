import Foundation
internal import StrideEngineKt

/// One row of the coach's "What Stride sends" list (IOS-051): a label key (`distance`, `this_week`…) and the FACTS
/// values the row shows, as the engine wrote them. The app puts its own label around the values and formats none.
public struct CoachFactLine: Codable, Sendable, Equatable, Hashable {
    public let key: String
    public let values: [String]

    public init(key: String, values: [String]) {
        self.key = key
        self.values = values
    }
}

extension StrideEngine {
    /// The coach's system prompt (core:shared `COACH_SYSTEM_PROMPT`, the words Android sends).
    public var coachSystemPrompt: String {
        CoachBridge.shared.systemPrompt()
    }

    /// The disclaimer shown under the coach's answers (core:science `DISCLAIMER`, as on Android).
    public var coachDisclaimer: String {
        CoachBridge.shared.disclaimer()
    }

    /// The coach's user turn for a FACTS JSON (core:shared `coachUserPrompt`): the question and the FACTS.
    public func coachUserPrompt(factsJson: String) throws -> String {
        try Bridge.call { try CoachBridge.shared.userPrompt(factsJson: factsJson) }
    }

    /// The "What Stride sends" lines of a FACTS JSON (core:shared `coachFactLines`), in Android's order.
    public func coachFactLines(factsJson: String) throws -> [CoachFactLine] {
        let json = try Bridge.call { try CoachBridge.shared.factLines(factsJson: factsJson) }
        do {
            return try JSONDecoder().decode([CoachFactLine].self, from: Data(json.utf8))
        } catch {
            throw EngineError(message: "could not read the coach's fact lines: \(error)")
        }
    }

    /// One activity's FACTS JSON (`buildActivityFacts`). `activityJson` is the activity in core:model's wire format
    /// (the stored row's fields), `metricsJson` its computed metrics, `zone` the phone's zone (IANA id).
    public func coachActivityFacts(
        activityJson: String, metricsJson: String?, units: Units, zone: String
    ) throws -> String {
        let zoneJson = try Bridge.json(zone)
        let request = "{\"activity\":\(activityJson),\"metrics\":\(metricsJson ?? "null"),\"zone\":\(zoneJson)}"
        return try Bridge.call {
            try CoachBridge.shared.activityFacts(requestJson: request, imperial: units == .imperial)
        }
    }

    /// The fitness trend's inputs (core:shared `trendInputs`) from stored rows: `requestJson` is
    /// `{today, dailyLoads, activities}`. Nil when there is nothing to explain yet. Pass the result to
    /// ``coachTrendFacts(inputsJson:vdot:units:)``.
    public func coachTrendInputs(requestJson: String) throws -> String? {
        try Bridge.call { try CoachBridge.shared.trendInputs(requestJson: requestJson) }
    }
}
