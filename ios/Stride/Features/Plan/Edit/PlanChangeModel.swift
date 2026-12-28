import Foundation
import Observation
import StrideEngine
import SwiftUI

/// What came of a change, as a card on the page: it stays until the next change.
enum PlanChangeNotice: Equatable, Sendable {
    /// Saved, in the words of the preview; the card offers Undo.
    case saved(title: String)
    /// Undone; the words also say when longer long runs did not come back, or held days stay easier.
    case undone(message: String)
    /// Nothing was undone: training is stopped, or the change keeps the runner within limits that still hold.
    case undoStays(message: String)
    /// Nothing was undone: the plan changed again since.
    case undoRefused
    /// Nothing was undone: what is stored could not be read or saved.
    case undoFailed
    case failed
    case paused

    var message: String {
        switch self {
        case .saved(let title): PlanEditText.applied(title)
        case .undone(let message), .undoStays(let message): message
        case .undoRefused: PlanEditText.undoRefused
        case .undoFailed: PlanAdaptText.undoFailed
        case .failed: PlanEditText.failed
        case .paused: PlanEditText.refusedWhilePaused
        }
    }
}

/// One change to the plan from asking for it to undoing it (IOS-126), for "Change your plan" and the session page. It
/// is always shown first and saved only when the runner confirms it.
@MainActor
@Observable
final class PlanChangeModel {
    /// The sheet with the change is open.
    private(set) var isOpen = false
    private(set) var isChecking = false
    /// The change shown for confirmation.
    private(set) var shown: PlanChangeShown?
    /// The plan changed under an earlier preview, so ``shown`` is a new one.
    private(set) var isNew = false
    private(set) var isSaving = false
    private(set) var isUndoing = false
    private(set) var notice: PlanChangeNotice?
    /// Counts the changes saved and taken back, and those that were not, for a haptic.
    private(set) var successes = 0
    private(set) var failures = 0

    private let store: PlanChangeStore
    private var saved: SavedPlanChange?
    /// The newest preview; one that ends after the sheet closed or another was asked for is dropped.
    private var latest = 0

    init(store: PlanChangeStore) {
        self.store = store
    }

    /// For previews and snapshots: a sheet already showing `shown`, or the card alone.
    init(store: PlanChangeStore, shown: PlanChangeShown?, isNew: Bool = false, notice: PlanChangeNotice? = nil) {
        self.store = store
        self.shown = shown
        self.isNew = isNew
        self.notice = notice
        isOpen = shown != nil
    }

    typealias Ask = @Sendable (TrainingPlan) throws -> PlanEditRequest

    func preview(_ request: PlanEditRequest) async {
        await preview { _ in request }
    }

    /// Shows what `ask` makes of the plan as it is now. Nothing is saved.
    func preview(_ ask: @escaping Ask) async {
        guard !isSaving else { return }
        await work(ask, isNew: false)
    }

    /// Shows the closest change that is allowed, offered with one that is not.
    func previewAlternative() async {
        guard let request = shown?.preview.alternative?.request else { return }
        await preview(request)
    }

    private func work(_ ask: @escaping Ask, isNew: Bool) async {
        latest += 1
        let ours = latest
        isOpen = true
        isChecking = true
        shown = nil
        self.isNew = false
        let store = store
        let result = await Task.detached(priority: .userInitiated) { store.preview(ask) }.value
        guard ours == latest else { return }
        isChecking = false
        switch result {
        case .shown(let next):
            shown = next
            self.isNew = isNew
        case .paused: end(.paused)
        case .failed: end(.failed)
        }
    }

    /// Closes the sheet and forgets the change; a change that is being saved stays open.
    func cancel() {
        guard !isSaving else { return }
        close()
    }

    private func close() {
        latest += 1
        isOpen = false
        isChecking = false
        shown = nil
        isNew = false
    }

    private func end(_ notice: PlanChangeNotice) {
        close()
        say(notice)
    }

    private func say(_ notice: PlanChangeNotice) {
        self.notice = notice
        switch notice {
        case .saved, .undone: successes += 1
        case .undoStays, .undoRefused, .undoFailed, .failed, .paused: failures += 1
        }
        AccessibilityNotification.Announcement(notice.message).post()
    }

    /// Saves the change on show, and returns what was asked for when it was saved. When the plan is another one by now,
    /// nothing is saved and the same change on that plan is shown instead.
    @discardableResult
    func apply() async -> PlanEditRequest? {
        guard let shown, shown.preview.canApply, !isSaving else { return nil }
        isSaving = true
        let store = store
        let result = await Task.detached(priority: .userInitiated) { store.save(shown.draft) }.value
        isSaving = false
        switch result {
        case .saved(let change):
            saved = change
            planChanged()
            end(.saved(title: shown.preview.title))
            return shown.request
        case .planChanged:
            let request = shown.request
            await work({ _ in request }, isNew: true)
        case .paused: end(.paused)
        case .failed: end(.failed)
        }
        return nil
    }

    /// Takes back the change just saved, unless the plan changed again since.
    @discardableResult
    func undo() async -> Bool {
        guard let change = saved, !isUndoing else { return false }
        isUndoing = true
        let store = store
        let result = await Task.detached(priority: .userInitiated) { store.undo(change) }.value
        isUndoing = false
        saved = nil
        switch result {
        case .restored(let message):
            planChanged()
            say(.undone(message: message))
            return true
        case .stays(let message): say(.undoStays(message: message))
        case .nothing: say(.undoRefused)
        case nil: say(.undoFailed)
        }
        return false
    }

    /// Training was stopped while a change was looked at, or after one: nothing of it stays.
    func stopped() {
        guard !isSaving else { return }
        close()
        saved = nil
        notice = nil
    }

    /// Every screen reads the plan again, and the Apple Watch gets a week that was sent before again
    /// (``CheckInFollower``): it would offer the old session until a page with that week is opened.
    private func planChanged() {
        store.context.checkIns.announce()
        Task { await TodayWidgetPublisher.refresh() }
    }
}
