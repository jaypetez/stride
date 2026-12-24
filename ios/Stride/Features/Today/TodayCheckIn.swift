import StrideEngine
import Synchronization

/// Today's "How do you feel?" answer (#1129; Android `PlanAdaptation.checkIn`, #1033): it holds for its plan and
/// day, in memory only, until the runner answers again. A sync, a relaunch of the screen or a return to the
/// foreground never brings the session back.
final class CheckInMemory: Sendable {
    /// The app's: the plan screen writes it and Today reads it.
    static let app = CheckInMemory()

    private struct Answer {
        let planId: String
        let date: String
        let symptom: CheckInSymptom
    }

    private let last = Mutex<Answer?>(nil)

    /// Keeps `symptom` as the answer for `planId` on `date` (YYYY-MM-DD).
    func remember(_ symptom: CheckInSymptom, planId: String, date: String) {
        last.withLock { $0 = Answer(planId: planId, date: date, symptom: symptom) }
    }

    /// The answer given for `planId` on `date`; nil when there is none.
    func symptom(planId: String, date: String) -> CheckInSymptom? {
        last.withLock { answer in
            guard let answer, answer.planId == planId, answer.date == date else { return nil }
            return answer.symptom
        }
    }

    /// Forgets the answer ("Delete all data").
    func clear() {
        last.withLock { $0 = nil }
    }
}

extension TodayReport {
    /// The next workout to suggest: none once the safety layer has stopped coaching (#1129).
    var suggestedWorkout: TodayWorkoutSummary? {
        plan?.halted == true ? nil : nextWorkout
    }

    /// This report with today's planned session as the check-in left it. The engine decided `outcome`; a stop shows
    /// only its reasons.
    func applying(_ outcome: CheckInResult) -> TodayReport {
        let before = plan.map { $0.planned.isEmpty ? $0.sessions : $0.planned } ?? []
        let adapted = TodayPlanSummary(
            sessions: outcome.today, planned: outcome.halted || before == outcome.today ? [] : before,
            deferredTitle: nil, deferredTo: nil, deferredWhy: nil, reasons: outcome.reasons, halted: outcome.halted)
        return TodayReport(
            today: today, isEmpty: isEmpty, form: form, readiness: readiness, nextWorkout: nextWorkout,
            hasPlan: hasPlan, plan: adapted, lastRun: lastRun, week: week, wellness: wellness)
    }
}
