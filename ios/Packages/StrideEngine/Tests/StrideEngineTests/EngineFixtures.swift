import StrideEngineKt

/// The engine's own golden fixtures (EngineGoldenFixtures in android/core/shared/src/iosMain), as engine JSON.
///
/// This is the only file that imports the raw Kotlin module, and only for fixtures: it builds the same lived plans
/// the Kotlin golden tests build, so Swift does not keep a copy of them. Every engine call under test goes through
/// the StrideEngine facade. (Its own file because the two modules share type names.)
enum EngineFixtures {
    /// The plan, progress and re-plan options of a replan.json `scenario` input.
    static func replanScenario(_ scenarioJson: String) throws -> (plan: String, progress: String, options: String) {
        let f = try EngineGoldenFixtures.shared.replanScenario(scenarioJson: scenarioJson)
        return (f.planJson, f.progressJson, f.optionsJson)
    }

    /// `buildDanielsPlan(params)`'s plan as coach-facts.json builds it.
    static func danielsPlan(_ paramsJson: String, legacy: Bool) throws -> String {
        try EngineGoldenFixtures.shared.danielsPlanJson(paramsJson: paramsJson, legacy: legacy)
    }

    /// The answer and the week of a made-up day of today-answer.json.
    static func todayAnswer(_ name: String, imperial: Bool) throws -> (answer: String, week: String) {
        let f = try EngineGoldenFixtures.shared.todayAnswer(name: name, imperial: imperial)
        return (f.answerJson, f.weekJson)
    }
}
