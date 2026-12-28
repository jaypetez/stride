import Observation
import StrideEngine
import SwiftUI

/// "How did it feel?" in one window: whose sheet is open, and the answers of each run's card. `AppNavigation` holds it, so
/// a turned phone or a resized window, which swap the tab bar for the sidebar and one Runs layout for another, keep what
/// was typed and an open question.
@MainActor
@Observable
final class RunFeelSheets {
    /// The run whose sheet it is, also while the sheet goes away.
    private(set) var run: Int64?
    /// ``open(_:)`` opens it; a swipe, Close or a saved answer closes it.
    var isOpen = false {
        didSet {
            guard oldValue, !isOpen else { return }
            shown = current?.news ?? 0
            isClosing = true
        }
    }
    /// Goes up with each answer that was kept without anything left to say.
    private(set) var saves = 0
    /// Goes up with each save that failed: VoiceOver says a second failure again.
    private(set) var failures = 0
    /// Goes up when everything typed was forgotten: the cards read their answers again.
    private(set) var forgotten = 0
    @ObservationIgnored private var models: [Int64: RunFeelModel] = [:]
    /// Not open, and not yet gone either.
    @ObservationIgnored private var isClosing = false
    /// What the sheet had shown when it closed (``RunFeelModel/news``).
    @ObservationIgnored private var shown = 0
    /// Goes up with each opening: what a sheet saved does not close the next one.
    @ObservationIgnored private var openings = 0
    /// Runs with something to show once the sheet that is there has gone.
    @ObservationIgnored private var waiting: [Int64] = []
    /// Whose runs these are, the demo's or the runner's.
    @ObservationIgnored private var mode: StoreMode?
    private let store: RunFeelStore

    init(store: RunFeelStore = RunFeelStore(store: RunsContext.live.store, clock: AppServices.clock)) {
        self.store = store
    }

    /// The model of `run`'s card and sheet.
    func model(_ run: Int64) -> RunFeelModel {
        if let model = models[run] { return model }
        let model = RunFeelModel(store: store)
        models[run] = model
        return model
    }

    /// The sheet's; nil before the first one.
    var current: RunFeelModel? { run.map { model($0) } }

    /// Nothing typed outlives the data it belongs to: after "Delete all data", and once the demo is entered or left. A save
    /// that is still running shows nothing any more.
    func forgetAll() {
        models = [:]
        waiting = []
        run = nil
        isOpen = false
        isClosing = false
        openings += 1
        forgotten += 1
    }

    /// The same when the store is the other side's now: the ids of its runs can be the same.
    func forgetOtherSide() {
        guard let now = store.store()?.mode, now != mode else { return }
        if mode != nil { forgetAll() }
        mode = now
    }

    /// Reads the answer for `run`'s card.
    func load(_ run: Int64) async {
        forgetOtherSide()
        await model(run).load(run)
    }

    /// The tap on the card.
    func open(_ run: Int64) {
        forgetOtherSide()
        guard !isOpen, !isClosing else { return }
        self.run = run
        model(run).opened()
        openings += 1
        isOpen = true
    }

    func close() { isOpen = false }

    /// The sheet has gone. True when another one takes its place.
    @discardableResult
    func dismissed() -> Bool {
        isClosing = false
        current?.closed(shown: shown)
        while !waiting.isEmpty {
            let next = waiting.removeFirst()
            if model(next).hasNews {
                open(next)
                return true
            }
        }
        return false
    }

    /// Keeps what the sheet of the current run holds. A question or a notice about the note opens the sheet again when it
    /// was closed meanwhile: training is stopped, and the runner has to hear of it.
    func save(effort: Int?, note: String?) async {
        guard let run, let model = current else { return }
        let opening = openings
        let before = forgotten
        let isDone = await model.save(run, effort: effort, note: note)
        guard before == forgotten else { return }
        if model.failed { failures += 1 }
        if isDone {
            saves += 1
            close(opening)
        } else {
            show(run)
        }
    }

    /// The answer to the question about the note.
    func answer(had: Bool) async {
        guard let run, let model = current else { return }
        let opening = openings
        let before = forgotten
        let isDone = await model.answerSign(had: had)
        guard before == forgotten else { return }
        if isDone {
            close(opening)
        } else {
            show(run)
        }
    }

    /// "Try again" for the stop of the note.
    func saveStop() async {
        guard let run, let model = current else { return }
        let opening = openings
        let before = forgotten
        let isDone = await model.saveStop(run)
        guard before == forgotten else { return }
        if model.stopUnsaved { failures += 1 }
        if isDone {
            close(opening)
        } else {
            show(run)
        }
    }

    private func close(_ opening: Int) {
        if opening == openings { close() }
    }

    /// Opens the sheet of `run` for what is new there, unless it is open already.
    private func show(_ run: Int64) {
        guard model(run).hasNews, !(isOpen && self.run == run) else { return }
        if isOpen || isClosing {
            if !waiting.contains(run) { waiting.append(run) }
        } else {
            open(run)
        }
    }
}

extension View {
    /// The sheets of "How did it feel?" for the whole window: put it above everything that changes with the size.
    func runFeelSheets(_ sheets: RunFeelSheets, onToday: @escaping () -> Void) -> some View {
        modifier(RunFeelSheetHost(sheets: sheets, onToday: onToday))
    }
}

private struct RunFeelSheetHost: ViewModifier {
    @Bindable var sheets: RunFeelSheets
    let onToday: () -> Void
    /// The check-in, which the notice about an older run leads to.
    @State private var plan = PlanModel(context: .live)
    @State private var opensCheckIn = false

    func body(content: Content) -> some View {
        content
            .strideHaptic(.confirm, trigger: sheets.saves)
            .sheet(isPresented: $sheets.isOpen, onDismiss: afterSheet) {
                if let model = sheets.current {
                    RunFeelSheet(
                        model: model,
                        onSave: { effort, note in Task { await sheets.save(effort: effort, note: note) } },
                        onAnswer: { had in Task { await sheets.answer(had: had) } },
                        onSaveStop: { Task { await sheets.saveStop() } },
                        onAction: act,
                        onClose: { sheets.close() })
                }
            }
            .checkInSheet(plan)
            .onChange(of: sheets.failures) {
                AccessibilityNotification.Announcement(ReadinessText.notSaved).post()
            }
    }

    private func act(on notice: RunNoteNotice) {
        opensCheckIn = notice == .older
        sheets.close()
        if notice == .stopped { onToday() }
    }

    /// One sheet at a time: the check-in opens once this one is gone.
    private func afterSheet() {
        guard !sheets.dismissed(), opensCheckIn else { return }
        opensCheckIn = false
        plan.setCheckInOpen(true)
    }
}
