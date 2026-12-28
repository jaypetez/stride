import StrideEngine
import SwiftUI

/// What the session page can change about its session (Android `SessionEditKind`).
enum SessionEditKind: String, Identifiable, Sendable {
    case move, shorten

    var id: String { rawValue }
}

extension SessionPage.Model {
    /// There is a day to move it to, or a shorter length to pick: not once a check-in holds its day.
    func allows(_ edit: SessionEditKind) -> Bool {
        switch edit {
        case .move: !moveDays.isEmpty
        case .shorten: !shorterMinutes.isEmpty
        }
    }
}

/// Move or shorten the session: pick the day or the length, see what it does to the plan, then confirm or leave the
/// plan as it is (Android `SessionEditSheet`).
struct SessionEditSheet: View {
    let kind: SessionEditKind
    let model: SessionPage.Model
    let change: PlanChangeModel
    var onMove: (String) -> Void = { _ in }
    var onShorten: (Int) -> Void = { _ in }
    var onApply: () -> Void = {}
    var onClose: () -> Void = {}

    var body: some View {
        NavigationStack {
            FloodlitPage {
                if change.isOpen {
                    PlanChangeBody(change: change, onApply: onApply, onCancel: onClose)
                } else {
                    SessionEditChoices(kind: kind, model: model, onMove: onMove, onShorten: onShorten)
                }
            }
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(PlanEditText.close, action: onClose)
                        .disabled(change.isSaving)
                        .accessibilityIdentifier(PlanEditID.close)
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        .interactiveDismissDisabled(change.isSaving)
        // Saved, or it could not be: the page says which.
        .onChange(of: change.isOpen) { _, isOpen in
            if !isOpen { onClose() }
        }
    }

    private var title: String {
        if change.isOpen { return PlanEditText.seeChanges }
        return kind == .move ? PlanEditText.moveTitle : PlanEditText.shortenTitle
    }
}

/// The days the session can go to, or the lengths it can be cut to.
struct SessionEditChoices: View {
    let kind: SessionEditKind
    let model: SessionPage.Model
    var onMove: (String) -> Void = { _ in }
    var onShorten: (Int) -> Void = { _ in }

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
            CheckInLine(kind == .move ? PlanEditText.moveHint : PlanEditText.shortenHint)
            RowGroup {
                switch kind {
                case .move:
                    ForEach(model.moveDays, id: \.date) { day in
                        LinkRow(
                            PlanDates.day(day.date),
                            subtitle: day.taken ? PlanEditText.moveSwap : PlanEditText.moveFree
                        ) { onMove(day.date) }
                        .accessibilityIdentifier(PlanEditID.sessionMoveTo(day.date))
                    }
                case .shorten:
                    ForEach(model.shorterMinutes, id: \.self) { minutes in
                        LinkRow(PlanEditText.minutes(minutes)) { onShorten(minutes) }
                            .accessibilityIdentifier(PlanEditID.sessionShortenTo(minutes))
                    }
                }
            }
        }
    }
}
