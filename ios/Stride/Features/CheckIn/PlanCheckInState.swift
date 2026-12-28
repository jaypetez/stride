import StrideEngine

/// What the check-in asks about (Android `CheckInTopic`).
enum CheckInTopic: String, CaseIterable, Sendable {
    case illness, pain, energy
}

/// How long the pain has been there, as the days before today the engine counts from (Android `PainDuration`).
enum PainDuration: String, CaseIterable, Sendable {
    case today, days, week, longer

    var daysAgo: Int {
        switch self {
        case .today: 0
        case .days: 3
        case .week: 7
        case .longer: 14
        }
    }
}

/// The pain form as it is filled in. It lives as long as the sheet is open and is never stored: the note least of all.
struct PainForm: Equatable, Sendable {
    /// The longest note that is read.
    static let noteLimit = 300

    var severity: PainReport.Severity?
    var area: PainReport.Area?
    var duration = PainDuration.today
    var changesStride = false
    var note = ""

    var hurts: Bool { severity != nil && severity != PainReport.Severity.none }
    var isComplete: Bool { severity != nil && (!hurts || area != nil) }

    /// The answer, with the first day of the pain; nil while something is missing.
    func report(since: String) -> PainReport? {
        guard let severity, isComplete else { return nil }
        let words = note.trimmingCharacters(in: .whitespacesAndNewlines)
        return PainReport(
            area: area ?? .other, severity: severity, changesStride: hurts && changesStride,
            since: hurts ? since : nil, note: hurts && !words.isEmpty ? words : nil)
    }
}

/// The pain check-in's state (Android `PainState`).
struct PainCheckInState: Equatable, Sendable {
    var running = false
    /// The question about a warning sign in the note. Training is stopped until it is answered with "no".
    var asking: SignQuestion?
    /// The "no" could not be saved: training is still stopped, and it is asked again.
    var signFailed = false
    var advice: PainAdvice?
    var failed = false
    var applying = false
    /// The eased plan was saved.
    var applied = false
    /// The plan changed since the last advice, so nothing was saved and this advice is new.
    var planChanged = false
}

/// The check-in sheet's state (Android `CheckInState` and `BodyCheckIn`).
struct PlanCheckInState: Equatable, Sendable {
    var open = false
    /// The topic to start with.
    var topic = CheckInTopic.illness
    var running = false
    /// The answer the shown result is for.
    var selected: CheckInSymptom?
    /// Today's plan after the illness check-in; nil before one ran.
    var result: CheckInResult?
    /// The illness check-in could not be worked out.
    var failed = false
    /// What the kept answers mean today.
    var kept: CheckInSummary?
    /// The last illness answer can still be taken back.
    var canTakeBack = false
    /// An answer could not be saved or changed, in words.
    var message: String?
    var form = PainForm()
    var pain = PainCheckInState()
    /// Today's answers about energy, soreness and stress; nil before they are given.
    var feel: SelfReport?
    var feelFailed = false
}

/// What takes the place of the form after an answer. VoiceOver goes there.
enum CheckInCard: Hashable, Sendable {
    /// The question about a warning sign.
    case sign
    case stop
    /// The advice for a pain answer.
    case advice
    /// What an illness answer changed.
    case outcome
}

extension PlanCheckInState {
    /// A milder answer changes nothing now. An answer that cannot be read is asked for again, and a stop for pain ends
    /// with a new answer about the pain: only that form stays open under it.
    var isStopped: Bool {
        if kept?.needsClearance == true || (stoppedForPain && topic != .pain) { return true }
        // An answer that could not be kept is not in `kept`, yet its advice is a stop.
        return result?.halted == true || pain.advice?.level == .halt
    }

    /// Something is typed or chosen that was not sent: only Close may throw it away. `illness` is the choice on
    /// screen. While training is stopped, and beside an answer's advice, there is no form left to lose.
    func hasUnsent(illness: CheckInSymptom? = nil) -> Bool {
        if isStopped || pain.asking != nil { return false }
        return (illness != nil && illness != selected) || (pain.advice == nil && form != PainForm())
    }

    /// The kept pain answer, or one that cannot be read, stops training.
    var stoppedForPain: Bool { kept?.painPhase == .stopped }

    var card: CheckInCard? {
        if pain.asking != nil { return .sign }
        if isStopped { return .stop }
        switch topic {
        case .illness: return result == nil || failed ? nil : .outcome
        case .pain: return pain.advice == nil ? nil : .advice
        case .energy: return nil
        }
    }

    /// The card that VoiceOver moves to when `old` became this: a new one, or an illness answer given again. Not when
    /// the runner only opened another topic.
    func focus(after old: PlanCheckInState) -> CheckInCard? {
        guard let card else { return nil }
        if old.running, !running { return card }
        if card == .sign || card == .stop { return card == old.card ? nil : card }
        return topic == old.topic && card != old.card ? card : nil
    }

    /// What VoiceOver says when `old` became this, for a change that moves it nowhere: something failed, or the plan
    /// was changed.
    func news(after old: PlanCheckInState) -> String? {
        let new = zip(reports, old.reports).filter { now, before in now != before }.compactMap { now, _ in now }
        return new.isEmpty ? nil : new.joined(separator: " ")
    }

    private var reports: [String?] {
        [
            message, pain.signFailed ? CheckInText.signFailed : nil,
            failed || pain.failed ? PlanAdaptText.checkInFailed : nil,
            pain.planChanged ? CheckInText.planChanged : nil, pain.applied ? CheckInText.applied : nil,
            feelFailed ? CheckInText.feelFailed : nil,
        ]
    }
}
