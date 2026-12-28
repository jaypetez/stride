import Foundation
import Observation
import StrideEngine

/// The pacing page as the screen shows it, all of it from one reading of the engine's day.
struct PacingContent: Equatable, Sendable {
    let page: PacingPage
    /// Today's own stop, so that both pages say the same; nil while Today does not stop training.
    private(set) var stop: TodayPage?
    /// The saved plan has a race, whatever `page` may show of it.
    let hasRace: Bool

    init(page: PacingPage, today: TodayPage? = nil, hasRace: Bool = true) {
        self.page = page
        self.hasRace = hasRace
        if isStopped, let today, today.report.answer.kind == .halted {
            stop = today
        }
    }

    /// Only the stop may be shown.
    var isStopped: Bool { page.state.kind == .halted || !page.state.messages.isEmpty }

    /// What there is to pace: nil for a stop and for a race a check-in holds, so no target, split or band is left.
    var ahead: PacingPage.Ahead? { isStopped || page.state.kind != .ahead ? nil : page.ahead }
}

enum PacingState: Equatable, Sendable {
    case loading
    case loaded(PacingContent)
    case failed

    var content: PacingContent? {
        guard case .loaded(let content) = self else { return nil }
        return content
    }
}

/// Reads the pacing page from the day every screen shares, so that a check-in holds and stops it as it does Today.
/// Blocking.
enum PacingLoader {
    static func load(_ context: PlanContext, engine: StrideEngine = .shared) throws -> PacingContent {
        let today = try RaceLoader.today(context, clock: context.clock.stopped, engine: engine)
        return PacingContent(page: today.day.pacingPage(today.entries), today: today.page, hasRace: today.hasRace)
    }
}

/// What the runner changes on the pacing page, saved at once (Android `PacingViewModel`). Blocking.
enum PacingEdit: Sendable, Equatable {
    /// Nil goes back to the default: the goal time, else the likely one.
    case target(Double?)
    /// From what is stored, or from the time `shownSec` on screen before the first change.
    case step(minutes: Int, shownSec: Double?)
    case negativeSplit(Bool)
    case miles(Bool)
    case conditions(ExpectedConditions?)
    case ready(Bool)
    case course([CoursePoint], name: String)
    case removeCourse

    func save(raceDate: String, context: PlanContext, engine: StrideEngine = .shared) throws {
        guard let store = context.store() else { throw TodayLoader.NoDatabase() }
        switch self {
        case .step(let minutes, let shownSec):
            let stored = try store.racePlanInputs(raceDate: raceDate, engine: engine)
            let stepped = try engine.stepped(
                stored ?? RacePlanInputs(raceDate: raceDate), minutes: minutes, shownSec: shownSec)
            try store.updateRacePlan(raceDate: raceDate) { $0.targetSec = stepped.targetSec }
        case .ready(let isReady):
            try store.updateRacePlan(raceDate: raceDate) { $0.splitsReady = isReady }
            // The same thing is on the race-week list.
            let now = context.clock.now.formatted(.iso8601)
            try store.updateRaceChecklistItem(raceDate: raceDate, itemId: engine.pacePlanItem) {
                $0.doneAt = isReady ? now : nil
            }
        default:
            try store.updateRacePlan(raceDate: raceDate, change)
        }
        // Every page about the race reads it again, in every window.
        context.checkIns.announce(onlyPlan: true)
    }

    private func change(_ row: inout RacePlanRecord) {
        switch self {
        case .target(let seconds): row.targetSec = seconds
        case .negativeSplit(let isNegative): row.negativeSplit = isNegative
        case .miles(let isMiles): row.mileSplits = isMiles
        case .conditions(let conditions):
            row.tempC = conditions?.tempC
            row.dewPointC = conditions?.dewPointC
        case .course(let points, let name):
            row.course = points.map { "\($0.distanceM),\($0.elevationM)" }.joined(separator: " ")
            row.courseName = name
        case .removeCourse:
            row.course = nil
            row.courseName = nil
        case .step, .ready: break
        }
    }
}

/// Reads a picked course file on the phone; nothing is uploaded. Blocking.
enum CourseReader {
    /// Nil when the file cannot be opened. A file that is too large is not read to its end.
    static func read(
        _ url: URL, distanceM: Double, units: Units, engine: StrideEngine = .shared
    ) -> CourseFile? {
        let scoped = url.startAccessingSecurityScopedResource()
        defer {
            if scoped { url.stopAccessingSecurityScopedResource() }
        }
        guard let file = try? FileHandle(forReadingFrom: url) else { return nil }
        defer { try? file.close() }
        let limit = engine.maxCourseBytes
        guard let data = try? file.read(upToCount: limit + 1) ?? Data() else { return nil }
        return engine.course(gpx: data.count > limit ? nil : data, distanceM: distanceM, units: units)
    }
}

/// The state of the pacing page (Android `PacingViewModel`): loads and saves off the main thread.
@MainActor
@Observable
final class PacingPageModel {
    typealias Source = @Sendable () throws -> PacingContent
    typealias Saving = @Sendable (_ edit: PacingEdit, _ raceDate: String) throws -> Void
    typealias Reading = @Sendable (_ file: URL, _ distanceM: Double) -> CourseFile?

    private(set) var state: PacingState = .loading
    /// The last change was not saved.
    private(set) var saveFailed = false
    private(set) var failures = 0
    /// Why the picked course file is not used.
    private(set) var courseProblem: String?
    private(set) var isReadingCourse = false
    private let source: Source
    private let saving: Saving
    private let reading: Reading
    /// The newest load; an older one that ends later is dropped, so it cannot bring back what a check-in just stopped.
    private var latest = 0
    /// Changes are saved one after the other: a second tap on "+1 min" counts from the first.
    private var lastSave: Task<Bool, Never>?

    init(
        source: @escaping Source, saving: @escaping Saving = { _, _ in },
        reading: @escaping Reading = { _, _ in nil }
    ) {
        self.source = source
        self.saving = saving
        self.reading = reading
    }

    convenience init(context: PlanContext) {
        self.init(
            source: { try PacingLoader.load(context) }, saving: { try $0.save(raceDate: $1, context: context) },
            reading: { CourseReader.read($0, distanceM: $1, units: context.units()) })
    }

    func load() async {
        latest += 1
        let ours = latest
        let source = source
        let read = await Task.detached(priority: .userInitiated) { try? source() }.value
        guard ours == latest else { return }
        state = read.map(PacingState.loaded) ?? .failed
    }

    /// "Try again": back to loading, then load.
    func retry() async {
        state = .loading
        await load()
    }

    /// Saves `edit` for the race on screen; false when it was not saved.
    @discardableResult
    func save(_ edit: PacingEdit) async -> Bool {
        guard let raceDate = state.content?.ahead?.raceDate else { return false }
        let saving = saving
        let before = lastSave
        let ours = Task.detached { () -> Bool in
            _ = await before?.value
            return (try? saving(edit, raceDate)) != nil
        }
        lastSave = ours
        let saved = await ours.value
        saveFailed = !saved
        if !saved { failures += 1 }
        await load()
        return saved
    }

    /// Uses the course in `file` for the race on screen, or says why not. While the race is held, stopped or gone there
    /// is nothing to use it for.
    func importCourse(_ file: URL) async {
        guard !isReadingCourse, let ahead = state.content?.ahead else { return }
        isReadingCourse = true
        defer { isReadingCourse = false }
        courseProblem = nil
        let reading = reading
        let read = await Task.detached(priority: .userInitiated) { reading(file, ahead.distanceM) }.value
        guard let read else {
            courseProblem = PacingText.courseUnopened
            return
        }
        courseProblem = read.problem
        if read.problem == nil, let course = read.course {
            await save(.course(course, name: file.lastPathComponent))
        }
    }

    func removeCourse() async {
        courseProblem = nil
        await save(.removeCourse)
    }
}
