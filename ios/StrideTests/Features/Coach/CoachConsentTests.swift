import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The coach's consent (#1175): it names every kind of value any request can send, and a user who agreed to an older
/// list is asked again before anything is sent.
@MainActor
@Suite("Coach consent", .appCheckInsStayEmpty)
struct CoachConsentTests {
    /// The words the consent must hold for a metric page's numbers. A metric missing here fails the test: name it here,
    /// in ``CoachText/sentKinds``, and with a new ``CoachPreferences/consentVersion``.
    private static let metricWords: [MetricId: String] = [
        .form: "form", .fitness: "fitness", .fatigue: "fatigue", .loadRatio: "load ratio",
        .restingHr: "resting heart rate", .hrv: "HRV", .sleep: "sleep", .vdot: "VDOT",
        .racePrediction: "race predictions", .trainingPaces: "training paces", .weeklyVolume: "Your weeks: distance",
        .intensity: "easy and hard running", .streak: "streak",
    ]

    /// The words for each fact of the other requests, by its key in the FACTS.
    private static let words: [String: [String: String]] = [
        "activity": [
            "date": "date", "sport": "sport", "distance": "distance", "duration_min": "time", "avg_pace": "pace",
            "avg_hr_bpm": "average and maximum heart rate", "max_hr_bpm": "average and maximum heart rate",
            "elevation_gain_m": "elevation gain", "load": "training load", "load_method": "training load",
            "intensity_factor": "intensity", "hr_zone_minutes": "heart-rate zone minutes", "vdot": "VDOT",
            "efficiency_factor": "efficiency", "aerobic_decoupling_pct": "aerobic decoupling",
        ],
        "fitness": [
            "date": "fitness", "fitness_ctl": "fitness", "fatigue_atl": "fatigue", "form_tsb": "form",
            "form_band": "form", "acwr": "load ratio", "acwr_flag": "load ratio",
            "this_week": "Your weeks: distance, time, load, number of runs",
            "last_week": "Your weeks: distance, time, load, number of runs", "vdot": "VDOT",
        ],
        "plan": [
            "date": "Your plan", "methodology": "Your plan", "week": "the week", "weeks_total": "the week",
            "phase": "the week", "week_focus": "the week", "week_distance": "the week", "vdot": "VDOT",
            "paces": "paces", "today": "today's session", "planned_today": "today's session",
            "today_reasons": "what changed and why",
            "adaptations": "what changed and why",
        ],
    ]

    /// The synced demo season with its plan, in a store of its own, and a coach source over it.
    private struct Season {
        let source: StoreCoachFactsSource
        let store: StrideStore
        let checkIns = CheckInStore()
        let directory = FileManager.default.temporaryDirectory
            .appending(component: "coach-consent-\(UUID().uuidString)", directoryHint: .isDirectory)

        init() throws {
            let clock = FitnessFixture.clock
            let holder = try StoreHolder(mode: .real, directory: directory)
            let store = holder.current
            try DemoMode.load(into: store, today: FitnessFixture.today, fallbackZone: clock.zone)
            let defaults = try #require(UserDefaults(suiteName: "coach-consent"))
            defer { defaults.removePersistentDomain(forName: "coach-consent") }
            try MetricsRecomputer(store: store, preferences: SyncPreferences(defaults: defaults), clock: clock)
                .recompute(changed: nil, from: nil)
            let plan = try TrainingPlan(json: SyncGolden.planJSON())
            try store.savePlan(id: plan.id, json: plan.json, keepingPrevious: false)
            self.store = store
            source = StoreCoachFactsSource(
                holder: holder, clock: clock, checkIns: checkIns, progress: FitnessFixture.source(store))
        }

        /// The facts of every request the coach can make: the newest run, the trend, the plan and each metric page.
        func everyRequest() async throws -> [CoachFacts] {
            let run = try store.activitiesChronological().last { $0.sport == "RUN" }
            var all = [
                try await source.facts(for: .activity, activityId: run?.id),
                try await source.facts(for: .trend, activityId: nil),
                try await source.facts(for: .plan, activityId: nil),
            ]
            for metric in MetricId.allCases {
                all.append(try await source.facts(for: CoachMetric(id: metric)))
            }
            return all.compactMap { $0 }
        }
    }

    @Test("The consent names every value of every request, resting heart rate, HRV and sleep included")
    func namesEveryValue() async throws {
        let season = try Season()
        let requests = try await season.everyRequest()
        #expect(requests.count == 3 + MetricId.allCases.count)
        let consent = CoachText.sentKinds.joined(separator: "\n")
        for request in requests {
            let facts = try #require(try JSONSerialization.jsonObject(with: Data(request.json.utf8)) as? [String: Any])
            for (section, value) in facts where !["subject", "distance_unit"].contains(section) && !(value is NSNull) {
                let values = try #require(value as? [String: Any])
                if section == "metric" {
                    let id = try #require((values["metric"] as? String).flatMap(MetricId.init(rawValue:)))
                    let words = try #require(Self.metricWords[id], "\(id) is not named")
                    #expect(consent.contains(words), "\(id)")
                    continue
                }
                for key in values.filter({ !($0.value is NSNull) }).keys {
                    let words = try #require(Self.words[section]?[key], "\(section).\(key) is not named")
                    #expect(consent.contains(words), "\(section).\(key)")
                }
            }
        }
        for words in ["resting heart rate", "HRV", "sleep"] {
            #expect(CoachText.caveat.contains(words), "\(words) in the note")
        }
    }

    @Test("A check-in changes the plan's facts and is never in any request; a stop sends no plan")
    func neverSendsTheCheckIn() async throws {
        let season = try Season()
        let clock = FitnessFixture.clock
        let before = try await season.everyRequest()
        try season.checkIns.answer(.systemic, .real, clock: clock)
        let held = try await season.everyRequest()
        #expect(held.count == before.count)
        for facts in held {
            for word in ["fever", "illness", "sick", "symptom", "check-in", "checked in", "cold"] {
                #expect(!facts.json.lowercased().contains(word), "\(word): \(facts.json)")
            }
        }
        try season.checkIns.answer(.cardiac, .real, clock: clock)
        #expect(try await season.source.facts(for: .plan, activityId: nil) == nil)
        // The rest of the stop is in `CoachSafetyStopTests`.
        #expect(season.source.safetyStop() != nil)
    }

    @Test("Someone who agreed to an older list is asked again before anything is sent")
    func olderConsentAsksAgain() async throws {
        let bed = CoachTestbed(facts: [.trend: try CoachFixtures.trendFacts()])
        bed.server.route("v1/messages", .ok(try CoachFixtures.reply("Form is -12.5.")))
        bed.turnOn()
        // What an app from before versions stored on "Allow".
        bed.defaults.set(true, forKey: CoachPreferences.Key.unversionedConsent)
        await bed.model.load(activityId: nil)
        #expect(!bed.model.hasConsent)
        bed.model.ask()
        #expect(bed.model.showsConsent)
        #expect(bed.model.asksAgain)
        bed.model.declineAI()
        await bed.model.pending?.value
        #expect(bed.messages.isEmpty)

        bed.model.ask()
        bed.model.allowAI()
        await bed.model.pending?.value
        #expect(bed.messages.count == 1)
        #expect(bed.preferences.hasAIConsent)
        #expect(!bed.preferences.hasOlderConsent)

        // A list that grows again makes this consent an older one.
        bed.defaults.set(CoachPreferences.consentVersion - 1, forKey: CoachPreferences.Key.consentVersion)
        #expect(!bed.preferences.hasAIConsent)
        #expect(bed.preferences.hasOlderConsent)
        bed.preferences.hasAIConsent = false
        #expect(!bed.preferences.hasOlderConsent)
    }

    @Test("Someone who never agreed is asked without the \"asks again\" note")
    func firstConsent() async throws {
        let bed = CoachTestbed(facts: [.trend: try CoachFixtures.trendFacts()])
        bed.turnOn()
        await bed.model.load(activityId: nil)
        bed.model.ask()
        #expect(bed.model.showsConsent)
        #expect(!bed.model.asksAgain)
    }
}
