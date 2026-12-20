import Foundation
import Testing

@testable import Stride

/// What the app shows after a FIT import (IOS-034): one new run opens, several open Runs, a run already stored opens
/// that run with an explanation, and a failure is an alert that says nothing was imported.
@Suite("FIT import presentation")
struct ImportTextTests {
    /// Progress's Runs view (NAV-032).
    private let runs = NavigationTarget.progress(.runs)

    private func run(_ id: Int64) -> NavigationTarget {
        .progress(.runs, path: [.activityDetail(activityId: id)])
    }

    @Test("One new run opens, with no alert")
    func oneRunOpens() {
        let shown = ImportText.presentation(.success(ImportReport(added: [-5])))
        #expect(shown == ImportPresentation(alert: nil, open: run(-5)))
    }

    @Test("A run already in Stride opens it and says nothing changed")
    func duplicateOpensTheStoredRun() {
        let shown = ImportText.presentation(.success(ImportReport(duplicates: [42])))
        #expect(shown.open == run(42))
        #expect(shown.alert == ImportAlert(title: ImportText.alreadyTitle, message: ImportText.alreadyOne))
        let many = ImportText.presentation(.success(ImportReport(duplicates: [42, 43])))
        #expect(many.open == runs)
        #expect(many.alert?.message == ImportText.alreadyMany)
    }

    @Test("Several new runs open Runs and explain skipped files and duplicates")
    func severalRunsOpenRuns() {
        let shown = ImportText.presentation(.success(ImportReport(added: [-1, -2], duplicates: [7], unreadable: 1)))
        #expect(shown.open == runs)
        #expect(shown.alert?.title == "Runs imported")
        #expect(shown.alert?.message.contains("skipped") == true)
        #expect(shown.alert?.message.contains("already in Stride") == true)
        // One new run with a skipped file still opens the run, and says what was skipped.
        let one = ImportText.presentation(.success(ImportReport(added: [-1], unreadable: 2)))
        #expect(one.open == run(-1))
        #expect(one.alert?.title == "Run imported")
    }

    @Test("An archive with more FIT files than one import reads says the rest weren't imported (#933)")
    func truncatedArchive() {
        let one = ImportText.presentation(.success(ImportReport(added: [-1], truncated: true)))
        #expect(one.alert?.message.contains(ImportText.truncatedNote) == true)
        let many = ImportText.presentation(.success(ImportReport(added: [-1, -2], truncated: true)))
        #expect(many.alert?.message.contains(ImportText.truncatedNote) == true)
        let already = ImportText.presentation(.success(ImportReport(duplicates: [4], truncated: true)))
        #expect(already.alert?.message.contains(ImportText.truncatedNote) == true)
        let whole = ImportText.presentation(.success(ImportReport(added: [-1, -2])))
        #expect(whole.alert?.message.contains(ImportText.truncatedNote) == false)
        let fine = Result<ImportReport, ImportFailure>.success(ImportReport(added: [-1]))
        let capped = Result<ImportReport, ImportFailure>.success(ImportReport(added: [-2], truncated: true))
        #expect(ImportReport.merged([fine, capped]) == .success(ImportReport(added: [-1, -2], truncated: true)))
    }

    @Test(
        "Every failure has a message and opens nothing",
        arguments: [ImportFailure.notFit, .unreadable, .tooLarge, .unopenable, .demoMode, .syncing, .storage])
    func failures(failure: ImportFailure) {
        let shown = ImportText.presentation(.failure(failure))
        #expect(shown.open == nil)
        #expect(shown.alert == ImportAlert(title: ImportText.failedTitle, message: ImportText.message(failure)))
        #expect(!ImportText.message(failure).isEmpty)
    }

    @Test("Several files merge: the first failure only when all failed, else failures count as skipped")
    func mergedResults() {
        let fine = Result<ImportReport, ImportFailure>.success(ImportReport(added: [-1], duplicates: [3]))
        #expect(ImportReport.merged([.failure(.notFit), .failure(.unreadable)]) == .failure(.notFit))
        let merged = ImportReport.merged([fine, .failure(.unreadable), fine])
        #expect(merged == .success(ImportReport(added: [-1, -1], duplicates: [3, 3], unreadable: 1)))
        #expect(ImportReport.merged([]) == .success(ImportReport()))
    }
}
