internal import StrideEngineKt

// What the pain check-in needs beside `CheckInAnswers.swift` (IOS-121): the question about a warning sign the runner
// wrote in the note (core:shared's `WarningSigns`, whose words and rules Android uses too), and the advice without a
// plan. The stop is kept before the question, so closing the app, closing the sheet or no answer leaves it.

/// The question and its two answers. ``yes`` keeps the stop and is the first and prominent one; only ``no`` ends it.
public struct SignQuestion: Sendable, Equatable {
    public let question: String
    public let yes: String
    public let no: String
    /// Said with the question: what no answer means.
    public let unanswered: String

    public init(question: String, yes: String, no: String, unanswered: String) {
        self.question = question
        self.yes = yes
        self.no = no
        self.unanswered = unanswered
    }
}

extension StrideEngine {
    /// The question about the `note` of the pain answer that gave `kept`; nil when there is none to ask, and then a
    /// stop stays for a clinician's clearance to end.
    public func signQuestion(_ kept: KeptCheckIns, note: String?) -> SignQuestion? {
        guard let note, let k = PainCheckInBridge.shared.question(kept: kept.kotlin, note: note) else { return nil }
        return SignQuestion(question: k.question, yes: k.yes, no: k.no, unanswered: k.unanswered)
    }

    /// What to store once the runner says "no" to that question about `report`, the answer just given: the stop ends
    /// and the rest of the report holds. The same when no question is open any more. It counts only once it is saved:
    /// until then the stop and its question stay.
    public func signDenied(_ kept: KeptCheckIns, report: PainReport, today: String, plans: [KeptPlan]) throws
        -> CheckInChange
    {
        let report = try Bridge.json(report)
        return try changed(plans) {
            try PainCheckInBridge.shared.denied(kept: kept.kotlin, reportJson: report, today: today, plans: $0)
        }
    }

    /// `report` as it counts after that "no", to work out its advice again. The note's words are gone from it.
    public func reportWithoutSign(_ report: PainReport) throws -> PainReport {
        let json = try Bridge.json(report)
        return try decodeCheckIn(
            PainReport.self, try Bridge.call { try PainCheckInBridge.shared.withoutSignJson(reportJson: json) })
    }

    /// The advice for `report` given on `today` when no plan is saved.
    public func painAdvice(_ report: PainReport, today: String) throws -> PainAdvice {
        let json = try Bridge.json(report)
        return try decodeCheckIn(
            PainAdvice.self, try Bridge.call { try PainCheckInBridge.shared.adviceJson(reportJson: json, today: today) }
        )
    }
}
