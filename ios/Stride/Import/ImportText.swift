import Foundation
import UniformTypeIdentifiers

/// The file types Stride imports (IOS-034).
enum ImportTypes {
    /// A FIT activity file (`.fit`), declared in Info.plist (`UTImportedTypeDeclarations`), where Stride is also listed
    /// as a viewer of it (`CFBundleDocumentTypes`), so it appears in the share sheet and "Open in" for `.fit` files.
    static let fit = UTType(importedAs: "com.garmin.fit", conformingTo: .data)

    /// What the file picker offers: FIT files, and ZIP archives of them (a watch's or Garmin Connect's export).
    static let picker: [UTType] = [fit, .zip]
}

/// An alert after an import: what was imported, or why nothing was.
struct ImportAlert: Equatable, Sendable {
    let title: String
    let message: String
}

/// What the app shows after an import: an alert, a screen to open, or both.
struct ImportPresentation: Equatable, Sendable {
    var alert: ImportAlert?
    var open: NavigationTarget?
}

/// The import's wording (IOS-034). No numbers: what was imported is shown by opening it.
enum ImportText {
    static let button = "Import FIT file"
    static let importing = "Importing"

    static let failedTitle = "Couldn't import this file"
    static let alreadyTitle = "Already in Stride"
    static let alreadyOne = "This run is already in Stride, from Garmin or an earlier import, so nothing changed."
    static let alreadyMany = "These runs are already in Stride, from Garmin or an earlier import, so nothing changed."
    static let truncatedNote =
        "The ZIP holds more runs than Stride imports at once, so the rest weren't imported. "
        + "Import them from a smaller ZIP."

    /// Why nothing was imported; the file and the stored runs are unchanged.
    static func message(_ failure: ImportFailure) -> String {
        switch failure {
        case .notFit:
            "Stride imports FIT activity files (.fit), or a ZIP of them, as your watch or Garmin Connect exports them. "
                + "Nothing was imported."
        case .unreadable:
            "This FIT file is damaged or holds no recorded activity, so nothing was imported."
        case .tooLarge:
            "This file is too large to be an activity export, so nothing was imported."
        case .unopenable:
            "Stride couldn't open this file. Nothing was imported; try again."
        case .demoMode:
            "You're looking at demo data. Leave demo mode to import your own runs."
        case .syncing:
            "Stride is syncing with Garmin. Nothing was imported; try again when the sync is done."
        case .storage:
            "Stride couldn't save the run on this device. Nothing was imported; try again."
        }
    }

    /// The alert and screen for a finished import. One new run opens; several open Runs. Duplicates and skipped files
    /// are explained.
    static func presentation(_ result: Result<ImportReport, ImportFailure>) -> ImportPresentation {
        let report: ImportReport
        switch result {
        case .failure(let failure):
            return ImportPresentation(alert: ImportAlert(title: failedTitle, message: message(failure)))
        case .success(let done):
            report = done
        }
        var notes: [String] = []
        if report.unreadable > 0 {
            notes.append("Some files in it couldn't be read and were skipped.")
        }
        if !report.duplicates.isEmpty, !report.added.isEmpty {
            notes.append("Runs already in Stride were left as they were.")
        }
        if report.truncated {
            notes.append(truncatedNote)
        }
        if report.added.isEmpty {
            let single = report.duplicates.count == 1
            let already = [single ? alreadyOne : alreadyMany] + (report.truncated ? [truncatedNote] : [])
            let alert = ImportAlert(title: alreadyTitle, message: already.joined(separator: " "))
            return ImportPresentation(alert: alert, open: single ? runTarget(report.duplicates[0]) : runsTarget)
        }
        if report.added.count == 1 {
            let alert = notes.isEmpty ? nil : ImportAlert(title: "Run imported", message: notes.joined(separator: " "))
            return ImportPresentation(alert: alert, open: runTarget(report.added[0]))
        }
        let message = (["Your runs are in Progress, under Runs."] + notes).joined(separator: " ")
        return ImportPresentation(alert: ImportAlert(title: "Runs imported", message: message), open: runsTarget)
    }

    /// Progress's Runs view (the Runs tab until NAV-032).
    private static let runsTarget = NavigationTarget.progress(.runs)

    private static func runTarget(_ activityId: Int64) -> NavigationTarget {
        .progress(.runs, path: [.activityDetail(activityId: activityId)])
    }
}
