import Foundation
internal import StrideEngineKt

// The morning report (MVP-027): core:shared's `morningReport`, the same code Android's morning notification (MVP-028)
// posts and contracts/science-golden/morning-report.json pins. It reads the Today session the app already builds, so
// whether last night's sleep is in and every word of the notification are the engine's; the app only schedules and
// posts it (IOS-105).

/// Whether last night's sleep is in, and the notification's text.
public struct MorningReport: Codable, Sendable, Equatable {
    /// The local date the report is for (YYYY-MM-DD): the morning after the night it reads.
    public let date: String
    /// A sleep record exists for the night ending on `date`.
    public let sleepArrived: Bool
    /// "Readiness 82 · High", or "Your morning report is ready" without a readiness score.
    public let title: String
    /// Last night's sleep and today's session, e.g. "7h 12m sleep. Today: Easy run (45 min)."
    public let body: String
    /// The plan has a session to run today, so the notification may offer to open it; never when `halted`.
    public let planSession: Bool
    /// Training is stopped: the notification offers no workout.
    public let halted: Bool

    public init(
        date: String, sleepArrived: Bool, title: String, body: String, planSession: Bool = false, halted: Bool = false
    ) {
        self.date = date
        self.sleepArrived = sleepArrived
        self.title = title
        self.body = body
        self.planSession = planSession
        self.halted = halted
    }
}

extension TodayEngineSession {
    /// The morning report for this session's day (`TodayInputs.today`) from its wellness rows and Today's numbers, in
    /// miles when `imperial`. Add the streams of ``streamIds`` first, as for ``report(imperial:)``.
    public func morningReport(imperial: Bool) throws -> MorningReport {
        let k = try Bridge.call {
            try MorningReportBridge.shared.morningReport(session: ref.value, imperial: imperial)
        }
        return MorningReport(k)
    }
}

// MARK: - Mapping

extension MorningReport {
    init(_ k: StrideEngineKt.MorningReport) {
        self.init(
            date: k.date, sleepArrived: k.sleepArrived, title: k.title, body: k.body, planSession: k.planSession,
            halted: k.halted)
    }
}
