import StrideEngine
import Synchronization

/// Today's "How do you feel?" answer (#1129; Android `PlanAdaptation.checkIn`, #1033): it holds for its plan and
/// day, in memory only, until the runner answers again. A sync, a relaunch of the screen or a return to the
/// foreground never brings the session back.
final class CheckInMemory: Sendable {
    /// The app's: the plan screen writes it; Today, the widget, Siri and the morning report read it.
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
