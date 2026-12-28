import Foundation
import Observation
import SwiftUI

/// One window's FIT import (IOS-034): the file picker, the import running off the main thread, and what is shown
/// after it. Runs asks for the picker; a file shared to Stride or opened in it arrives through `onOpenURL`.
@MainActor
@Observable
final class ImportCenter {
    /// The file picker is up.
    var isPicking = false
    /// An import is running.
    private(set) var isImporting = false
    /// The alert after an import, if it has one.
    var alert: ImportAlert?
    /// How many imports have finished: a screen that lists the stored runs reloads when it changes (#922).
    private(set) var finishedImports = 0

    private let importer: FitImporter?
    /// Files that arrived while an import ran (several files opened in Stride at once): it imports them too.
    private var queued: [URL] = []

    /// `importer` is nil when the database could not be opened (and in the unit-test host): an import then fails
    /// with ``ImportFailure/storage``.
    init(importer: FitImporter? = AppServices.fitImporter()) {
        self.importer = importer
    }

    /// Imports the picked or opened files, then shows the result: the new run, Runs, or an alert. Files that arrive
    /// while an import runs join it and are shown in its result, never dropped (#932). Without a `navigation` nothing
    /// opens: the first start shows what came in (IOS-135).
    func importFiles(_ urls: [URL], into navigation: AppNavigation?) async {
        guard !urls.isEmpty else { return }
        guard !isImporting else {
            queued.append(contentsOf: urls)
            return
        }
        isImporting = true
        defer { isImporting = false }
        let importer = importer
        var results: [Result<ImportReport, ImportFailure>] = []
        var batch = urls
        while !batch.isEmpty {
            let files = batch
            results += await Task.detached { () -> [Result<ImportReport, ImportFailure>] in
                files.map { url in
                    defer { ImportInbox.discard(url) }
                    guard let importer else { return .failure(.storage) }
                    return importer.importFile(at: url)
                }
            }.value
            batch = queued
            queued.removeAll()
        }
        finishedImports += 1
        let presentation = ImportText.presentation(ImportReport.merged(results))
        if let target = presentation.open {
            navigation?.open(target)
        }
        alert = presentation.alert
    }
}

extension ImportReport {
    /// Several files' results as one: the first failure when every file failed, else the reports added together
    /// with each failed file counted as skipped.
    static func merged(_ results: [Result<ImportReport, ImportFailure>]) -> Result<ImportReport, ImportFailure> {
        var merged = ImportReport()
        var firstFailure: ImportFailure?
        var succeeded = false
        for result in results {
            switch result {
            case .success(let report):
                succeeded = true
                merged.added += report.added
                merged.duplicates += report.duplicates
                merged.unreadable += report.unreadable
                merged.truncated = merged.truncated || report.truncated
            case .failure(let failure):
                firstFailure = firstFailure ?? failure
                merged.unreadable += 1
            }
        }
        if !succeeded, let firstFailure { return .failure(firstFailure) }
        return .success(merged)
    }
}

/// Files shared to Stride or opened in it are copied into the app's `Documents/Inbox`
/// (`LSSupportsOpeningDocumentsInPlace` is off); once imported, the copy is deleted. Picked files are never touched.
enum ImportInbox {
    static func discard(_ url: URL) {
        guard
            let documents = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first,
            url.standardizedFileURL.path.hasPrefix(documents.appending(component: "Inbox").standardizedFileURL.path)
        else { return }
        try? FileManager.default.removeItem(at: url)
    }
}

/// Hosts a window's import: the file picker, a progress overlay and the alert. Applied once, at the window's root.
struct ImportHost: ViewModifier {
    @Bindable var center: ImportCenter
    let navigation: AppNavigation?

    func body(content: Content) -> some View {
        content
            .environment(center)
            .fileImporter(
                isPresented: $center.isPicking, allowedContentTypes: ImportTypes.picker, allowsMultipleSelection: true
            ) { result in
                // A cancelled or failed picker imports nothing.
                guard case .success(let urls) = result else { return }
                Task { await center.importFiles(urls, into: navigation) }
            }
            .overlay {
                if center.isImporting {
                    ProgressView(ImportText.importing)
                        .padding(Spacing.step6)
                        .background(BrandColors.surfaceRaised.color, in: RoundedRectangle(cornerRadius: Radius.large))
                        .foregroundStyle(BrandColors.text.color)
                }
            }
            .alert(
                center.alert?.title ?? "", isPresented: alertShown, presenting: center.alert,
                actions: { _ in Button("OK", role: .cancel) {} },
                message: { alert in Text(alert.message) })
    }

    private var alertShown: Binding<Bool> {
        Binding(
            get: { center.alert != nil },
            set: { shown in
                if !shown { center.alert = nil }
            })
    }
}
