import StrideEngine
import SwiftUI

extension View {
    /// Shows a change to the plan before it is made (Android `PreviewSheet`).
    func planChangeSheet(_ change: PlanChangeModel, onApply: @escaping () -> Void) -> some View {
        sheet(isPresented: Binding(get: { change.isOpen }, set: { if !$0 { change.cancel() } })) {
            PlanPreviewSheet(change: change, onApply: onApply)
        }
    }
}

/// What a change would do, with a visible way out. It cannot be swiped away while it is being saved.
struct PlanPreviewSheet: View {
    let change: PlanChangeModel
    let onApply: () -> Void

    var body: some View {
        NavigationStack {
            FloodlitPage {
                PlanChangeBody(change: change, onApply: onApply) { change.cancel() }
            }
            .navigationTitle(PlanEditText.seeChanges)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(PlanEditText.close) { change.cancel() }
                        .disabled(change.isSaving)
                        .accessibilityIdentifier(PlanEditID.close)
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        .interactiveDismissDisabled(change.isSaving)
    }
}

/// The change on show, or that it is being worked out.
struct PlanChangeBody: View {
    let change: PlanChangeModel
    let onApply: () -> Void
    let onCancel: () -> Void

    var body: some View {
        if let shown = change.shown {
            PlanPreviewContent(
                preview: shown.preview, movedNote: shown.movedNote, isNew: change.isNew, isSaving: change.isSaving,
                onApply: onApply, onAlternative: { Task { await change.previewAlternative() } },
                onCancel: onCancel)
        } else {
            SkeletonScreen(label: PlanEditText.checking)
        }
    }
}

/// The change in plain words: what was asked, whether it fits, the days and weeks it touches. A change that does not
/// fit says why and offers the closest one that does.
struct PlanPreviewContent: View {
    let preview: PlanEditPreview
    var movedNote: MovedNote?
    var isNew = false
    var isSaving = false
    var onApply: () -> Void = {}
    var onAlternative: () -> Void = {}
    var onCancel: () -> Void = {}
    @State private var showsAllDays = false
    @State private var showsAllWeeks = false

    private static let weekLimit = 4
    private static let dayLimit = 4

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
            if isNew {
                CheckInLine(PlanEditText.stale, weight: .semiBold)
                    .accessibilityIdentifier(PlanEditID.previewNew)
            }
            VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
                StatusPill(
                    text: PlanEditText.status(preview.status), tone: preview.status == .ready ? .positive : .caution)
                Text(UnitText.unbroken(preview.title))
                    .font(StrideFont.body(TypeScale.xLarge, weight: .bold))
                    .foregroundStyle(FloodlitColors.text.color)
                    .ownHeight()
                    .accessibilityAddTraits(.isHeader)
                CheckInLine(preview.message)
                // The message already carries a lone reason.
                ForEach(preview.limits.filter { $0 != preview.message }, id: \.self) { CheckInLine($0, isQuiet: true) }
            }
            if preview.status != .refused {
                if !preview.weeks.isEmpty { weeks }
                if !preview.changes.isEmpty { days }
                notes
            }
            buttons
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(PlanEditID.preview)
    }

    private var weeks: some View {
        FloodlitCard(title: PlanEditText.perWeek) {
            ForEach(shownWeeks, id: \.weekNumber) { week in
                SideBySide {
                    CheckInLine(week.title)
                    CheckInLine(PlanEditText.change(week.beforeText, week.afterText), weight: .semiBold)
                }
                .accessibilityElement(children: .combine)
            }
            if shownWeeks.count < preview.weeks.count {
                StrideButton(PlanEditText.showWeeks(preview.weeks.count), kind: .text) { showsAllWeeks = true }
                    .accessibilityIdentifier(PlanEditID.previewAllWeeks)
            }
        }
    }

    private var shownWeeks: [PlanPreviewWeek] {
        showsAllWeeks ? preview.weeks : Array(preview.weeks.prefix(Self.weekLimit))
    }

    private var days: some View {
        FloodlitCard(title: PlanEditText.changedDays) {
            ForEach(shownChanges, id: \.date) { day in
                VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                    CheckInLine(PlanDates.day(day.date), weight: .semiBold)
                    CheckInLine(PlanPageText.before(day.before), isQuiet: true)
                    CheckInLine(PlanPageText.now(day.after))
                    // With some easing, each day says why it changes: the move itself, or eased to make room for it.
                    // A day held close to what was run lately says so in any case (#1323).
                    if preview.status == .adjusted || day.saysWhy == true, !day.reason.isEmpty {
                        CheckInLine(day.reason, isQuiet: true)
                    }
                }
                .accessibilityElement(children: .combine)
            }
            if shownChanges.count < preview.changes.count {
                StrideButton(PlanEditText.showDays(preview.changes.count), kind: .text) { showsAllDays = true }
                    .accessibilityIdentifier(PlanEditID.previewAll)
            }
        }
    }

    private var shownChanges: [PlanPreviewDay] {
        showsAllDays ? preview.changes : Array(preview.changes.prefix(Self.dayLimit))
    }

    @ViewBuilder private var notes: some View {
        ForEach(preview.notes, id: \.self) { CheckInLine($0, isQuiet: true) }
        if let movedNote {
            CheckInLine(PlanEditText.note(movedNote), isQuiet: movedNote == .untilRebuild)
        }
    }

    private var buttons: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.medium) {
            if preview.canApply {
                StrideButton(PlanEditText.apply(preview.status), isLoading: isSaving, action: onApply)
                    .disabled(isSaving)
                    .accessibilityIdentifier(PlanEditID.apply)
            }
            if let alternative = preview.alternative {
                CheckInLine(PlanEditText.alternative(canApply: preview.canApply), weight: .semiBold)
                    .accessibilityAddTraits(.isHeader)
                RowGroup {
                    LinkRow(alternative.text, action: onAlternative)
                        .disabled(isSaving)
                        .accessibilityIdentifier(PlanEditID.alternative)
                }
            }
            StrideButton(PlanEditText.cancel, kind: .text, action: onCancel)
                .disabled(isSaving)
                .accessibilityIdentifier(PlanEditID.cancel)
        }
    }
}

/// What came of the last change, with Undo as long as it can be taken back.
struct PlanChangeNoticeCard: View {
    let notice: PlanChangeNotice
    var isUndoing = false
    var onUndo: () -> Void = {}

    var body: some View {
        FloodlitCard(title: notice.message) {
            if case .saved = notice {
                StrideButton(PlanEditText.undo, kind: .text, isLoading: isUndoing, action: onUndo)
                    .disabled(isUndoing)
                    .accessibilityIdentifier(PlanEditID.undo)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(PlanEditID.notice)
    }
}
