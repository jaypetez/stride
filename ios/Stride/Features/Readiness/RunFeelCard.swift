import StrideEngine
import SwiftUI

/// Accessibility identifiers shared with the UI tests: Android's tags (docs/design/revamp/TESTTAGS.md).
enum RunFeelID {
    static let card = "run.feel"
    static let sheet = "run.feel.sheet"
    static let note = "run.feel.note"
    static let save = "run.feel.save"
    static let remove = "run.feel.remove"
    static let close = "run.feel.close"
    static let failed = "run.feel.failed"
    /// The button under what a warning sign in the note led to.
    static let noteAction = "run.note.action"

    static func effort(_ effort: Int) -> String { "run.feel.effort.\(effort)" }
}

/// "How did it feel?" for one run (IOS-123; Android `FeelCard`): put it on the run's page. It reads its own answer, is not
/// there for an activity that is not a run, and opens the window's sheet (``RunFeelSheets``), which lives above every
/// layout. A warning sign in the note is asked about in the same sheet, with training stopped already (#1313).
struct RunFeelCard: View {
    let activityId: Int64
    /// Without a window's navigation, in previews and snapshots, there is no card.
    @Environment(AppNavigation.self) private var navigation: AppNavigation?

    private var sheets: RunFeelSheets? { navigation?.runFeel }

    var body: some View {
        // Empty until the answer is read, and still there for the task below.
        VStack(spacing: 0) {
            if let sheets, sheets.model(activityId).isReady {
                let model = sheets.model(activityId)
                RunFeelSummary(feel: model.feel, failed: model.unsaved != nil) { sheets.open(activityId) }
            }
        }
        .task(id: [activityId, Int64(sheets?.forgotten ?? 0)]) { await sheets?.load(activityId) }
    }
}

/// An invitation while there is no answer, then the runner's own words.
struct RunFeelSummary: View {
    let feel: RunFeelView?
    /// The last try could not be saved.
    var failed = false
    var onOpen: () -> Void = {}

    var body: some View {
        Button(action: onOpen) {
            FloodlitCard {
                SideBySide(alignment: .center) {
                    if let effort = feel?.effort {
                        Text(String(effort))
                            .font(StrideFont.display(NumeralScale.metric, weight: .semiBold))
                            .foregroundStyle(FloodlitColors.text.color)
                            .lineLimit(1)
                            .accessibilityHidden(true)
                    } else {
                        GlyphImage(.system("square.and.pencil"), size: 24)
                            .foregroundStyle(FloodlitColors.action.color)
                    }
                    words
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
        }
        .buttonStyle(.floodlitPress)
        .accessibilityIdentifier(RunFeelID.card)
    }

    private var words: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
            Text(ReadinessText.runFeelTitle)
                .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
            if let effort = feel?.effortText {
                CheckInLine(effort, isQuiet: true)
            }
            if let note = feel?.note {
                CheckInLine(note)
            }
            if feel == nil {
                CheckInLine(ReadinessText.runFeelEmpty, isQuiet: true)
            }
            if failed {
                CheckInProblem(ReadinessText.notSaved)
                    .accessibilityIdentifier(RunFeelID.failed)
            }
        }
    }
}

/// The sheet: an effort from 1 to 10, a note, or both; then the question about a warning sign in the note, or what to do
/// now, alone. Closing it leaves the stop.
struct RunFeelSheet: View {
    @Bindable var model: RunFeelModel
    /// Neither an effort nor a note: remove the answer.
    let onSave: (_ effort: Int?, _ note: String?) -> Void
    let onAnswer: (_ had: Bool) -> Void
    /// "Try again" for a stop that could not be saved.
    let onSaveStop: () -> Void
    let onAction: (RunNoteNotice) -> Void
    let onClose: () -> Void
    @AccessibilityFocusState private var focus: CheckInCard?

    init(
        model: RunFeelModel, onSave: @escaping (_ effort: Int?, _ note: String?) -> Void,
        onAnswer: @escaping (_ had: Bool) -> Void, onSaveStop: @escaping () -> Void,
        onAction: @escaping (RunNoteNotice) -> Void, onClose: @escaping () -> Void
    ) {
        _model = Bindable(model)
        self.onSave = onSave
        self.onAnswer = onAnswer
        self.onSaveStop = onSaveStop
        self.onAction = onAction
        self.onClose = onClose
    }

    /// What takes the place of the form.
    private var card: CheckInCard? {
        if model.asking != nil { return .sign }
        return model.notice == nil ? nil : .stop
    }

    var body: some View {
        NavigationStack {
            FloodlitPage {
                if let asking = model.asking {
                    SignQuestionCard(
                        asking: asking, isSaving: model.isAnswering, failed: model.signFailed,
                        stopUnsaved: model.stopUnsaved, isSavingStop: model.isSavingStop, focus: $focus,
                        onSave: onSaveStop, onAnswer: onAnswer)
                } else if let notice = model.notice {
                    RunNoteNoticeCard(
                        notice: notice, stopUnsaved: model.stopUnsaved, isSavingStop: model.isSavingStop,
                        focus: $focus, onSave: onSaveStop, onAction: { onAction(notice) })
                } else {
                    RunFeelForm(feel: model.feel, draft: $model.draft, failed: model.failed, onSave: onSave)
                }
            }
            .scrollDismissesKeyboard(.interactively)
            .accessibilityIdentifier(RunFeelID.sheet)
            .navigationTitle(ReadinessText.runFeelTitle)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(TodayText.close, action: onClose)
                        .accessibilityIdentifier(RunFeelID.close)
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        // Also when the sheet opens on it: what came after it had closed.
        .onChange(of: card, initial: true) { _, card in
            guard let card else { return }
            Task {
                // The card has to be there first.
                try? await Task.sleep(for: .milliseconds(300))
                focus = card
            }
        }
        .onChange(of: model.signFailed) { _, failed in
            if failed { AccessibilityNotification.Announcement(CheckInText.signFailed).post() }
        }
        .onChange(of: model.isSavingStop) { _, isSaving in
            // A failure is said by the window.
            guard !isSaving, !model.stopUnsaved else { return }
            AccessibilityNotification.Announcement(CheckInText.savedNow).post()
        }
    }
}

/// What a warning sign in the note led to, when there is nothing to ask: when to call for help first, then one way on.
struct RunNoteNoticeCard: View {
    let notice: RunNoteNotice
    /// The stop could not be saved, so it holds only until the app closes.
    var stopUnsaved = false
    var isSavingStop = false
    let focus: AccessibilityFocusState<CheckInCard?>.Binding
    var onSave: () -> Void = {}
    let onAction: () -> Void

    var body: some View {
        FloodlitCard(title: notice.title) {
            CheckInLine(PlanAdaptText.emergency, weight: .bold)
                .accessibilityFocused(focus, equals: .stop)
            CheckInLine(notice.text)
            if stopUnsaved {
                NotSavedYet(isSaving: isSavingStop, onSave: onSave)
            }
            StrideButton(notice.action, action: onAction)
                .accessibilityIdentifier(RunFeelID.noteAction)
        }
    }
}

/// What the sheet holds (Android `FeelForm`). A second tap on an effort takes it back.
struct RunFeelForm: View {
    private static let perRow = 5

    /// The stored answer; nil before.
    let feel: RunFeelView?
    /// What is typed. The model has it, so that no change of the layout loses it.
    @Binding var draft: RunFeelDraft
    var failed = false
    let onSave: (_ effort: Int?, _ note: String?) -> Void
    @State private var taps = 0

    private var effort: Int? { draft.effort }
    private var note: String { draft.note ?? "" }

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
            Text(effort.map { ReadinessText.effort($0) } ?? ReadinessText.effortHint)
                .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                .foregroundStyle((effort == nil ? FloodlitColors.textMuted : FloodlitColors.text).color)
                .ownHeight()
            efforts
            noteField
            if failed {
                CheckInProblem(ReadinessText.notSaved)
            }
            StrideButton(ReadinessText.save) { onSave(effort, note) }
                .disabled(isEmpty)
                .accessibilityIdentifier(RunFeelID.save)
            if feel != nil {
                StrideButton(ReadinessText.remove, kind: .text) { onSave(nil, nil) }
                    .accessibilityIdentifier(RunFeelID.remove)
            }
        }
        .strideHaptic(.tick, trigger: taps)
        // A swipe must not throw away what was typed; Close still does.
        .interactiveDismissDisabled(note != (feel?.note ?? ""))
    }

    private var isEmpty: Bool {
        effort == nil && note.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    private var efforts: some View {
        let scale = Array(RunFeel.effortScale)
        return VStack(spacing: FloodlitSpacing.small) {
            ForEach(Array(stride(from: 0, to: scale.count, by: Self.perRow)), id: \.self) { start in
                HStack(spacing: FloodlitSpacing.small) {
                    ForEach(scale.dropFirst(start).prefix(Self.perRow), id: \.self) { choice($0) }
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel(ReadinessText.effort)
    }

    private func choice(_ value: Int) -> some View {
        let isSelected = effort == value
        return Button {
            taps += 1
            draft.effort = isSelected ? nil : value
        } label: {
            Text(String(value))
                .font(StrideFont.display(NumeralScale.stat, weight: .semiBold))
                .lineLimit(1)
                .minimumScaleFactor(0.4)
                .foregroundStyle((isSelected ? FloodlitColors.onAction : FloodlitColors.text).color)
                .padding(.horizontal, FloodlitSpacing.xSmall)
                .frame(maxWidth: .infinity, minHeight: Spacing.step10)
                .background(
                    (isSelected ? FloodlitColors.action : FloodlitColors.control).color,
                    in: RoundedRectangle(cornerRadius: FloodlitRadius.medium)
                )
                .contentShape(Rectangle())
                .hoverEffect(.highlight)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(ReadinessText.effortChoice(value))
        .accessibilityAddTraits(isSelected ? .isSelected : [])
        .accessibilityIdentifier(RunFeelID.effort(value))
    }

    private var noteField: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
            CheckInLine(ReadinessText.note, weight: .semiBold)
                .accessibilityHidden(true)
            TextField(
                ReadinessText.note,
                text: Binding(get: { note }, set: { draft.note = RunFeel.limited($0) }),
                axis: .vertical
            )
            .labelsHidden()
            .font(StrideFont.body(TypeScale.medium))
            .foregroundStyle(FloodlitColors.text.color)
            .lineLimit(2...6)
            .padding(FloodlitSpacing.medium)
            .frame(minHeight: Spacing.step10)
            .background(FloodlitColors.control.color, in: RoundedRectangle(cornerRadius: FloodlitRadius.medium))
            // What is typed here must not reach the keyboard's suggestions.
            .autocorrectionDisabled()
            .accessibilityLabel(ReadinessText.note)
            .accessibilityHint(ReadinessText.noteHint)
            .accessibilityIdentifier(RunFeelID.note)
            CheckInLine(ReadinessText.noteHint, isQuiet: true)
        }
    }
}
