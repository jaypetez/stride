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

    /// The engine's output for a case of plan-edit.json, plan-edit-races.json or weeks-on-plan.json that the app has no
    /// call for, with every plan whole. The app's own edits ask the check-ins first.
    static func planEditOutput(_ fn: String, _ inputJson: String) throws -> String {
        try PlanEditGoldenFixtures.shared.output(fn: fn, inputJson: inputJson)
    }

    /// The training limits the plan breaks with the guardrail context stored next to it.
    static func brokenLimits(plan: String, stateJson: String?) throws -> [String] {
        try PlanEditGoldenFixtures.shared.brokenLimits(plan: plan, stateJson: stateJson)
    }

    /// The faster session of run-detail-screen.json over the season's `plan`, as the app stores a run.
    static func fasterSession(planJson: String, zone: String) throws -> FasterSession {
        let plan = try EngineBridge.shared.planFromJson(json: planJson)
        let session = try RunPageGoldenFixtures.shared.fasterSession(plan: plan, zone: zone)
        return FasterSession(
            activityJson: session.activityJson, streamsJson: session.streamsJson,
            progressJson: session.progressJson, feelJson: session.feelJson)
    }

    /// A stored run as engine JSON.
    struct FasterSession {
        let activityJson: String
        let streamsJson: String
        let progressJson: String
        let feelJson: String
    }

    /// The engine's step by step result for a case of execution.json, which the app only gets worded; nil without one.
    static func executionReport(session: String, activity: String, options: String) throws -> String? {
        try RunPageGoldenFixtures.shared.executionReport(
            sessionJson: session, activityJson: activity, optionsJson: options)
    }

    /// The engine's output for a case of pacing.json, race-week.json, recovery.json or fuelling.json. The app has no call
    /// for them: its pages come whole from the day, which asks the check-ins first.
    static func raceOutput(_ fn: String, _ inputJson: String) throws -> String {
        try RaceGoldenFixtures.shared.output(fn: fn, inputJson: inputJson)
    }
}
