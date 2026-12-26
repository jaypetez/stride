import Foundation
import StrideEngine

/// The coach's words, from the String Catalog, matching Android's `feature/coach` strings where the feature exists
/// there. Values in the "What Stride sends" rows are the engine's text; only the words around them are here.
enum CoachText {
    /// Stride's privacy policy for the iPhone and iPad app (`docs/legal/ios-privacy.md`, IOS-082).
    static let privacyPolicyURL = link("https://github.com/jaypetez/stride/blob/main/docs/legal/ios-privacy.md")
    /// Anthropic's privacy policy: Anthropic handles what the coach sends.
    static let anthropicPrivacyURL = link("https://www.anthropic.com/legal/privacy")

    /// A literal URL always parses; the fallback only keeps the code free of `!`.
    private static func link(_ text: String) -> URL {
        URL(string: text) ?? URL(fileURLWithPath: "/")
    }

    /// Every kind of value any coach request can send, as the consent screen lists them. Naming something new raises
    /// ``CoachPreferences/consentVersion``; `CoachConsentTests` checks the list against every request.
    static var sentKinds: [String] {
        [
            String(
                localized: """
                    A run: its date, sport, distance, time, pace, average and maximum heart rate, elevation gain, \
                    heart-rate zone minutes, training load, intensity, efficiency and aerobic decoupling
                    """),
            String(localized: "Your fitness, fatigue, form and load ratio"),
            String(localized: "Your resting heart rate, heart-rate variability (HRV) and sleep"),
            String(localized: "Your VDOT, race predictions and training paces"),
            String(
                localized: "Your weeks: distance, time, load, number of runs, easy and hard running, and your streak"),
            String(localized: "Your plan: the week, its paces, today's session, and what changed and why"),
        ]
    }

    /// Why someone who already agreed is asked again.
    static var asksAgain: String {
        String(
            localized: """
                Stride asks again because the coach can now also send your resting heart rate, heart-rate variability \
                (HRV) and sleep.
                """)
    }

    /// The Garmin-terms note shown before the coach can be turned on (ADR 0010, docs/garmin/personal-api.md).
    static var caveat: String {
        String(
            localized: """
                Garmin's developer terms reportedly bar using Garmin data to "create or maintain any AI model, AI \
                system or AI generated knowledge base". The coach is optional and off by default. If you turn it on, \
                Stride sends only numbers it has already computed (training load, fitness, fatigue and form, \
                heart-rate zone minutes, VDOT, efficiency, weekly volume, race predictions, your resting heart rate, \
                HRV and sleep, and your training plan's paces and sessions) to Anthropic, using your own API key. \
                Your answers to "How do you feel?" stay on this phone. It never sends GPS, streams, laps, FIT files or raw \
                Garmin data, and nothing is used to train a model. Decide for yourself whether this fits Garmin's \
                terms.
                """)
    }

    static var keyHint: String {
        String(localized: "Create one at console.anthropic.com. It is stored in the Keychain on this device.")
    }

    static func message(_ message: CoachMessage) -> String {
        switch message {
        case .caveatNotAccepted: String(localized: "Read and accept the note above first.")
        case .keyEmpty: String(localized: "Paste your Anthropic API key.")
        case .keyMissing: String(localized: "Add your Anthropic API key again.")
        case .keychain: String(localized: "Stride couldn't reach the Keychain. Try again.")
        case .numbersRejected:
            String(
                localized: """
                    The coach's answer quoted numbers Stride didn't compute, so it was hidden. Try asking again.
                    """)
        case .llm(let error): llm(error)
        }
    }

    private static func llm(_ error: CoachLLMError) -> String {
        switch error {
        case .noConsent: String(localized: "Allow Stride to send these facts to Anthropic first.")
        case .invalidKey: String(localized: "Anthropic rejected your API key. Check it in the coach settings.")
        case .rateLimited: String(localized: "Anthropic is rate-limiting your key. Try again in a minute.")
        case .overloaded: String(localized: "Anthropic is busy right now. Try again shortly.")
        case .network: String(localized: "Couldn't reach Anthropic. Check your internet connection.")
        case .refused: String(localized: "The coach declined to answer this one.")
        case .modelUnavailable:
            String(localized: "The coach's AI model is no longer available. Update Stride to get a supported model.")
        case .failed(let detail): String(localized: "The coach couldn't answer (\(detail)).")
        }
    }

    /// A subject chip's words; the metric chip names the metric it was opened from (Android `coach_subject_metric`).
    static func subject(_ subject: CoachSubject, metric: CoachMetric? = nil) -> String {
        switch subject {
        case .activity: String(localized: "This activity")
        case .trend: String(localized: "My fitness trend")
        case .plan: String(localized: "Today in my plan")
        case .metric:
            metric.map { String(localized: "About \(ProgressText.name($0.id))") } ?? String(localized: "This metric")
        }
    }

    static func explain(_ subject: CoachSubject) -> String {
        switch subject {
        case .activity: String(localized: "Explain this activity")
        case .trend: String(localized: "Explain my fitness trend")
        case .plan: String(localized: "Explain today's session")
        case .metric: String(localized: "Explain this metric")
        }
    }

    /// A check-in stops training: there is no plan to explain. The answer itself is never sent.
    static var planPaused: String {
        String(localized: "Training is paused, so there is no plan to explain. Nothing is sent.")
    }

    static func noData(_ subject: CoachSubject) -> String {
        subject == .plan
            ? String(localized: "Create a training plan on the Plan tab and ask again.")
            : String(localized: "Sync some runs (or try the demo) and ask again.")
    }

    static func removed(_ count: Int) -> String {
        String(localized: "\(count) sentences removed because they quoted numbers Stride didn't compute.")
    }
}

extension CoachFactLine {
    /// A "What Stride sends" row's label.
    var label: String {
        switch key {
        case "date": String(localized: "Date")
        case "sport": String(localized: "Sport")
        case "distance": String(localized: "Distance")
        case "duration": String(localized: "Duration")
        case "avg_pace": String(localized: "Average pace")
        case "avg_hr": String(localized: "Average HR")
        case "load": String(localized: "Training load")
        case "intensity": String(localized: "Intensity factor")
        case "zone_minutes": String(localized: "HR zone minutes")
        case "vdot", "plan_vdot", "plan_vdot_only": String(localized: "VDOT")
        case "efficiency": String(localized: "Efficiency factor")
        case "decoupling": String(localized: "Aerobic decoupling")
        case "ctl": String(localized: "Fitness (CTL)")
        case "atl": String(localized: "Fatigue (ATL)")
        case "tsb": String(localized: "Form (TSB)")
        case "acwr": String(localized: "Acute:chronic ratio")
        case "this_week": String(localized: "This week")
        case "last_week": String(localized: "Last week")
        case "plan_week": String(localized: "Plan week")
        case "paces": String(localized: "Paces")
        case "today": String(localized: "Today")
        case "adaptations": String(localized: "Plan changes")
        case "metric": String(localized: "Metric")
        case "metric_value": String(localized: "Value")
        case "metric_status": String(localized: "Status")
        case "metric_change": String(localized: "Change")
        case "metric_series": String(localized: "Range")
        case "metric_no_data": String(localized: "No value")
        case "metric_meaning": String(localized: "What it means")
        default: key
        }
    }

    /// A row's value: the engine's text, joined with the same words as Android's `describe`.
    var text: String {
        func part(_ index: Int) -> String { values.indices.contains(index) ? values[index] : "" }
        switch key {
        case "distance": return "\(part(0)) \(part(1))"
        case "duration": return String(localized: "\(part(0)) min")
        case "avg_pace": return "\(part(0)) /\(part(1))"
        case "avg_hr": return String(localized: "\(part(0)) bpm")
        case "load": return values.count > 1 ? "\(part(0)) (\(part(1)))" : part(0)
        case "zone_minutes": return values.joined(separator: " / ")
        case "decoupling": return "\(part(0))%"
        case "tsb": return values.joined(separator: " · ")
        case "this_week", "last_week":
            let runs = Int(part(2)) ?? 0
            return String(localized: "\(part(0)) \(part(1)) · \(runs) runs · load \(part(3))")
        case "plan_week": return String(localized: "\(part(0)) of \(part(1)) · \(part(2))")
        case "plan_vdot": return String(localized: "\(part(0)) (\(part(1))) · plan paced at \(part(2))")
        case "plan_vdot_only": return String(localized: "Plan paced at \(part(0))")
        case "paces": return values.dropLast().joined(separator: " · ") + " " + part(values.count - 1)
        case "today": return values.joined(separator: ": ")
        case "adaptations": return values.joined(separator: "; ")
        // The metric's own name; an id this app does not know is shown as sent.
        case "metric": return MetricId(rawValue: part(0)).map { ProgressText.name($0) } ?? part(0)
        case "metric_change":
            let days = Int(part(2)) ?? 0
            return String(localized: "\(part(0)) → \(part(1)) over \(days) days")
        case "metric_series":
            let (first, last, low, high) = (part(2), part(3), part(4), part(5))
            return String(localized: "\(part(0)) to \(part(1)): first \(first), last \(last), low \(low), high \(high)")
        default: return values.joined(separator: " ")
        }
    }
}
